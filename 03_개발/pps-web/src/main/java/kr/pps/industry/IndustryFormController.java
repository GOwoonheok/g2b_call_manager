package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 업종 DB 조회 상세 · 신규 업종 DB 등록 화면(기준 사이트 2026-12 개편과 같은 항목·단추).
 * 수정·삭제·등록 단추는 곧바로 DB 를 바꾸지 않고 변경 요청서를 만들어 제출한다. 다른 담당자가 승인하면 반영된다.
 */
@Controller
public class IndustryFormController {
    static final List<String> REASONS = List.of("신규등록", "업종세분화", "업종명 변경", "업종삭제", "기타");
    private static final List<String> BASE = List.of("name", "classification_code", "basis_law", "related_rule", "validity");

    private final IndustryService industries;
    private final ChangeService changes;
    private final JdbcTemplate jdbc;
    private final ReportService rep;

    public IndustryFormController(IndustryService industries, ChangeService changes, JdbcTemplate jdbc, ReportService rep) {
        this.industries = industries; this.changes = changes; this.jdbc = jdbc; this.rep = rep;
    }

    @GetMapping("/industries/{code:\\d{4}}")
    String detail(@PathVariable String code, Model m) {
        Map<String, Object> ind = industries.byCode(code);
        if (ind == null) return "redirect:/industries";
        m.addAttribute("mode", "modify");
        m.addAttribute("ind", ind);
        m.addAttribute("history", industries.historyOf(code));
        m.addAttribute("restricts", industries.restrictedBy(code));
        m.addAttribute("allowedFor", industries.allowedFor(code));
        m.addAttribute("pending", industries.pendingRequestsOf(code));
        m.addAttribute("follow", rep.follow((String) ind.get("basis_law")));
        m.addAttribute("related", relatedOf((String) ind.get("related_industries")));
        String st = String.valueOf(ind.get("status"));
        m.addAttribute("prev", jdbc.queryForList("select code4, name from industry where status=? and code4<? order by code4 desc limit 1", st, code).stream().findFirst().orElse(null));
        m.addAttribute("next", jdbc.queryForList("select code4, name from industry where status=? and code4>? order by code4 limit 1", st, code).stream().findFirst().orElse(null));
        common(m);
        return "industry";
    }

    @GetMapping("/industries/new")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String registForm(@RequestParam(required = false) Long cand, Model m) {
        Map<String, Object> ind = new HashMap<>();
        for (String k : List.of("code4", "name", "classification_code", "class_name", "basis_law", "related_rule", "validity", "status", "version", "last_changed")) ind.put(k, null);
        for (String k : ChangeService.EXTRA) ind.put(k, null);
        ind.put("status", "NEW");
        if (cand != null) {                                     // 법령에서 찾은 신규 후보: AI 가 뽑은 값을 미리 채운다(담당자가 고쳐서 등록)
            Map<String, Object> d = rep.detail("cand", cand, 0);
            if (d != null) {
                Object rows = d.get("rows");
                if (rows instanceof List<?> l) for (Object o : l) {
                    Map<String, Object> r = castMap(o);
                    Object v = r.get("recRaw");
                    if (v != null && !String.valueOf(v).isBlank() && ind.containsKey(String.valueOf(r.get("key")))) ind.put(String.valueOf(r.get("key")), String.valueOf(v));
                }
                if (ind.get("basis_law") == null) ind.put("basis_law", (d.get("lawName") + " " + d.get("unitLabel")).strip());
                if (d.get("targetCode") != null) ind.put("code4", d.get("targetCode"));
                m.addAttribute("cand", cand);
                m.addAttribute("candFrom", d.get("lawName") + " " + d.get("unitLabel"));
            }
        }
        if (m.containsAttribute("keep")) ind.putAll(castMap(m.getAttribute("keep")));
        m.addAttribute("mode", "regist");
        m.addAttribute("ind", ind);
        m.addAttribute("follow", rep.follow((String) ind.get("basis_law")));
        m.addAttribute("related", List.of());
        m.addAttribute("restricts", List.of());
        common(m);
        return "industry";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return o instanceof Map ? (Map<String, Object>) o : Map.of(); }

    private void common(Model m) {
        m.addAttribute("classes", industries.classifications());
        m.addAttribute("cats", ChangeService.CATEGORY_TYPES);
        m.addAttribute("reasons", REASONS);
        m.addAttribute("today", LocalDate.now().toString());
        m.addAttribute("direct", !changes.fourEyes());
    }

