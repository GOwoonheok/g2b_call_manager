package kr.pps.industry;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.Principal;
import java.util.Set;

/**
 * 로그인 없이 보는 화면을 위한 규칙.
 * 조회(GET)는 누구나, 바꾸는 요청은 업무 역할만. 클래스에 {@code @PreAuthorize("@gate.read()")} 로 건다.
 */
@Component("gate")
public class Gate {
    public static final String ANON = "anonymousUser";
    private static final Set<String> STAFF = Set.of("ROLE_REVIEWER", "ROLE_APPROVER", "ROLE_AUDITOR", "ROLE_ADMIN");

    public boolean read() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes s && "GET".equals(s.getRequest().getMethod())) return true;
        return staff(SecurityContextHolder.getContext().getAuthentication());
    }

    public static boolean staff(Authentication a) {
        return a != null && a.getAuthorities().stream().anyMatch(g -> STAFF.contains(g.getAuthority()));
    }

    public static boolean anonymous(Authentication a) { return a == null || ANON.equals(a.getName()); }

    public static final String NAME_ATTR = "actorName";
    public static final String SUFFIX = "(비로그인)";
    private static final java.util.List<org.springframework.security.core.GrantedAuthority> OPEN_ROLES =
            org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_REVIEWER", "ROLE_APPROVER", "ROLE_AGENT");

    /** 업종 DB 를 바꾸는 주소. 로그인한 업종DB 관리자(MANAGER)·관리자만 쓴다(사용자 결정 2026-12-26). 조회는 누구나. */
    static final java.util.regex.Pattern MANAGED = java.util.regex.Pattern.compile("/(industries|requests|report|work|detect|laws)(/.*)?");

    public static boolean guest(Authentication a) { return a == null || a instanceof org.springframework.security.authentication.AnonymousAuthenticationToken; }

    /**
     * 로그인 없이 쓰는 플랫폼(사용자 결정 2026-12-25): 로그인하지 않은 요청에 업무 역할을 준다. 관리자·감사·업종DB 관리자 역할은 주지 않는다.
     * 처리 기록(누가 했는지, 2인 승인)을 위해 내용을 바꾸는 요청 전에 처리자 이름을 한 번 받는다(비밀번호 없음, 세션에 보관).
     */
    public static class PrincipalFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
            Authentication cur = SecurityContextHolder.getContext().getAuthentication();
            if (!guest(cur)) { chain.doFilter(req, res); return; }
            var session = req.getSession(false);
            Object n = session == null ? null : session.getAttribute(NAME_ATTR);
            String path = req.getRequestURI().substring(req.getContextPath().length());
            boolean write = !"GET".equals(req.getMethod()) && !"HEAD".equals(req.getMethod()) && !"OPTIONS".equals(req.getMethod());
            if (write && MANAGED.matcher(path).matches()) { res.sendRedirect(req.getContextPath() + "/login?manager"); return; }
            if (write && n == null && !path.equals("/who") && !path.equals("/login") && !path.equals("/logout") && !path.startsWith("/admin") && !path.startsWith("/consult/a") && !path.equals("/kb/search-test") && !path.equals("/qna/prefill")) {
                req.getSession(true).setAttribute("whoBack", backOf(req));
                res.sendRedirect(req.getContextPath() + "/who?need");
                return;
            }
            final Authentication auth = new org.springframework.security.authentication.AnonymousAuthenticationToken("pps-open", n == null ? ANON : n + SUFFIX, OPEN_ROLES);
            var ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(auth);
            SecurityContextHolder.setContext(ctx);
            chain.doFilter(new HttpServletRequestWrapper(req) {
                @Override public Principal getUserPrincipal() { return auth; }
            }, res);
        }

        /** 같은 사이트의 직전 화면만 돌아갈 곳으로 쓴다. */
        static String backOf(HttpServletRequest req) {
            String ref = req.getHeader("Referer"), base = req.getContextPath();
            if (ref == null) return "/";
            try {
                java.net.URI u = java.net.URI.create(ref);
                String p = u.getRawPath();
                if (u.getHost() == null || !u.getHost().equalsIgnoreCase(req.getServerName()) || p == null || !p.startsWith(base + "/")) return "/";
                return p.substring(base.length()) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
            } catch (Exception e) { return "/"; }
        }
    }
}
