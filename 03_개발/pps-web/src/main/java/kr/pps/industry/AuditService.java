package kr.pps.industry;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void log(String actor, String action, String target, String detail) {
        jdbc.update("insert into audit_log(actor, action, target, detail) values (?,?,?,?)", clean(actor, 50), action, target == null ? null : clean(target, 100), detail);
    }

    /** 기록에 넣는 이름: 제어 문자를 빼고 길이를 맞춘다(입력값이 그대로 들어오는 로그인 실패 기록 대비, CWE-117). */
    static String clean(String s, int max) {
        String t = s == null ? "-" : s.replaceAll("\\p{Cntrl}", " ").strip();
        if (t.isEmpty()) t = "-";
        return t.length() > max ? t.substring(0, max) : t;
    }

    public static final int MAX_FAILS = 5;

    /** 로그인 잠금(CWE-307): 마지막 성공·비밀번호 초기화 뒤 15분 안에 5번 틀리면, 5번째 실패로부터 15분 동안 잠근다. */
    public boolean locked(String username) {
        if (username == null || username.isBlank()) return false;
        String u = clean(username, 50);
        Integer n = jdbc.queryForObject("""
                select count(*) from audit_log
                where action in ('LOGIN_FAIL','ADMIN_LOGIN_FAIL') and (actor=? or target=?) and ts > now() - interval '15 minutes'
                  and id > coalesce((select max(id) from audit_log where (actor=? and action in ('LOGIN_OK','ADMIN_LOGIN_OK')) or (target=? and action='PW_RESET')), 0)""",
                Integer.class, u, u, u, u);
        return n != null && n >= MAX_FAILS;
    }

    @EventListener
    void onLogin(AuthenticationSuccessEvent e) {
        log(e.getAuthentication().getName(), "LOGIN_OK", null, null);
    }

    @EventListener
    void onLoginFail(AbstractAuthenticationFailureEvent e) {
        boolean lockedNow = e instanceof org.springframework.security.authentication.event.AuthenticationFailureLockedEvent;
        log(String.valueOf(e.getAuthentication().getName()), lockedNow ? "LOGIN_LOCKED" : "LOGIN_FAIL", null, null);
    }
}
