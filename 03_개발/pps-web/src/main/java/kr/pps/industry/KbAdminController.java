package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.*;

/** 관리자: 기관특화 검색 서비스의 처리 설정과 기관 설정. 검색 서비스의 시스템 관리자 권한으로 부른다. */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class KbAdminController {
    private final AgencyClient agency;
    private final AuditService audit;

    public KbAdminController(AgencyClient agency, AuditService audit) { this.agency = agency; this.audit = audit; }

    private String orgQ() { return "?org_code=" + agency.org(); }

    @GetMapping("/admin/kb/settings")
    String settings(Authentication a, Model m) {
        m.addAttribute("configured", agency.configured());
        if (agency.configured()) try { m.addAttribute("r", agency.sysGet(a.getName(), "/settings/processing" + orgQ())); }
        catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "admin-kb-settings";
    }

    private static int num(Map<String, String> p, String k) {
        try { return Integer.parseInt(p.getOrDefault(k, "").trim()); } catch (NumberFormatException e) { throw new IllegalArgumentException(k); }
    }

    @PostMapping("/admin/kb/settings")
    String saveSettings(@RequestParam Map<String, String> p, Authentication a, RedirectAttributes ra) {
        try {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("window_start", p.getOrDefault("window_start", "")); s.put("window_end", p.getOrDefault("window_end", ""));
            s.put("night_threads", num(p, "night_threads")); s.put("day_threads", num(p, "day_threads"));
            s.put("now_enabled", "on".equals(p.get("now_enabled")));
            s.put("now_roles", "on".equals(p.get("now_agency_admin")) ? List.of("admin", "agency_admin") : List.of("admin"));
            s.put("now_max_file_mb", num(p, "now_max_file_mb")); s.put("now_max_chunks", num(p, "now_max_chunks")); s.put("now_daily_limit", num(p, "now_daily_limit"));
            s.put("log_retention_days", num(p, "log_retention_days")); s.put("agent_download_enabled", "on".equals(p.get("agent_download_enabled")));
            Map<String, Object> body = new LinkedHashMap<>(); body.put("settings", s); body.put("version", num(p, "version"));
            Map<String, Object> r = agency.sysJson(a.getName(), "PUT", "/settings/processing" + orgQ(), body);
            audit.log(a.getName(), "KB_SETTINGS_SAVE", null, s.get("window_start") + "~" + s.get("window_end"));
            Object n = r.get("notice");
            ra.addFlashAttribute("ok", "처리 설정을 저장했습니다." + (n instanceof Map<?, ?> nm && nm.get("message") != null ? " " + nm.get("message") : ""));
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", "숫자 칸을 확인하세요."); }
        catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/kb/settings";
    }

    @GetMapping("/admin/kb/orgs")
    String orgs(Authentication a, Model m) {
        m.addAttribute("configured", agency.configured()); m.addAttribute("items", List.of()); m.addAttribute("mine", agency.org());
        if (agency.configured()) try { m.addAttribute("items", agency.sysGet(a.getName(), "/orgs").getOrDefault("items", List.of())); }
        catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "admin-kb-orgs";
    }

    private static List<String> phones(String s) {
        List<String> l = new ArrayList<>();
        if (s != null) for (String x : s.split("[,\\s]+")) if (!x.isBlank()) l.add(x.trim());
        return l;
    }

    private static String checkPhones(List<String> l) {
        for (String x : l) if (!x.matches("[0-9-]+") || x.replace("-", "").length() < 7) return "공개 전화번호는 숫자와 '-'로 7자리 이상 적어 주세요.";
        return null;
    }

    private static Map<String, Object> orgBody(Map<String, String> p, boolean create) {
        Map<String, Object> b = new LinkedHashMap<>();
        if (create) b.put("org_code", p.getOrDefault("org_code", "").trim());
        b.put("org_name", p.getOrDefault("org_name", "").trim());
        b.put("kind_a_label", p.getOrDefault("kind_a_label", "").trim()); b.put("kind_a_desc", p.getOrDefault("kind_a_desc", "").trim());
        b.put("kind_b_label", p.getOrDefault("kind_b_label", "").trim()); b.put("kind_b_desc", p.getOrDefault("kind_b_desc", "").trim());
        b.put("public_phones", phones(p.get("public_phones")));
        b.put("enabled", "on".equals(p.get("enabled")));
        return b;
    }

    @PostMapping("/admin/kb/orgs")
    String createOrg(@RequestParam Map<String, String> p, Authentication a, RedirectAttributes ra) {
        Map<String, Object> b = orgBody(p, true);
        String err = checkPhones(phones(p.get("public_phones")));
        if (err == null && !String.valueOf(b.get("org_code")).matches("[0-9]{1,20}")) err = "기관 코드는 숫자로만 1~20자로 적어 주세요.";
        if (err != null) { ra.addFlashAttribute("error", err); return "redirect:/admin/kb/orgs"; }
        try {
            agency.sysJson(a.getName(), "POST", "/orgs", b);
            audit.log(a.getName(), "KB_ORG_CREATE", String.valueOf(b.get("org_code")), String.valueOf(b.get("org_name")));
            ra.addFlashAttribute("ok", "기관을 추가했습니다.");
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/kb/orgs";
    }

    @PostMapping("/admin/kb/orgs/{code:[0-9]{1,20}}")
    String updateOrg(@PathVariable String code, @RequestParam Map<String, String> p, Authentication a, RedirectAttributes ra) {
        Map<String, Object> b = orgBody(p, false);
        String err = checkPhones(phones(p.get("public_phones")));
        if (err == null && code.equals(agency.org()) && !Boolean.TRUE.equals(b.get("enabled")))
            err = "이 플랫폼이 쓰는 기관(" + code + ")은 사용 중지할 수 없습니다. 중지하면 지식관리와 상담 질문이 모두 막힙니다.";
        if (err != null) { ra.addFlashAttribute("error", err); return "redirect:/admin/kb/orgs"; }
        try {
            agency.sysJson(a.getName(), "PATCH", "/orgs/" + code, b);
            audit.log(a.getName(), "KB_ORG_UPDATE", code, Boolean.TRUE.equals(b.get("enabled")) ? "사용" : "중지");
            ra.addFlashAttribute("ok", "기관 정보를 저장했습니다. 전화번호 변경은 다음 처리부터 적용됩니다.");
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/admin/kb/orgs";
    }
}
