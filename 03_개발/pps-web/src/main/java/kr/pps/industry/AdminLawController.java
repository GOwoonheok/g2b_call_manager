package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/** 법제처 연계 설정 화면(ADMIN). 인증값(OC)은 쓰기 전용이며 저장 후 다시 보이지 않는다. */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminLawController {
    private final LawSettingsService cfg;
    private final LawGateway law;
    private final AuditService audit;

    public AdminLawController(LawSettingsService cfg, LawGateway law, AuditService audit) {
        this.cfg = cfg; this.law = law; this.audit = audit;
    }

    @GetMapping("/admin/law")
    String page(Model m) {
        m.addAttribute("v", cfg.view());
        m.addAttribute("e", cfg.effective());
        m.addAttribute("st", law.status());
        m.addAttribute("keyOk", cfg.keyStorageAvailable());
        m.addAttribute("calls", law.recentCalls());
        return "admin-law";
    }

    @PostMapping("/admin/law")
    String save(@RequestParam(defaultValue = "false") boolean enabled, @RequestParam String baseUrl, @RequestParam(required = false) String oc,
                @RequestParam(defaultValue = "false") boolean clearOc, @RequestParam(defaultValue = "300") int dailyCap,
                @RequestParam(defaultValue = "20") int timeoutSec, Authentication a, RedirectAttributes ra) {
        try {
            cfg.save(a.getName(), enabled, baseUrl, oc, clearOc, dailyCap, timeoutSec);
            ra.addFlashAttribute("ok", "법제처 연계 설정을 저장했습니다. '연결 시험'으로 확인하세요.");
        } catch (LawSettingsService.SettingException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/law";
    }

    @PostMapping("/admin/law/test")
    String test(Authentication a, RedirectAttributes ra) {
        Map<String, Object> r = law.connectionTest(a.getName());
        ra.addFlashAttribute(Boolean.TRUE.equals(r.get("ok")) ? "ok" : "error", String.valueOf(r.get("message")));
        if (r.get("shape") != null && !String.valueOf(r.get("shape")).isBlank()) ra.addFlashAttribute("shape", r.get("shape"));
        audit.log(a.getName(), "LAW_TEST", "LAWCFG", Boolean.TRUE.equals(r.get("ok")) ? "OK" : "실패");
        return "redirect:/admin/law";
    }
}
