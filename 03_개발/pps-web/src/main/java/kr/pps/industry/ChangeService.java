package kr.pps.industry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

/**
 * 변경 요청서 워크플로(설계서 11 §5). 모든 업종·관계 변경은 요청서를 거치고, 반영은 한 트랜잭션이다.
 * DRAFT → SUBMITTED → APPROVED → APPLIED(또는 시행일 전이면 SCHEDULED), 반려 REJECTED, 보완요청 NEEDS_FIX.
 */
@Service
public class ChangeService {
    public static class RuleException extends RuntimeException {
        public RuleException(String m) { super(m); }
    }

    private static final Set<String> TYPES = Set.of("NEW", "MODIFY", "DELETE", "RESTORE", "REL_ADD", "REL_DEL", "SUBDIVIDE");
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ObjectMapper json = new ObjectMapper();
    private final boolean fourEyes;

    public ChangeService(JdbcTemplate jdbc, AuditService audit, @Value("${pps.four-eyes-required}") boolean fourEyes) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.fourEyes = fourEyes;
    }

    /** true 면 작성자와 승인자가 달라야 한다. false 면 관리자 한 사람이 등록·수정·삭제를 바로 반영한다. */
    public boolean fourEyes() { return fourEyes; }

    public List<Map<String, Object>> list(String status, String type, String mine, int limit) {
        StringBuilder sql = new StringBuilder("select * from change_request where 1=1");
        List<Object> p = new ArrayList<>();
        if (status != null && !status.isBlank()) { sql.append(" and status=?"); p.add(status); }
        if (type != null && !type.isBlank()) { sql.append(" and req_type=?"); p.add(type); }
        if (mine != null && !mine.isBlank()) { sql.append(" and created_by=?"); p.add(mine); }
        sql.append(" order by id desc limit ?");
        p.add(limit);
        return jdbc.queryForList(sql.toString(), p.toArray());
    }

    public Map<String, Object> get(long id) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from change_request where id=?", id);
        return r.isEmpty() ? null : r.get(0);
    }

    public Map<String, String> after(Map<String, Object> cr) {
        try {
            String s = (String) cr.get("after_json");
            return s == null ? Map.of() : json.readValue(s, MAP);
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    public Map<String, String> before(Map<String, Object> cr) {
        try {
            String s = (String) cr.get("before_json");
            return s == null ? Map.of() : json.readValue(s, MAP);
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    public Map<String, Long> counts() {
        Map<String, Long> m = new LinkedHashMap<>();
        jdbc.query("select status, count(*) c from change_request group by status", rs -> {
            m.put(rs.getString(1), rs.getLong(2));
        });
        return m;
    }

    // ---- 작성 -------------------------------------------------------------------------------

    @Transactional
    public long create(String actor, String type, String code4, String code4b, Map<String, String> fields,
                       String reason, String legalBasis, LocalDate effective, boolean submit) {
        if (!TYPES.contains(type)) throw new RuleException("알 수 없는 요청 유형입니다.");
        if (reason == null || reason.isBlank()) throw new RuleException("변경 사유는 필수입니다.");
        code4 = code4 == null ? null : code4.strip();
        code4b = code4b == null ? null : code4b.strip();
        if (code4 == null || !code4.matches("\\d{4}")) throw new RuleException("업종코드는 숫자 4자리여야 합니다.");
        if ((type.startsWith("REL")) && (code4b == null || !code4b.matches("\\d{4}")))
            throw new RuleException("허용업종코드는 숫자 4자리여야 합니다.");
        Map<String, String>[] snap = snapshot(type, code4, code4b, fields);
        Map<String, String> before = snap[0], after = snap[1];
        long id = jdbc.queryForObject("""
                insert into change_request(source, req_type, status, target_code4, target_code4_b, before_json, after_json,
                                           reason, legal_basis, effective_date, created_by)
                values ('M',?,?,?,?,?,?,?,?,?,?) returning id""", Long.class,
                type, submit ? "SUBMITTED" : "DRAFT", code4, code4b, toJson(before), toJson(after),
                reason.strip(), blank(legalBasis), effective == null ? null : java.sql.Date.valueOf(effective), actor);
        audit.log(actor, submit ? "CR_SUBMIT" : "CR_CREATE", "CR-" + id, type + " " + code4 + (code4b == null ? "" : ">" + code4b));
        return id;
    }

    private static final List<String> FIELD_KEYS = List.of("name", "classification_code", "basis_law", "related_rule", "validity", "new_code4",
            "code11", "previous_names", "category_types", "permit_documents", "authority", "related_industries", "notes");
    /** 상세 화면에서 늘어난 항목. 열 이름과 같다. */
    public static final List<String> EXTRA = List.of("code11", "previous_names", "category_types", "permit_documents", "authority", "related_industries", "notes");
    public static final List<String> CATEGORY_TYPES = List.of("등록", "지정", "신고", "허가", "인가", "면허", "등기", "위탁", "승인", "인정", "인증", "확인", "대행", "특허",
            "선정", "제출(사실상의 등록)", "통보", "신고(인정)", "인정 등", "보고", "설정", "약정", "증명", "통지");

    public static final Map<String, String> LABELS = labels();
    private static Map<String, String> labels() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("name", "업종명"); m.put("classification_code", "분류코드"); m.put("new_code4", "새 4자리 코드"); m.put("code11", "11자리 코드");
        m.put("basis_law", "근거법령"); m.put("related_rule", "관련규정"); m.put("validity", "유효기간"); m.put("previous_names", "과거업종명");
        m.put("category_types", "구분"); m.put("permit_documents", "인허가서류"); m.put("authority", "소관부처");
        m.put("related_industries", "연관업종"); m.put("notes", "비고 기타메모");
        return m;
    }

    /** 요청서에 들어 있는 늘어난 항목만 업종에 적는다. */
    private void applyExtras(String code, Map<String, String> after) {
        for (String k : EXTRA) if (after.containsKey(k)) jdbc.update("update industry set " + k + "=? where code4=?", blank(after.get(k)), code);
    }

    /** 요청 시점 값(before)과 변경 후 값(after)을 만든다. 검증도 한다. */
    @SuppressWarnings("unchecked")
    private Map<String, String>[] snapshot(String type, String code4, String code4b, Map<String, String> fields) {
        Map<String, String> after = new LinkedHashMap<>();
        Map<String, String> before = new LinkedHashMap<>();
        if (type.equals("NEW") || type.equals("MODIFY") || type.equals("SUBDIVIDE")) {
            for (String k : FIELD_KEYS) {
                String v = fields.get(k);
                if (v != null) after.put(k, v.strip());
            }
        }
        if (type.equals("MODIFY") || type.equals("DELETE") || type.equals("RESTORE") || type.equals("SUBDIVIDE")) {
            List<Map<String, Object>> cur = jdbc.queryForList("select * from industry where code4=?", code4);
            if (cur.isEmpty()) throw new RuleException("대상 업종이 없습니다: " + code4);
            Map<String, Object> c = cur.get(0);
            before.put("version", String.valueOf(c.get("version")));
            for (String k : List.of("name", "classification_code", "basis_law", "related_rule", "validity")) {
                before.put(k, c.get(k) == null ? "" : String.valueOf(c.get(k)));
            }
            for (String k : EXTRA) if (fields.containsKey(k)) before.put(k, c.get(k) == null ? "" : String.valueOf(c.get(k)));
        }
        validateShape(type, code4, code4b, after);
        return new Map[]{before, after};
    }

    /** 작성자가 DRAFT·NEEDS_FIX 요청서를 고친다(보완 요청 후 재제출). */
    @Transactional
    public void update(String actor, long id, Map<String, String> fields, String reason, String legalBasis,
                       LocalDate effective, boolean submit) {
        Map<String, Object> cr = require(id);
        if (!actor.equals(cr.get("created_by"))) throw new RuleException("작성자만 고칠 수 있습니다.");
        if (!List.of("DRAFT", "NEEDS_FIX").contains((String) cr.get("status"))) throw new RuleException("고칠 수 없는 상태입니다.");
        if (reason == null || reason.isBlank()) throw new RuleException("변경 사유는 필수입니다.");
        String type = (String) cr.get("req_type");
        String code = ((String) cr.get("target_code4")).strip();
        String codeB = cr.get("target_code4_b") == null ? null : ((String) cr.get("target_code4_b")).strip();
        Map<String, String>[] snap = snapshot(type, code, codeB, fields);
        jdbc.update("""
                update change_request set before_json=?, after_json=?, reason=?, legal_basis=?, effective_date=?,
                       status=?, updated_at=now() where id=?""", toJson(snap[0]), toJson(snap[1]), reason.strip(), blank(legalBasis),
                effective == null ? null : java.sql.Date.valueOf(effective), submit ? "SUBMITTED" : (String) cr.get("status"), id);
        audit.log(actor, submit ? "CR_RESUBMIT" : "CR_EDIT", "CR-" + id, null);
    }

    /** 업종 이름 규칙 경고(RPTR-006): 차단하지 않고 보여 준다. */
    public List<String> warnings(Map<String, Object> cr) {
        List<String> w = new ArrayList<>();
        Map<String, String> a = after(cr);
        String name = a.get("name");
        if (name != null && !name.isBlank()) {
            if (name.length() > 60) w.add("업종명이 60자를 넘습니다.");
            if (name.contains("「") || name.contains("」") || name.matches(".*제\\d+조.*")) w.add("법문 인용(「」, 제N조)이 업종명에 들어 있습니다.");
            if (name.contains("그 밖에") || name.contains("그밖에")) w.add("'그 밖에' 표현은 업종명으로 적절하지 않을 수 있습니다.");
            String norm = name.replaceAll("[\\s·ㆍ]", "").toLowerCase();
            String self = (String) cr.get("target_code4");
            for (Map<String, Object> m : jdbc.queryForList(
                    "select code4, name, status from industry where lower(regexp_replace(name, '[\\s·ㆍ]', '', 'g')) = ? and code4 <> ? limit 5",
                    norm, self == null ? "" : self)) {
                w.add("같은 이름의 업종이 있습니다: " + m.get("code4") + " " + m.get("name") + " (" + m.get("status") + ")");
            }
        }
        return w;
    }

    private void validateShape(String type, String code4, String code4b, Map<String, String> after) {
        if (type.equals("SUBDIVIDE")) {
            String nc = after.get("new_code4");
            if (nc == null || !nc.matches("\\d{4}")) throw new RuleException("새 업종코드는 숫자 4자리여야 합니다.");
            if (nc.equals(code4)) throw new RuleException("새 업종코드가 기존과 같습니다.");
            if (blank(after.get("name")) == null) throw new RuleException("세분화 업종명은 필수입니다.");
        }
        if (type.equals("NEW")) {
            if (blank(after.get("name")) == null) throw new RuleException("업종명은 필수입니다.");
            if (after.get("name").length() > 300) throw new RuleException("업종명이 너무 깁니다(300자 이하).");
            if (blank(after.get("classification_code")) == null) throw new RuleException("분류를 선택하세요.");
        }
        String c11 = after.get("code11");
        if (c11 != null && !c11.isEmpty() && !c11.matches("\\d{11}")) throw new RuleException("11자리 코드는 숫자 11자리여야 합니다.");
        String cat = after.get("category_types");
        if (cat != null && !cat.isEmpty()) for (String one : cat.split("\\s*,\\s*"))
            if (!CATEGORY_TYPES.contains(one)) throw new RuleException("구분에 쓸 수 없는 값입니다: " + one);
        String rel = after.get("related_industries");
        if (rel != null && !rel.isEmpty() && !rel.matches("\\d{4}(\\s*,\\s*\\d{4})*")) throw new RuleException("연관업종은 4자리 코드를 쉼표로 구분해 적습니다.");
        for (var e : Map.of("authority", 200, "category_types", 200, "related_industries", 500, "previous_names", 2000, "permit_documents", 8000, "notes", 4000).entrySet()) {
            String v = after.get(e.getKey());
            if (v != null && v.length() > e.getValue()) throw new RuleException("입력이 너무 깁니다: " + e.getKey() + " (" + e.getValue() + "자 이하)");
        }
        if (type.equals("MODIFY") && after.values().stream().allMatch(v -> v == null || v.isEmpty()))
            throw new RuleException("변경할 항목이 없습니다.");
        if (type.startsWith("REL") && code4.equals(code4b)) throw new RuleException("제한업종과 허용업종이 같을 수 없습니다.");
    }

    private String toJson(Map<String, String> m) {
        try {
            return json.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    // ---- 상태 전이 --------------------------------------------------------------------------

    @Transactional
    public void submit(String actor, long id) {
        Map<String, Object> cr = require(id);
        if (!actor.equals(cr.get("created_by"))) throw new RuleException("작성자만 제출할 수 있습니다.");
        if (!List.of("DRAFT", "NEEDS_FIX").contains((String) cr.get("status"))) throw new RuleException("제출할 수 없는 상태입니다.");
        jdbc.update("update change_request set status='SUBMITTED', updated_at=now() where id=?", id);
        audit.log(actor, "CR_SUBMIT", "CR-" + id, null);
    }

    @Transactional
    public void decide(String actor, long id, String decision, String note) {
        Map<String, Object> cr = require(id);
        if (!"SUBMITTED".equals(cr.get("status"))) throw new RuleException("제출된 요청서만 처리할 수 있습니다.");
        if (fourEyes && actor.equals(cr.get("created_by")))
            throw new RuleException("작성자와 승인자는 다른 사람이어야 합니다(4-eyes).");
        switch (decision) {
            case "reject", "fix" -> {
                if (blank(note) == null) throw new RuleException("반려·보완요청에는 사유가 필요합니다.");
                jdbc.update("update change_request set status=?, decided_by=?, decision_note=?, updated_at=now() where id=?",
                        decision.equals("reject") ? "REJECTED" : "NEEDS_FIX", actor, note.strip(), id);
                audit.log(actor, decision.equals("reject") ? "CR_REJECT" : "CR_NEEDS_FIX", "CR-" + id, note);
            }
            case "approve" -> {
                jdbc.update("update change_request set status='APPROVED', decided_by=?, decision_note=?, updated_at=now() where id=?",
                        actor, blank(note), id);
                audit.log(actor, "CR_APPROVE", "CR-" + id, blank(note));
                java.sql.Date eff = (java.sql.Date) cr.get("effective_date");
                if (eff != null && eff.toLocalDate().isAfter(LocalDate.now())) {
                    jdbc.update("update change_request set status='SCHEDULED' where id=?", id);
                } else {
                    apply(id, actor);
                }
            }
            default -> throw new RuleException("알 수 없는 처리입니다.");
        }
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    @Transactional
    public void applyDue() {
        for (Long id : jdbc.queryForList(
                "select id from change_request where status='SCHEDULED' and effective_date <= current_date order by id", Long.class)) {
            apply(id, "system");
        }
    }

    private Map<String, Object> require(long id) {
        Map<String, Object> cr = get(id);
        if (cr == null) throw new RuleException("요청서를 찾을 수 없습니다.");
        return cr;
    }

    // ---- 반영(한 트랜잭션: 업종 + 이력 + 관계 이벤트 + 감사) --------------------------------------

    private void apply(long id, String actor) {
        Map<String, Object> cr = require(id);
        String type = (String) cr.get("req_type");
        String code = ((String) cr.get("target_code4")).strip();
        String codeB = cr.get("target_code4_b") == null ? null : ((String) cr.get("target_code4_b")).strip();
        Map<String, String> after = after(cr), before = before(cr);
        java.sql.Date eff = (java.sql.Date) cr.get("effective_date");
        java.sql.Date when = eff != null ? eff : java.sql.Date.valueOf(LocalDate.now());
        String reason = (String) cr.get("reason");
        String basis = (String) cr.get("legal_basis");
        String detail = reason + (basis == null ? "" : " [근거: " + basis + "]");

        switch (type) {
            case "NEW" -> {
                if (!jdbc.queryForList("select 1 from industry where code4=?", code).isEmpty())
                    throw new RuleException("이미 같은 코드의 업종이 있습니다(삭제 업종은 복원 요청을 쓰세요): " + code);
                String cls = after.get("classification_code");
                if (jdbc.queryForList("select 1 from classification where code=?", cls).isEmpty())
                    throw new RuleException("존재하지 않는 분류입니다: " + cls);
                if (!jdbc.queryForList("select 1 from industry where status='ACTIVE' and lower(replace(name,' ',''))=lower(replace(?,' ',''))",
                        after.get("name")).isEmpty() && basis == null)
                    throw new RuleException("같은 이름의 활성 업종이 있습니다. 법령 근거(또는 사유)를 입력해야 합니다.");
                jdbc.update("""
                        insert into industry(code4, name, classification_code, basis_law, related_rule, validity, last_changed, status)
                        values (?,?,?,?,?,?,?,'ACTIVE')""", code, after.get("name"), cls,
                        blank(after.get("basis_law")), blank(after.get("related_rule")), blank(after.get("validity")), when);
                applyExtras(code, after);
                history(code, after.get("name"), cls, when, "신규등록", detail, id);
            }
            case "MODIFY" -> {
                Map<String, Object> cur = lock(code);
                if (!String.valueOf(cur.get("version")).equals(before.get("version")))
                    throw new RuleException("요청서 작성 이후 업종이 이미 변경되었습니다. 새 요청서를 만드세요.");
                if (!"ACTIVE".equals(cur.get("status"))) throw new RuleException("삭제된 업종은 수정할 수 없습니다.");
                String newName = orElse(after.get("name"), (String) cur.get("name"));
                String newCls = orElse(after.get("classification_code"), (String) cur.get("classification_code"));
                if (jdbc.queryForList("select 1 from classification where code=?", newCls).isEmpty())
                    throw new RuleException("존재하지 않는 분류입니다: " + newCls);
                jdbc.update("""
                        update industry set name=?, classification_code=?, basis_law=?, related_rule=?, validity=?,
                               last_changed=?, version=version+1, updated_at=now() where code4=?""",
                        newName, newCls,
                        after.containsKey("basis_law") ? blank(after.get("basis_law")) : cur.get("basis_law"),
                        after.containsKey("related_rule") ? blank(after.get("related_rule")) : cur.get("related_rule"),
                        after.containsKey("validity") ? blank(after.get("validity")) : cur.get("validity"), when, code);
                applyExtras(code, after);
                boolean renamed = !newName.equals(cur.get("name"));
                history(code, newName, newCls, when, renamed ? "업종명 변경" : "기타", detail, id);
            }
            case "SUBDIVIDE" -> {
                Map<String, Object> src = lock(code);
                if (!"ACTIVE".equals(src.get("status"))) throw new RuleException("활성 업종만 세분화할 수 있습니다.");
                if (!String.valueOf(src.get("version")).equals(before.get("version")))
                    throw new RuleException("요청서 작성 이후 원 업종이 이미 변경되었습니다. 새 요청서를 만드세요.");
                String nc = after.get("new_code4");
                if (!jdbc.queryForList("select 1 from industry where code4=?", nc).isEmpty())
                    throw new RuleException("새 업종코드가 이미 사용 중입니다: " + nc);
                String newName = after.get("name"), srcName = (String) src.get("name");
                boolean related = newName.contains(srcName) || srcName.contains(newName);
                if (!related && basis == null)
                    throw new RuleException("새 이름이 기존 이름과 포함·상하 관계가 아닙니다. 법령 근거를 입력해야 합니다(RPTR-005).");
                String cls = orElse(after.get("classification_code"), (String) src.get("classification_code"));
                if (jdbc.queryForList("select 1 from classification where code=?", cls).isEmpty())
                    throw new RuleException("존재하지 않는 분류입니다: " + cls);
                jdbc.update("""
                        insert into industry(code4, name, classification_code, basis_law, related_rule, validity, last_changed, status)
                        values (?,?,?,?,?,?,?,'ACTIVE')""", nc, newName, cls,
                        after.containsKey("basis_law") ? blank(after.get("basis_law")) : src.get("basis_law"),
                        after.containsKey("related_rule") ? blank(after.get("related_rule")) : src.get("related_rule"),
                        after.containsKey("validity") ? blank(after.get("validity")) : src.get("validity"), when);
                applyExtras(nc, after);
                jdbc.update("update industry set last_changed=?, version=version+1, updated_at=now() where code4=?", when, code);
                history(nc, newName, cls, when, "신규등록", "세분화: " + code + " " + srcName + " → " + nc + ". " + detail, id);
                history(code, srcName, (String) src.get("classification_code"), when, "기타", "세분화로 " + nc + " " + newName + " 신설. " + detail, id);
            }
            case "DELETE" -> {
                Map<String, Object> cur = lock(code);
                if (!"ACTIVE".equals(cur.get("status"))) throw new RuleException("이미 삭제된 업종입니다.");
                Long rel = jdbc.queryForObject(
                        "select count(*) from v_relation_current where restrict_code=? or allow_code=?", Long.class, code, code);
                if (rel != null && rel > 0) throw new RuleException("유효한 제한·허용 관계가 " + rel + "건 있습니다. 먼저 관계 삭제 요청으로 정리하세요.");
                jdbc.update("update industry set status='DELETED', last_changed=?, version=version+1, updated_at=now() where code4=?", when, code);
                history(code, (String) cur.get("name"), (String) cur.get("classification_code"), when, "업종삭제", detail, id);
            }
            case "RESTORE" -> {
                Map<String, Object> cur = lock(code);
                if (!"DELETED".equals(cur.get("status"))) throw new RuleException("삭제된 업종만 복원할 수 있습니다.");
                jdbc.update("update industry set status='ACTIVE', last_changed=?, version=version+1, updated_at=now() where code4=?", when, code);
                history(code, (String) cur.get("name"), (String) cur.get("classification_code"), when, "기타", "복원: " + detail, id);
            }
            case "REL_ADD" -> {
                Map<String, Object> a = lock(code), b = lock(codeB);
                if (!"ACTIVE".equals(a.get("status")) || !"ACTIVE".equals(b.get("status")))
                    throw new RuleException("제한·허용업종 모두 활성 업종이어야 합니다.");
                Long dup = jdbc.queryForObject("select count(*) from v_relation_current where restrict_code=? and allow_code=?", Long.class, code, codeB);
                if (dup != null && dup > 0) throw new RuleException("이미 유효한 관계입니다.");
                Long rev = jdbc.queryForObject("select count(*) from v_relation_current where restrict_code=? and allow_code=?", Long.class, codeB, code);
                if (rev != null && rev > 0) throw new RuleException("반대 방향 관계가 이미 있어 순환이 됩니다.");
                jdbc.update("""
                        insert into relation_event(restrict_code, restrict_name, allow_code, allow_name, reason, event_type, event_date, change_request_id)
                        values (?,?,?,?,?,'추가',?,?)""", code, a.get("name"), codeB, b.get("name"), detail, when, id);
            }
            case "REL_DEL" -> {
                Map<String, Object> a = lock(code), b = lock(codeB);
                Long cur = jdbc.queryForObject("select count(*) from v_relation_current where restrict_code=? and allow_code=?", Long.class, code, codeB);
                if (cur == null || cur == 0) throw new RuleException("유효한 관계가 아닙니다.");
                jdbc.update("""
                        insert into relation_event(restrict_code, restrict_name, allow_code, allow_name, reason, event_type, event_date, change_request_id)
                        values (?,?,?,?,?,'삭제',?,?)""", code, a.get("name"), codeB, b.get("name"), detail, when, id);
            }
            default -> throw new RuleException("알 수 없는 요청 유형");
        }
        jdbc.update("update change_request set status='APPLIED', applied_at=now(), updated_at=now() where id=?", id);
        audit.log(actor, "CR_APPLY", "CR-" + id, type + " " + code + (codeB == null ? "" : ">" + codeB));
    }

    private Map<String, Object> lock(String code) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from industry where code4=? for update", code);
        if (r.isEmpty()) throw new RuleException("업종이 없습니다: " + code);
        return r.get(0);
    }

    private static String orElse(String v, String d) {
        return v == null || v.isBlank() ? d : v;
    }

    private void history(String code, String name, String cls, java.sql.Date when, String type, String detail, long crId) {
        String clsName = jdbc.queryForObject("select name from classification where code=?", String.class, cls);
        jdbc.update("""
                insert into industry_history(code4, industry_name, classification_name, change_date, change_type, change_detail, change_request_id)
                values (?,?,?,?,?,?,?)""", code, name, clsName, when, type, detail, crId);
    }
}
