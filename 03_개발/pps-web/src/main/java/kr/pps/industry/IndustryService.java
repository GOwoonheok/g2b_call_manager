package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

@Service
public class IndustryService {
    private static final Map<String, String> SORTS = Map.of(
            "no", "i.id", "code", "i.code4", "name", "i.name",
            "class", "i.classification_code", "changed", "i.last_changed");
    private final JdbcTemplate jdbc;

    public IndustryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Page(List<Map<String, Object>> rows, long total, int page, int size, int pages) {}

    public List<Map<String, Object>> classifications() {
        return jdbc.queryForList("select code, name from classification order by code");
    }

    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("active", jdbc.queryForObject("select count(*) from industry where status='ACTIVE'", Long.class));
        m.put("deleted", jdbc.queryForObject("select count(*) from industry where status='DELETED'", Long.class));
        m.put("history", jdbc.queryForObject("select count(*) from industry_history", Long.class));
        m.put("relations", jdbc.queryForObject("select count(*) from v_relation_current", Long.class));
        m.put("classes", jdbc.queryForObject("select count(*) from classification", Long.class));
        return m;
    }

    private static int clampSize(int size) {
        return (size == 10 || size == 30 || size == 50 || size == 100) ? size : 30;
    }

    public Page list(String keyword, LocalDate from, LocalDate to, boolean includeDeleted,
                     List<String> classes, String sort, String order, int size, int page) {
        StringBuilder w = new StringBuilder(" where 1=1");
        List<Object> p = new ArrayList<>();
        if (!includeDeleted) w.append(" and i.status='ACTIVE'");
        if (keyword != null && !keyword.isBlank()) {
            w.append(" and (i.code4 like ? or i.name ilike ?)");
            p.add(escape(keyword.strip()) + "%");
            p.add("%" + escape(keyword.strip()) + "%");
        }
        if (from != null) { w.append(" and i.last_changed >= ?"); p.add(java.sql.Date.valueOf(from)); }
        if (to != null) { w.append(" and i.last_changed <= ?"); p.add(java.sql.Date.valueOf(to)); }
        if (classes != null && !classes.isEmpty()) {
            w.append(" and i.classification_code in (")
                    .append(String.join(",", Collections.nCopies(classes.size(), "?"))).append(")");
            p.addAll(classes);
        }
        size = clampSize(size);
        long total = jdbc.queryForObject("select count(*) from industry i" + w, Long.class, p.toArray());
        int pages = (int) Math.max(1, Math.ceil(total / (double) size));
        page = Math.min(Math.max(1, page), pages);
        String col = SORTS.getOrDefault(sort, "i.id");
        String dir = "desc".equalsIgnoreCase(order) ? "desc" : "asc";
        List<Object> q = new ArrayList<>(p);
        q.add(size);
        q.add((page - 1) * size);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select i.id, i.code4, i.name, i.classification_code, c.name as class_name, i.basis_law, i.related_rule,
                       i.validity, i.last_changed, i.status,
                       exists(select 1 from v_relation_current r where r.restrict_code=i.code4 or r.allow_code=i.code4) as has_rel
                from industry i join classification c on c.code = i.classification_code""" + w
                + " order by " + col + " " + dir + " nulls last, i.id limit ? offset ?", q.toArray());
        return new Page(rows, total, page, size, pages);
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public Map<String, Object> byCode(String code4) {
        List<Map<String, Object>> r = jdbc.queryForList("""
                select i.*, c.name as class_name from industry i left join classification c on c.code = i.classification_code
                where i.code4 = ?""", code4);
        return r.isEmpty() ? null : r.get(0);
    }

    public List<Map<String, Object>> historyOf(String code4) {
        return jdbc.queryForList("select * from industry_history where code4=? order by change_date desc nulls last, id desc", code4);
    }

    public List<Map<String, Object>> restrictedBy(String code4) {   // 이 업종이 제한업종인 관계 → 허용업종
        return jdbc.queryForList("select * from v_relation_current where restrict_code=? order by allow_code", code4);
    }

    public List<Map<String, Object>> allowedFor(String code4) {     // 이 업종이 허용업종인 관계 → 제한업종
        return jdbc.queryForList("select * from v_relation_current where allow_code=? order by restrict_code", code4);
    }

    public List<Map<String, Object>> pendingRequestsOf(String code4) {
        return jdbc.queryForList("""
                select id, req_type, status, created_by from change_request
                where (target_code4=? or target_code4_b=?) and status in ('DRAFT','SUBMITTED','NEEDS_FIX','SCHEDULED') order by id desc""", code4, code4);
    }

    public Page history(String keyword, LocalDate from, LocalDate to, List<String> types, int size, int page) {
        StringBuilder w = new StringBuilder(" where 1=1");
        List<Object> p = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            w.append(" and (code4 like ? or industry_name ilike ? or change_detail ilike ?)");
            p.add(escape(keyword.strip()) + "%");
            p.add("%" + escape(keyword.strip()) + "%");
            p.add("%" + escape(keyword.strip()) + "%");
        }
        if (from != null) { w.append(" and change_date >= ?"); p.add(java.sql.Date.valueOf(from)); }
        if (to != null) { w.append(" and change_date <= ?"); p.add(java.sql.Date.valueOf(to)); }
        if (types != null && !types.isEmpty()) {
            w.append(" and change_type in (").append(String.join(",", Collections.nCopies(types.size(), "?"))).append(")");
            p.addAll(types);
        }
        size = clampSize(size);
        long total = jdbc.queryForObject("select count(*) from industry_history" + w, Long.class, p.toArray());
        int pages = (int) Math.max(1, Math.ceil(total / (double) size));
        page = Math.min(Math.max(1, page), pages);
        List<Object> q = new ArrayList<>(p);
        q.add(size);
        q.add((page - 1) * size);
        return new Page(jdbc.queryForList("select * from industry_history" + w
                + " order by change_date desc nulls last, id desc limit ? offset ?", q.toArray()), total, page, size, pages);
    }

    /** 관계 화면: 이벤트 로그(원본 740행과 같은 단위) 또는 현재 유효 관계. */
    public Page relations(String keyword, boolean currentOnly, int size, int page) {
        String table = currentOnly ? "v_relation_current" : "relation_event";
        StringBuilder w = new StringBuilder(" where 1=1");
        List<Object> p = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            w.append(" and (restrict_code like ? or allow_code like ? or restrict_name ilike ? or allow_name ilike ?)");
            String k = escape(keyword.strip());
            p.add(k + "%"); p.add(k + "%"); p.add("%" + k + "%"); p.add("%" + k + "%");
        }
        size = clampSize(size);
        long total = jdbc.queryForObject("select count(*) from " + table + w, Long.class, p.toArray());
        int pages = (int) Math.max(1, Math.ceil(total / (double) size));
        page = Math.min(Math.max(1, page), pages);
        List<Object> q = new ArrayList<>(p);
        q.add(size);
        q.add((page - 1) * size);
        return new Page(jdbc.queryForList("select * from " + table + w + " order by id limit ? offset ?", q.toArray()), total, page, size, pages);
    }

    public List<Map<String, Object>> exportIndustries(String keyword, boolean includeDeleted, List<String> classes) {
        return exportAll(keyword, includeDeleted, classes);
    }

    private List<Map<String, Object>> exportAll(String keyword, boolean includeDeleted, List<String> classes) {
        List<Map<String, Object>> all = new ArrayList<>();
        int page = 1;
        while (true) {
            Page pg = list(keyword, null, null, includeDeleted, classes, "no", "asc", 100, page);
            all.addAll(pg.rows());
            if (page >= pg.pages()) break;
            page++;
        }
        return all;
    }

    public List<String> changeTypes() {
        return jdbc.queryForList("select distinct change_type from industry_history order by 1", String.class);
    }
}
