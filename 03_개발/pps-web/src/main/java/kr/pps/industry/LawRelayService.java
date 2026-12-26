package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.regex.*;

/**
 * 개발 PC 전용 중계 수집. 법제처에 직접 닿지 못하는(IP 미등록) 환경에서, 이미 법제처와 연동된 참조 사이트의 읽기 전용 법령 조회 화면(GET)을
 * 빌려 업종의 근거 법령 판과 인용 조문만 시험 삼아 가져온다. PPS_LAW_RELAY_BASE 가 비어 있으면(운영) 꺼진다.
 * 규칙: GET 만, 허용 경로 2개만, 요청 사이 2초 이상, 하루 50회 이하, 한 번에 30회 이하.
 */
@Service
public class LawRelayService {
    static final int DAILY_CAP = 50, RUN_CAP = 30, MAX_LAWS = 6, MAX_UNITS_PER_LAW = 4;
    private static final Pattern CITE = Pattern.compile("제\\s*(\\d+)\\s*조(?:\\s*의\\s*(\\d+))?");
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final String base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json = new ObjectMapper();
    private long lastCall = 0;

    public LawRelayService(JdbcTemplate jdbc, AuditService audit, @Value("${PPS_LAW_RELAY_BASE:}") String base) {
        this.jdbc = jdbc; this.audit = audit; this.base = base == null ? "" : base.strip().replaceAll("/+$", "");
    }

    public boolean enabled() { return !base.isEmpty(); }

    private long usedToday() {
        Long n = jdbc.queryForObject("select count(*) from law_call_log where purpose like 'relay%' and ts >= date_trunc('day', now())", Long.class);
        return n == null ? 0 : n;
    }

