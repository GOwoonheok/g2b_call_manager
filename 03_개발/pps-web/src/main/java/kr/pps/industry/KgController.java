package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** 지식관리 > 지식그래프: 자료별 만들기 현황, 검토 대기 관계의 승인·반려, 대상 찾기, 설정. */
@Controller
public class KgController {
    private static final String EDITORS = "hasAnyRole('AGENCY_ADMIN','ADMIN')";
    private final KgService kg;
    private final AgencyClient agency;
    private final LlmClient llm;
    private final AuditService audit;

    public KgController(KgService kg, AgencyClient agency, LlmClient llm, AuditService audit) { this.kg = kg; this.agency = agency; this.llm = llm; this.audit = audit; }

    @GetMapping("/kb/graph")
    String page(@RequestParam(required = false) Long doc, @RequestParam(defaultValue = "") String q, Model m) {
        m.addAttribute("configured", agency.configured());
        m.addAttribute("aiOn", llm.enabled());
        m.addAttribute("model", llm.model());
        m.addAttribute("set", kg.setting());
        m.addAttribute("st", kg.stats());
        m.addAttribute("docs", kg.docs());
        m.addAttribute("doc", doc == null ? null : kg.doc(doc));
        m.addAttribute("pending", kg.pending(doc, 50));
        m.addAttribute("q", q.strip());
        m.addAttribute("found", q.isBlank() ? null : kg.search(q, 100));
        return "kb-graph";
    }

    @PostMapping("/kb/graph/setting")
    @PreAuthorize(EDITORS)
    String setting(@RequestParam(defaultValue = "false") boolean auto, @RequestParam(defaultValue = "false") boolean nightOnly,
                   @RequestParam(defaultValue = "false") boolean useInQa, Authentication a, RedirectAttributes ra) {
        kg.saveSetting(auto, nightOnly, useInQa);
        audit.log(a.getName(), "KG_SETTING", null, "자동 " + auto + " · 밤에만 " + nightOnly + " · 상담에 사용 " + useInQa);
        ra.addFlashAttribute("ok", "설정을 저장했습니다.");
        kg.kick();
        return "redirect:/kb/graph";
    }

    /** 문서 목록과 맞추고(새 자료를 대기열에) 만들기를 시작한다. */
    @PostMapping("/kb/graph/sync")
    @PreAuthorize(EDITORS)
    String sync(Authentication a, RedirectAttributes ra) {
        try {
            int n = kg.sync();
            kg.kick();
            audit.log(a.getName(), "KG_SYNC", null, n + "건 대기열");
            ra.addFlashAttribute("ok", n == 0 ? "새로 만들 자료가 없습니다." : n + "건을 대기열에 올렸습니다.");
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/graph";
    }

    @PostMapping("/kb/graph/docs/{id:\\d+}")
    @PreAuthorize(EDITORS)
    String docAct(@PathVariable long id, @RequestParam String act, Authentication a, RedirectAttributes ra) {
        try {
            switch (act) {
                case "rebuild" -> { kg.rebuild(id); ra.addFlashAttribute("ok", "처음부터 다시 만듭니다. 이 자료에서 나온 관계는 지우고 새로 뽑습니다."); }
                case "stop" -> { kg.stop(id); ra.addFlashAttribute("ok", "멈췄습니다. 지금까지 뽑은 관계는 남아 있습니다."); }
                case "approve", "reject" -> ra.addFlashAttribute("ok", "검토 대기 " + kg.reviewAll(id, act, a.getName()) + "건을 " + (act.equals("approve") ? "승인" : "반려") + "했습니다.");
                default -> { return "redirect:/kb/graph"; }
            }
            audit.log(a.getName(), "KG_DOC_" + act.toUpperCase(), String.valueOf(id), null);
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/graph" + (act.equals("approve") || act.equals("reject") ? "?doc=" + id : "");
    }

    @PostMapping("/kb/graph/edges/{id:\\d+}")
    @PreAuthorize(EDITORS)
    String edgeAct(@PathVariable long id, @RequestParam String act, @RequestParam(required = false) Long doc, @RequestParam(defaultValue = "") String q,
                   Authentication a, RedirectAttributes ra) {
        if (act.equals("approve") || act.equals("reject")) {
            kg.review(id, act, a.getName());
            audit.log(a.getName(), act.equals("approve") ? "KG_EDGE_APPROVE" : "KG_EDGE_REJECT", String.valueOf(id), null);
        }
        if (doc != null) ra.addAttribute("doc", doc);
        if (!q.isBlank()) ra.addAttribute("q", q);
        return "redirect:/kb/graph";
    }
}
