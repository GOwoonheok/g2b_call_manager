package kr.pps.industry;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 관리자 화면 별도 로그인(재인증)과 비밀번호 변경. */
@Controller
public class AccountController {
    static final String ADMIN_AT = "adminAuthAt";
    static final long ADMIN_TTL_MS = 30 * 60 * 1000L;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder enc;
    private final AuditService audit;

    public AccountController(JdbcTemplate jdbc, PasswordEncoder enc, AuditService audit) { this.jdbc = jdbc; this.enc = enc; this.audit = audit; }

    /** /admin/** 는 관리자 로그인(비밀번호 재확인) 후 30분 동안만 열린다. */
    @Component
    public static class AdminGate extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
            String p = req.getRequestURI().substring(req.getContextPath().length());
            if (p.startsWith("/admin") && !p.startsWith("/admin/login")) {
                HttpSession s = req.getSession(false);
                Object at = s == null ? null : s.getAttribute(ADMIN_AT);
                if (req.getUserPrincipal() != null && req.isUserInRole("ADMIN") && (at == null || System.currentTimeMillis() - (Long) at > ADMIN_TTL_MS)) {
                    res.sendRedirect(req.getContextPath() + "/admin/login?next=" + java.net.URLEncoder.encode(p, java.nio.charset.StandardCharsets.UTF_8));
                    return;
                }
            }
            chain.doFilter(req, res);
        }
    }

    @GetMapping("/admin/login")
    String adminLogin(@RequestParam(required = false) String next, org.springframework.ui.Model m) {
        m.addAttribute("next", safeNext(next));
        return "admin-login";
    }

    private static String safeNext(String n) { return n != null && n.matches("/admin/[A-Za-z0-9/_-]*") ? n : "/admin/law"; }

    @PostMapping("/admin/login")
    String adminLoginPost(@RequestParam String username, @RequestParam String password, @RequestParam(required = false) String next,
                          HttpServletRequest req, HttpServletResponse res, RedirectAttributes ra) {
        String u = username.strip();
        List<Map<String, Object>> r = jdbc.queryForList("select password_hash, role, enabled from app_user where username=?", u);
        if (audit.locked(u)) {
            audit.log("-", "ADMIN_LOGIN_LOCKED", u, null);
            ra.addFlashAttribute("error", "로그인 실패가 여러 번 이어져 잠시 잠겼습니다. 15분 뒤에 다시 시도하세요.");
            return "redirect:/admin/login";
        }
        boolean ok = !r.isEmpty() && Boolean.TRUE.equals(r.get(0).get("enabled")) && "ADMIN".equals(r.get(0).get("role")) && enc.matches(password, (String) r.get(0).get("password_hash"));
        audit.log(ok ? u : "-", ok ? "ADMIN_LOGIN_OK" : "ADMIN_LOGIN_FAIL", u, null);
        if (!ok) { ra.addFlashAttribute("error", "아이디 또는 비밀번호가 맞지 않거나 관리자 계정이 아닙니다."); return "redirect:/admin/login"; }
        req.getSession(true); req.changeSessionId();
        var user = org.springframework.security.core.userdetails.User.withUsername(u).password("").roles("ADMIN").build();
        var ctx = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        org.springframework.security.core.context.SecurityContextHolder.setContext(ctx);
        new org.springframework.security.web.context.HttpSessionSecurityContextRepository().saveContext(ctx, req, res);
        req.getSession().setAttribute(ADMIN_AT, System.currentTimeMillis());
        return "redirect:" + safeNext(next);
    }

    @PostMapping("/admin/logout")
    String adminLogout(HttpSession s) { s.removeAttribute(ADMIN_AT); return "redirect:/"; }

    // ---- 비밀번호 변경(본인) ----
    @GetMapping("/account/password")
    String pwForm() { return "account-password"; }

    static String policy(String user, String pw) {
        // BCrypt 는 72바이트까지만 쓴다. 그보다 길면 뒷부분이 무시되므로 받지 않는다(CWE-521).
        if (pw.length() < 10 || pw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) return "새 비밀번호는 10자 이상, 72바이트(영문·숫자 72자) 이하여야 합니다.";
        if (!pw.matches(".*[A-Za-z].*") || !pw.matches(".*[0-9].*")) return "새 비밀번호에는 영문자와 숫자가 모두 있어야 합니다.";
        if (pw.toLowerCase().contains(user.toLowerCase())) return "새 비밀번호에 아이디를 포함할 수 없습니다.";
        return null;
    }

    @PostMapping("/account/password")
    String pwChange(@RequestParam String current, @RequestParam String next, @RequestParam String confirm, Authentication a, RedirectAttributes ra) {
        String hash = jdbc.queryForObject("select password_hash from app_user where username=?", String.class, a.getName());
        String err = !enc.matches(current, hash) ? "현재 비밀번호가 맞지 않습니다." : !next.equals(confirm) ? "새 비밀번호와 확인 값이 다릅니다."
                : enc.matches(next, hash) ? "현재와 다른 비밀번호를 쓰세요." : policy(a.getName(), next);
        if (err != null) { audit.log(a.getName(), "PW_CHANGE_FAIL", a.getName(), null); ra.addFlashAttribute("error", err); return "redirect:/account/password"; }
        jdbc.update("update app_user set password_hash=? where username=?", enc.encode(next), a.getName());
        audit.log(a.getName(), "PW_CHANGE", a.getName(), null);
        ra.addFlashAttribute("ok", "비밀번호를 바꿨습니다. 다음 로그인부터 새 비밀번호를 쓰세요.");
        return "redirect:/account/password";
    }

    // ---- 관리자: 사용자 관리(비밀번호 초기화·사용 중지) ----
    @GetMapping("/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    String users(org.springframework.ui.Model m) {
        m.addAttribute("users", jdbc.queryForList("select username, display_name, role, enabled from app_user order by (role='MANAGER') desc, (role='ADMIN') desc, username"));
        m.addAttribute("roles", ROLES);
        return "admin-users";
    }

    static final java.util.Map<String, String> ROLES = new java.util.LinkedHashMap<>();
    static {
        ROLES.put("MANAGER", "업종DB 관리자 · 업종 신규등록·수정·삭제, 법령 업무함·AI 리포트 처리, 변경 요청");
        ROLES.put("VIEWER", "조회자 · 조회만");
        ROLES.put("REVIEWER", "검토자 · 민원 응답, 게시판 (업종 DB 는 조회만)");
        ROLES.put("APPROVER", "승인자 · 게시판 (업종 DB 는 조회만)");
        ROLES.put("AUDITOR", "감사자 · 감사 로그, AI 엔진 상태 열람");
        ROLES.put("AGENT", "상담사 · 민원 Q&A 응답, 기관 상담 질문, 매뉴얼 찾기");
        ROLES.put("AGENCY_ADMIN", "자료 담당 · 지식 자료 관리, 민원·상담");
        ROLES.put("ADMIN", "관리자 · 전체 + 설정·사용자 관리");
    }

    @PostMapping("/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    String createUser(@RequestParam String username, @RequestParam String displayName, @RequestParam String role, @RequestParam String pw, Authentication a, RedirectAttributes ra) {
        String u = username.trim(), err = policy(u, pw);
        if (!u.matches("[a-z][a-z0-9_.-]{2,29}")) err = "아이디는 영문 소문자로 시작하는 3~30자(소문자·숫자·._-)로 정하세요.";
        else if (!ROLES.containsKey(role)) err = "역할을 고르세요.";
        else if (displayName.isBlank() || displayName.length() > 50) err = "이름을 1~50자로 적으세요.";
        else if (err == null && jdbc.queryForObject("select count(*) from app_user where username=?", Integer.class, u) > 0) err = "이미 있는 아이디입니다.";
        if (err != null) ra.addFlashAttribute("error", err);
        else {
            jdbc.update("insert into app_user(username, display_name, password_hash, role) values (?,?,?,?)", u, displayName.trim(), enc.encode(pw), role);
            audit.log(a.getName(), "USER_CREATE", u, role);
            ra.addFlashAttribute("ok", u + " 계정을 만들었습니다(" + role + "). 첫 로그인 후 비밀번호를 바꾸게 안내하세요.");
        }
        return "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{u}/role")
    @PreAuthorize("hasRole('ADMIN')")
    String role(@PathVariable String u, @RequestParam String role, Authentication a, RedirectAttributes ra) {
        if (u.equals(a.getName())) ra.addFlashAttribute("error", "본인 계정의 역할은 바꿀 수 없습니다.");
        else if (!ROLES.containsKey(role)) ra.addFlashAttribute("error", "역할을 고르세요.");
        else if (jdbc.update("update app_user set role=? where username=?", role, u) == 0) ra.addFlashAttribute("error", "사용자를 찾을 수 없습니다.");
        else { audit.log(a.getName(), "USER_ROLE", u, role); ra.addFlashAttribute("ok", u + " 의 역할을 " + role + " 로 바꿨습니다. 다음 로그인부터 적용됩니다."); }
        return "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{u}/reset")
    @PreAuthorize("hasRole('ADMIN')")
    String reset(@PathVariable String u, @RequestParam String pw, Authentication a, RedirectAttributes ra) {
        String err = policy(u, pw);
        if (err != null) ra.addFlashAttribute("error", err);
        else if (jdbc.update("update app_user set password_hash=? where username=?", enc.encode(pw), u) == 0) ra.addFlashAttribute("error", "사용자를 찾을 수 없습니다.");
        else { audit.log(a.getName(), "PW_RESET", u, null); ra.addFlashAttribute("ok", u + " 의 비밀번호를 초기화했습니다."); }
        return "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{u}/enabled")
    @PreAuthorize("hasRole('ADMIN')")
    String enabled(@PathVariable String u, @RequestParam boolean on, Authentication a, RedirectAttributes ra) {
        if (u.equals(a.getName())) ra.addFlashAttribute("error", "본인 계정은 중지할 수 없습니다.");
        else { jdbc.update("update app_user set enabled=? where username=?", on, u); audit.log(a.getName(), on ? "USER_ENABLE" : "USER_DISABLE", u, null); ra.addFlashAttribute("ok", u + (on ? " 사용 재개" : " 사용 중지")); }
        return "redirect:/admin/users";
    }
}
