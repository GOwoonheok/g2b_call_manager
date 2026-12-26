package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;

/** 법령 탐지 작업 화면: 요약 → 후보 큐 → 상세(법령·유사 업종·AI 제안) → 요청서 등록·보류·반려. */
@Controller
@PreAuthorize("hasAnyRole('REVIEWER','APPROVER','AUDITOR','ADMIN')")
public class DetectController {
    private final DetectionService det;
    private final KeywordPromptService cfg;
    private final LlmClient llm;

    public DetectController(DetectionService det, KeywordPromptService cfg, LlmClient llm) {
        this.det = det; this.cfg = cfg; this.llm = llm;
    }

    @GetMapping("/detect")
    String list(@RequestParam(required = false) String status, @RequestParam(required = false) String q, Model m) {
        var laws = det.laws(15);
        m.addAttribute("counts", det.counts());
        m.addAttribute("rows", det.list(status, q, 200));
        m.addAttribute("laws", laws);
        m.addAttribute("summary", det.summary(laws));
        m.addAttribute("status", status == null ? "" : status);
        m.addAttribute("q", q == null ? "" : q);
        m.addAttribute("minScore", det.minScore());
        m.addAttribute("aiOn", llm.enabled());
        m.addAttribute("profile", llm.profileName());
        return "detect";
    }

    @GetMapping("/detect/{id:\\d+}")
    String item(@PathVariable long id, Model m) {
        var c = det.candidate(id);
        if (c == null) return "redirect:/detect";
        m.addAttribute("c", c);
        m.addAttribute("matched", det.parse((String) c.get("matched_json")));
        m.addAttribute("phrases", det.parse((String) c.get("phrases_json")));
        m.addAttribute("ai", det.parse((String) c.get("ai_json")));
        m.addAttribute("text", det.unitText(c));
        m.addAttribute("label", det.label((String) c.get("ai_status"), (String) c.get("ai_json")));
        m.addAttribute("affected", det.affectedIndustries((String) c.get("law_name"), (String) c.get("mst"), 20));
        m.addAttribute("classes", det.classifications());
        m.addAttribute("aiOn", llm.enabled());
        return "detect-item";
    }

    @PostMapping("/detect/scan")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String scan(Authentication a, RedirectAttributes ra) {
        int n = det.scanPending(a.getName());
        ra.addFlashAttribute("ok", "아직 탐지하지 않은 법령을 훑어 후보 " + n + "건을 만들었습니다.");
        return "redirect:/detect";
    }

    @PostMapping("/detect/ai-batch")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String aiBatch(Authentication a, RedirectAttributes ra) {
        int n = det.aiBatch(a.getName(), 30);
        ra.addFlashAttribute("ok", n == 0 ? "AI 판단을 기다리는 후보가 없습니다." : n + "건을 AI 판단 대기열에 넣었습니다(백그라운드, 건당 수십 초). 잠시 뒤 새로고침하세요.");
        return "redirect:/detect";
    }

    @PostMapping("/detect/{id:\\d+}/ai")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String ai(@PathVariable long id, Authentication a, RedirectAttributes ra) {
        det.judgeNow(a.getName(), id);
        ra.addFlashAttribute("ok", "AI 판단을 다시 실행했습니다.");
        return "redirect:/detect/" + id;
    }

    @PostMapping("/detect/{id:\\d+}/register")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String register(@PathVariable long id, @RequestParam String name, @RequestParam String classification, @RequestParam(required = false) String reason,
                    Authentication a, RedirectAttributes ra) {
        try {
            long cr = det.register(a.getName(), id, name, classification, reason);
            ra.addFlashAttribute("ok", "변경 요청서 #" + cr + "(초안)을 만들었습니다. 업종코드를 확인하고 제출하세요.");
            return "redirect:/requests/" + cr;
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/detect/" + id;
        }
    }

