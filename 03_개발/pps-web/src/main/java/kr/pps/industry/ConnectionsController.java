package kr.pps.industry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** 플랫폼 공용 연계 설정: 법제처·LLM·기관특화 검색 서비스의 상태를 한 화면에서 본다. 값 자체는 각 설정 화면에서 바꾼다. */
@Controller
public class ConnectionsController {
    private final LawGateway law;
    private final LawRelayService relay;
    private final LlmClient llm;
    private final AuditService audit;
    private final String agencyBase;
    private final AgencyClient agency;

    public ConnectionsController(LawGateway law, LawRelayService relay, LlmClient llm, AuditService audit, AgencyClient agency,
                                 @Value("${PPS_AGENCY_BASE:}") String agencyBase) {
        this.law = law; this.relay = relay; this.llm = llm; this.audit = audit; this.agency = agency;
        this.agencyBase = agencyBase == null ? "" : agencyBase.trim().replaceAll("/+$", "");
    }

    @GetMapping("/admin/connections")
    @PreAuthorize("hasRole('ADMIN')")
    String page(Model m) {
        m.addAttribute("law", law.status());
        m.addAttribute("relayOn", relay.enabled());
        m.addAttribute("aiOn", llm.enabled());
        m.addAttribute("profile", llm.profileName());
        m.addAttribute("agencySet", !agencyBase.isEmpty());
        m.addAttribute("agencyToken", agency.tokenReady());
        if (agency.configured()) { try { m.addAttribute("agencyHealth", agency.health()); } catch (AgencyClient.AgencyException e) { m.addAttribute("agencyError", e.getMessage()); } }
        m.addAttribute("agencyBase", agencyBase);
        return "admin-connections";
    }

    /** 기관특화 검색 서비스의 /health 를 한 번 부른다(GET, 3초 제한). 본문은 화면에 옮기지 않는다. */
    @PostMapping("/admin/connections/agency-test")
    @PreAuthorize("hasRole('ADMIN')")
    String agencyTest(org.springframework.security.core.Authentication a, RedirectAttributes ra) {
        if (agencyBase.isEmpty()) { ra.addFlashAttribute("error", "기관특화 검색 서비스 주소(PPS_AGENCY_BASE)가 설정되지 않았습니다."); return "redirect:/admin/connections"; }
        try {
            HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            HttpResponse<Void> r = c.send(HttpRequest.newBuilder(URI.create(agencyBase + "/health")).timeout(Duration.ofSeconds(3)).GET().build(), HttpResponse.BodyHandlers.discarding());
            audit.log(a.getName(), "AGENCY_TEST", "health", String.valueOf(r.statusCode()));
            if (r.statusCode() == 200) ra.addFlashAttribute("ok", "기관특화 검색 서비스가 응답했습니다(200).");
            else ra.addFlashAttribute("error", "기관특화 검색 서비스가 " + r.statusCode() + " 로 응답했습니다.");
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            ra.addFlashAttribute("error", "기관특화 검색 서비스에 연결할 수 없습니다. 주소와 서비스 실행 여부를 확인하세요.");
        }
        return "redirect:/admin/connections";
    }
}