    @PostMapping("/industries/new")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String regist(@RequestParam Map<String, String> all, @RequestParam(required = false) Long cand, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate change_date,
                  Authentication auth, RedirectAttributes ra) {
        String code = val(all, "code4");
        try {
            if (val(all, "name").isEmpty()) throw new ChangeService.RuleException("업종명을 입력해주세요.");
            if (!code.matches("\\d{4}")) throw new ChangeService.RuleException("4자리 코드를 입력해주세요.");
            if (!jdbc.queryForList("select 1 from industry where code4=?", code).isEmpty())
                throw new ChangeService.RuleException("중복 코드가 있습니다. 다른 업종이 쓰는 코드입니다(삭제된 업종이면 복원을 쓰세요): " + code);
            if (val(all, "classification_code").isEmpty()) throw new ChangeService.RuleException("분류명을 선택해주세요.");
            String reason = reason(all);
            Map<String, String> fields = new LinkedHashMap<>();
            for (String k : BASE) fields.put(k, val(all, k));
            for (String k : ChangeService.EXTRA) if (!val(all, k).isEmpty()) fields.put(k, val(all, k));
            long id = changes.create(auth.getName(), "NEW", code, null, fields, reason, null, later(change_date), true);
            if (cand != null) rep.registered(auth.getName(), cand, id);
            return done(auth, id, "신규 등록", code, ra);
        } catch (ChangeService.RuleException e) {
            Map<String, Object> keep = new HashMap<>();
            for (String k : BASE) keep.put(k, val(all, k));
            for (String k : ChangeService.EXTRA) keep.put(k, val(all, k));
            keep.put("code4", code);
            ra.addFlashAttribute("keep", keep);
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/industries/new" + (cand == null ? "" : "?cand=" + cand);
        }
    }

    @PostMapping("/industries/{code:\\d{4}}/modify")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String modify(@PathVariable String code, @RequestParam Map<String, String> all,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate change_date, Authentication auth, RedirectAttributes ra) {
        try {
            Map<String, Object> cur = industries.byCode(code);
            if (cur == null) throw new ChangeService.RuleException("대상 업종이 없습니다.");
            if (val(all, "name").isEmpty()) throw new ChangeService.RuleException("업종명을 입력해주세요.");
            String reason = reason(all);
            Map<String, String> fields = new LinkedHashMap<>();                       // 바뀐 항목만 요청서에 담는다
            List<String> keys = new ArrayList<>(BASE);
            keys.addAll(ChangeService.EXTRA);
            for (String k : keys) {
                if (!all.containsKey("f_" + k)) continue;
                String now = cur.get(k) == null ? "" : String.valueOf(cur.get(k)).replace("\r\n", "\n").strip();
                if (!now.equals(val(all, k))) fields.put(k, val(all, k));
            }
            if (fields.isEmpty()) throw new ChangeService.RuleException("변동사항 없음 — 바뀐 항목이 없습니다.");
            long id = changes.create(auth.getName(), "MODIFY", code, null, fields, reason, null, later(change_date), true);
            return done(auth, id, "수정(바뀐 항목 " + fields.size() + "개)", code, ra);
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/industries/" + code;
        }
    }

    @PostMapping("/industries/{code:\\d{4}}/delete")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String delete(@PathVariable String code, @RequestParam(defaultValue = "") String detail, Authentication auth, RedirectAttributes ra) {
        try {
            String reason = "업종삭제" + (detail.isBlank() ? "" : ": " + detail.strip());
            long id = changes.create(auth.getName(), "DELETE", code, null, Map.of(), reason, null, null, true);
            return done(auth, id, "삭제", code, ra);
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/industries/" + code;
        }
    }

    /** 관리자 1명 방식이면 곧바로 반영하고 상세 화면으로, 승인 분리 방식이면 요청서 화면으로 간다. */
    private String done(Authentication auth, long id, String what, String code, RedirectAttributes ra) {
        if (changes.fourEyes()) {
            ra.addFlashAttribute("ok", what + " 요청서 CR-" + id + " 를 제출했습니다. 다른 담당자가 승인하면 업종 DB 에 반영됩니다.");
            return "redirect:/requests/" + id;
        }
        try {
            changes.decide(auth.getName(), id, "approve", null);
        } catch (ChangeService.RuleException e) {
            try { changes.decide(auth.getName(), id, "reject", "반영 실패: " + e.getMessage()); } catch (ChangeService.RuleException ignore) { /* 기록만 남긴다 */ }
            ra.addFlashAttribute("error", "반영하지 못했습니다: " + e.getMessage());
            return "redirect:/industries" + (what.startsWith("신규") ? "/new" : "/" + code);
        }
        boolean later = "SCHEDULED".equals(String.valueOf(changes.get(id).get("status")));
        ra.addFlashAttribute("ok", what + (later ? " 을(를) 변경발생일에 반영하도록 예약했습니다" : " 을(를) 업종 DB 에 반영했습니다") + " (변경 내역 CR-" + id + ").");
        return "redirect:/industries/" + code;
    }

    private static String val(Map<String, String> all, String k) {
        String v = all.get("f_" + k);
        return v == null ? "" : v.replace("\r\n", "\n").strip();
    }

    private static String reason(Map<String, String> all) {
        String r = all.getOrDefault("change_reason", "").strip(), d = all.getOrDefault("change_reason_detail", "").strip();
        if (!REASONS.contains(r)) throw new ChangeService.RuleException("변경사유를 선택해주세요.");
        if (r.equals("업종삭제")) throw new ChangeService.RuleException("삭제는 아래 삭제 단추를 쓰세요.");
        return d.isEmpty() ? r : r + ": " + d;
    }

    /** 변경발생일이 내일 이후면 그날 반영(예약), 오늘·과거·빈칸이면 승인 즉시 반영. */
    private static LocalDate later(LocalDate d) { return d != null && d.isAfter(LocalDate.now()) ? d : null; }

    private List<Map<String, Object>> relatedOf(String codes) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (codes == null) return out;
        for (String c : codes.split("\\s*,\\s*"))
            if (c.matches("\\d{4}")) out.addAll(jdbc.queryForList("select code4, name from industry where code4=?", c));
        return out;
    }
}