    @PostMapping("/detect/{id:\\d+}/decide")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String decide(@PathVariable long id, @RequestParam String status, @RequestParam(required = false) String note, Authentication a, RedirectAttributes ra) {
        try {
            det.decide(a.getName(), id, status, note);
            ra.addFlashAttribute("ok", "처리했습니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/detect/" + id;
        }
        return "redirect:/detect";
    }

    // ---- 법령 본문 붙여넣기 ----
    @GetMapping("/detect/ingest")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String ingestForm() { return "detect-ingest"; }

    @PostMapping("/detect/ingest")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String ingest(@RequestParam String name, @RequestParam(required = false) String kind, @RequestParam(required = false) String amendment,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effective, @RequestParam String body,
                  Authentication a, RedirectAttributes ra) {
        try {
            String mst = det.ingest(a.getName(), name, kind, amendment, effective, body);
            int n = det.scan(a.getName(), mst);
            ra.addFlashAttribute("ok", "법령을 저장하고 탐지했습니다. 후보 " + n + "건. AI 판단은 '대기 중 AI 판단'으로 실행하세요.");
            return "redirect:/detect";
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/detect/ingest";
        }
    }

    // ---- 키워드 · 프롬프트 관리 ----
    @GetMapping("/admin/keywords")
    String keywords(Model m) {
        m.addAttribute("rows", cfg.keywords());
        m.addAttribute("minScore", det.minScore());
        return "admin-keywords";
    }

    @PostMapping("/admin/keywords")
    @PreAuthorize("hasRole('ADMIN')")
    String addKw(@RequestParam String term, @RequestParam String category, @RequestParam(defaultValue = "1") int weight, @RequestParam(required = false) String note,
                 Authentication a, RedirectAttributes ra) {
        try { cfg.addKeyword(a.getName(), term, category, weight, note); ra.addFlashAttribute("ok", "키워드를 추가했습니다."); }
        catch (KeywordPromptService.ConfigException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/keywords";
    }

    @PostMapping("/admin/keywords/{id:\\d+}/toggle")
    @PreAuthorize("hasRole('ADMIN')")
    String toggleKw(@PathVariable long id, Authentication a) { cfg.toggleKeyword(a.getName(), id); return "redirect:/admin/keywords"; }

    @PostMapping("/admin/keywords/{id:\\d+}/weight")
    @PreAuthorize("hasRole('ADMIN')")
    String weightKw(@PathVariable long id, @RequestParam int weight, Authentication a, RedirectAttributes ra) {
        try { cfg.updateWeight(a.getName(), id, weight); } catch (KeywordPromptService.ConfigException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/keywords";
    }

    @PostMapping("/admin/keywords/{id:\\d+}/delete")
    @PreAuthorize("hasRole('ADMIN')")
    String delKw(@PathVariable long id, Authentication a) { cfg.deleteKeyword(a.getName(), id); return "redirect:/admin/keywords"; }

    @GetMapping("/admin/prompts")
    String prompts(@RequestParam(defaultValue = "law-industry-review") String name, Model m) {
        if (!KeywordPromptService.NAMES.contains(name)) name = KeywordPromptService.PROMPT_NAME;
        m.addAttribute("name", name); m.addAttribute("names", KeywordPromptService.NAMES);
        m.addAttribute("rows", cfg.prompts(name));
        m.addAttribute("active", cfg.activePrompt(name));
        return "admin-prompts";
    }

    @PostMapping("/admin/prompts")
    @PreAuthorize("hasRole('ADMIN')")
    String newPrompt(@RequestParam(defaultValue = "law-industry-review") String name, @RequestParam String body, @RequestParam(required = false) String note, @RequestParam(defaultValue = "false") boolean activate,
                     Authentication a, RedirectAttributes ra) {
        try {
            int v = cfg.newVersion(a.getName(), name, body, note);
            if (activate) cfg.activate(a.getName(), name, v);
            ra.addFlashAttribute("ok", "지침 v" + v + " 을 저장했습니다." + (activate ? " (활성)" : " 전환하려면 '이 버전으로 전환'을 누르세요."));
        } catch (KeywordPromptService.ConfigException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/prompts?name=" + name;
    }

    @PostMapping("/admin/prompts/{v:\\d+}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    String actPrompt(@PathVariable int v, @RequestParam(defaultValue = "law-industry-review") String name, Authentication a, RedirectAttributes ra) {
        try { cfg.activate(a.getName(), name, v); ra.addFlashAttribute("ok", "지침 v" + v + " 로 전환했습니다. 이후 AI 판단부터 적용됩니다."); }
        catch (KeywordPromptService.ConfigException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/prompts?name=" + name;
    }
}
