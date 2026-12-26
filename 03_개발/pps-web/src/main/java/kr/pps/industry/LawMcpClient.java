package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 법령 MCP 서버(pps-lawmcp: korean-law-mcp, 광진구청 AI동호회 제작, MIT) 호출 창구.
 * 같은 컨테이너 망 안에서만 부른다. 법제처 인증값(OC)은 MCP 서버에 저장하지 않고 요청마다 머리말(apikey)로 넘긴다.
 * 호출마다 하루 상한을 검사하고 law_call_log 에 남긴다(도구 이름만, 검색어·본문 없음).
 * 도구 하나가 법제처를 여러 번 부를 수 있어(종합 조사 등) 기록 1건이 법제처 호출 1회와 같지는 않다.
 */
@Service
public class LawMcpClient {
    private static final int MAX_BYTES = 3_000_000;
    private final JdbcTemplate jdbc;
    private final LawSettingsService cfg;
    private final String base, token;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public LawMcpClient(JdbcTemplate jdbc, LawSettingsService cfg,
                        @Value("${PPS_LAWMCP_BASE:}") String base, @Value("${PPS_LAWMCP_TOKEN:}") String token) {
        this.jdbc = jdbc;
        this.cfg = cfg;
        this.base = base == null ? "" : base.strip().replaceAll("/+$", "");
        this.token = token == null ? "" : token.strip();
    }

    public boolean enabled() { return !base.isEmpty(); }

    public boolean ready() { return enabled() && !cfg.effective().oc().isBlank(); }

    /** 서버가 살아 있는지. 법제처는 부르지 않는다. */
    public boolean alive() {
        if (!enabled()) return false;
        try {
            HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create(base + "/health")).timeout(Duration.ofSeconds(4)).GET().build(), HttpResponse.BodyHandlers.discarding());
            return r.statusCode() == 200;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 서버 이름·판과 공개 도구 수. 법제처는 부르지 않는다. */
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled());
        m.put("alive", false);
        if (!enabled()) return m;
        try {
            JsonNode init = rpc("initialize", json.createObjectNode().put("protocolVersion", "2025-03-26")
                    .<com.fasterxml.jackson.databind.node.ObjectNode>set("capabilities", json.createObjectNode())
                    .set("clientInfo", json.createObjectNode().put("name", "pps-web").put("version", "1")), null, 6);
            m.put("alive", true);
            m.put("name", init.path("result").path("serverInfo").path("name").asText(""));
            m.put("version", init.path("result").path("serverInfo").path("version").asText(""));
            m.put("tools", rpc("tools/list", json.createObjectNode(), null, 6).path("result").path("tools").size());
        } catch (LawGateway.LawException e) {
            m.put("error", e.getMessage());
        }
        return m;
    }

    private long callsToday() {
        Long n = jdbc.queryForObject("select count(*) from law_call_log where purpose not like 'relay%' and ts >= date_trunc('day', now())", Long.class);
        return n == null ? 0 : n;
    }

    /** 도구 한 번 실행. 결과 글(여러 조각이면 이어 붙임)을 돌려준다. */
    public String call(String actor, String tool, Map<String, Object> args, int timeoutSec) {
        if (!enabled()) throw new LawGateway.LawException("법령 MCP 서버가 설정되지 않았습니다.");
        var e0 = cfg.effective();
        if (e0.oc().isBlank()) throw new LawGateway.LawException("법제처 인증값(OC)이 없습니다. 관리자 > 법제처 연계 설정에서 입력하세요.");
        if (callsToday() >= e0.dailyCap()) throw new LawGateway.LawException("오늘 호출 상한(" + e0.dailyCap() + "회)에 도달했습니다.");
        long t0 = System.nanoTime();
        String status = "OK", err = null;
        int bytes = 0;
        try {
            var params = json.createObjectNode().put("name", tool);
            params.set("arguments", json.valueToTree(args));
            JsonNode res = rpc("tools/call", params, e0.oc(), timeoutSec);
            if (res.has("error")) throw new LawGateway.LawException("MCP 오류: " + clip(res.path("error").path("message").asText("알 수 없음"), e0.oc()));
            StringBuilder sb = new StringBuilder();
            for (JsonNode c : res.path("result").path("content")) if ("text".equals(c.path("type").asText())) sb.append(c.path("text").asText()).append('\n');
            String text = sb.toString().strip().replace(e0.oc(), "***");
            bytes = text.getBytes(StandardCharsets.UTF_8).length;
            if (res.path("result").path("isError").asBoolean(false)) throw new LawGateway.LawException(clip(text.isEmpty() ? "도구가 오류를 돌려주었습니다." : text, e0.oc()));
            return text;
        } catch (LawGateway.LawException e) {
            status = "ERROR"; err = e.getMessage().length() > 200 ? e.getMessage().substring(0, 200) : e.getMessage();
            throw e;
        } finally {
            try {
                jdbc.update("insert into law_call_log(actor, purpose, status, millis, resp_bytes, error) values (?,?,?,?,?,?)",
                        actor, "mcp:" + tool, status, (int) ((System.nanoTime() - t0) / 1_000_000), bytes, err);
            } catch (Exception ignore) { }
        }
    }

    private static String clip(String s, String oc) {
        if (!oc.isBlank()) s = s.replace(oc, "***");
        return s.length() > 400 ? s.substring(0, 400) + "…" : s;
    }

    private JsonNode rpc(String method, JsonNode params, String oc, int timeoutSec) {
        try {
            var body = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
            body.set("params", params);
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + "/mcp")).timeout(Duration.ofSeconds(timeoutSec))
                    .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
            if (!token.isEmpty()) b.header("x-mcp-token", token);
            if (oc != null && !oc.isBlank()) b.header("apikey", oc);
            HttpResponse<byte[]> r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() == 401 || r.statusCode() == 403) throw new LawGateway.LawException("법령 MCP 서버가 호출을 거절했습니다(사내 토큰 불일치, HTTP " + r.statusCode() + ").");
            if (r.statusCode() == 429) throw new LawGateway.LawException("법령 MCP 서버의 분당 호출 한도를 넘었습니다. 잠시 뒤 다시 하세요.");
            if (r.statusCode() / 100 != 2) throw new LawGateway.LawException("법령 MCP 서버 응답 오류 HTTP " + r.statusCode());
            if (r.body().length > MAX_BYTES) throw new LawGateway.LawException("MCP 응답이 너무 큽니다.");
            String s = new String(r.body(), StandardCharsets.UTF_8).strip();
            if (!s.startsWith("{")) {                                  // text/event-stream 으로 올 때: 마지막 data 줄이 응답이다
                String last = null;
                for (String line : s.split("\n")) if (line.startsWith("data:")) last = line.substring(5).strip();
                if (last == null) throw new LawGateway.LawException("MCP 응답을 읽지 못했습니다.");
                s = last;
            }
            return json.readTree(s);
        } catch (LawGateway.LawException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LawGateway.LawException("법령 MCP 응답 시간이 초과되었습니다(" + timeoutSec + "초).");
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new LawGateway.LawException("법령 MCP 서버에 연결하지 못했습니다(" + e.getClass().getSimpleName() + ").");
        }
    }
}
