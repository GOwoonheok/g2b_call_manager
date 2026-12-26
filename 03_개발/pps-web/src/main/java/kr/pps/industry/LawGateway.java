package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;

/**
 * 법제처 법령 접근 단일 창구(설계 04 §3.3, 11 §13). 원본과 같은 식별자(law_id·mst·unit_key)와 source(law_api/local)를 쓴다.
 * 안전장치: 기본 꺼짐 · 기준 주소 설정 · 인증값(OC)은 로그·화면에 쓰지 않음 · 하루 호출 상한 · 응답 크기 상한 · 호출 기록(본문 없음).
 * 응답 필드 이름은 공개 가이드 기준이며 실제 호출로 검증하지 못했다 [미확인] — 파서는 느슨하게 만들었다.
 */
@Component
public class LawGateway {
    public static class LawException extends RuntimeException {
        public LawException(String m) { super(m); }
    }

    private final JdbcTemplate jdbc;
    private final LawSettingsService cfg;
    private final int maxBytes;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public LawGateway(JdbcTemplate jdbc, LawSettingsService cfg, @Value("${pps.law.max-bytes}") int maxBytes) {
        this.jdbc = jdbc;
        this.cfg = cfg;
        this.maxBytes = maxBytes;
    }

    public boolean live() { var e = cfg.effective(); return e.enabled() && !e.oc().isBlank(); }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        var e = cfg.effective();
        m.put("enabled", e.enabled());
        m.put("ocSet", !e.oc().isBlank());
        m.put("live", live());
        m.put("baseUrl", e.baseUrl());
        m.put("dailyCap", e.dailyCap());
        m.put("todayCalls", callsToday());
        m.put("versions", jdbc.queryForObject("select count(*) from law_version", Long.class));
        m.put("units", jdbc.queryForObject("select count(*) from law_unit", Long.class));
        return m;
    }

    private long callsToday() {
        Long n = jdbc.queryForObject("select count(*) from law_call_log where ts >= date_trunc('day', now())", Long.class);
        return n == null ? 0 : n;
    }

    // ---- 검색 ---------------------------------------------------------------------------------

    public record SearchResult(String source, List<Map<String, Object>> items, String note) {}

    public SearchResult search(String actor, String keyword) {
        keyword = keyword == null ? "" : keyword.strip();
        if (keyword.isEmpty()) return new SearchResult("local", List.of(), "검색어를 입력하세요.");
        if (live()) {
            try {
                JsonNode root = call(actor, "search", "lawSearch.do",
                        "target", "eflaw", "type", "JSON", "query", keyword, "display", "50", "nw", "3");
                List<Map<String, Object>> items = parseSearch(root);
                for (Map<String, Object> it : items) saveVersion(it, "law_api");
                return new SearchResult("law_api", items, null);
            } catch (LawException e) {
                return new SearchResult("local", localSearch(keyword), "법제처 호출 실패 → 저장된 법령에서 찾았습니다: " + e.getMessage());
            }
        }
        return new SearchResult("local", localSearch(keyword),
                cfg.effective().enabled() ? "법제처 인증값(OC)이 없어 저장된 법령에서만 찾았습니다." : "법제처 연계가 꺼져 있어 저장된 법령에서만 찾았습니다.");
    }

    private List<Map<String, Object>> localSearch(String kw) {
        return jdbc.queryForList("""
                select law_id, name as law_name, kind, authority, mst, effective_date from law_version
                where name ilike ? order by name, effective_date desc limit 50""", "%" + kw.replace("%", "\\%") + "%");
    }

    /** 법령 검색 응답(JSON) → 항목 목록. 필드 이름은 공개 가이드 기준 [미확인]. */
    List<Map<String, Object>> parseSearch(JsonNode root) {
        List<Map<String, Object>> out = new ArrayList<>();
        JsonNode laws = root.path("LawSearch").path("law");
        if (laws.isMissingNode() || laws.isNull()) laws = root.path("law");
        if (laws.isObject()) { var a = json.createArrayNode(); a.add(laws); laws = a; }
        for (JsonNode n : laws) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("law_id", text(n, "법령ID"));
            m.put("law_name", text(n, "법령명한글"));
            m.put("kind", text(n, "법령구분명"));
            m.put("authority", text(n, "소관부처명"));
            m.put("mst", text(n, "법령일련번호"));
            m.put("effective_date", date(text(n, "시행일자")));
            m.put("promulgation_date", date(text(n, "공포일자")));
            m.put("promulgation_no", text(n, "공포번호"));
            m.put("amendment_type", text(n, "제개정구분명"));
            if (!"".equals(m.get("mst")) && !"".equals(m.get("law_name"))) out.add(m);
        }
        return out;
    }

    // ---- 본문(조문) ---------------------------------------------------------------------------

    public Map<String, Object> version(String mst) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from law_version where mst=?", mst);
        return r.isEmpty() ? null : r.get(0);
    }

    public List<Map<String, Object>> units(String mst) {
        return jdbc.queryForList("select unit_key, section, label, title, length(text) as chars from law_unit where mst=? order by unit_key", mst);
    }

    public Map<String, Object> unit(String mst, String unitKey) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from law_unit where mst=? and unit_key=?", mst, unitKey);
        return r.isEmpty() ? null : r.get(0);
    }

    @Transactional
    public int loadUnits(String actor, String mst) {
        Map<String, Object> v = version(mst);
        if (v == null) throw new LawException("먼저 법령을 검색해 저장하세요.");
        if (!live()) throw new LawException("법제처 연계가 꺼져 있거나 인증값이 없어 조문을 가져올 수 없습니다.");
        JsonNode root = call(actor, "service", "lawService.do", "target", "eflaw", "type", "JSON", "MST", mst);
        List<Map<String, String>> list = parseUnits((String) v.get("law_id"), root);
        jdbc.update("delete from law_unit where mst=?", mst);
        for (Map<String, String> u : list) {
            jdbc.update("insert into law_unit(mst, unit_key, section, label, title, text, text_hash) values (?,?,?,?,?,?,?) on conflict do nothing",
                    mst, u.get("unit_key"), u.get("section"), u.get("label"), u.get("title"), u.get("text"), sha256(u.get("text")));
        }
        jdbc.update("update law_version set units_loaded=true, units_full=true, fetched_at=now() where mst=?", mst);
        String why = revisionReason(root);
        if (!why.isEmpty()) jdbc.update("update law_version set revision_reason=? where mst=?", why, mst);
        return list.size();
    }

    /** 본문 응답 → 조문 목록. unit_key = {law_id}:{조 4자리+가지 2자리}:: (원본 규칙). 필드 이름은 공개 가이드 기준 [미확인]. */
    List<Map<String, String>> parseUnits(String lawId, JsonNode root) {
        List<Map<String, String>> out = new ArrayList<>();
        JsonNode units = root.path("법령").path("조문").path("조문단위");
        if (units.isMissingNode()) units = root.path("조문").path("조문단위");
        if (units.isObject()) { var a = json.createArrayNode(); a.add(units); units = a; }
        for (JsonNode n : units) {
            if (!"조문".equals(text(n, "조문여부")) && !text(n, "조문여부").isEmpty()) continue;   // 장·절 제목 등은 건너뜀
            String no = text(n, "조문번호"), branch = text(n, "조문가지번호");
            if (!no.matches("\\d+")) continue;
            String jo = String.format("%04d%02d", Integer.parseInt(no), branch.matches("\\d+") ? Integer.parseInt(branch) : 0);
            String label = "제" + no + "조" + (branch.matches("\\d+") && Integer.parseInt(branch) > 0 ? "의" + branch : "");
            StringBuilder sb = new StringBuilder();
            collect(n, sb);
            Map<String, String> m = new LinkedHashMap<>();
            m.put("unit_key", lawId + ":" + jo + "::");
            m.put("section", "본문");
            m.put("label", label);
            m.put("title", text(n, "조문제목"));
            m.put("text", sb.toString().strip());
            out.add(m);
        }
        return out;
    }

    /** 본문 응답의 제정ㆍ개정 이유(글자만 이어 붙임). 필드 이름은 공개 가이드 기준 [미확인]. 없으면 빈 문자열. */
    String revisionReason(JsonNode root) {
        JsonNode n = root.path("법령").path("제개정이유");
        if (n.isMissingNode()) n = root.path("제개정이유");
        StringBuilder sb = new StringBuilder();
        leaves(n, sb);
        String s = sb.toString().strip();
        return s.length() > 20000 ? s.substring(0, 20000) : s;
    }

    private void leaves(JsonNode n, StringBuilder sb) {
        if (n.isTextual()) { String t = n.asText().strip(); if (!t.isEmpty()) sb.append(t).append('\n'); }
        else if (n.isContainerNode()) for (JsonNode c : n) leaves(c, sb);
    }

    private static final Set<String> TEXT_KEYS = Set.of("조문내용", "항내용", "호내용", "목내용");

    private void collect(JsonNode n, StringBuilder sb) {
        if (n.isObject()) {
            n.fields().forEachRemaining(e -> {
                if (TEXT_KEYS.contains(e.getKey()) && e.getValue().isTextual()) sb.append(e.getValue().asText().strip()).append('\n');
                else if (e.getValue().isContainerNode()) collect(e.getValue(), sb);
            });
        } else if (n.isArray()) {
            for (JsonNode c : n) collect(c, sb);
        }
    }

    // ---- 자체 시험(실제 호출 없이 파서를 확인) --------------------------------------------------

    public String selfTest() {
        try {
            JsonNode s = json.readTree("{\"LawSearch\":{\"law\":[{\"법령일련번호\":\"1000\",\"법령ID\":\"9999\",\"법령명한글\":\"시험법\",\"법령구분명\":\"법률\",\"소관부처명\":\"시험부\",\"시행일자\":\"20261210\",\"공포일자\":\"20261201\",\"공포번호\":\"00001\",\"제개정구분명\":\"일부개정\"}]}}");
            List<Map<String, Object>> items = parseSearch(s);
            JsonNode b = json.readTree("{\"법령\":{\"조문\":{\"조문단위\":[{\"조문번호\":\"60\",\"조문가지번호\":\"5\",\"조문여부\":\"조문\",\"조문제목\":\"시험\",\"조문내용\":\"제60조의5(시험) 본문\",\"항\":[{\"항내용\":\"① 첫째 항\"}]}]}}}");
            List<Map<String, String>> us = parseUnits("9999", b);
            boolean ok = items.size() == 1 && "2026-12-10".equals(String.valueOf(items.get(0).get("effective_date")))
                    && us.size() == 1 && "9999:006005::".equals(us.get(0).get("unit_key")) && us.get(0).get("text").contains("첫째 항");
            return ok ? "OK: 검색·조문 파서가 시험 입력을 올바르게 읽음(unit_key 9999:006005::)" : "FAIL: 파서 결과가 기대와 다름";
        } catch (Exception e) {
            return "FAIL: " + e.getClass().getSimpleName();
        }
    }

    // ---- 내부 -----------------------------------------------------------------------------------

    private void saveVersion(Map<String, Object> it, String source) {
        jdbc.update("""
                insert into law_version(law_id, mst, name, kind, authority, effective_date, promulgation_date, promulgation_no, amendment_type, source)
                values (?,?,?,?,?,?,?,?,?,?) on conflict (mst) do update set fetched_at=now()""",
                it.get("law_id"), it.get("mst"), it.get("law_name"), it.get("kind"), it.get("authority"),
                sqlDate(it.get("effective_date")), sqlDate(it.get("promulgation_date")), it.get("promulgation_no"), it.get("amendment_type"), source);
    }

    private static java.sql.Date sqlDate(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : java.sql.Date.valueOf(String.valueOf(o));
    }

    private static String text(JsonNode n, String k) {
        JsonNode v = n.path(k);
        if (v.isObject()) v = v.path("content");
        return v.isMissingNode() || v.isNull() ? "" : v.asText("").strip();
    }

    private static String date(String yyyymmdd) {
        return yyyymmdd != null && yyyymmdd.matches("\\d{8}")
                ? yyyymmdd.substring(0, 4) + "-" + yyyymmdd.substring(4, 6) + "-" + yyyymmdd.substring(6, 8) : "";
    }

    private static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 법제처(또는 설정한 중계 주소)로 GET 한 번. 호출 전에 상한을 검사하고 결과를 기록한다. 인증값은 기록하지 않는다. */
    private JsonNode call(String actor, String purpose, String path, String... kv) { return call0(actor, purpose, false, path, kv); }

    private JsonNode call0(String actor, String purpose, boolean ignoreEnabled, String path, String... kv) {
        var e0 = cfg.effective();
        if (e0.oc().isBlank() || (!ignoreEnabled && !e0.enabled())) throw new LawException("법제처 연계가 꺼져 있거나 인증값(OC)이 없습니다.");
        if (callsToday() >= e0.dailyCap()) throw new LawException("오늘 호출 상한(" + e0.dailyCap() + "회)에 도달했습니다.");
        long t0 = System.nanoTime();
        String status = "OK", err = null;
        int bytes = 0;
        try {
            StringBuilder q = new StringBuilder("OC=" + URLEncoder.encode(e0.oc(), StandardCharsets.UTF_8));
            for (int i = 0; i + 1 < kv.length; i += 2) q.append('&').append(kv[i]).append('=').append(URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
            HttpRequest req = HttpRequest.newBuilder(URI.create(e0.baseUrl() + "/" + path + "?" + q)).timeout(Duration.ofSeconds(e0.timeoutSec())).GET()
                    .header("Accept", "application/json").header("Referer", referer()).build();
            HttpResponse<InputStream> r = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() / 100 != 2) throw new LawException("법제처 응답 오류 HTTP " + r.statusCode());
            byte[] body;
            try (InputStream in = r.body()) {
                body = in.readNBytes(maxBytes + 1);
            }
            bytes = body.length;
            if (body.length > maxBytes) throw new LawException("응답이 크기 상한(" + maxBytes + "바이트)을 넘었습니다.");
            try {
                return json.readTree(body);
            } catch (Exception e) {
                throw new LawException("응답이 JSON 이 아닙니다(인증값·IP 등록 문제일 수 있음).");
            }
        } catch (LawException e) {
            status = "ERROR"; err = e.getMessage();
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            status = "TIMEOUT"; err = "시간 초과";
            throw new LawException("법제처 응답 시간이 초과되었습니다.");
        } catch (Exception e) {
            status = "ERROR"; err = e.getClass().getSimpleName();
            throw new LawException("법제처에 연결하지 못했습니다(" + e.getClass().getSimpleName() + ").");
        } finally {
            try {
                jdbc.update("insert into law_call_log(actor, purpose, status, millis, resp_bytes, error) values (?,?,?,?,?,?)",
                        actor, purpose, status, (int) ((System.nanoTime() - t0) / 1_000_000), bytes, err);
            } catch (Exception ignore) { }
        }
    }

    /**
     * 신구조문대비(lawService.do target=oldAndNew). 돌려주는 값: {조문 라벨, 옛 글, 새 글} 목록(같은 조는 한 건으로 묶음).
     * 응답 형식은 공개 안내 기준이며 실제 호출로 확인하지 못했다 [미확인] — 열쇠 이름에 '구조문'·'신조문'이 든 곳의 글을 순서대로 짝짓는다.
     */
    public List<String[]> oldNew(String actor, String mst) {
        JsonNode root = call0(actor, "oldnew", true, "lawService.do", "target", "oldAndNew", "type", "JSON", "MST", mst);
        refused(root);
        List<String> olds = new ArrayList<>(), news = new ArrayList<>();
        leaves(root, "구조문", false, olds);
        leaves(root, "신조문", false, news);
        if (olds.isEmpty() && news.isEmpty()) {
            LOG.info("law-api oldAndNew 응답에서 조문을 읽지 못함. 열쇠: {}", keysOf(root, 3));
            throw new LawException("신구조문대비 응답을 해석하지 못했습니다.");
        }
        java.util.regex.Pattern art = java.util.regex.Pattern.compile("제\\s*(\\d+)\\s*조(?:\\s*의\\s*(\\d+))?");
        Map<String, String[]> by = new LinkedHashMap<>();
        String cur = null;
        for (int i = 0; i < Math.max(olds.size(), news.size()); i++) {
            String o = i < olds.size() ? olds.get(i) : "", n = i < news.size() ? news.get(i) : "";
            java.util.regex.Matcher m = art.matcher(n.isBlank() ? o : n);
            if (m.lookingAt()) cur = "제" + Integer.parseInt(m.group(1)) + "조" + (m.group(2) == null ? "" : "의" + Integer.parseInt(m.group(2)));
            if (cur == null) continue;
            String[] p = by.computeIfAbsent(cur, k -> new String[]{k, "", ""});
            if (!o.isBlank()) p[1] = (p[1] + "\n" + o).strip();
            if (!n.isBlank()) p[2] = (p[2] + "\n" + n).strip();
        }
        List<String[]> out = new ArrayList<>();
        for (String[] p : by.values()) if (!p[1].replaceAll("\\s+", "").equals(p[2].replaceAll("\\s+", ""))) out.add(p);
        return out;
    }

    private static void leaves(JsonNode n, String keyPart, boolean inside, List<String> out) {
        if (n.isObject()) { var it = n.fields(); while (it.hasNext()) { var e = it.next(); leaves(e.getValue(), keyPart, inside || e.getKey().contains(keyPart), out); } }
        else if (n.isArray()) for (JsonNode c : n) leaves(c, keyPart, inside, out);
        else if (inside && n.isTextual()) { String t = n.asText().replaceAll("<[^>]+>", "").strip(); if (t.length() > 1) out.add(t); }
    }

    /** 법제처는 요청 머리말의 Referer 로 등록 도메인을 확인한다. 이 시스템이 법제처에 등록한 주소(PPS_LAW_REFERER)를 넣는다. */
    private static String referer() {
        String r = System.getenv("PPS_LAW_REFERER");
        return r == null || r.isBlank() ? "https://localhost/" : r.strip();
    }

    public long remainingCalls() { return Math.max(0, cfg.effective().dailyCap() - callsToday()); }

    /**
     * 시행일 범위의 법령 목록을 법제처에서 받아 저장한다(날짜별 리포트의 원천). 시행일 범위 검색 파라미터(efYd=시작~끝)는 공개 가이드 기준 [미확인].
     * 반환: 저장한 법령 버전 수.
     */
    public int fetchEffective(String actor, java.time.LocalDate from, java.time.LocalDate to) {
        String range = from.toString().replace("-", "") + "~" + to.toString().replace("-", "");
        int saved = 0;
        for (int page = 1; page <= 30; page++) {
            JsonNode root = call(actor, "collect", "lawSearch.do", "target", "eflaw", "type", "JSON", "efYd", range, "display", "100", "page", String.valueOf(page));
            List<Map<String, Object>> items = parseSearch(root);
            for (Map<String, Object> it : items) { saveVersion(it, "law_api"); saved++; }
            if (items.size() < 100) break;
        }
        return saved;
    }

    /** 관리자 화면의 연결 시험: 검색 한 번을 보내고 응답의 구조(키 이름)만 알려 준다. 값·인증값은 내보내지 않는다. 연계가 꺼져 있어도 시험은 할 수 있다. */
    public Map<String, Object> connectionTest(String actor) {
        try {
            JsonNode r = call0(actor, "test", true, "lawSearch.do", "target", "eflaw", "type", "JSON", "query", "근로기준법", "display", "1");
            List<Map<String, Object>> items = parseSearch(r);
            String raw = r.toString();
            String oc = cfg.effective().oc();
            // 작은 응답(오류 안내·빈 결과)은 내용을 보여 준다. 인증값이 들어 있으면 가린다. 큰 응답은 구조(키 이름)만.
            String shown = shape(r, 0) + (raw.length() <= 600 ? "\n\n[응답 내용]\n" + (oc.isBlank() ? raw : raw.replace(oc, "***")) : "");
            return Map.of("ok", !items.isEmpty(), "message", items.isEmpty() && raw.contains("사용자 정보 검증")
                    ? "법제처가 이 서버를 인증하지 못했습니다. 인증값에 등록된 IP/도메인과 지금 호출이 나가는 IP가 다릅니다. 등록한 환경(폐쇄망 서버)에서 다시 시험하세요."
                    : items.isEmpty()
                    ? "응답은 받았지만 법령을 해석하지 못했습니다(" + raw.length() + "자). 인증값·IP 등록 오류 안내이거나 필드 이름이 다를 수 있습니다. 아래를 확인하세요."
                    : "연결됨 · 법령 " + items.size() + "건 해석됨", "shape", shown);
        } catch (LawException e) {
            return Map.of("ok", false, "message", e.getMessage(), "shape", "");
        }
    }

    private String shape(JsonNode n, int depth) {
        if (depth > 3) return "…";
        if (n.isObject()) {
            StringBuilder sb = new StringBuilder("{");
            var it = n.fields();
            int c = 0;
            while (it.hasNext() && c++ < 25) {
                var e = it.next();
                sb.append(e.getKey());
                if (e.getValue().isContainerNode()) sb.append(shape(e.getValue(), depth + 1));
                sb.append(", ");
            }
            return sb.append("}").toString();
        }
        if (n.isArray()) return n.isEmpty() ? "[]" : "[" + shape(n.get(0), depth + 1) + "]";
        return "";
    }

    // ---- 법령조회(사용자가 직접 찾는 조회) -------------------------------------------------------
    // 조회는 인증값(OC)이 저장돼 있으면 동작한다. 설정의 "사용"은 매일 자동 수집을 켜고 끄는 값이라 조회와는 따로 본다.
    // 호출 상한(하루)과 호출 기록은 그대로 적용된다.

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(LawGateway.class);

    public boolean lookupReady() { return !cfg.effective().oc().isBlank(); }

    /** target: law(현행 법령) · admrul(행정규칙). page 는 1 부터, 한 번에 50건. */
    public Map<String, Object> lookup(String actor, String target, String keyword, int page) {
        Map<String, Object> out = new LinkedHashMap<>();
        String kw = keyword == null ? "" : keyword.strip();
        boolean rule = "admrul".equals(target);
        out.put("target", rule ? "admrul" : "law"); out.put("items", List.of()); out.put("total", 0); out.put("page", Math.max(1, page)); out.put("source", "local");
        if (kw.isEmpty()) { out.put("note", "검색어를 입력하세요."); return out; }
        if (!lookupReady()) {
            if (!rule) { var l = localSearch(kw); out.put("items", l); out.put("total", l.size()); }
            out.put("note", "법제처 인증값(OC)이 저장돼 있지 않아 " + (rule ? "행정규칙은 찾을 수 없습니다." : "저장된 법령에서만 찾았습니다.") + " 관리자가 법제처 연계 설정에서 입력해야 합니다.");
            return out;
        }
        try {
            JsonNode root = rule
                    ? call0(actor, "lookup-rule", true, "lawSearch.do", "target", "admrul", "type", "JSON", "query", kw, "display", "50", "page", String.valueOf(Math.max(1, page)))
                    : call0(actor, "lookup", true, "lawSearch.do", "target", "eflaw", "type", "JSON", "query", kw, "display", "50", "nw", "3", "page", String.valueOf(Math.max(1, page)));
            refused(root);
            List<Map<String, Object>> items = rule ? parseRules(root) : parseSearch(root);
            if (!rule) for (Map<String, Object> it : items) saveVersion(it, "law_api");
            JsonNode top = root.fields().hasNext() ? root.fields().next().getValue() : root;
            int total = top.path("totalCnt").asInt(items.size());
            if (items.isEmpty() && total > 0) LOG.info("law-api {} 응답에서 항목을 읽지 못함. 열쇠: {}", target, keysOf(root, 2));
            out.put("items", items); out.put("total", Math.max(total, items.size())); out.put("source", "law_api");
        } catch (LawException e) {
            // 개발 PC 처럼 법제처에 등록되지 않은 곳에서는 직접 호출이 거절된다. 개발용 중계가 설정돼 있으면 법령 검색만 그쪽으로 한 번 더 해 본다.
            if (!rule && relay != null && relay.enabled()) {
                try {
                    List<Map<String, Object>> items = relay.search(actor, kw);
                    for (Map<String, Object> it : items) saveVersion(it, "law_api");
                    out.put("items", items); out.put("total", items.size()); out.put("source", "relay");
                    out.put("note", "법제처 직접 호출이 되지 않아 개발용 중계로 찾았습니다(하루 " + LawRelayService.DAILY_CAP + "회 이하). 이유: " + e.getMessage());
                    return out;
                } catch (LawException e2) { /* 아래에서 저장된 법령으로 찾는다 */ }
            }
            if (!rule) { var l = localSearch(kw); out.put("items", l); out.put("total", l.size()); }
            out.put("note", "법제처 호출 실패" + (rule ? "" : " → 저장된 법령에서 찾았습니다") + ": " + e.getMessage());
        }
        return out;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private LawRelayService relay;

    /** 법제처가 목록·본문 대신 안내문만 돌려준 경우(인증값·IP 미등록 등)를 오류로 바꾼다. 인증값이 섞여 나오지 않게 가린다. */
    private void refused(JsonNode root) {
        if (!root.isObject()) return;
        for (JsonNode c : root) if (c.isContainerNode()) return;        // 목록이나 본문 구조가 있으면 정상 응답
        String msg = root.path("msg").asText(root.path("result").asText("")).strip();
        if (msg.isEmpty()) return;
        String oc = cfg.effective().oc();
        if (!oc.isBlank()) msg = msg.replace(oc, "***");
        throw new LawException("법제처가 요청을 받아들이지 않았습니다 — " + (msg.length() > 160 ? msg.substring(0, 160) + "…" : msg));
    }

    /** 행정규칙 검색 응답 → 항목. 열쇠 이름이 조금 달라도 읽도록 끝말로 찾는다. */
    List<Map<String, Object>> parseRules(JsonNode root) {
        List<Map<String, Object>> out = new ArrayList<>();
        JsonNode top = root.fields().hasNext() ? root.fields().next().getValue() : root;
        JsonNode arr = top.path("admrul");
        if (arr.isMissingNode()) arr = root.path("admrul");
        if (arr.isObject()) { var a = json.createArrayNode(); a.add(arr); arr = a; }
        for (JsonNode n : arr) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", text(n, "행정규칙일련번호"));
            m.put("rule_id", text(n, "행정규칙ID"));
            m.put("name", text(n, "행정규칙명"));
            m.put("kind", text(n, "행정규칙종류"));
            m.put("authority", text(n, "소관부처명"));
            m.put("issue_no", text(n, "발령번호"));
            m.put("issue_date", date(text(n, "발령일자")));
            m.put("effective_date", date(text(n, "시행일자")));
            m.put("state", text(n, "현행연혁구분"));
            if (!"".equals(m.get("id")) && !"".equals(m.get("name"))) out.add(m);
        }
        return out;
    }

    /** 행정규칙 한 건의 본문. 저장하지 않고 그때그때 가져온다. */
    public Map<String, Object> rule(String actor, String id) {
        if (!lookupReady()) throw new LawException("법제처 인증값(OC)이 없어 행정규칙을 가져올 수 없습니다.");
        JsonNode root = call0(actor, "lookup-rule", true, "lawService.do", "target", "admrul", "type", "JSON", "ID", id);
        refused(root);
        JsonNode top = root.fields().hasNext() ? root.fields().next().getValue() : root;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", firstText(top, "행정규칙명"));
        m.put("kind", firstText(top, "행정규칙종류"));
        m.put("authority", firstText(top, "소관부처명"));
        m.put("issue_no", firstText(top, "발령번호"));
        m.put("issue_date", date(firstText(top, "발령일자")));
        m.put("effective_date", date(firstText(top, "시행일자")));
        StringBuilder sb = new StringBuilder();
        collectBody(top, sb);
        m.put("text", sb.toString().strip());
        if (sb.length() == 0) LOG.info("law-api admrul 본문을 읽지 못함. 열쇠: {}", keysOf(root, 3));
        return m;
    }

    private static String firstText(JsonNode n, String key) {
        if (n.isObject()) {
            JsonNode v = n.get(key);
            if (v != null && v.isValueNode() && !v.asText("").isBlank()) return v.asText().strip();
            for (JsonNode c : n) { String s = firstText(c, key); if (!s.isEmpty()) return s; }
        } else if (n.isArray()) for (JsonNode c : n) { String s = firstText(c, key); if (!s.isEmpty()) return s; }
        return "";
    }

    /** 이름이 "내용"으로 끝나는 글(조문내용·부칙내용·별표내용 등)을 차례로 모은다. */
    private static void collectBody(JsonNode n, StringBuilder sb) {
        if (n.isObject()) {
            n.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                if (e.getKey().endsWith("내용")) appendText(v, sb);
                else if (v.isContainerNode()) collectBody(v, sb);
            });
        } else if (n.isArray()) for (JsonNode c : n) collectBody(c, sb);
    }

    private static void appendText(JsonNode v, StringBuilder sb) {
        if (v.isTextual()) { String s = v.asText().strip(); if (!s.isEmpty()) sb.append(s).append("\n\n"); }
        else if (v.isArray()) for (JsonNode c : v) appendText(c, sb);
        else if (v.isObject()) for (JsonNode c : v) appendText(c, sb);
    }

    /** 응답의 열쇠 이름만(값 없이) 깊이 depth 까지 적는다. 형식이 예상과 다를 때 기록용. */
    private static String keysOf(JsonNode n, int depth) {
        if (depth == 0 || !n.isContainerNode()) return "";
        if (n.isArray()) return n.size() == 0 ? "[]" : "[" + keysOf(n.get(0), depth) + "]";
        StringBuilder sb = new StringBuilder("{");
        n.fields().forEachRemaining(e -> { sb.append(e.getKey()); String in = keysOf(e.getValue(), depth - 1); if (!in.isEmpty()) sb.append(in); sb.append(' '); });
        return sb.append('}').toString();
    }

    /** 조문이 아직 저장돼 있지 않으면 법제처에서 가져와 저장한다(조회 화면이 처음 열릴 때). 실패하면 이유를 돌려준다. */
    public String ensureUnits(String actor, String mst) {
        Map<String, Object> v = version(mst);
        if (v == null || Boolean.TRUE.equals(v.get("units_loaded"))) return null;
        if (!lookupReady()) return "법제처 인증값(OC)이 없어 조문을 가져오지 못했습니다.";
        try {
            JsonNode root = call0(actor, "lookup-law", true, "lawService.do", "target", "eflaw", "type", "JSON", "MST", mst);
            refused(root);
            List<Map<String, String>> list = parseUnits((String) v.get("law_id"), root);
            if (list.isEmpty()) { LOG.info("law-api 법령 본문에서 조문을 읽지 못함. 열쇠: {}", keysOf(root, 3)); return "법제처 응답에서 조문을 읽지 못했습니다."; }
            jdbc.update("delete from law_unit where mst=?", mst);
            for (Map<String, String> u : list)
                jdbc.update("insert into law_unit(mst, unit_key, section, label, title, text, text_hash) values (?,?,?,?,?,?,?) on conflict do nothing",
                        mst, u.get("unit_key"), u.get("section"), u.get("label"), u.get("title"), u.get("text"), sha256(u.get("text")));
            jdbc.update("update law_version set units_loaded=true, fetched_at=now() where mst=?", mst);
            return null;
        } catch (LawException e) { return e.getMessage(); }
    }

    /** 조문 목록. q 가 있으면 제목·본문에 그 글이 든 조문만. */
    public List<Map<String, Object>> unitsMatching(String mst, String q) {
        if (q == null || q.isBlank()) return units(mst);
        String like = "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.queryForList("select unit_key, section, label, title, length(text) as chars from law_unit where mst=? and (title ilike ? or text ilike ?) order by unit_key", mst, like, like);
    }

    public List<Map<String, Object>> recentVersions(int limit) {
        return jdbc.queryForList("select law_id, name as law_name, kind, authority, mst, effective_date, units_loaded from law_version order by fetched_at desc, id desc limit ?", limit);
    }

    public List<Map<String, Object>> recentCalls() {
        return jdbc.queryForList("select * from law_call_log order by id desc limit 15");
    }
}
