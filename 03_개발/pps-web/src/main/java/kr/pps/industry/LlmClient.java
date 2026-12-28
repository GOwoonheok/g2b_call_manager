package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 호환 LLM 어댑터. 연결 정보는 '활성 프로필'(관리자 화면)에서 읽는다 — 코드에 주소·키가 없다.
 * 외부로 나가는 호출은 이 클래스 한 곳이며, 모든 호출을 llm_call_log 에 남긴다(본문은 저장하지 않음).
 * 범정부 LLM 등 게이트웨이별 차이는 프로필의 JSON 모드와 '추가 필드'로 흡수한다(앱 코드에 분기 없음).
 */
@Component
public class LlmClient {
    public static class LlmException extends RuntimeException {
        public LlmException(String m) { super(m); }
    }

    public record Result(String text, int millis) {}

    private final JdbcTemplate jdbc;
    private final LlmProfileService profiles;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public LlmClient(JdbcTemplate jdbc, LlmProfileService profiles) {
        this.jdbc = jdbc;
        this.profiles = profiles;
    }

    public boolean enabled() { return profiles.globalEnabled() && profiles.active() != null; }
    public String model() { var p = profiles.active(); return p == null ? "-" : p.model(); }
    public String baseUrl() { var p = profiles.active(); return p == null ? "-" : p.baseUrl(); }
    public String kind() { var p = profiles.active(); return p == null ? "-" : p.kind(); }
    public String profileName() { var p = profiles.active(); return p == null ? "-" : p.name(); }

    static String base(String u) {
        String b = u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
        while (b.endsWith("/v1/v1")) b = b.substring(0, b.length() - 3);   // 게이트웨이 주소에 /v1 이 겹친 경우
        return b;
    }

