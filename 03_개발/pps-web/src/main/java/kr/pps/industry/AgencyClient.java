package kr.pps.industry;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * 조달AI허브 기관특화 검색 서비스(search-agency, 12_API_인터페이스_정의서) 호출.
 * 브라우저는 그 서비스에 직접 가지 않는다. 이 서버가 상담사 토큰(HS256, 짧은 수명)을 만들어 대신 부른다.
 * 질의 원문은 로그에 남기지 않는다.
 */
@Service
public class AgencyClient {
    public static class AgencyException extends RuntimeException {
        public AgencyException(String m) { super(m); }
    }

    private final String base, org;
    private final byte[] secret;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(4)).build();

    public AgencyClient(@Value("${PPS_AGENCY_BASE:}") String base, @Value("${PPS_AGENCY_ORG:1230000}") String org,
                        @Value("${PPS_AGENCY_JWT_SECRET:}") String secret) {
        this.base = base == null ? "" : base.trim().replaceAll("/+$", "");
        this.org = org == null ? "" : org.trim();
        this.secret = secret == null ? new byte[0] : secret.trim().getBytes(StandardCharsets.UTF_8);
    }

    public boolean configured() { return !base.isEmpty(); }
    public boolean tokenReady() { return secret.length >= 32; }
    public String org() { return org; }

    private static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    /** 상담사 토큰. 10분만 유효하고 요청마다 새로 만든다. */
    private String token(String who) {
        try {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", "portal");
            claims.put("role", "agency_agent");
            claims.put("org_code", org);
            claims.put("name", who == null || who.isBlank() ? "플랫폼 사용자" : who);
            claims.put("exp", System.currentTimeMillis() / 1000 + 600);
            String head = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String body = b64(json.writeValueAsBytes(claims));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return head + "." + body + "." + b64(mac.doFinal((head + "." + body).getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) { throw new AgencyException("상담 토큰을 만들 수 없습니다."); }
    }

    private HttpRequest.Builder req(String path, String who, boolean auth, int sec) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(sec)).header("Accept", "application/json");
        if (auth) {
            if (!tokenReady()) throw new AgencyException("상담 토큰 키(PPS_AGENCY_JWT_SECRET)가 설정되지 않았습니다.");
            b.header("Authorization", "Bearer " + token(who));
        }
        return b;
    }

    private Map<String, Object> send(HttpRequest r) {
        HttpResponse<String> res;
        try { res = http.send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AgencyException("요청이 중단되었습니다."); }
        catch (Exception e) { throw new AgencyException("기관특화 검색 서비스에 연결할 수 없습니다. 서비스가 켜져 있는지 확인하세요."); }
        Map<String, Object> m;
        try { m = json.readValue(res.body(), new TypeReference<>() { }); }
        catch (Exception e) { throw new AgencyException("기관특화 검색 서비스의 응답을 읽을 수 없습니다(" + res.statusCode() + ")."); }
        if (res.statusCode() / 100 != 2) {
            Object err = m.get("error");
            String msg = err instanceof Map<?, ?> em && em.get("message") != null ? em.get("message").toString() : "요청을 처리하지 못했습니다.";
            if (res.statusCode() == 401) msg = "기관특화 검색 서비스가 토큰을 받아들이지 않았습니다. 두 서비스의 토큰 키가 같은지 확인하세요.";
            throw new AgencyException(msg + " (" + res.statusCode() + ")");
        }
        return m;
    }

    public Map<String, Object> health() { return send(req("/health", null, false, 4).GET().build()); }

    /** kind: a(기관 업무 자료)·b(나라장터 이용 자료). internal=true 면 상담사 범위(내부+공개), false 면 민원인에게 보이는 공개 범위. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> search(String who, String kind, String query, boolean internal, int topK) {
        return search(who, kind, query, internal, topK, null);
    }

    /**
     * threshold: 리랭커 점수(0~1)의 하한. null 이면 걸러 내지 않는다.
     * 검색 서비스는 의미 검색 + 낱말 검색 후보(최대 50)를 합치고, 리랭커로 다시 점수를 매겨 하한 이상인 것을 점수순으로 topK 개 돌려준다.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> search(String who, String kind, String query, boolean internal, int topK, Double threshold) {
        String k = "b".equals(kind) ? "b" : "a";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query); body.put("org_code", org); body.put("final_top_k", topK); body.put("vector_top_k", 50);
        if (threshold != null) body.put("rerank_threshold", threshold);
        String payload;
        try { payload = json.writeValueAsString(body); } catch (Exception e) { throw new AgencyException("질문을 보낼 수 없습니다."); }
        HttpRequest r = req((internal ? "/v1/agent/search/type-" : "/v1/search/type-") + k, who, internal, 50)
                .header("Content-Type", "application/json; charset=utf-8").POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8)).build();
        Object chunks = send(r).get("chunks");
        return chunks instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    }

    public Map<String, Object> documents(String who, String kind, String q, int page, int size) {
        StringBuilder p = new StringBuilder("/v1/agent/documents?page=" + Math.max(1, page) + "&size=" + size);
        if ("a".equals(kind) || "b".equals(kind)) p.append("&kind=").append(kind);
        if (q != null && !q.isBlank()) p.append("&q=").append(URLEncoder.encode(q.trim(), StandardCharsets.UTF_8));
        return send(req(p.toString(), who, true, 15).GET().build());
    }

    // ---- 자료 관리(/admin/v1): 자료 담당 토큰으로 부른다 ----
    private String adminToken(String who) { return adminToken(who, "agency_admin"); }

    private String adminToken(String who, String role) {
        try {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", "portal"); claims.put("role", role); if (!"admin".equals(role)) claims.put("org_code", org);
            claims.put("name", who == null || who.isBlank() ? "플랫폼 사용자" : who);
            claims.put("exp", System.currentTimeMillis() / 1000 + 600);
            String head = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String body = b64(json.writeValueAsBytes(claims));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return head + "." + body + "." + b64(mac.doFinal((head + "." + body).getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) { throw new AgencyException("자료 관리 토큰을 만들 수 없습니다."); }
    }

    private HttpRequest.Builder adminReq(String who, String path, int sec) {
        if (!tokenReady()) throw new AgencyException("토큰 키(PPS_AGENCY_JWT_SECRET)가 설정되지 않았습니다.");
        return HttpRequest.newBuilder(URI.create(base + "/admin/v1" + path)).timeout(Duration.ofSeconds(sec)).header("Accept", "application/json").header("Authorization", "Bearer " + adminToken(who));
    }

    // ---- 시스템 관리자 권한(처리 설정 저장, 기관 관리). 플랫폼 관리자 화면에서만 쓴다 ----
    private HttpRequest.Builder sysReq(String who, String path) {
        if (!tokenReady()) throw new AgencyException("토큰 키(PPS_AGENCY_JWT_SECRET)가 설정되지 않았습니다.");
        return HttpRequest.newBuilder(URI.create(base + "/admin/v1" + path)).timeout(Duration.ofSeconds(30)).header("Accept", "application/json").header("Authorization", "Bearer " + adminToken(who, "admin"));
    }

    public Map<String, Object> sysGet(String who, String path) { return send(sysReq(who, path).GET().build()); }

    public Map<String, Object> sysJson(String who, String method, String path, Object body) {
        try {
            return send(sysReq(who, path).header("Content-Type", "application/json; charset=utf-8").method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8)).build());
        } catch (AgencyException e) { throw e; }
        catch (Exception e) { throw new AgencyException("요청을 만들 수 없습니다."); }
    }

    public Map<String, Object> adminGet(String who, String path) { return send(adminReq(who, path, 20).GET().build()); }

    /** method: POST·PATCH·DELETE. body 가 null 이면 본문 없이 보낸다. */
    public Map<String, Object> adminJson(String who, String method, String path, Object body) {
        try {
            HttpRequest.BodyPublisher pub = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8);
            HttpRequest.Builder b = adminReq(who, path, 60).method(method, pub);
            if (body != null) b.header("Content-Type", "application/json; charset=utf-8");
            return send(b.build());
        } catch (AgencyException e) { throw e; }
        catch (Exception e) { throw new AgencyException("요청을 만들 수 없습니다."); }
    }

    /** 파일 한 개와 폼 값을 multipart 로 보낸다(등록 POST, 교체 PUT). 파일은 메모리에 올리지 않고 흘려 보낸다. */
    public Map<String, Object> adminUpload(String who, String method, String path, Map<String, String> fields, String fileName, java.util.function.Supplier<InputStream> file) {
        String boundary = "----pps" + UUID.randomUUID().toString().replace("-", "");
        StringBuilder head = new StringBuilder();
        fields.forEach((k, v) -> { if (v != null && !v.isBlank()) head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(k).append("\"\r\n\r\n").append(v).append("\r\n"); });
        String safe = fileName == null ? "file" : fileName.replaceAll("[\\r\\n\"\\\\/]", "_");
        head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"").append(safe).append("\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        HttpRequest.BodyPublisher pub = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofString(head.toString(), StandardCharsets.UTF_8),
                HttpRequest.BodyPublishers.ofInputStream(file),
                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n", StandardCharsets.UTF_8));
        return send(adminReq(who, path, 300).header("Content-Type", "multipart/form-data; boundary=" + boundary).method(method, pub).build());
    }

    /** 원본 한 건: 서명 주소를 발급받아 바이트를 그대로 넘겨준다. 서명 주소는 이 서비스의 주소로만 따라간다. */
    public HttpResponse<InputStream> open(String who, long docId, Integer version, boolean download) {
        String p = "/v1/agent/documents/" + docId + "/view?disposition=" + (download ? "attachment" : "inline") + (version == null ? "" : "&version=" + version);
        Object fu = send(req(p, who, true, 15).GET().build()).get("file_url");
        if (!(fu instanceof String url) || url.isBlank()) throw new AgencyException("원본 주소를 받지 못했습니다.");
        int hash = url.indexOf('#');
        if (hash >= 0) url = url.substring(0, hash);
        URI target = url.startsWith("/") ? URI.create(base + url) : URI.create(url);
        URI b = URI.create(base);
        if (!Objects.equals(target.getHost(), b.getHost()) || target.getPort() != b.getPort())
            target = URI.create(base + target.getRawPath() + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery()));
        try {
            HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) { res.body().close(); throw new AgencyException("원본을 열 수 없습니다(" + res.statusCode() + "). 링크가 만료되었으면 다시 눌러 주세요."); }
            return res;
        } catch (AgencyException e) { throw e; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AgencyException("요청이 중단되었습니다."); }
        catch (Exception e) { throw new AgencyException("원본을 가져오지 못했습니다."); }
    }
}
