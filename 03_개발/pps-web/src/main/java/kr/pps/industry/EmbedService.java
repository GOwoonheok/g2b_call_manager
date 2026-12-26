package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 뜻 기준 유사 탐색: 업종 이름과 조문 구절을 임베딩 모델로 벡터로 바꿔 가까운 것을 찾는다.
 * 임베딩 서버는 OpenAI 호환 /v1/embeddings (Ollama · vLLM · TEI). 내부망 주소만 쓴다.
 * 기록에는 글자 수만 남기고 본문은 남기지 않는다.
 */
@Service
public class EmbedService {
    public static class EmbedException extends RuntimeException {
        public EmbedException(String m) { super(m); }
    }

    public record Hit(String code4, String name, double score, String phrase) { }

    private static final int BATCH = 48;

    private final JdbcTemplate jdbc;
    private final String base, model, key;
    private final double min;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private volatile Map<String, float[]> cache;          // code4 → 단위 벡터
    private volatile Map<String, String> names;

    public EmbedService(JdbcTemplate jdbc, @Value("${PPS_EMBED_BASE:}") String base, @Value("${PPS_EMBED_MODEL:bge-m3}") String model,
                        @Value("${PPS_EMBED_KEY:}") String key, @Value("${PPS_EMBED_MIN:0.62}") double min) {
        this.jdbc = jdbc;
        this.base = base == null ? "" : LlmClient.base(base.strip());
        this.model = model.strip();
        this.key = key == null ? "" : key.strip();
        this.min = min;
    }

