package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 데이터 품질 점검(설계서 11 §7.2). 모두 읽기 전용 조회이며, 정리는 변경 요청서로 한다. */
@Service
public class QualityService {
    public record Check(String id, String title, String help, long count, List<Map<String, Object>> sample) {}

    private final JdbcTemplate jdbc;

    public QualityService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private Check check(String id, String title, String help, String countSql, String sampleSql) {
        Long n = jdbc.queryForObject(countSql, Long.class);
        List<Map<String, Object>> s = n != null && n > 0 ? jdbc.queryForList(sampleSql) : List.of();
        return new Check(id, title, help, n == null ? 0 : n, s);
    }

    public List<Check> run() {
        List<Check> r = new ArrayList<>();
        String norm = "lower(regexp_replace(name, '[\\s·ㆍ]', '', 'g'))";
        r.add(check("Q-01", "이름이 같은 활성 업종(공백·가운뎃점 무시)", "중복 등록이거나 코드만 다른 같은 업종일 수 있습니다. 병합·삭제 요청을 검토하세요.",
                "select count(*) from (select " + norm + " k from industry where status='ACTIVE' group by 1 having count(*)>1) t",
                "select a.code4, a.name, a.classification_code from industry a join (select " + norm + " k from industry where status='ACTIVE' group by 1 having count(*)>1) d on " + norm.replace("name", "a.name") + "=d.k order by a.name, a.code4 limit 30"));
        r.add(check("Q-02", "근거법령이 비어 있는 활성 업종", "법령 연계(하향식 탐지)가 불가능합니다. 근거 조문을 채워야 합니다.",
                "select count(*) from industry where status='ACTIVE' and (basis_law is null or btrim(basis_law)='')",
                "select code4, name, classification_code from industry where status='ACTIVE' and (basis_law is null or btrim(basis_law)='') order by code4 limit 30"));
        r.add(check("Q-03", "근거법령에 조문 번호('제N조')가 없는 활성 업종", "법령ID·조문 단위로 연결하기 어렵습니다(E1 파싱 실패 후보).",
                "select count(*) from industry where status='ACTIVE' and basis_law is not null and basis_law !~ '제\\s*[0-9]+\\s*조'",
                "select code4, name, basis_law from industry where status='ACTIVE' and basis_law is not null and basis_law !~ '제\\s*[0-9]+\\s*조' order by code4 limit 30"));
        r.add(check("Q-04", "삭제된 업종을 가리키는 유효 관계", "제한·허용 관계가 삭제 업종에 남아 있습니다. 관계 삭제 요청으로 정리하세요.",
                "select count(*) from v_relation_current r join industry i on i.code4 in (r.restrict_code, r.allow_code) where i.status='DELETED'",
                "select r.restrict_code, r.restrict_name, r.allow_code, r.allow_name, i.code4 as deleted_code from v_relation_current r join industry i on i.code4 in (r.restrict_code, r.allow_code) where i.status='DELETED' order by r.id limit 30"));
        r.add(check("Q-05", "업종 DB에 없는 코드를 쓰는 유효 관계", "고아 관계입니다.",
                "select count(*) from v_relation_current r where not exists (select 1 from industry i where i.code4=r.restrict_code) or not exists (select 1 from industry i where i.code4=r.allow_code)",
                "select r.restrict_code, r.restrict_name, r.allow_code, r.allow_name from v_relation_current r where not exists (select 1 from industry i where i.code4=r.restrict_code) or not exists (select 1 from industry i where i.code4=r.allow_code) limit 30"));
        r.add(check("Q-06", "자기 자신 또는 반대 방향 관계(순환)", "제한→허용이 서로를 가리킵니다.",
                "select count(*) from v_relation_current a join v_relation_current b on a.restrict_code=b.allow_code and a.allow_code=b.restrict_code and a.id<b.id",
                "select a.restrict_code, a.restrict_name, a.allow_code, a.allow_name from v_relation_current a join v_relation_current b on a.restrict_code=b.allow_code and a.allow_code=b.restrict_code and a.id<b.id limit 30"));
        r.add(check("Q-07", "최종변경일이 비어 있는 활성 업종", "변경 추적 기준일이 없습니다(원본 데이터 특성일 수 있음).",
                "select count(*) from industry where status='ACTIVE' and last_changed is null",
                "select code4, name, classification_code from industry where status='ACTIVE' and last_changed is null order by code4 limit 30"));
        r.add(check("Q-08", "이력에 업종코드가 없거나 4자리가 아닌 행", "원본 이력 중 코드가 비었거나 복수 코드가 적힌 행입니다(원문 보존).",
                "select count(*) from industry_history where code4 is null or code4 !~ '^[0-9]{4}$'",
                "select legacy_no, code4, industry_name, change_type, change_date from industry_history where code4 is null or code4 !~ '^[0-9]{4}$' order by id limit 30"));
        r.add(check("Q-09", "이름 규칙 경고 후보(60자 초과 · 「」 · 제N조 · '그 밖에')", "설계 04 RPTR-006. 업종명 정의 기준은 발주처 합의가 필요합니다.",
                "select count(*) from industry where status='ACTIVE' and (char_length(name)>60 or name ~ '[「」]' or name ~ '제\\s*[0-9]+\\s*조' or name like '%그 밖에%')",
                "select code4, name from industry where status='ACTIVE' and (char_length(name)>60 or name ~ '[「」]' or name ~ '제\\s*[0-9]+\\s*조' or name like '%그 밖에%') order by code4 limit 30"));
        return r;
    }

    public Map<String, Object> byClass() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rows", jdbc.queryForList("""
                select c.code, c.name, count(i.id) filter (where i.status='ACTIVE') as active,
                       count(i.id) filter (where i.status='DELETED') as deleted
                from classification c left join industry i on i.classification_code=c.code group by c.code, c.name order by c.code"""));
        return m;
    }
}
