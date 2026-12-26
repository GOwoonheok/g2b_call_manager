package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 법령 도구(MCP). 법령 MCP 서버의 도구 가운데 업무에 쓰는 몇 가지를 골라 화면에서 실행한다.
 * 조회만 한다(도구는 모두 읽기 전용). 검색어는 기록하지 않고 도구 이름과 글자 수만 남긴다.
 */
@Controller
@PreAuthorize("@gate.read()")
public class LawMcpController {
    /** 화면에 내놓는 기능. key → (이름, 입력 안내, 번호 안내, 제한 시간 초) */
    record Job(String key, String title, String hint, String idHint, int timeout) { }

    static final List<Job> JOBS = List.of(
            new Job("law", "법령 찾기", "법령 이름 (예: 국가를 당사자로 하는 계약에 관한 법률)", null, 30),
            new Job("lawtext", "법령 조문 보기", "조문 (예: 제7조, 비우면 전체 목차·앞부분)", "법령 번호(MST) — 법령 찾기 결과에 나옵니다", 40),
            new Job("lawword", "조문 내용으로 찾기", "조문에 든 말 (예: 수의계약 사유)", null, 40),
            new Job("rule", "행정규칙 찾기", "훈령·예규·고시 이름 (예: 정부 입찰·계약 집행기준)", null, 30),
            new Job("ruletext", "행정규칙 본문 보기", null, "행정규칙 번호 — 행정규칙 찾기 결과에 나옵니다", 40),
            new Job("prec", "판례 찾기", "찾을 말 (예: 부정당업자 입찰참가자격 제한)", null, 40),
            new Job("prectext", "판례 본문 보기", null, "판례 번호 — 판례 찾기 결과에 나옵니다", 40),
            new Job("interp", "법령해석례 찾기", "찾을 말 (예: 수의계약)", null, 40),
            new Job("interptext", "법령해석례 본문 보기", null, "해석례 번호 — 해석례 찾기 결과에 나옵니다", 40),
            new Job("ordin", "자치법규 찾기", "조례·규칙 이름 (예: 서울특별시 계약)", null, 30),
            new Job("research", "종합 조사 (법령·판례·해석례 묶음)", "알고 싶은 것 (예: 지체상금 감면 사유)", null, 110));

    private final LawMcpClient mcp;
    private final AuditService audit;

    public LawMcpController(LawMcpClient mcp, AuditService audit) {
        this.mcp = mcp;
        this.audit = audit;
    }

    @GetMapping("/laws/tools")
    String tools(@RequestParam(defaultValue = "law") String job, @RequestParam(required = false) String q,
                 @RequestParam(required = false) String id, Model m, Authentication auth) {
        Job j = JOBS.stream().filter(x -> x.key().equals(job)).findFirst().orElse(JOBS.get(0));
        String query = q == null ? "" : q.strip(), num = id == null ? "" : id.strip();
        if (query.length() > 200) query = query.substring(0, 200);
        m.addAttribute("jobs", JOBS);
        m.addAttribute("job", j);
        m.addAttribute("q", query);
        m.addAttribute("id", num);
        m.addAttribute("info", mcp.info());
        m.addAttribute("ready", mcp.ready());
        boolean asked = !query.isEmpty() || !num.isEmpty();
        if (asked) {
            if (j.idHint() != null && !num.matches("[A-Za-z0-9]{1,20}")) m.addAttribute("error", "번호를 넣어 주세요(숫자).");
            else if (j.idHint() == null && query.isEmpty()) m.addAttribute("error", "찾을 말을 넣어 주세요.");
            else try {
                String[] tool = new String[1];
                Map<String, Object> args = args(j.key(), query, num, tool);
                m.addAttribute("result", mcp.call(auth.getName(), tool[0], args, j.timeout()));
                audit.log(auth.getName(), "LAW_MCP", j.key(), query.length() + "자");
            } catch (LawGateway.LawException e) {
                m.addAttribute("error", e.getMessage());
            }
        }
        return "law-tools";
    }

    /** 화면 기능 → MCP 도구 이름과 인자. 공개 도구가 아닌 것은 execute_tool 로 부른다. */
    private static Map<String, Object> args(String key, String q, String id, String[] tool) {
        Map<String, Object> a = new LinkedHashMap<>();
        switch (key) {
            case "lawtext" -> { tool[0] = "get_law_text"; a.put("mst", id); if (!q.isEmpty()) a.put("jo", q); }
            case "lawword" -> hidden(tool, a, "search_law_text", Map.of("query", q));
            case "rule" -> hidden(tool, a, "search_admin_rule", Map.of("query", q));
            case "ruletext" -> hidden(tool, a, "get_admin_rule", Map.of("id", id));
            case "prec" -> { tool[0] = "search_decisions"; a.put("domain", "precedent"); a.put("query", q); }
            case "prectext" -> { tool[0] = "get_decision_text"; a.put("domain", "precedent"); a.put("id", id); a.put("full", true); }
            case "interp" -> { tool[0] = "search_decisions"; a.put("domain", "interpretation"); a.put("query", q); }
            case "interptext" -> { tool[0] = "get_decision_text"; a.put("domain", "interpretation"); a.put("id", id); a.put("full", true); }
            case "ordin" -> hidden(tool, a, "search_ordinance", Map.of("query", q));
            case "research" -> { tool[0] = "legal_research"; a.put("query", q); }
            default -> { tool[0] = "search_law"; a.put("query", q); }
        }
        return a;
    }

    private static void hidden(String[] tool, Map<String, Object> a, String name, Map<String, Object> params) {
        tool[0] = "execute_tool";
        a.put("tool_name", name);
        a.put("params", params);
    }
}
