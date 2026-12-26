package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.*;

@Controller
public class QnaController {
    private static final int SIZE = 15;
    private final QnaService qna;
    private final LlmClient llm;

    public QnaController(QnaService qna, LlmClient llm) { this.qna = qna; this.llm = llm; }

    @GetMapping("/qna")
    String list(@RequestParam(required = false) String q, @RequestParam(required = false) String industry,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, Model m) {
        page = Math.max(0, page);
        var rows = qna.list(q, industry, from, to, status, SIZE, page);
        long total = rows.isEmpty() ? 0 : ((Number) rows.get(0).get("total")).longValue();
        m.addAttribute("rows", rows); m.addAttribute("total", total); m.addAttribute("page", page); m.addAttribute("pages", (total + SIZE - 1) / SIZE);
        m.addAttribute("q", q == null ? "" : q); m.addAttribute("industry", industry == null ? "" : industry); m.addAttribute("from", from); m.addAttribute("to", to);
        m.addAttribute("status", status == null ? "" : status); m.addAttribute("counts", qna.counts());
        return "qna";
    }

    @GetMapping("/qna/{id:\\d+}")
    String detail(@PathVariable long id, Model m) {
        var r = qna.get(id);
        if (r == null) return "redirect:/qna";
        m.addAttribute("r", r);
        return "qna-detail";
    }

    @GetMapping("/qna/new")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String form(@RequestParam(required = false) String industry, Model m) {
        Map<String, Object> f = new HashMap<>();
        f.put("industry_code4", industry == null ? "" : industry);
        m.addAttribute("f", f); m.addAttribute("aiOn", llm.enabled()); m.addAttribute("editing", false);
        return "qna-form";
    }

    @GetMapping("/qna/{id:\\d+}/edit")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String edit(@PathVariable long id, Model m) {
        var r = qna.get(id);
        if (r == null) return "redirect:/qna";
        m.addAttribute("f", r); m.addAttribute("aiOn", llm.enabled()); m.addAttribute("editing", true);
        return "qna-form";
    }

    private static Map<String, Object> fromForm(Map<String, String> p) {
        Map<String, Object> f = new HashMap<>();
        f.put("org", p.getOrDefault("org", "")); f.put("industry_code4", p.getOrDefault("code4", "")); f.put("question", p.getOrDefault("question", ""));
        f.put("answer", p.getOrDefault("answer", "")); f.put("law_refs", p.getOrDefault("lawRefs", "")); f.put("version", p.getOrDefault("version", "0"));
        f.put("id", p.get("id"));
        return f;
    }

    /** 다른 화면(기관 상담 질문)에서 넘어온 질문·답변을 입력 화면에 채워 보여 준다. 저장은 사용자가 검토한 뒤 한다. */
    @PostMapping("/qna/prefill")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String prefill(@RequestParam Map<String, String> p, Model m) {
        m.addAttribute("f", fromForm(p)); m.addAttribute("aiOn", llm.enabled()); m.addAttribute("editing", false);
        m.addAttribute("ok", "상담 질문에서 가져온 내용입니다. 확인하고 고친 뒤 저장하세요.");
        return "qna-form";
    }

    /** 문의 내용을 바탕으로 AI 답변 초안을 만들어 같은 입력 화면에 채워 보여 준다(저장은 하지 않는다). */
    @PostMapping("/qna/draft")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String draft(@RequestParam Map<String, String> p, Authentication a, Model m) {
        Map<String, Object> f = fromForm(p);
        m.addAttribute("editing", p.get("id") != null && !p.get("id").isBlank()); m.addAttribute("aiOn", llm.enabled());
        try {
            var d = qna.draft(a.getName(), p.getOrDefault("question", ""), p.get("code4"));
            f.put("answer", d.get("answer")); f.put("law_refs", d.get("lawRefs"));
            m.addAttribute("draft", d);
        } catch (QnaService.QnaException e) { m.addAttribute("error", e.getMessage()); }
        m.addAttribute("f", f);
        return "qna-form";
    }

    @PostMapping("/qna")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String save(@RequestParam Map<String, String> p, Authentication a, RedirectAttributes ra, Model m) {
        boolean ai = "true".equals(p.get("aiUsed"));
        try {
            long id;
            if (p.get("id") != null && !p.get("id").isBlank()) {
                id = Long.parseLong(p.get("id"));
                qna.update(a.getName(), id, Integer.parseInt(p.getOrDefault("version", "0")), p.get("org"), p.get("code4"), p.get("question"), p.get("answer"), p.get("lawRefs"), ai);
                ra.addFlashAttribute("ok", "수정했습니다.");
            } else {
                id = qna.create(a.getName(), p.get("org"), p.get("code4"), p.get("question"), p.get("answer"), p.get("lawRefs"), p.get("aiDraft"), p.get("aiModel"), p.get("aiConf"), ai);
                ra.addFlashAttribute("ok", "등록했습니다.");
            }
            return "redirect:/qna/" + id;
        } catch (QnaService.QnaException e) {
            m.addAttribute("error", e.getMessage()); m.addAttribute("f", fromForm(p)); m.addAttribute("aiOn", llm.enabled());
            m.addAttribute("editing", p.get("id") != null && !p.get("id").isBlank());
            return "qna-form";
        }
    }

    @PostMapping("/qna/{id:\\d+}/delete")
    @PreAuthorize("hasAnyRole('REVIEWER','AGENT','AGENCY_ADMIN','ADMIN')")
    String delete(@PathVariable long id, Authentication a, RedirectAttributes ra) {
        if (Gate.guest(a)) { ra.addFlashAttribute("error", "삭제는 로그인한 담당자만 할 수 있습니다."); return "redirect:/qna/" + id; }
        try { qna.delete(a.getName(), id); ra.addFlashAttribute("ok", "삭제했습니다."); } catch (QnaService.QnaException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/qna";
    }
}
