package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Map;

/**
 * 법령조회. 법제처 국가법령정보 API 로 현행 법령과 행정규칙을 찾고 조문을 본다.
 * 브라우저는 법제처를 직접 부르지 않고 이 서버만 부른다. 호출마다 하루 상한을 검사하고 기록한다(검색어·본문은 기록하지 않음).
 */
@Controller
@PreAuthorize("@gate.read()")
public class LawController {
    private final LawGateway law;
    private final AuditService audit;

    public LawController(LawGateway law, AuditService audit) {
        this.law = law;
        this.audit = audit;
    }

    @GetMapping("/laws")
    String laws(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "law") String target,
                @RequestParam(defaultValue = "1") int page, Model m, Authentication auth) {
        String kw = keyword == null ? "" : keyword.strip();
        String tg = "admrul".equals(target) ? "admrul" : "law";
        m.addAttribute("st", law.status());
        m.addAttribute("ready", law.lookupReady());
        m.addAttribute("keyword", kw);
        m.addAttribute("target", tg);
        m.addAttribute("selftest", law.selfTest());
        m.addAttribute("calls", law.recentCalls());
        m.addAttribute("remaining", law.remainingCalls());
        if (!kw.isEmpty()) {
            if (kw.length() > 100) kw = kw.substring(0, 100);
            Map<String, Object> res = law.lookup(auth.getName(), tg, kw, page);
            m.addAttribute("res", res);
            long total = ((Number) res.get("total")).longValue();
            m.addAttribute("pages", Math.max(1, (total + 49) / 50));
            m.addAttribute("page", res.get("page"));
            audit.log(auth.getName(), "LAW_SEARCH", tg, kw.length() + "자 · " + ((List<?>) res.get("items")).size() + "건");
        } else {
            m.addAttribute("recent", law.recentVersions(15));
        }
        return "laws";
    }

    @GetMapping("/laws/{mst:[A-Za-z0-9]{1,20}}")
    String lawDetail(@PathVariable String mst, @RequestParam(required = false) String key, @RequestParam(required = false) String q,
                     Model m, Authentication auth) {
        if (law.version(mst) == null) return "redirect:/laws";
        String loadError = law.ensureUnits(auth.getName(), mst);       // 처음 여는 법령이면 조문을 가져와 저장한다
        Map<String, Object> v = law.version(mst);
        List<Map<String, Object>> units = law.unitsMatching(mst, q);
        Map<String, Object> u = key != null ? law.unit(mst, key) : (units.isEmpty() ? null : law.unit(mst, String.valueOf(units.get(0).get("unit_key"))));
        m.addAttribute("v", v);
        m.addAttribute("units", units);
        m.addAttribute("u", u);
        m.addAttribute("q", q == null ? "" : q.strip());
        m.addAttribute("loadError", loadError);
        m.addAttribute("ready", law.lookupReady());
        return "law";
    }

    /** 행정규칙 한 건. 저장하지 않고 법제처에서 바로 가져와 보여 준다. */
    @GetMapping("/laws/rule/{id:\\d+}")
    String rule(@PathVariable String id, Model m, Authentication auth, RedirectAttributes ra) {
        try {
            m.addAttribute("r", law.rule(auth.getName(), id));
            audit.log(auth.getName(), "LAW_RULE_VIEW", id, null);
            return "law-rule";
        } catch (LawGateway.LawException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/laws?target=admrul";
        }
    }

    /** 조문을 법제처에서 다시 가져온다(개정 반영). */
    @PostMapping("/laws/{mst:[A-Za-z0-9]{1,20}}/load")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String load(@PathVariable String mst, Authentication auth, RedirectAttributes ra) {
        try {
            int n = law.loadUnits(auth.getName(), mst);
            ra.addFlashAttribute("ok", "조문 " + n + "개를 다시 가져왔습니다.");
            audit.log(auth.getName(), "LAW_LOAD", "MST-" + mst, n + "개");
        } catch (LawGateway.LawException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/laws/" + mst;
    }
}
