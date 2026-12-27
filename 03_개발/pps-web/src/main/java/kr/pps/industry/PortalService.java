package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.*;

/** 플랫폼 메뉴(사이드바·메인 카드)와 게시판. 메뉴는 관리자 화면에서 고친다. */
@Service
public class PortalService {
    public static final List<String> AUDIENCES = List.of("ALL", "LOGIN", "STAFF", "CONSULT", "DOCS", "AUDIT", "ADMIN");
    public static final Map<String, String> AUDIENCE_LABEL = new LinkedHashMap<>();
    public static final Map<String, String> KINDS = new LinkedHashMap<>();
    static {
        AUDIENCE_LABEL.put("ALL", "누구나");
        AUDIENCE_LABEL.put("LOGIN", "로그인한 사용자");
        AUDIENCE_LABEL.put("STAFF", "업종 DB 담당(검토·승인·감사·관리자)");
        AUDIENCE_LABEL.put("CONSULT", "상담(상담사·자료 담당·검토자·관리자)");
        AUDIENCE_LABEL.put("DOCS", "자료 담당·관리자");
        AUDIENCE_LABEL.put("AUDIT", "감사자·관리자");
        AUDIENCE_LABEL.put("ADMIN", "관리자");
        KINDS.put("NOTICE", "공지"); KINDS.put("ISSUE", "이슈"); KINDS.put("FREE", "게시");
    }
    private static final Map<String, Set<String>> ALLOW = Map.of(
            "STAFF", Set.of("REVIEWER", "APPROVER", "AUDITOR", "ADMIN"),
            "CONSULT", Set.of("AGENT", "AGENCY_ADMIN", "REVIEWER", "ADMIN"),
            "DOCS", Set.of("AGENCY_ADMIN", "ADMIN"),
            "AUDIT", Set.of("AUDITOR", "ADMIN"),
            "ADMIN", Set.of("ADMIN"));

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public PortalService(JdbcTemplate jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

    static boolean allowed(String audience, Authentication a) {
        if ("ALL".equals(audience)) return true;
        if ("LOGIN".equals(audience)) return !Gate.guest(a);
        if (a == null) return false;
        Set<String> ok = ALLOW.getOrDefault(audience, Set.of());
        return a.getAuthorities().stream().anyMatch(g -> ok.contains(g.getAuthority().replace("ROLE_", "")));
    }

    private List<Map<String, Object>> visible(Authentication a) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("select * from portal_menu where enabled order by sort_no, id")) {
            if (!allowed((String) r.get("audience"), a)) continue;
            Map<String, Object> m = new LinkedHashMap<>(r);
            String href = (String) r.get("href");
            m.put("external", href.startsWith("http"));
            m.put("soon", "SOON".equals(r.get("status")));
            m.put("active", false);
            out.add(m);
        }
        return out;
    }

    /** 사이드바 트리. path 는 컨텍스트를 뺀 요청 경로, query 는 쿼리 문자열(없으면 null). */
    public List<Map<String, Object>> tree(Authentication a, String path, String query) {
        List<Map<String, Object>> all = visible(a), tops = new ArrayList<>();
        Map<Object, Map<String, Object>> byId = new HashMap<>();
        for (Map<String, Object> m : all) if (m.get("parent_id") == null) { m.put("children", new ArrayList<Map<String, Object>>()); m.put("open", false); tops.add(m); byId.put(m.get("id"), m); }
        Map<String, Object> best = null; int bestScore = -1;
        for (Map<String, Object> m : all) {
            if (m.get("parent_id") == null) continue;
            Map<String, Object> p = byId.get(m.get("parent_id"));
            if (p == null) continue;
            @SuppressWarnings("unchecked") List<Map<String, Object>> ch = (List<Map<String, Object>>) p.get("children");
            ch.add(m);
            int s = score((String) m.get("href"), path, query);
            if (s > bestScore) { bestScore = s; best = m; }
        }
        if (best != null && bestScore >= 0) { best.put("active", true); byId.get(best.get("parent_id")).put("open", true); }
        else for (Map<String, Object> t : tops) if (score((String) t.get("href"), path, query) >= 0) t.put("active", true);
        return tops;
    }

    static int score(String href, String path, String query) {
        if (href.startsWith("http") || path == null) return -1;
        int q = href.indexOf('?');
        String hp = q < 0 ? href : href.substring(0, q), hq = q < 0 ? null : href.substring(q + 1);
        boolean hit = path.equals(hp) || (!hp.equals("/") && path.startsWith(hp + "/"));
        if (!hit) return -1;
        if (hq == null) return hp.length() * 2;
        return (query != null && query.contains(hq)) ? hp.length() * 2 + 1 : hp.length() * 2 - 1;
    }

    /** 메인 화면 서비스 카드: show_home 인 하위 메뉴. metrics 는 href → [숫자, 설명]. */
    public List<Map<String, Object>> homeCards(Authentication a, Map<String, Object[]> metrics) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : visible(a)) {
            if (m.get("parent_id") == null || !Boolean.TRUE.equals(m.get("show_home"))) continue;
            Object[] mt = metrics.get((String) m.get("href"));
            m.put("metric", mt == null ? null : mt[0]); m.put("metricLabel", mt == null ? null : mt[1]);
            if (m.get("mark") == null) m.put("mark", ((String) m.get("title")).substring(0, Math.min(2, ((String) m.get("title")).length())));
            out.add(m);
        }
        return out;
    }

    // ---- 메뉴 관리 ----
    public List<Map<String, Object>> adminList() {
        return jdbc.queryForList("""
                select m.*, p.title as parent_title, coalesce(p.sort_no, m.sort_no) as gsort
                from portal_menu m left join portal_menu p on p.id = m.parent_id
                order by gsort, coalesce(m.parent_id, m.id), (m.parent_id is not null), m.sort_no, m.id""");
    }
    public List<Map<String, Object>> tops() { return jdbc.queryForList("select id, title from portal_menu where parent_id is null order by sort_no, id"); }
    public Map<String, Object> menu(long id) { var l = jdbc.queryForList("select * from portal_menu where id=?", id); return l.isEmpty() ? null : l.get(0); }

    /** 저장. 오류가 있으면 문구를, 없으면 null 을 돌려준다. */
    public String saveMenu(String actor, Long id, Map<String, String> f) {
        String title = f.getOrDefault("title", "").trim(), href = f.getOrDefault("href", "").trim();
        String descr = f.getOrDefault("descr", "").trim(), mark = f.getOrDefault("mark", "").trim();
        String audience = f.getOrDefault("audience", "ALL"), status = "SOON".equals(f.get("status")) ? "SOON" : "READY";
        Long parent = f.getOrDefault("parentId", "").isBlank() ? null : Long.valueOf(f.get("parentId"));
        int sort;
        try { sort = Integer.parseInt(f.getOrDefault("sortNo", "100").trim()); } catch (NumberFormatException e) { return "순서는 숫자로 적으세요."; }
        if (title.isEmpty() || title.length() > 40) return "메뉴 이름을 1~40자로 적으세요.";
        boolean internal = href.startsWith("/") && !href.startsWith("//"), external = href.matches("https?://[^\\s\"'<>]+");
        if (!(internal || external) || href.length() > 300 || href.matches(".*[\\s\"'<>].*")) return "주소는 /로 시작하는 화면 경로나 http(s):// 주소로 적으세요.";
        if (descr.length() > 200) return "설명은 200자까지입니다.";
        if (mark.length() > 6) return "표시 글자는 6자까지입니다.";
        if (!AUDIENCES.contains(audience)) return "보이는 대상을 고르세요.";
        if (parent != null) {
            Map<String, Object> p = menu(parent);
            if (p == null || p.get("parent_id") != null) return "상위 메뉴는 최상위 메뉴만 고를 수 있습니다.";
            if (parent.equals(id)) return "자기 자신을 상위로 둘 수 없습니다.";
        }
        if (id != null && parent != null && jdbc.queryForObject("select count(*) from portal_menu where parent_id=?", Integer.class, id) > 0) return "하위 메뉴가 있는 메뉴는 다른 메뉴 아래로 옮길 수 없습니다.";
        boolean home = "on".equals(f.get("showHome")) || "true".equals(f.get("showHome")), enabled = "on".equals(f.get("enabled")) || "true".equals(f.get("enabled"));
        Object[] v = {parent, title, href, descr.isEmpty() ? null : descr, mark.isEmpty() ? null : mark, sort, audience, status, home, enabled, actor};
        if (id == null) {
            jdbc.update("insert into portal_menu(parent_id,title,href,descr,mark,sort_no,audience,status,show_home,enabled,updated_by) values (?,?,?,?,?,?,?,?,?,?,?)", v);
            audit.log(actor, "MENU_CREATE", title, href);
        } else {
            Object[] w = Arrays.copyOf(v, v.length + 1); w[v.length] = id;
            if (jdbc.update("update portal_menu set parent_id=?,title=?,href=?,descr=?,mark=?,sort_no=?,audience=?,status=?,show_home=?,enabled=?,updated_by=?,updated_at=now() where id=?", w) == 0) return "메뉴를 찾을 수 없습니다.";
            audit.log(actor, "MENU_UPDATE", title, href);
        }
        return null;
    }

    public String deleteMenu(String actor, long id) {
        Map<String, Object> m = menu(id);
        if (m == null) return "메뉴를 찾을 수 없습니다.";
        if (jdbc.queryForObject("select count(*) from portal_menu where parent_id=?", Integer.class, id) > 0) return "하위 메뉴를 먼저 지우거나 옮기세요.";
        if ("/admin/menu".equals(m.get("href"))) return "메뉴 관리 메뉴는 지울 수 없습니다.";
        jdbc.update("delete from portal_menu where id=?", id);
        audit.log(actor, "MENU_DELETE", (String) m.get("title"), (String) m.get("href"));
        return null;
    }

    // ---- 게시판 ----
    public List<Map<String, Object>> posts(String kind, int limit, int offset) {
        boolean k = kind != null && KINDS.containsKey(kind);
        return jdbc.queryForList("select id, kind, title, pinned, created_by, created_at from board_post where not deleted" + (k ? " and kind=?" : "")
                + " order by pinned desc, id desc limit ? offset ?", k ? new Object[]{kind, limit, offset} : new Object[]{limit, offset});
    }
    public long postCount(String kind) {
        boolean k = kind != null && KINDS.containsKey(kind);
        return jdbc.queryForObject("select count(*) from board_post where not deleted" + (k ? " and kind=?" : ""), Long.class, k ? new Object[]{kind} : new Object[]{});
    }
    public Map<String, Object> post(long id) { var l = jdbc.queryForList("select * from board_post where id=? and not deleted", id); return l.isEmpty() ? null : l.get(0); }

    /** 첨부 파일 규칙: 글 하나에 5개, 파일 하나 20MB, 문서·그림·압축 파일만. */
    public static final int FILE_MAX = 5;
    public static final long FILE_BYTES = 20L * 1024 * 1024;
    public static final java.util.Set<String> FILE_EXT = java.util.Set.of("pdf", "hwp", "hwpx", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "zip", "png", "jpg", "jpeg", "gif");

    public List<Map<String, Object>> files(long postId) {
        return jdbc.queryForList("select id, name, size from board_file where post_id=? order by id", postId);
    }

    /** 내려받을 파일(지워진 글의 파일은 주지 않는다). 없으면 null. */
    public Map<String, Object> file(long fileId) {
        var l = jdbc.queryForList("select f.name, f.size, f.data from board_file f join board_post p on p.id=f.post_id where f.id=? and not p.deleted", fileId);
        return l.isEmpty() ? null : l.get(0);
    }

    private static String fileName(org.springframework.web.multipart.MultipartFile mf) {
        String n = mf.getOriginalFilename() == null ? "" : mf.getOriginalFilename().replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>:|?*]", "").strip();
        return n.length() > 200 ? n.substring(n.length() - 200) : n;
    }

    private String checkFiles(Long id, List<org.springframework.web.multipart.MultipartFile> add, List<Long> remove) {
        int keep = 0;
        if (id != null) for (Map<String, Object> f : files(id)) if (!remove.contains(((Number) f.get("id")).longValue())) keep++;
        if (keep + add.size() > FILE_MAX) return "첨부 파일은 글 하나에 " + FILE_MAX + "개까지 올릴 수 있습니다.";
        for (var mf : add) {
            String n = fileName(mf), ext = n.contains(".") ? n.substring(n.lastIndexOf('.') + 1).toLowerCase() : "";
            if (n.isEmpty() || !FILE_EXT.contains(ext)) return "올릴 수 없는 파일입니다: " + n + " (문서·그림·압축 파일만 올릴 수 있습니다)";
            if (mf.getSize() > FILE_BYTES) return "파일이 너무 큽니다: " + n + " (파일 하나에 20MB 까지)";
        }
        return null;
    }

    public String savePost(String actor, boolean admin, Long id, Map<String, String> f) { return savePost(actor, admin, id, f, List.of(), List.of()); }

    @org.springframework.transaction.annotation.Transactional
    public String savePost(String actor, boolean admin, Long id, Map<String, String> f, List<org.springframework.web.multipart.MultipartFile> upload, List<Long> remove) {
        List<org.springframework.web.multipart.MultipartFile> add = upload.stream().filter(x -> x != null && !x.isEmpty()).toList();
        String kind = f.getOrDefault("kind", "FREE"), title = f.getOrDefault("title", "").trim(), body = f.getOrDefault("body", "").trim();
        if (!KINDS.containsKey(kind)) return "구분을 고르세요.";
        if ("NOTICE".equals(kind) && !admin) return "공지는 관리자만 올릴 수 있습니다.";
        if (title.length() < 2 || title.length() > 200) return "제목을 2~200자로 적으세요.";
        if (body.length() < 2 || body.length() > 20000) return "내용을 2~20,000자로 적으세요.";
        boolean pinned = admin && "on".equals(f.get("pinned"));
        if (id != null) {
            Map<String, Object> own = post(id);
            if (own == null) return "글을 찾을 수 없습니다.";
            if (!admin && !actor.equals(own.get("created_by"))) return "본인이 쓴 글만 고칠 수 있습니다.";
        }
        String fileErr = checkFiles(id, add, remove);
        if (fileErr != null) return fileErr;
        long postId;
        if (id == null) {
            postId = jdbc.queryForObject("insert into board_post(kind,title,body,pinned,created_by) values (?,?,?,?,?) returning id", Long.class, kind, title, body, pinned, actor);
            audit.log(actor, "POST_CREATE", kind, title.length() + "자");
        } else {
            Map<String, Object> p = post(id);
            if (p == null) return "글을 찾을 수 없습니다.";
            if (!admin && !actor.equals(p.get("created_by"))) return "본인이 쓴 글만 고칠 수 있습니다.";
            jdbc.update("update board_post set kind=?,title=?,body=?,pinned=?,updated_by=?,updated_at=now() where id=?", kind, title, body, pinned, actor, id);
            audit.log(actor, "POST_UPDATE", String.valueOf(id), null);
            postId = id;
        }
        for (Long rid : remove) if (jdbc.update("delete from board_file where id=? and post_id=?", rid, postId) > 0) audit.log(actor, "POST_FILE_DELETE", String.valueOf(postId), null);
        for (var mf : add) {
            byte[] data;
            try { data = mf.getBytes(); } catch (java.io.IOException e) { throw new IllegalStateException("첨부 파일을 읽지 못했습니다."); }
            jdbc.update("insert into board_file(post_id, name, size, data, created_by) values (?,?,?,?,?)", postId, fileName(mf), (long) data.length, data, actor);
            audit.log(actor, "POST_FILE_ADD", String.valueOf(postId), data.length / 1024 + "KB");
        }
        return null;
    }

    public String deletePost(String actor, boolean admin, long id) {
        Map<String, Object> p = post(id);
        if (p == null) return "글을 찾을 수 없습니다.";
        if (!admin && !actor.equals(p.get("created_by"))) return "본인이 쓴 글만 지울 수 있습니다.";
        jdbc.update("update board_post set deleted=true, updated_by=?, updated_at=now() where id=?", actor, id);
        audit.log(actor, "POST_DELETE", String.valueOf(id), null);
        return null;
    }
}
