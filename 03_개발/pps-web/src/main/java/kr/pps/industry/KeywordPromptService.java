package kr.pps.industry;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 탐지 키워드와 프롬프트 지침의 관리. 프롬프트는 수정하지 않고 새 버전을 만들어 전환한다(되돌리기 가능). */
@Service
public class KeywordPromptService implements ApplicationRunner {
    public static final String PROMPT_NAME = "law-industry-review";
    public static final String IMPACT_PROMPT = "impact-review";
    public static final String QNA_PROMPT = "qna-answer";
    public static final java.util.List<String> NAMES = java.util.List.of(PROMPT_NAME, IMPACT_PROMPT, QNA_PROMPT);

    public static class ConfigException extends RuntimeException {
        public ConfigException(String m) { super(m); }
    }

    private static final Set<String> CATS = Set.of("기관유형", "사업유형", "행위", "기타");
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public KeywordPromptService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    static final String DEFAULT_GUIDE = """
            [업무 배경] 조달청 나라장터의 '업종 DB'는 입찰 참가 자격을 업종 단위로 관리합니다. 법령이 새로 만들어지거나 개정되어
            특정 기관(센터·전담기관·협회·조합·진흥원 등)이 지정·위탁·등록의 대상이 되거나, 새로운 사업·직종이 법적으로 규정되면
            업종 DB에 '추가할 업종'이 생길 수 있습니다.
            [판단 지침]
            1. 조문이 '업종으로 추가할 만한 새 사업자 유형·기관 유형'을 규정하는지 봅니다. 단순한 정의, 벌칙, 절차 규정은 relevant=false 입니다.
            2. 제안하는 업종명은 조문에 나오는 표현에 근거해야 하며, 법인 고유명칭이 아닌 '유형' 이름(예: 소프트웨어사업 전담기관)으로 씁니다. 업종명은 비워 두지 마세요.
            3. 이미 비슷한 업종이 있으면(입력의 similar) 새로 만들지 말고 action=EXISTS 로 그 코드를 가리킵니다. 기존 업종의 근거 법령이 바뀐 것으로 보이면 REVIEW_EXISTING.
            4. 같은 개념을 여러 제안으로 쪼개지 마세요. 한 조문에서 같은 유형은 하나로 제안합니다.
            5. 근거(evidence)는 조문 본문에서 그대로 옮긴 구절이어야 합니다. 추측이면 제안하지 않습니다.
            6. 확신이 없으면 relevant=false 로 하고 summary 에 이유를 적습니다.""";

    static final String IMPACT_GUIDE = """
            [업무 배경] 업종 DB의 각 업종은 근거 법령(basis_law)과 관련 규정(related_rule)을 적어 둡니다. 근거 법령의 조문이 개정되면
            업종명, 분류, 근거 법령 표기, 관련 규정, 유효기간 중 고쳐야 할 항목이 생길 수 있습니다.
            [판단 지침]
            1. 입력의 old_text 와 new_text 를 비교해 업종에 영향을 주는 변경인지 봅니다. 문구 정리·조문 위치 이동만이면 needs_change=false 입니다.
            2. 고칠 항목만 changes 에 넣고, 고치지 않을 항목은 넣지 마세요. 값은 업종 DB에 그대로 저장할 최종 문자열입니다.
            3. 근거 법령 표기를 고칠 때는 법령명과 조문 번호만 적고 해설을 붙이지 마세요.
            4. 근거(evidence)는 new_text 에서 그대로 옮긴 구절이어야 합니다. 추측이면 changes 를 비우고 needs_change=false 로 하세요.
            5. 새 업종을 만들거나 업종을 없애라는 제안은 하지 않습니다(사람이 따로 판단합니다).""";

    static final String QNA_GUIDE = """
            [업무 배경] 조달청 업종 DB 담당자가 받은 민원(문의)에 답변하는 초안을 씁니다. 답변은 담당자가 검토한 뒤 확정하므로, 초안은 근거에 충실해야 합니다.
            [작성 지침]
            1. 입력의 industry(근거 법령·관련 규정·유효기간)와 similar_qna(과거 비슷한 답변)에 있는 내용만 근거로 답합니다. 없는 사실은 만들지 마세요.
            2. 근거가 부족하면 answer 에 확인이 필요한 사항을 적고 confidence=low 로 합니다.
            3. 답변은 존댓말로 3~6문장, 결론을 먼저 쓰고 근거 법령(법령명 제N조)을 뒤에 적습니다.
            4. law_refs 에는 답변에 실제로 인용한 법령명과 조문만 넣습니다.
            5. 개인정보·연락처는 쓰지 않습니다.""";

