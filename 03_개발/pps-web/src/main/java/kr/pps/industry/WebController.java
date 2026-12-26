package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

@Controller
public class WebController {
    private final IndustryService industries;
    private final ChangeService changes;
    private final JdbcTemplate jdbc;
    private final QualityService quality;
    private final AiAssistService ai;
    private final LlmClient llm;
    private final SimilarService similarSvc;
    private final ReportService report;

    public WebController(IndustryService industries, ChangeService changes, JdbcTemplate jdbc, QualityService quality,
                         AiAssistService ai, LlmClient llm, SimilarService similarSvc, ReportService report) {
        this.report = report;
        this.ai = ai;
        this.llm = llm;
        this.similarSvc = similarSvc;
        this.quality = quality;
        this.industries = industries;
        this.changes = changes;
        this.jdbc = jdbc;
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    /** 업종 DB 대시보드(예전 홈). 플랫폼 홈은 PortalController. */
    @GetMapping("/dashboard")
    String dashboard(@RequestParam(required = false) String ym, Model m, Authentication auth) {
        {
            java.time.YearMonth y;
            try { y = ym == null ? java.time.YearMonth.now() : java.time.YearMonth.parse(ym); } catch (Exception e) { y = java.time.YearMonth.now(); }
            m.addAttribute("dash", report.dashboard(auth.getName(), y));
            m.addAttribute("dFrom", LocalDate.now().minusDays(120));
            m.addAttribute("dTo", LocalDate.now().plusDays(60));
        }
        m.addAttribute("sum", industries.summary());
        m.addAttribute("counts", changes.counts());
        m.addAttribute("inbox", changes.list("SUBMITTED", null, null, 10));
        m.addAttribute("mine", changes.list(null, null, auth.getName(), 10));
        m.addAttribute("recent", jdbc.queryForList(
                "select * from industry_history order by change_date desc nulls last, id desc limit 8"));
        return "dashboard";
    }

    // ---- 업종 -------------------------------------------------------------------------------

    @GetMapping("/industries")
    String industryList(@RequestParam(required = false) String keyword,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @RequestParam(defaultValue = "false") boolean includeDeleted,
                        @RequestParam(required = false) List<String> classificationCode,
                        @RequestParam(defaultValue = "no") String sort,
                        @RequestParam(defaultValue = "asc") String order,
                        @RequestParam(defaultValue = "30") int size,
                        @RequestParam(defaultValue = "1") int page, Model m) {
        var pg = industries.list(keyword, from, to, includeDeleted, classificationCode, sort, order, size, page);
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/industries");
        if (keyword != null && !keyword.isBlank()) b.queryParam("keyword", keyword);
        if (from != null) b.queryParam("from", from);
        if (to != null) b.queryParam("to", to);
        if (includeDeleted) b.queryParam("includeDeleted", true);
        if (classificationCode != null) classificationCode.forEach(c -> b.queryParam("classificationCode", c));
        b.queryParam("sort", sort).queryParam("order", order).queryParam("size", pg.size());
        m.addAttribute("pg", pg);
        m.addAttribute("base", b.build().toUriString());
        m.addAttribute("classes", industries.classifications());
        m.addAttribute("f", Map.of("keyword", keyword == null ? "" : keyword, "from", from == null ? "" : from,
                "to", to == null ? "" : to, "includeDeleted", includeDeleted, "sort", sort, "order", order, "size", pg.size()));
        m.addAttribute("sel", classificationCode == null ? List.of() : classificationCode);
        return "industries";
    }

    @GetMapping(value = "/industries.csv", produces = "text/csv;charset=UTF-8")
    ResponseEntity<byte[]> industryCsv(@RequestParam(required = false) String keyword,
                                       @RequestParam(defaultValue = "false") boolean includeDeleted,
                                       @RequestParam(required = false) List<String> classificationCode, Authentication auth) {
        StringBuilder sb = new StringBuilder("\uFEFF번호,분류코드,업종분류명,업종코드,업종명,근거법령,관련규정,유효기간,최종변경일,상태\r\n");
        int n = 0;
        for (Map<String, Object> r : industries.exportIndustries(keyword, includeDeleted, classificationCode)) {
            sb.append(++n).append(',').append(csv(r.get("classification_code"))).append(',').append(csv(r.get("class_name")))
                    .append(',').append(csv(r.get("code4"))).append(',').append(csv(r.get("name")))
                    .append(',').append(csv(r.get("basis_law"))).append(',').append(csv(r.get("related_rule")))
                    .append(',').append(csv(r.get("validity"))).append(',').append(csv(r.get("last_changed")))
                    .append(',').append(csv(r.get("status"))).append("\r\n");
        }
        jdbc.update("insert into audit_log(actor, action, target, detail) values (?,?,?,?)",
                auth.getName(), "EXPORT", "industries", n + "건");
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"industries.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** CSV 수식 주입 방지: 수식 시작 문자로 시작하면 작은따옴표를 붙인다. */
    private static String csv(Object o) {
        String s = o == null ? "" : String.valueOf(o);
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return '"' + s.replace("\"", "\"\"") + '"';
    }


    // ---- 이력·관계 ----------------------------------------------------------------------------

    @GetMapping("/history")
    String history(@RequestParam(required = false) String keyword,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                   @RequestParam(required = false) List<String> changeType,
                   @RequestParam(defaultValue = "30") int size, @RequestParam(defaultValue = "1") int page, Model m) {
        var pg = industries.history(keyword, from, to, changeType, size, page);
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/history");
        if (keyword != null && !keyword.isBlank()) b.queryParam("keyword", keyword);
        if (from != null) b.queryParam("from", from);
        if (to != null) b.queryParam("to", to);
        if (changeType != null) changeType.forEach(c -> b.queryParam("changeType", c));
        b.queryParam("size", pg.size());
        m.addAttribute("pg", pg);
        m.addAttribute("base", b.build().toUriString());
        m.addAttribute("types", industries.changeTypes());
        m.addAttribute("sel", changeType == null ? List.of() : changeType);
        m.addAttribute("f", Map.of("keyword", keyword == null ? "" : keyword, "from", from == null ? "" : from, "to", to == null ? "" : to));
        return "history";
    }

    @GetMapping("/relations")
    String relations(@RequestParam(required = false) String keyword,
                     @RequestParam(defaultValue = "true") boolean currentOnly,
                     @RequestParam(defaultValue = "30") int size, @RequestParam(defaultValue = "1") int page, Model m) {
        var pg = industries.relations(keyword, currentOnly, size, page);
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/relations");
        if (keyword != null && !keyword.isBlank()) b.queryParam("keyword", keyword);
        b.queryParam("currentOnly", currentOnly).queryParam("size", pg.size());
        m.addAttribute("pg", pg);
        m.addAttribute("base", b.build().toUriString());
        m.addAttribute("currentOnly", currentOnly);
        m.addAttribute("keyword", keyword == null ? "" : keyword);
        return "relations";
    }

    // ---- 변경 요청서 --------------------------------------------------------------------------

    @GetMapping("/requests")
    String requests(@RequestParam(required = false) String status, @RequestParam(required = false) String type,
                    @RequestParam(defaultValue = "false") boolean mineOnly, Model m, Authentication auth) {
        m.addAttribute("rows", changes.list(status, type, mineOnly ? auth.getName() : null, 200));
        m.addAttribute("status", status == null ? "" : status);
        m.addAttribute("type", type == null ? "" : type);
        m.addAttribute("mineOnly", mineOnly);
        return "requests";
    }

    @GetMapping("/requests/new")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String newRequest(@RequestParam(defaultValue = "MODIFY") String type, @RequestParam(required = false) String code,
                      @RequestParam(required = false) String codeB, Model m) {
        if (type.equals("NEW")) return "redirect:/industries/new";                       // 신규등록·수정은 상세 화면 양식을 쓴다
        if (type.equals("MODIFY") && code != null && code.matches("\\d{4}")) return "redirect:/industries/" + code;
        formModel(m, code == null ? null : industries.byCode(code), Map.of(), type);
        m.addAttribute("type", type);
        m.addAttribute("code", code == null ? "" : code);
        m.addAttribute("codeB", codeB == null ? "" : codeB);
        m.addAttribute("classes", industries.classifications());
        m.addAttribute("cur", code == null ? null : industries.byCode(code));
        return "request-new";
    }

    @PostMapping("/requests")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String createRequest(@RequestParam String type, @RequestParam(required = false) String code,
                         @RequestParam(required = false) String codeB, @RequestParam Map<String, String> all,
                         @RequestParam(defaultValue = "") String reason, @RequestParam(required = false) String legalBasis,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effective,
                         @RequestParam(defaultValue = "false") boolean submit, Authentication auth, RedirectAttributes ra) {
        try {
            Map<String, String> fields = fieldsOf(all, type);
            long id = changes.create(auth.getName(), type, code, codeB, fields, reason, legalBasis, effective, submit);
            ra.addFlashAttribute("ok", "요청서 CR-" + id + " 를 " + (submit ? "제출" : "저장") + "했습니다.");
            return "redirect:/requests/" + id;
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            UriComponentsBuilder b = UriComponentsBuilder.fromPath("/requests/new").queryParam("type", type);
            if (code != null) b.queryParam("code", code);
            if (codeB != null) b.queryParam("codeB", codeB);
            return "redirect:" + b.build().toUriString();
        }
    }

    @GetMapping("/requests/{id}")
    String requestDetail(@PathVariable long id, Model m, Authentication auth) {
        Map<String, Object> cr = changes.get(id);
        if (cr == null) return "redirect:/requests";
        m.addAttribute("cr", cr);
        m.addAttribute("before", changes.before(cr));
        m.addAttribute("after", changes.after(cr));
        m.addAttribute("labels", ChangeService.LABELS);
        m.addAttribute("fourEyes", changes.fourEyes());
        m.addAttribute("me", auth.getName());
        m.addAttribute("warnings", changes.warnings(cr));
        m.addAttribute("opinions", ai.opinions(id));
        m.addAttribute("aiOn", llm.enabled());
        m.addAttribute("cands", ai.candidates(cr));
        m.addAttribute("aiSvc", ai);
        m.addAttribute("audit", jdbc.queryForList("select * from audit_log where target=? order by id", "CR-" + id));
        return "request";
    }

    @PostMapping("/requests/{id}/submit")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String submit(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        try {
            changes.submit(auth.getName(), id);
            ra.addFlashAttribute("ok", "제출했습니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/requests/" + id;
    }

    @PostMapping("/requests/{id}/decide")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String decide(@PathVariable long id, @RequestParam String decision, @RequestParam(required = false) String note,
                  Authentication auth, RedirectAttributes ra) {
        try {
            changes.decide(auth.getName(), id, decision, note);
            ra.addFlashAttribute("ok", "처리했습니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/requests/" + id;
    }

    // ---- 엑셀(.xlsx) 내려받기 (원본과 같은 시트명·열) ------------------------------------------

    private ResponseEntity<byte[]> xlsx(String file, String sheet, List<String> head, List<List<String>> rows) {
        byte[] body = XlsxWriter.build(sheet, head, rows);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(body);
    }

    private static String s(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    @GetMapping("/industries.xlsx")
    ResponseEntity<byte[]> industryXlsx(@RequestParam(required = false) String keyword,
                                        @RequestParam(defaultValue = "false") boolean includeDeleted,
                                        @RequestParam(required = false) List<String> classificationCode, Authentication auth) {
        List<List<String>> rows = new ArrayList<>();
        int n = 0;
        for (Map<String, Object> r : industries.exportIndustries(keyword, includeDeleted, classificationCode)) {
            rows.add(List.of(String.valueOf(++n), s(r.get("classification_code")), s(r.get("class_name")), s(r.get("code4")),
                    s(r.get("name")), s(r.get("basis_law")), s(r.get("related_rule")), s(r.get("validity")), s(r.get("last_changed")),
                    "ACTIVE".equals(r.get("status")) ? "활성" : "삭제"));
        }
        jdbc.update("insert into audit_log(actor, action, target, detail) values (?,?,?,?)", auth.getName(), "EXPORT", "industries.xlsx", n + "건");
        return xlsx("업종DB조회.xlsx", "업종 DB 조회",
                List.of("No", "분류코드", "업종분류명", "업종코드", "업종명", "근거법령", "관련규정", "유효기간", "최종변경일", "상태"), rows);
    }

    @GetMapping("/history.xlsx")
    ResponseEntity<byte[]> historyXlsx(@RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) List<String> changeType, Authentication auth) {
        List<List<String>> rows = new ArrayList<>();
        int page = 1;
        while (true) {
            var pg = industries.history(keyword, from, to, changeType, 100, page);
            for (Map<String, Object> r : pg.rows()) {
                rows.add(List.of(String.valueOf(rows.size() + 1), s(r.get("classification_name")), s(r.get("industry_name")), s(r.get("code4")),
                        s(r.get("change_date")), s(r.get("change_type")), s(r.get("change_detail")), s(r.get("related_text"))));
            }
            if (page >= pg.pages()) break;
            page++;
        }
        jdbc.update("insert into audit_log(actor, action, target, detail) values (?,?,?,?)", auth.getName(), "EXPORT", "history.xlsx", rows.size() + "건");
        return xlsx("히스토리조회.xlsx", "히스토리 조회",
                List.of("No", "업종분류명", "업종명", "업종코드", "변경일자", "변경사유", "변경사유 상세", "연관 업종"), rows);
    }

    @GetMapping("/relations.xlsx")
    ResponseEntity<byte[]> relationXlsx(@RequestParam(required = false) String keyword,
                                        @RequestParam(defaultValue = "false") boolean currentOnly, Authentication auth) {
        List<List<String>> rows = new ArrayList<>();
        int page = 1;
        while (true) {
            var pg = industries.relations(keyword, currentOnly, 100, page);
            for (Map<String, Object> r : pg.rows()) {
                rows.add(List.of(String.valueOf(rows.size() + 1), s(r.get("restrict_code")), s(r.get("restrict_name")), s(r.get("allow_code")),
                        s(r.get("allow_name")), s(r.get("reason")), s(r.get("event_type")), s(r.get("event_date"))));
            }
            if (page >= pg.pages()) break;
            page++;
        }
        jdbc.update("insert into audit_log(actor, action, target, detail) values (?,?,?,?)", auth.getName(), "EXPORT", "relations.xlsx", rows.size() + "건");
        return xlsx("포함관계조회.xlsx", "포함관계 조회",
                List.of("No", "제한업종코드", "제한업종명", "허용업종코드", "허용업종명", "변경사유(관련규정 등)", "처리구분", "수정일자"), rows);
    }

    // ---- 요청서 수정·재제출 ------------------------------------------------------------------

    @GetMapping("/requests/{id}/edit")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String editRequest(@PathVariable long id, Model m, Authentication auth, RedirectAttributes ra) {
        Map<String, Object> cr = changes.get(id);
        if (cr == null || !auth.getName().equals(cr.get("created_by")) || !List.of("DRAFT", "NEEDS_FIX").contains((String) cr.get("status"))) {
            ra.addFlashAttribute("error", "고칠 수 없는 요청서입니다.");
            return "redirect:/requests/" + id;
        }
        m.addAttribute("type", cr.get("req_type"));
        m.addAttribute("code", cr.get("target_code4"));
        m.addAttribute("codeB", cr.get("target_code4_b") == null ? "" : cr.get("target_code4_b"));
        m.addAttribute("classes", industries.classifications());
        m.addAttribute("cur", industries.byCode((String) cr.get("target_code4")));
        formModel(m, industries.byCode((String) cr.get("target_code4")), changes.after(cr), (String) cr.get("req_type"));
        m.addAttribute("edit", cr);
        m.addAttribute("vals", changes.after(cr));
        return "request-new";
    }

    @PostMapping("/requests/{id}/update")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String updateRequest(@PathVariable long id, @RequestParam Map<String, String> all,
                         @RequestParam(defaultValue = "") String reason, @RequestParam(required = false) String legalBasis,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effective,
                         @RequestParam(defaultValue = "false") boolean submit, Authentication auth, RedirectAttributes ra) {
        try {
            changes.update(auth.getName(), id, fieldsOf(all, changes.get(id) == null ? "" : (String) changes.get(id).get("req_type")),
                    reason, legalBasis, effective, submit);
            ra.addFlashAttribute("ok", submit ? "수정해 다시 제출했습니다." : "수정했습니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/requests/" + id + "/edit";
        }
        return "redirect:/requests/" + id;
    }

    /** 요청서 양식에 미리 채울 값: 요청서에 적힌 값이 먼저, 없으면 지금 업종 값. 세분화는 늘어난 항목을 물려받지 않는다. */
    private static void formModel(Model m, Map<String, Object> cur, Map<String, String> vals, String type) {
        Map<String, String> pre = new HashMap<>();
        boolean inherit = cur != null && !"SUBDIVIDE".equals(type);
        for (String k : List.of("name", "classification_code", "basis_law", "related_rule", "validity"))
            pre.put(k, vals.containsKey(k) ? vals.get(k) : (cur != null && cur.get(k) != null ? String.valueOf(cur.get(k)) : ""));
        List<Map<String, Object>> ex = new ArrayList<>();
        for (String k : ChangeService.EXTRA) {
            Map<String, Object> x = new HashMap<>();
            x.put("key", k);
            x.put("label", ChangeService.LABELS.get(k));
            x.put("long", List.of("permit_documents", "notes").contains(k));
            x.put("value", vals.containsKey(k) ? vals.get(k) : (inherit && cur.get(k) != null ? String.valueOf(cur.get(k)) : ""));
            ex.add(x);
        }
        m.addAttribute("pre", pre);
        m.addAttribute("extras", ex);
    }

    private static Map<String, String> fieldsOf(Map<String, String> all, String type) {
        Map<String, String> fields = new HashMap<>();
        for (String k : List.of("name", "classification_code", "basis_law", "related_rule", "validity", "new_code4")) {
            String v = all.get("f_" + k);
            if (v != null && (!v.isBlank() || type.equals("NEW"))) fields.put(k, v);
        }
        for (String k : ChangeService.EXTRA) {                        // 상세 화면의 늘어난 항목: 화면에 있던 것만(빈칸으로 지우는 것 포함)
            String v = all.get("f_" + k);
            if (v != null) fields.put(k, v.replace("\r\n", "\n").strip());
        }
        return fields;
    }

    // ---- 데이터 품질 ---------------------------------------------------------------------------

    @GetMapping("/quality")
    @PreAuthorize("hasAnyRole('REVIEWER','APPROVER','AUDITOR','ADMIN')")
    String quality(Model m) {
        m.addAttribute("checks", quality.run());
        m.addAttribute("byClass", quality.byClass().get("rows"));
        return "quality";
    }

    // ---- AI 참고 의견 / AI 엔진 상태 -----------------------------------------------------------

    @PostMapping("/requests/{id}/ai")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String aiReview(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        try {
            ai.review(auth.getName(), id);
            ra.addFlashAttribute("ok", "AI 참고 의견을 만들었습니다. 결정은 사람이 합니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/requests/" + id;
    }

    @GetMapping("/ai")
    @PreAuthorize("hasAnyRole('AUDITOR','ADMIN')")
    String aiStatus(Model m, Authentication auth) {
        m.addAttribute("enabled", llm.enabled());
        m.addAttribute("baseUrl", llm.baseUrl());
        m.addAttribute("model", llm.model());
        m.addAttribute("profileName", llm.profileName());
        m.addAttribute("profileKind", llm.kind());
        m.addAttribute("health", llm.enabled() ? llm.health() : Map.of("ok", false, "message", "꺼짐 또는 활성 프로필 없음", "ms", 0));
        m.addAttribute("calls", llm.recentCalls());
        return "ai";
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAnyRole('AUDITOR','ADMIN')")
    String audit(@RequestParam(defaultValue = "200") int limit, Model m) {
        m.addAttribute("rows", jdbc.queryForList("select * from audit_log order by id desc limit ?", Math.min(Math.max(limit, 10), 1000)));
        return "audit";
    }
}
