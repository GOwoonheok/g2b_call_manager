package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/** LLM 연결 설정 관리자 화면(ADMIN). 키는 쓰기 전용이며 화면에 다시 나오지 않는다. */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminLlmController {
    private final LlmProfileService profiles;
    private final LlmClient llm;

    public AdminLlmController(LlmProfileService profiles, LlmClient llm) {
        this.profiles = profiles;
        this.llm = llm;
    }

    @GetMapping("/admin/llm")
    String page(@RequestParam(required = false) Long edit, Model m) {
        m.addAttribute("rows", profiles.list());
        m.addAttribute("keyOk", profiles.keyStorageAvailable());
        m.addAttribute("globalOn", profiles.globalEnabled());
        Map<String, Object> f = edit == null ? null : profiles.view(edit);
        m.addAttribute("f", f);
        m.addAttribute("editing", f != null);
        return "admin-llm";
    }

    @PostMapping("/admin/llm")
    String save(@RequestParam(required = false) Long id, @RequestParam String name, @RequestParam String kind, @RequestParam String baseUrl,
                @RequestParam String model, @RequestParam(required = false) String apiKey, @RequestParam(defaultValue = "false") boolean clearKey,
                @RequestParam(defaultValue = "on") String jsonMode, @RequestParam(required = false) String extraJson,
                @RequestParam(defaultValue = "120") int timeoutSec, @RequestParam(defaultValue = "700") int maxTokens,
                @RequestParam(defaultValue = "false") boolean approved, @RequestParam(required = false) String approvalNote,
                Authentication auth, RedirectAttributes ra) {
        try {
            long pid = profiles.save(auth.getName(), id, name, kind, baseUrl, model, apiKey, clearKey, jsonMode, extraJson,
                    timeoutSec, maxTokens, approved, approvalNote);
            ra.addFlashAttribute("ok", "프로필을 저장했습니다. 활성으로 쓰려면 '이 프로필로 전환'을 누르세요.");
            return "redirect:/admin/llm";
        } catch (LlmProfileService.ProfileException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return id == null ? "redirect:/admin/llm" : "redirect:/admin/llm?edit=" + id;
        }
    }

    @PostMapping("/admin/llm/{id}/activate")
    String activate(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        try {
            profiles.activate(auth.getName(), id);
            ra.addFlashAttribute("ok", "활성 프로필을 전환했습니다(감사 로그에 기록됨). 평가 세트가 있다면 다시 돌려 확인하세요.");
        } catch (LlmProfileService.ProfileException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/llm";
    }

    @PostMapping("/admin/llm/{id}/test")
    String test(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        LlmProfileService.Profile p = profiles.get(id);
        if (p == null) {
            ra.addFlashAttribute("error", "프로필을 찾을 수 없습니다.");
        } else if (p.kind().equals("GOV") && !p.approved()) {
            ra.addFlashAttribute("error", "데이터 반출 심사 확인 전에는 범정부 LLM 연결 시험도 하지 않습니다.");
        } else {
            Map<String, Object> r = llm.test(auth.getName(), p);
            ra.addFlashAttribute(Boolean.TRUE.equals(r.get("ok")) ? "ok" : "error", "[" + p.name() + "] " + r.get("message")
                    + (r.get("models") != null && !String.valueOf(r.get("models")).isBlank() ? " · 서버 모델: " + r.get("models") : ""));
        }
        return "redirect:/admin/llm";
    }

    @PostMapping("/admin/llm/{id}/delete")
    String delete(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        try {
            profiles.delete(auth.getName(), id);
            ra.addFlashAttribute("ok", "삭제했습니다.");
        } catch (LlmProfileService.ProfileException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/llm";
    }
}