    @Override
    public void run(ApplicationArguments args) {
        Long k = jdbc.queryForObject("select count(*) from detect_keyword", Long.class);
        if (k != null && k == 0) {
            Object[][] seed = {
                    {"전담기관", "기관유형", 3}, {"전문기관", "기관유형", 3}, {"지원센터", "기관유형", 3}, {"센터", "기관유형", 2},
                    {"진흥원", "기관유형", 2}, {"협회", "기관유형", 1}, {"조합", "기관유형", 1}, {"연구원", "기관유형", 1},
                    {"공단", "기관유형", 1}, {"재단", "기관유형", 1}, {"수행기관", "기관유형", 2}, {"운영기관", "기관유형", 2},
                    {"지정", "행위", 1}, {"위탁", "행위", 1}, {"등록", "행위", 1}, {"인증", "행위", 1}, {"신고", "행위", 1},
                    {"전문업", "사업유형", 2}, {"사업자", "사업유형", 1}, {"용역", "사업유형", 1}};
            for (Object[] s : seed)
                jdbc.update("insert into detect_keyword(term, category, weight, updated_by) values (?,?,?, 'system')", s[0], s[1], s[2]);
        }
        Long p = jdbc.queryForObject("select count(*) from prompt_template", Long.class);
        if (p != null && p == 0)
            jdbc.update("insert into prompt_template(name, version, body, note, active, created_by) values (?,1,?,'초기 지침',true,'system')", PROMPT_NAME, DEFAULT_GUIDE);
        Long qq = jdbc.queryForObject("select count(*) from prompt_template where name=?", Long.class, QNA_PROMPT);
        if (qq != null && qq == 0)
            jdbc.update("insert into prompt_template(name, version, body, note, active, created_by) values (?,1,?,'초기 지침',true,'system')", QNA_PROMPT, QNA_GUIDE);
        Long q = jdbc.queryForObject("select count(*) from prompt_template where name=?", Long.class, IMPACT_PROMPT);
        if (q != null && q == 0)
            jdbc.update("insert into prompt_template(name, version, body, note, active, created_by) values (?,1,?,'초기 지침',true,'system')", IMPACT_PROMPT, IMPACT_GUIDE);
    }

    // ---- 키워드 ----
    public List<Map<String, Object>> keywords() {
        return jdbc.queryForList("select * from detect_keyword order by active desc, category, weight desc, term");
    }

    public List<Map<String, Object>> activeKeywords() {
        return jdbc.queryForList("select term, category, weight from detect_keyword where active");
    }

    @Transactional
    public void addKeyword(String actor, String term, String category, int weight, String note) {
        term = term == null ? "" : term.strip();
        if (term.length() < 2 || term.length() > 60) throw new ConfigException("키워드는 2~60자로 입력하세요(한 글자는 오탐이 많아 받지 않습니다).");
        if (!CATS.contains(category)) throw new ConfigException("분류를 선택하세요.");
        if (weight < 1 || weight > 5) throw new ConfigException("가중치는 1~5입니다.");
        try {
            jdbc.update("insert into detect_keyword(term, category, weight, note, updated_by) values (?,?,?,?,?)", term, category, weight,
                    note == null || note.isBlank() ? null : note.strip(), actor);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ConfigException("이미 등록된 키워드입니다.");
        }
        audit.log(actor, "KEYWORD_ADD", "KW-" + term, category + " w" + weight);
    }

    @Transactional
    public void toggleKeyword(String actor, long id) {
        jdbc.update("update detect_keyword set active=not active, updated_by=?, updated_at=now() where id=?", actor, id);
        audit.log(actor, "KEYWORD_TOGGLE", "KW-" + id, null);
    }

    @Transactional
    public void updateWeight(String actor, long id, int weight) {
        if (weight < 1 || weight > 5) throw new ConfigException("가중치는 1~5입니다.");
        jdbc.update("update detect_keyword set weight=?, updated_by=?, updated_at=now() where id=?", weight, actor, id);
        audit.log(actor, "KEYWORD_WEIGHT", "KW-" + id, "w" + weight);
    }

    @Transactional
    public void deleteKeyword(String actor, long id) {
        jdbc.update("delete from detect_keyword where id=?", id);
        audit.log(actor, "KEYWORD_DELETE", "KW-" + id, null);
    }

    private static String valid(String name) {
        if (!NAMES.contains(name)) throw new ConfigException("알 수 없는 지침 종류입니다.");
        return name;
    }

    // ---- 프롬프트 ----
    public List<Map<String, Object>> prompts() { return prompts(PROMPT_NAME); }

    public List<Map<String, Object>> prompts(String name) {
        return jdbc.queryForList("select * from prompt_template where name=? order by version desc", valid(name));
    }

    public Map<String, Object> activePrompt() { return activePrompt(PROMPT_NAME); }

    public Map<String, Object> activePrompt(String name) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from prompt_template where name=? and active", valid(name));
        return r.isEmpty() ? null : r.get(0);
    }

    @Transactional
    public int newVersion(String actor, String body, String note) { return newVersion(actor, PROMPT_NAME, body, note); }

    @Transactional
    public int newVersion(String actor, String name, String body, String note) {
        name = valid(name);
        body = body == null ? "" : body.strip();
        if (body.length() < 50 || body.length() > 6000) throw new ConfigException("지침은 50~6000자로 입력하세요.");
        if (body.contains("```")) throw new ConfigException("지침에 코드 블록(```)은 쓸 수 없습니다.");
        Integer v = jdbc.queryForObject("select coalesce(max(version),0)+1 from prompt_template where name=?", Integer.class, name);
        jdbc.update("insert into prompt_template(name, version, body, note, created_by) values (?,?,?,?,?)", name, v, body,
                note == null || note.isBlank() ? null : note.strip(), actor);
        audit.log(actor, "PROMPT_NEW_VERSION", "PROMPT-" + v, null);
        return v;
    }

    @Transactional
    public void activate(String actor, int version) { activate(actor, PROMPT_NAME, version); }

    @Transactional
    public void activate(String actor, String name, int version) {
        name = valid(name);
        Long n = jdbc.queryForObject("select count(*) from prompt_template where name=? and version=?", Long.class, name, version);
        if (n == null || n == 0) throw new ConfigException("해당 버전이 없습니다.");
        jdbc.update("update prompt_template set active=false where name=? and active", name);
        jdbc.update("update prompt_template set active=true where name=? and version=?", name, version);
        audit.log(actor, "PROMPT_ACTIVATE", "PROMPT-" + version, null);
    }
}