    private HttpRequest.Builder req(LlmProfileService.Profile p, String path, int seconds) {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(base(p.baseUrl()) + path)).timeout(Duration.ofSeconds(seconds));
        if (!p.apiKey().isBlank()) rb.header("Authorization", "Bearer " + p.apiKey());
        String host = URI.create(base(p.baseUrl())).getHost();
        if (host != null && host.endsWith("anthropic.com")) rb.header("anthropic-version", "2023-06-01");   // Anthropic 은 /models 등 네이티브 경로에 이 머리말이 없으면 400
        return rb;
    }

    /** 연결 상태: 모델 목록을 읽어 설정한 모델이 있는지 본다(활성 여부와 무관하게 프로필 하나를 점검). */
    public Map<String, Object> health(LlmProfileService.Profile p) {
        long t0 = System.nanoTime();
        try {
            HttpResponse<String> r = http.send(req(p, "/models", 8).GET().build(), HttpResponse.BodyHandlers.ofString());
            int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
            if (r.statusCode() == 404) return Map.of("ok", false, "ms", ms, "message", "HTTP 404 — 기준 주소에 /v1 이 빠졌거나 겹쳤을 수 있습니다.");
            if (r.statusCode() == 401 || r.statusCode() == 403) return Map.of("ok", false, "ms", ms, "message", "HTTP " + r.statusCode() + " — 인증키가 없거나 올바르지 않습니다.");
            if (r.statusCode() / 100 != 2) return Map.of("ok", false, "ms", ms, "message", "HTTP " + r.statusCode());
            StringBuilder names = new StringBuilder();
            boolean has = false;
            for (JsonNode n : json.readTree(r.body()).path("data")) {
                String id = n.path("id").asText();
                if (names.length() < 300) names.append(names.length() > 0 ? ", " : "").append(id);
                if (id.equals(p.model())) has = true;
            }
            return Map.of("ok", has, "ms", ms, "models", names.toString(),
                    "message", has ? "연결됨 · 설정한 모델이 있습니다" : "연결됨, 그러나 설정한 모델 이름이 서버 목록에 없습니다(정확히 같아야 함)");
        } catch (Exception e) {
            return Map.of("ok", false, "ms", (int) ((System.nanoTime() - t0) / 1_000_000), "message", "연결 실패: " + e.getClass().getSimpleName());
        }
    }

    public Map<String, Object> health() {
        var p = profiles.active();
        return p == null ? Map.of("ok", false, "ms", 0, "message", "활성 프로필이 없습니다") : health(p);
    }

    /** 연결 시험: 모델 목록 + 아주 짧은 JSON 응답 한 번(업무 데이터는 보내지 않는다). */
    public Map<String, Object> test(String actor, LlmProfileService.Profile p) {
        Map<String, Object> h = health(p);
        if (!Boolean.TRUE.equals(h.get("ok"))) return h;
        try {
            Result r = chatJson(p, actor, "profile-test", "JSON 한 개만 출력하세요.", "{\"ok\":true} 와 같은 형태로 {\"answer\":\"pong\"} 을 출력하세요.");
            return Map.of("ok", true, "ms", r.millis(), "models", h.getOrDefault("models", ""), "message", "연결·응답 시험 통과 (" + r.millis() + "ms)");
        } catch (LlmException e) {
            return Map.of("ok", false, "ms", 0, "models", h.getOrDefault("models", ""), "message", "목록은 보이나 응답 시험 실패: " + e.getMessage());
        }
    }

    public Result chatJson(String actor, String purpose, String system, String user) {
        var p = profiles.active();
        if (!profiles.globalEnabled() || p == null) throw new LlmException("AI 엔진이 꺼져 있거나 활성 프로필이 없습니다.");
        if (p.kind().equals("GOV") && !p.approved()) throw new LlmException("범정부 LLM 은 데이터 반출 심사 확인 전에는 쓸 수 없습니다.");
        return chatJson(p, actor, purpose, system, user);
    }

    /** JSON 한 개만 답하게 하는 호출(온도 0). 실패하면 LlmException. */
    public Result chatJson(LlmProfileService.Profile p, String actor, String purpose, String system, String user) {
        long t0 = System.nanoTime();
        String status = "OK", err = null;
        int respChars = 0;
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", p.model());
            body.put("temperature", 0);
            body.put("max_tokens", p.maxTokens());
            body.put("stream", false);
            body.put("seed", 7);
            if ("on".equals(p.jsonMode())) body.putObject("response_format").put("type", "json_object");
            body.put("reasoning_effort", "none");               // 추론 과정 출력 끔(지원 서버에서만 적용)
            if (p.extraJson() != null && !p.extraJson().isBlank()) {                 // 게이트웨이별 추가 필드(값이 null 이면 그 기본 필드를 뺀다)
                json.readTree(p.extraJson()).fields().forEachRemaining(e -> {
                    if (e.getValue().isNull()) body.remove(e.getKey()); else body.set(e.getKey(), e.getValue());
                });
            }
            var msgs = body.putArray("messages");
            msgs.addObject().put("role", "system").put("content", system);
            // /no_think 는 qwen 계열의 생각 끄기 문법 — 다른 모델(gemma·범정부 등)에는 붙이지 않는다(프롬프트 오염)
            String noThink = p.model().toLowerCase().contains("qwen") ? "\n/no_think" : "";
            msgs.addObject().put("role", "user").put("content", user + noThink);
            HttpRequest rq = req(p, "/chat/completions", p.timeoutSec()).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            HttpResponse<String> r = http.send(rq, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) throw new LlmException("AI 엔진 응답 오류 HTTP " + r.statusCode());
            String text = json.readTree(r.body()).path("choices").path(0).path("message").path("content").asText("");
            text = text.replaceAll("(?s)<think>.*?</think>", "").strip();
            if ("off".equals(p.jsonMode())) {                  // JSON 모드가 없으면 본문에서 JSON 부분만 뽑는다
                int a = text.indexOf('{'), b = text.lastIndexOf('}');
                if (a >= 0 && b > a) text = text.substring(a, b + 1);
            }
            respChars = text.length();
            if (text.isEmpty()) throw new LlmException("AI 엔진이 빈 응답을 보냈습니다.");
            return new Result(text, (int) ((System.nanoTime() - t0) / 1_000_000));
        } catch (LlmException e) {
            status = "ERROR"; err = e.getMessage();
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            status = "TIMEOUT"; err = "시간 초과";
            throw new LlmException("AI 엔진 응답 시간이 초과되었습니다.");
        } catch (Exception e) {
            status = "ERROR"; err = e.getClass().getSimpleName();
            throw new LlmException("AI 엔진에 연결하지 못했습니다(" + e.getClass().getSimpleName() + ").");
        } finally {
            try {
                jdbc.update("""
                        insert into llm_call_log(actor, purpose, model, base_host, millis, status, prompt_chars, resp_chars, error)
                        values (?,?,?,?,?,?,?,?,?)""", actor, purpose, p.model(), LlmProfileService.hostOf(p.baseUrl()),
                        (int) ((System.nanoTime() - t0) / 1_000_000), status, system.length() + user.length(), respChars, err);
            } catch (Exception ignore) { /* 기록 실패가 업무를 막지 않는다 */ }
        }
    }

    /**
     * 그림 한 장을 주고 글로 답하게 한다(글자 인식용, 온도 0). model 이 비어 있으면 활성 프로필의 모델을 쓴다.
     * 가리기 전 원문 그림이 나가므로 범정부(GOV) 프로필로는 보내지 않는다. 기록에는 본문·그림을 남기지 않는다.
     */
    public String vision(String actor, String purpose, String prompt, byte[] png, String model) {
        var p = profiles.active();
        if (!profiles.globalEnabled() || p == null) throw new LlmException("AI 엔진이 꺼져 있거나 활성 프로필이 없습니다.");
        if (p.kind().equals("GOV")) throw new LlmException("원문 그림은 기관 밖 AI 로 보내지 않습니다.");
        String use = model == null || model.isBlank() ? p.model() : model;
        long t0 = System.nanoTime();
        String status = "OK", err = null;
        int respChars = 0;
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", use);
            body.put("temperature", 0);
            body.put("max_tokens", 2000);
            body.put("stream", false);
            body.put("seed", 7);
            body.put("reasoning_effort", "none");
            if (p.extraJson() != null && !p.extraJson().isBlank()) {                 // 게이트웨이별 추가 필드(값이 null 이면 그 기본 필드를 뺀다)
                json.readTree(p.extraJson()).fields().forEachRemaining(e -> {
                    if (e.getValue().isNull()) body.remove(e.getKey()); else body.set(e.getKey(), e.getValue());
                });
            }
            var content = body.putArray("messages").addObject().put("role", "user").putArray("content");
            content.addObject().put("type", "text").put("text", prompt);
            content.addObject().put("type", "image_url").putObject("image_url").put("url", "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png));
            HttpRequest rq = req(p, "/chat/completions", Math.max(120, p.timeoutSec())).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            HttpResponse<String> r = http.send(rq, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) throw new LlmException("AI 엔진 응답 오류 HTTP " + r.statusCode());
            JsonNode ch = json.readTree(r.body()).path("choices").path(0);
            if ("length".equals(ch.path("finish_reason").asText())) throw new LlmException("AI 엔진 응답이 길이 한도에서 끊겼습니다.");
            String text = ch.path("message").path("content").asText("").replaceAll("(?s)<think>.*?</think>", "").strip();
            respChars = text.length();
            return text;
        } catch (LlmException e) {
            status = "ERROR"; err = e.getMessage();
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            status = "TIMEOUT"; err = "시간 초과";
            throw new LlmException("AI 엔진 응답 시간이 초과되었습니다.");
        } catch (Exception e) {
            status = "ERROR"; err = e.getClass().getSimpleName();
            throw new LlmException("AI 엔진에 연결하지 못했습니다(" + e.getClass().getSimpleName() + ").");
        } finally {
            try {
                jdbc.update("""
                        insert into llm_call_log(actor, purpose, model, base_host, millis, status, prompt_chars, resp_chars, error)
                        values (?,?,?,?,?,?,?,?,?)""", actor, purpose, use, LlmProfileService.hostOf(p.baseUrl()),
                        (int) ((System.nanoTime() - t0) / 1_000_000), status, prompt.length(), respChars, err);
            } catch (Exception ignore) { /* 기록 실패가 업무를 막지 않는다 */ }
        }
    }

    public List<Map<String, Object>> recentCalls() {
        return jdbc.queryForList("select * from llm_call_log order by id desc limit 20");
    }
}
