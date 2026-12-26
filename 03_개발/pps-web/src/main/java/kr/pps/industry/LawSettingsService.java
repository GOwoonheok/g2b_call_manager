package kr.pps.industry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 법제처 연계 설정(관리자 화면에서 입력). 인증값(OC)은 AES-256-GCM 으로 암호화해 저장하고 화면·로그에 내보내지 않는다.
 * 화면 값이 환경 설정보다 우선하며, 화면에서 인증값을 지정하지 않았으면 환경 변수(PPS_LAW_OC)를 쓴다.
 */
@Service
public class LawSettingsService implements ApplicationRunner {
    public static class SettingException extends RuntimeException {
        public SettingException(String m) { super(m); }
    }

    public record Effective(boolean enabled, String baseUrl, String oc, int dailyCap, int timeoutSec, boolean ocFromDb, boolean ocFromEnv) {}

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final SecureRandom rnd = new SecureRandom();
    private final byte[] keyBytes;
    private final boolean envEnabled;
    private final String envBase, envOc;
    private final int envCap, envTimeout;
    private volatile Effective cache;
    private volatile long cacheAt;

    public LawSettingsService(JdbcTemplate jdbc, AuditService audit, @Value("${pps.secret-key:}") String secret,
                              @Value("${pps.law.enabled}") boolean envEnabled, @Value("${pps.law.base-url}") String envBase,
                              @Value("${pps.law.oc}") String envOc, @Value("${pps.law.daily-cap}") int envCap,
                              @Value("${pps.law.timeout-seconds}") int envTimeout) {
        this.jdbc = jdbc; this.audit = audit;
        this.envEnabled = envEnabled; this.envBase = envBase; this.envOc = envOc == null ? "" : envOc; this.envCap = envCap; this.envTimeout = envTimeout;
        byte[] k = null;
        if (secret != null && secret.length() >= 16) {
            try { k = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)); } catch (Exception ignore) { }
        }
        this.keyBytes = k;
    }

    public boolean keyStorageAvailable() { return keyBytes != null; }

    @Override
    public void run(ApplicationArguments args) {
        Long n = jdbc.queryForObject("select count(*) from law_setting", Long.class);
        if (n != null && n == 0)
            jdbc.update("insert into law_setting(id, enabled, base_url, daily_cap, timeout_sec, updated_by) values (1,?,?,?,?, 'system')",
                    envEnabled, envBase, envCap, envTimeout);
    }

    public Effective effective() {
        long now = System.currentTimeMillis();
        Effective c = cache;
        if (c != null && now - cacheAt < 3000) return c;
        List<Map<String, Object>> r = jdbc.queryForList("select * from law_setting where id=1");
        if (r.isEmpty()) {
            c = new Effective(envEnabled, trim(envBase), envOc, envCap, envTimeout, false, !envOc.isBlank());
        } else {
            Map<String, Object> m = r.get(0);
            String dbOc = decrypt((String) m.get("oc_enc"));
            boolean fromDb = !dbOc.isBlank();
            c = new Effective((Boolean) m.get("enabled"), trim((String) m.get("base_url")), fromDb ? dbOc : envOc,
                    ((Number) m.get("daily_cap")).intValue(), ((Number) m.get("timeout_sec")).intValue(), fromDb, !fromDb && !envOc.isBlank());
        }
        cache = c;
        cacheAt = now;
        return c;
    }

    public Map<String, Object> view() {
        List<Map<String, Object>> r = jdbc.queryForList("select enabled, base_url, (oc_enc is not null) as oc_set, daily_cap, timeout_sec, updated_by, updated_at from law_setting where id=1");
        return r.isEmpty() ? Map.of() : r.get(0);
    }

    @Transactional
    public void save(String actor, boolean enabled, String baseUrl, String oc, boolean clearOc, int dailyCap, int timeoutSec) {
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
        try { LlmProfileService.validateUrl(baseUrl); } catch (LlmProfileService.ProfileException e) { throw new SettingException(e.getMessage()); }
        if (dailyCap < 1 || dailyCap > 5000) throw new SettingException("하루 호출 상한은 1~5000입니다.");
        if (timeoutSec < 3 || timeoutSec > 120) throw new SettingException("제한 시간은 3~120초입니다.");
        boolean setOc = oc != null && !oc.isBlank();
        if (setOc) {
            oc = oc.strip();
            if (!oc.matches("[A-Za-z0-9._@-]{2,60}")) throw new SettingException("인증값 형식이 올바르지 않습니다(영문·숫자·. _ @ - 만, 2~60자).");
            if (!keyStorageAvailable()) throw new SettingException("키 암호화용 비밀(PPS_SECRET_KEY, 16자 이상)이 없어 인증값을 저장할 수 없습니다.");
        }
        jdbc.update("update law_setting set enabled=?, base_url=?, daily_cap=?, timeout_sec=?, updated_by=?, updated_at=now() where id=1",
                enabled, baseUrl, dailyCap, timeoutSec, actor);
        if (setOc) jdbc.update("update law_setting set oc_enc=? where id=1", encrypt(oc));
        else if (clearOc) jdbc.update("update law_setting set oc_enc=null where id=1");
        cacheAt = 0;
        audit.log(actor, "LAW_SETTING_SAVE", "LAWCFG", (enabled ? "켬" : "끔") + " " + LlmProfileService.hostOf(baseUrl) + (setOc ? " 인증값변경" : "") + (clearOc && !setOc ? " 인증값삭제" : ""));
    }

    private static String trim(String u) { return u.endsWith("/") ? u.substring(0, u.length() - 1) : u; }

    private String encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            rnd.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(all);
        } catch (Exception e) {
            throw new SettingException("인증값을 암호화하지 못했습니다.");
        }
    }

    private String decrypt(String enc) {
        if (enc == null || enc.isBlank() || keyBytes == null) return "";
        try {
            byte[] all = Base64.getDecoder().decode(enc);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";   // 비밀이 바뀌었거나 손상: 인증값 없음으로 보이며 화면에서 다시 입력한다
        }
    }
}
