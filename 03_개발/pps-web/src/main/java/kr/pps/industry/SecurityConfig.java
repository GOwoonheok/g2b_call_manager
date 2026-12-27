package kr.pps.industry;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

import java.util.List;
import java.util.Map;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain chain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a
                        .requestMatchers("/admin/login").permitAll()
                        .requestMatchers("/admin/**", "/account/**").authenticated()
                        // 그 밖의 화면은 로그인 없이 연다. 바꾸는 기능은 각 컨트롤러의 @PreAuthorize 가 막고, 그때 로그인 화면으로 보낸다.
                        .anyRequest().permitAll())
                .addFilterAfter(new Gate.PrincipalFilter(), org.springframework.security.web.authentication.AnonymousAuthenticationFilter.class)
                .formLogin(f -> f.loginPage("/login").defaultSuccessUrl("/", false).permitAll())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> {
                    String p = req.getRequestURI().substring(req.getContextPath().length());
                    if (!p.startsWith("/admin")) { res.sendRedirect(req.getContextPath() + "/login"); return; }
                    // 관리자 화면: 로그인 뒤 원래 가려던 화면으로 돌아가도록 주소를 넘긴다(GET 만. 값은 AccountController.safeNext 가 다시 검사한다).
                    boolean back = "GET".equals(req.getMethod()) && p.matches("/admin/[A-Za-z0-9/_-]*") && !p.equals("/admin/login");
                    res.sendRedirect(req.getContextPath() + "/admin/login" + (back ? "?next=" + java.net.URLEncoder.encode(p, java.nio.charset.StandardCharsets.UTF_8) : ""));
                }))
                .logout(l -> l.logoutSuccessUrl("/"))
                .headers(h -> h
                        // HSTS 는 보내지 않는다: 호스트 단위라 포트를 가리지 않는데, 같은 호스트의 다른 포트에 평문 서비스가 있다(통합 입구 7443, 평가공정성 쪽 규칙과 같음).
                        .httpStrictTransportSecurity(s -> s.disable())
                        .contentSecurityPolicy(c -> c.policyDirectives(
                                "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; "
                                        + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'"))
                        .referrerPolicy(r -> r.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN)));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    UserDetailsService users(JdbcTemplate jdbc, AuditService audit) {
        return username -> {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "select username, password_hash, role, enabled from app_user where username = ?", username);
            if (rows.isEmpty()) throw new UsernameNotFoundException("not found");
            Map<String, Object> r = rows.get(0);
            return User.withUsername((String) r.get("username"))
                    .password((String) r.get("password_hash"))
                    // 업종DB 관리자는 로그인하지 않은 사람이 할 수 있는 일(민원·상담·게시판)도 그대로 한다.
                    .roles("MANAGER".equals(r.get("role")) ? new String[]{"MANAGER", "REVIEWER", "APPROVER", "AGENT"} : new String[]{(String) r.get("role")})
                    .disabled(!(Boolean) r.get("enabled"))
                    .accountLocked(audit.locked(username))
                    .build();
        };
    }
}