    /** 시작할 때 업종 이름 벡터를 미리 맞춰 둔다(처음 한 번만 오래 걸린다). 실패해도 서비스는 계속한다. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void warm() {
        if (!enabled()) return;
        Thread t = new Thread(() -> { try { sync("system"); } catch (RuntimeException e) { /* 다음 탐색 때 다시 시도한다 */ } }, "embed-warm");
        t.setDaemon(true);
        t.start();
    }

    public boolean enabled() { return !base.isBlank(); }
    public String model() { return model; }
    public double min() { return min; }
    public String host() { return enabled() ? LlmProfileService.hostOf(base) : "-"; }

    /** 화면 표시용 상태. */
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled());
        m.put("model", model);
        m.put("host", host());
        m.put("min", min);
        m.put("stored", jdbc.queryForObject("select count(*) from industry_embed where model=?", Long.class, model));
        m.put("stale", stale());
        return m;
    }

    private long stale() {
        Long n = jdbc.queryForObject("""
                select count(*) from industry i left join industry_embed e on e.code4=i.code4 and e.model=? and e.text_hash=md5(i.name)
                 where i.status='ACTIVE' and e.code4 is null""", Long.class, model);
        return n == null ? 0 : n;
    }

    /** 글 여러 개를 벡터로(길이 1 로 맞춤). */
    public float[][] embed(String actor, String purpose, List<String> texts) {
        if (!enabled()) throw new EmbedException("임베딩 서버 주소가 설정되지 않았습니다.");
        float[][] out = new float[texts.size()][];
        for (int at = 0; at < texts.size(); at += BATCH) {
            List<String> part = texts.subList(at, Math.min(texts.size(), at + BATCH));
            long t0 = System.nanoTime();
            String status = "OK", err = null;
            int chars = part.stream().mapToInt(String::length).sum();
            try {
                ObjectNode body = json.createObjectNode();
                body.put("model", model);
                var in = body.putArray("input");
                part.forEach(in::add);
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(base + "/embeddings")).timeout(Duration.ofSeconds(120))
                        .header("Content-Type", "application/json");
                if (!key.isBlank()) rb.header("Authorization", "Bearer " + key);
                HttpResponse<String> r = http.send(rb.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() / 100 != 2) throw new EmbedException("임베딩 서버 응답 오류 HTTP " + r.statusCode());
                JsonNode data = json.readTree(r.body()).path("data");
                if (data.size() != part.size()) throw new EmbedException("임베딩 서버가 보낸 벡터 수가 맞지 않습니다.");
                for (int i = 0; i < data.size(); i++) {
                    JsonNode e = data.get(i).path("embedding");
                    float[] v = new float[e.size()];
                    double s = 0;
                    for (int j = 0; j < v.length; j++) { v[j] = (float) e.get(j).asDouble(); s += v[j] * v[j]; }
                    if (v.length == 0 || s == 0) throw new EmbedException("임베딩 서버가 빈 벡터를 보냈습니다.");
                    float norm = (float) Math.sqrt(s);
                    for (int j = 0; j < v.length; j++) v[j] /= norm;
                    out[at + i] = v;
                }
            } catch (EmbedException e) {
                status = "ERROR"; err = e.getMessage();
                throw e;
            } catch (Exception e) {
                status = "ERROR"; err = e.getClass().getSimpleName();
                throw new EmbedException("임베딩 서버에 연결하지 못했습니다(" + e.getClass().getSimpleName() + ").");
            } finally {
                try {
                    jdbc.update("""
                            insert into llm_call_log(actor, purpose, model, base_host, millis, status, prompt_chars, resp_chars, error)
                            values (?,?,?,?,?,?,?,?,?)""", actor, purpose, model, host(), (int) ((System.nanoTime() - t0) / 1_000_000), status, chars, 0, err);
                } catch (Exception ignore) { /* 기록 실패가 업무를 막지 않는다 */ }
            }
        }
        return out;
    }

    /** 업종 이름 벡터를 최신으로 맞춘다(이름이 바뀌었거나 새로 생긴 업종만 다시 만든다). 만든 건수를 돌려준다. */
    public synchronized int sync(String actor) {
        if (!enabled()) return 0;
        List<Map<String, Object>> todo = jdbc.queryForList("""
                select i.code4, i.name from industry i left join industry_embed e on e.code4=i.code4 and e.model=? and e.text_hash=md5(i.name)
                 where i.status='ACTIVE' and e.code4 is null order by i.code4""", model);
        int gone = jdbc.update("delete from industry_embed e where not exists (select 1 from industry i where i.code4=e.code4 and i.status='ACTIVE')");
        if (todo.isEmpty() && gone == 0) return 0;
        if (!todo.isEmpty()) {
            float[][] vs = embed(actor, "embed-industry", todo.stream().map(m -> (String) m.get("name")).toList());
            List<Object[]> rows = new ArrayList<>();
            for (int i = 0; i < vs.length; i++) rows.add(new Object[]{todo.get(i).get("code4"), model, todo.get(i).get("name"), bytes(vs[i])});
            jdbc.batchUpdate("""
                    insert into industry_embed(code4, model, text_hash, vec) values (?,?,md5(?),?)
                    on conflict (code4) do update set model=excluded.model, text_hash=excluded.text_hash, vec=excluded.vec, updated_at=now()""", rows);
        }
        cache = null;
        return todo.size();
    }

    private Map<String, float[]> vectors() {
        Map<String, float[]> c = cache;
        if (c != null) return c;
        Map<String, float[]> m = new LinkedHashMap<>();
        Map<String, String> nm = new LinkedHashMap<>();
        jdbc.query("select e.code4, i.name, e.vec from industry_embed e join industry i on i.code4=e.code4 where e.model=? and i.status='ACTIVE'", rs -> {
            m.put(rs.getString(1), floats(rs.getBytes(3)));
            nm.put(rs.getString(1), rs.getString(2));
        }, model);
        names = nm;
        cache = m;
        return m;
    }

    /**
     * 조문 구절들과 뜻이 가까운 업종. 업종마다 가장 가까운 구절 하나의 점수를 쓴다.
     * 서버가 꺼져 있거나 실패하면 빈 목록(글자 기준 탐색만으로 계속한다).
     */
    public List<Hit> nearest(String actor, List<String> phrases, Set<String> exclude, int top) {
        if (!enabled() || phrases.isEmpty()) return List.of();
        try {
            sync(actor);
            Map<String, float[]> vs = vectors();
            if (vs.isEmpty()) return List.of();
            float[][] q = embed(actor, "embed-article", phrases);
            List<Hit> out = new ArrayList<>();
            for (var e : vs.entrySet()) {
                if (exclude.contains(e.getKey())) continue;
                double best = -1; int bi = -1;
                float[] v = e.getValue();
                for (int i = 0; i < q.length; i++) {
                    if (q[i].length != v.length) continue;
                    double s = 0;
                    for (int j = 0; j < v.length; j++) s += q[i][j] * v[j];
                    if (s > best) { best = s; bi = i; }
                }
                if (best >= min) out.add(new Hit(e.getKey(), names.get(e.getKey()), Math.round(best * 100) / 100.0, phrases.get(bi)));
            }
            out.sort(Comparator.comparingDouble(Hit::score).reversed());
            return out.size() > top ? new ArrayList<>(out.subList(0, top)) : out;
        } catch (EmbedException e) {
            return List.of();
        }
    }

    private static byte[] bytes(float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (float f : v) b.putFloat(f);
        return b.array();
    }

    private static float[] floats(byte[] a) {
        ByteBuffer b = ByteBuffer.wrap(a);
        float[] v = new float[a.length / 4];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        return v;
    }
}