    private JsonNode get(String actor, String purpose, String path, String... kv) {
        if (!(path.equals("/report/aiReportLawSearch.do") || path.equals("/report/aiReportLawUnit.do"))) throw new LawGateway.LawException("허용하지 않는 중계 경로입니다.");
        if (usedToday() >= DAILY_CAP) throw new LawGateway.LawException("오늘 중계 호출 상한(" + DAILY_CAP + "회)에 도달했습니다.");
        long wait = 2100 - (System.currentTimeMillis() - lastCall);
        if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        lastCall = System.currentTimeMillis();
        StringBuilder q = new StringBuilder();
        for (int i = 0; i + 1 < kv.length; i += 2) q.append(i == 0 ? "?" : "&").append(kv[i]).append('=').append(URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
        long t0 = System.nanoTime(); String status = "OK", err = null; int bytes = 0;
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(base + path + q)).timeout(Duration.ofSeconds(20)).GET().header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() / 100 != 2) throw new LawGateway.LawException("중계 응답 오류 HTTP " + r.statusCode());
            bytes = r.body().length;
            if (bytes > 2_000_000) throw new LawGateway.LawException("중계 응답이 너무 큽니다.");
            return json.readTree(r.body());
        } catch (LawGateway.LawException e) { status = "ERROR"; err = e.getMessage(); throw e; }
        catch (Exception e) { status = "ERROR"; err = e.getClass().getSimpleName(); throw new LawGateway.LawException("중계 사이트에 연결하지 못했거나 응답이 JSON 이 아닙니다(" + e.getClass().getSimpleName() + ")."); }
        finally {
            try { jdbc.update("insert into law_call_log(actor, purpose, status, millis, resp_bytes, error) values (?,?,?,?,?,?)", actor, purpose, status, (int) ((System.nanoTime() - t0) / 1_000_000), bytes, err); } catch (Exception ignore) { }
        }
    }

    /** 법령 이름 검색 한 번(개발용). 법령조회 화면이 법제처 직접 호출에 실패했을 때만 쓴다. 호출 간격과 하루 상한은 get 이 지킨다. */
    public List<Map<String, Object>> search(String actor, String keyword) {
        if (!enabled()) throw new LawGateway.LawException("개발용 중계가 설정되지 않았습니다.");
        JsonNode res = get(actor, "relay-search", "/report/aiReportLawSearch.do", "keyword", keyword);
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode it : res.path("items")) {
            String mst = it.path("mst").asText(""), lawId = it.path("law_id").asText(""), name = it.path("law_name").asText("");
            if (mst.isBlank() || lawId.isBlank() || name.isBlank()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("law_id", lawId); m.put("law_name", name); m.put("kind", it.path("kind").asText("")); m.put("authority", it.path("authority").asText(""));
            m.put("mst", mst); m.put("effective_date", it.path("effective_date").asText(""));
            m.put("promulgation_date", ""); m.put("promulgation_no", ""); m.put("amendment_type", "");
            out.add(m);
        }
        return out;
    }

    private static String sha(String s) {
        try { StringBuilder sb = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", b)); return sb.toString(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private final java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile String lastResult = "";

    public String lastResult() { return lastResult; }

    /** 화면 요청이 끊기지 않도록 백그라운드로 시작한다. 결과는 lastResult 와 감사 로그에 남는다. */
    public String startAsync(String actor) {
        if (!enabled()) throw new LawGateway.LawException("개발용 중계가 설정되지 않았습니다(운영에서는 쓰지 않습니다).");
        if (!running.compareAndSet(false, true)) throw new LawGateway.LawException("이미 가져오는 중입니다. 1분쯤 뒤 새로고침하세요.");
        Thread t = new Thread(() -> { try { lastResult = collect(actor); } catch (Exception e) { lastResult = "실패: " + e.getMessage(); } finally { running.set(false); } }, "law-relay");
        t.setDaemon(true); t.start();
        return "중계 수집을 시작했습니다(약 1분, 하루 50회 이하). 끝나면 법령 화면에 저장됩니다.";
    }

    /** 업종 근거로 가장 많이 쓰인 법령 몇 개의 현재 판과 인용 조문을 가져온다. */
    public String collect(String actor) {
        if (!enabled()) throw new LawGateway.LawException("개발용 중계가 설정되지 않았습니다(운영에서는 쓰지 않습니다).");
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Set<String>> cites = new HashMap<>();
        for (String b : jdbc.queryForList("select basis_law from industry where status='ACTIVE' and basis_law is not null", String.class))
            for (String seg : b.split("[;\\n]")) {
                Matcher m = CITE.matcher(seg);
                if (!m.find()) continue;
                String name = GraphService.norm(seg.substring(0, m.start()));
                if (name.length() < 3 || name.length() > 60) continue;
                counts.merge(name, 1, Integer::sum);
                Matcher all = CITE.matcher(seg);
                while (all.find()) cites.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(all.group(1) + (all.group(2) == null ? "" : "의" + all.group(2)));
            }
        List<String> names = counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(MAX_LAWS).map(Map.Entry::getKey).toList();
        int calls = 0, versions = 0, units = 0;
        for (String name : names) {
            if (calls >= RUN_CAP) break;
            JsonNode res = get(actor, "relay-search", "/report/aiReportLawSearch.do", "keyword", name); calls++;
            JsonNode hit = null;
            for (JsonNode it : res.path("items")) if (GraphService.norm(it.path("law_name").asText()).equals(name)) { hit = it; break; }
            if (hit == null) continue;
            String mst = hit.path("mst").asText(), lawId = hit.path("law_id").asText();
            if (mst.isBlank() || lawId.isBlank()) continue;
            jdbc.update("""
                    insert into law_version(law_id, mst, name, kind, authority, effective_date, source) values (?,?,?,?,?,?,'law_api')
                    on conflict (mst) do update set fetched_at=now()""", lawId, mst, hit.path("law_name").asText(), hit.path("kind").asText(null), hit.path("authority").asText(null),
                    hit.path("effective_date").asText("").isBlank() ? null : java.sql.Date.valueOf(hit.path("effective_date").asText()));
            versions++;
            Boolean done = jdbc.queryForObject("select units_loaded from law_version where mst=?", Boolean.class, mst);
            if (Boolean.TRUE.equals(done)) continue;
            int n = 0;
            for (String c : cites.getOrDefault(name, Set.of())) {
                if (n >= MAX_UNITS_PER_LAW || calls >= RUN_CAP) break;
                String[] p = c.split("의");
                String key = lawId + ":" + String.format("%04d%02d", Integer.parseInt(p[0]), p.length > 1 ? Integer.parseInt(p[1]) : 0) + "::";
                try {
                    JsonNode u = get(actor, "relay-unit", "/report/aiReportLawUnit.do", "lawId", lawId, "mst", mst, "unitKey", key); calls++;
                    String text = u.path("text").asText("");
                    if (text.isBlank()) continue;
                    String label = u.path("label").asText("제" + c.replace("의", "조의") + (p.length > 1 ? "" : "조"));
                    jdbc.update("insert into law_unit(mst, unit_key, section, label, title, text, text_hash) values (?,?,'본문',?,?,?,?) on conflict do nothing",
                            mst, key, label, u.path("title").asText(null), text, sha(text));
                    units++; n++;
                } catch (LawGateway.LawException e) { calls++; }
            }
            jdbc.update("update law_version set units_loaded=true, units_full=false where mst=?", mst);   // 인용 조문만 받았다
        }
        audit.log(actor, "LAW_RELAY", "법령 " + versions, "조문 " + units + " 호출 " + calls);
        return "중계로 법령 " + versions + "건의 현재 판과 인용 조문 " + units + "건을 가져왔습니다(호출 " + calls + "회, 오늘 누적 " + usedToday() + "/" + DAILY_CAP + ").";
    }
}
