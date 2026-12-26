package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.*;
import java.util.regex.Pattern;

/** LLM 연결 프로필 저장·전환. 키는 AES-256-GCM 으로 암호화하며 화면·로그에는 절대 나오지 않는다. */
@Service
public class LlmProfileService implements ApplicationRunner {
    public record Profile(long id, String name, String kind, String baseUrl, String model, String apiKey, String jsonMode,
                          String extraJson, int timeoutSec, int maxTokens, boolean active, boolean approved, String approvalNote) {}

    public static class ProfileException extends RuntimeException {
        public ProfileException(String m) { super(m); }
    }

    private static final Pattern URL = Pattern.compile("^https?://[^\\s/@?#]+(:\\d{1,5})?(/[^\\s?#]*)?$");
    private static final Set<String> BLOCKED_KEYS = Set.of("model", "messages", "stream", "stop_sequences_unsafe");
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ObjectMapper json = new ObjectMapper();
    private final SecureRandom rnd = new SecureRandom();
    private final byte[] keyBytes;
    private final String envBaseUrl, envModel, envApiKey;
    private final boolean envEnabled;
    private final int envTimeout, envMaxTokens;
    private volatile Profile cache;
    private volatile long cacheAt;

    public LlmProfileService(JdbcTemplate jdbc, AuditService audit, @Value("${pps.secret-key:}") String secret,
                             @Value("${pps.llm.enabled}") boolean envEnabled, @Value("${pps.llm.base-url}") String envBaseUrl,
                             @Value("${pps.llm.model}") String envModel, @Value("${pps.llm.api-key}") String envApiKey,
                             @Value("${pps.llm.timeout-seconds}") int envTimeout, @Value("${pps.llm.max-tokens}") int envMaxTokens) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.envEnabled = envEnabled;
        this.envBaseUrl = envBaseUrl;
        this.envModel = envModel;
        this.envApiKey = envApiKey;
        this.envTimeout = envTimeout;
        this.envMaxTokens = envMaxTokens;
        byte[] k = null;
        if (secret != null && secret.length() >= 16) {
            try { k = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)); } catch (Exception ignore) { }
        }
        this.keyBytes = k;
    }

    public boolean keyStorageAvailable() { return keyBytes != null; }
    public boolean globalEnabled() { return envEnabled; }

    /** 처음 한 번: 환경 설정으로 기본 프로필을 만들어 활성으로 둔다. */
    @Override
    public void run(ApplicationArguments args) {
        Long n = jdbc.queryForObject("select count(*) from llm_profile", Long.class);
        if (n != null && n > 0) return;
        jdbc.update("""
                insert into llm_profile(name, kind, base_url, model, json_mode, timeout_sec, max_tokens, active, approved, updated_by)
                values ('기본(환경 설정)','LOCAL',?,?,'on',?,?,true,true,'system')""", envBaseUrl, envModel, envTimeout, envMaxTokens);
    }

    public List<Map<String, Object>> list() {
        return jdbc.queryForList("""
                select id, name, kind, base_url, model, (api_key_enc is not null) as has_key, json_mode, timeout_sec, max_tokens,
                       active, approved, approval_note, updated_by, updated_at from llm_profile order by active desc, id""");
    }

    public Map<String, Object> view(long id) {
        List<Map<String, Object>> r = jdbc.queryForList("""
                select id, name, kind, base_url, model, (api_key_enc is not null) as has_key, json_mode, extra_json, timeout_sec, max_tokens,
                       active, approved, approval_note from llm_profile where id=?""", id);
        return r.isEmpty() ? null : r.get(0);
    }

    public Profile get(long id) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from llm_profile where id=?", id);
        return r.isEmpty() ? null : map(r.get(0));
    }

    /** 활성 프로필(5초 캐시). 없으면 null. */
    public Profile active() {
        long now = System.currentTimeMillis();
        if (now - cacheAt < 5000) return cache;
        List<Map<String, Object>> r = jdbc.queryForList("select * from llm_profile where active");
        cache = r.isEmpty() ? null : map(r.get(0));
        cacheAt = now;
        return cache;
    }

    private Profile map(Map<String, Object> m) {
        String key = decrypt((String) m.get("api_key_enc"));
        if (key.isEmpty() && "기본(환경 설정)".equals(m.get("name"))) key = envApiKey == null ? "" : envApiKey;
        return new Profile(((Number) m.get("id")).longValue(), (String) m.get("name"), (String) m.get("kind"), (String) m.get("base_url"),
                (String) m.get("model"), key, (String) m.get("json_mode"), (String) m.get("extra_json"),
                ((Number) m.get("timeout_sec")).intValue(), ((Number) m.get("max_tokens")).intValue(),
                (Boolean) m.get("active"), (Boolean) m.get("approved"), (String) m.get("approval_note"));
    }

    @Transactional
    public long save(String actor, Long id, String name, String kind, String baseUrl, String model, String apiKey, boolean clearKey,
                     String jsonMode, String extraJson, int timeoutSec, int maxTokens, boolean approved, String approvalNote) {
        name = name == null ? "" : name.strip();
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
        model = model == null ? "" : model.strip();
        if (name.isEmpty() || name.length() > 60) throw new ProfileException("프로필 이름은 1~60자로 입력하세요.");
        if (!List.of("LOCAL", "VLLM", "GOV").contains(kind)) throw new ProfileException("종류를 선택하세요.");
        validateUrl(baseUrl);
        if (model.isEmpty() || model.length() > 100) throw new ProfileException("모델 이름은 1~100자로 입력하세요(서버에 등록된 이름과 정확히 같아야 합니다).");
        if (!List.of("on", "off").contains(jsonMode)) throw new ProfileException("JSON 모드 값이 올바르지 않습니다.");
        if (timeoutSec < 5 || timeoutSec > 600) throw new ProfileException("제한 시간은 5~600초입니다.");
        if (maxTokens < 100 || maxTokens > 8000) throw new ProfileException("최대 출력 토큰은 100~8000입니다.");
        String extra = null;
        if (extraJson != null && !extraJson.isBlank()) {
            try {
                JsonNode n = json.readTree(extraJson);
                if (!n.isObject()) throw new ProfileException("추가 필드는 JSON 객체여야 합니다.");
                for (String b : BLOCKED_KEYS) if (n.has(b)) throw new ProfileException("추가 필드에 '" + b + "' 는 쓸 수 없습니다.");
                extra = json.writeValueAsString(n);
            } catch (ProfileException e) {
                throw e;
            } catch (Exception e) {
                throw new ProfileException("추가 필드가 올바른 JSON 이 아닙니다.");
            }
        }
        boolean gov = kind.equals("GOV");
        if (gov && approved && (approvalNote == null || approvalNote.strip().length() < 4))
            throw new ProfileException("범정부 LLM 은 데이터 반출 심사 확인(번호·메모, 4자 이상)이 있어야 승인 표시를 할 수 있습니다.");
        if (!gov) approved = true;
        if (apiKey != null && !apiKey.isBlank() && !keyStorageAvailable())
            throw new ProfileException("키 암호화용 비밀(PPS_SECRET_KEY, 16자 이상)이 설정되지 않아 키를 저장할 수 없습니다. 환경 변수 PPS_LLM_API_KEY 를 쓰세요.");
        String keyEnc = null;
        boolean setKey = false;
        if (apiKey != null && !apiKey.isBlank()) { keyEnc = encrypt(apiKey.strip()); setKey = true; }

        long pid;
        try {
            if (id == null) {
                pid = jdbc.queryForObject("""
                        insert into llm_profile(name, kind, base_url, model, api_key_enc, json_mode, extra_json, timeout_sec, max_tokens, approved, approval_note, updated_by)
                        values (?,?,?,?,?,?,?,?,?,?,?,?) returning id""", Long.class,
                        name, kind, baseUrl, model, keyEnc, jsonMode, extra, timeoutSec, maxTokens, approved, blank(approvalNote), actor);
            } else {
                pid = id;
                Map<String, Object> cur = view(id);
                if (cur == null) throw new ProfileException("프로필을 찾을 수 없습니다.");
                // 활성 프로필을 승인 해제하거나 범정부로 바꾸면서 승인 없이 두는 것을 막는다
                if (Boolean.TRUE.equals(cur.get("active")) && gov && !approved) throw new ProfileException("활성 범정부 프로필은 승인 표시를 해제할 수 없습니다. 먼저 다른 프로필로 전환하세요.");
                jdbc.update("""
                        update llm_profile set name=?, kind=?, base_url=?, model=?, json_mode=?, extra_json=?, timeout_sec=?, max_tokens=?,
                               approved=?, approval_note=?, updated_by=?, updated_at=now() where id=?""",
                        name, kind, baseUrl, model, jsonMode, extra, timeoutSec, maxTokens, approved, blank(approvalNote), actor, id);
                if (setKey) jdbc.update("update llm_profile set api_key_enc=? where id=?", keyEnc, id);
                else if (clearKey) jdbc.update("update llm_profile set api_key_enc=null where id=?", id);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ProfileException("같은 이름의 프로필이 있습니다.");
        }
        cacheAt = 0;
        audit.log(actor, "LLM_PROFILE_SAVE", "LLMP-" + pid, kind + " " + hostOf(baseUrl) + (setKey ? " 키변경" : "") + (clearKey ? " 키삭제" : ""));
        return pid;
    }

    @Transactional
    public void activate(String actor, long id) {
        Profile p = get(id);
        if (p == null) throw new ProfileException("프로필을 찾을 수 없습니다.");
        if (p.kind().equals("GOV") && !p.approved()) throw new ProfileException("데이터 반출 심사 확인 전에는 범정부 LLM 을 활성할 수 없습니다.");
        Profile old = active();
        jdbc.update("update llm_profile set active=false where active");
        jdbc.update("update llm_profile set active=true, updated_by=?, updated_at=now() where id=?", actor, id);
        cacheAt = 0;
        audit.log(actor, "EXT_PROFILE_CHANGE", "LLMP-" + id,
                (old == null ? "없음" : old.kind() + " " + hostOf(old.baseUrl())) + " → " + p.kind() + " " + hostOf(p.baseUrl()) + " 모델=" + p.model());
    }

    @Transactional
    public void delete(String actor, long id) {
        Map<String, Object> v = view(id);
        if (v == null) throw new ProfileException("프로필을 찾을 수 없습니다.");
        if (Boolean.TRUE.equals(v.get("active"))) throw new ProfileException("활성 프로필은 지울 수 없습니다. 먼저 다른 프로필로 전환하세요.");
        jdbc.update("delete from llm_profile where id=?", id);
        audit.log(actor, "LLM_PROFILE_DELETE", "LLMP-" + id, String.valueOf(v.get("name")));
    }

    static void validateUrl(String u) {
        if (!URL.matcher(u).matches()) throw new ProfileException("기준 주소는 http(s)://호스트[:포트][/경로] 형식이어야 합니다(사용자 정보·질의 문자열 불가).");
        String host = java.net.URI.create(u).getHost();
        if (host == null) throw new ProfileException("호스트를 읽을 수 없습니다.");
        if (host.startsWith("169.254.") || host.equalsIgnoreCase("metadata.google.internal")) throw new ProfileException("이 주소는 쓸 수 없습니다(링크 로컬·메타데이터).");
    }

    static String hostOf(String u) {
        try { java.net.URI x = java.net.URI.create(u); return x.getHost() + (x.getPort() > 0 ? ":" + x.getPort() : ""); } catch (Exception e) { return "?"; }
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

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
            throw new ProfileException("키를 암호화하지 못했습니다.");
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
            return "";   // 키가 바뀌었거나 손상됨: 호출은 인증 오류로 드러난다
        }
    }
}
