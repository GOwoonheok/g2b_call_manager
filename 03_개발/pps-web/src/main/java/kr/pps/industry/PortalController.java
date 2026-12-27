package kr.pps.industry;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.*;

/** G2B 업무지원 플랫폼: 홈(전체 대시보드), 게시판, 메뉴 관리. */
@Controller
public class PortalController {
    private static final String WRITERS = "hasAnyRole('REVIEWER','APPROVER','AGENT','AGENCY_ADMIN','ADMIN')";
    private final PortalService portal;
    private final ReportService report;
    private final ChangeService changes;
    private final IndustryService industries;
    private final JdbcTemplate jdbc;

    public PortalController(PortalService portal, ReportService report, ChangeService changes, IndustryService industries, JdbcTemplate jdbc) {
        this.portal = portal; this.report = report; this.changes = changes; this.industries = industries; this.jdbc = jdbc;
    }

    /** 모든 화면의 사이드바 메뉴. */
    @ControllerAdvice
    public static class MenuAdvice {
        private final PortalService portal;
        public MenuAdvice(PortalService portal) { this.portal = portal; }

        @ModelAttribute("actorName")
        String actorName(HttpServletRequest req) {
            var s = req.getSession(false);
            Object n = s == null ? null : s.getAttribute(Gate.NAME_ATTR);
            return n == null ? null : n.toString();
        }

        @ModelAttribute("menu")
        List<Map<String, Object>> menu(HttpServletRequest req, Authentication auth) {
            try {
                String path = req.getRequestURI().substring(req.getContextPath().length());
                return portal.tree(auth, path.isEmpty() ? "/" : path, req.getQueryString());
            } catch (Exception e) { return List.of(); }
        }
    }

    @GetMapping("/")
    String home(Model m, Authentication auth) {
        Map<String, Object> dash = report.dashboard(Gate.anonymous(auth) ? Gate.ANON : auth.getName(), java.time.YearMonth.now());
        Map<String, Object> sum = industries.summary();
        long waiting = changes.counts().getOrDefault("SUBMITTED", 0L);
        Long qnaOpen = jdbc.queryForObject("select count(*) from qna where not deleted and status='OPEN'", Long.class);
        Map<String, Object[]> metrics = new HashMap<>();
        metrics.put("/work", new Object[]{dash.get("openTotal"), "처리할 건"});
        metrics.put("/industries", new Object[]{sum.get("active"), "활성 업종"});
        metrics.put("/requests", new Object[]{waiting, "승인 대기"});
        metrics.put("/qna", new Object[]{qnaOpen, "응답 대기"});
        m.addAttribute("dash", dash); m.addAttribute("sum", sum); m.addAttribute("waiting", waiting); m.addAttribute("qnaOpen", qnaOpen);
        m.addAttribute("cards", portal.homeCards(auth, metrics));
        m.addAttribute("notices", portal.posts("NOTICE", 5, 0));
        m.addAttribute("issues", portal.posts("ISSUE", 5, 0));
        m.addAttribute("kinds", PortalService.KINDS);
        m.addAttribute("laws", jdbc.queryForList("select mst, name, kind, effective_date, amendment_type from law_version order by fetched_at desc, id desc limit 6"));
        m.addAttribute("recent", jdbc.queryForList("select change_date, code4, industry_name, change_type from industry_history order by change_date desc nulls last, id desc limit 6"));
        m.addAttribute("qna", jdbc.queryForList("select id, question, status, created_at from qna where not deleted order by id desc limit 5"));
        return "home";
    }

    // ---- 처리자 이름(로그인 없이 쓰는 사용자) ----
    @GetMapping("/who")
    String who() { return "who"; }

    @PostMapping("/who")
    String setWho(@RequestParam String name, HttpServletRequest req, Model m, RedirectAttributes ra) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (!n.matches("[\\p{L}\\p{N} ._-]{2,20}")) { m.addAttribute("error", "이름은 2~20자의 글자·숫자로 적으세요."); return "who"; }
        var s = req.getSession(true);
        s.setAttribute(Gate.NAME_ATTR, n);
        Object back = s.getAttribute("whoBack"); s.removeAttribute("whoBack");
        String to = back instanceof String b && b.startsWith("/") && !b.startsWith("//") ? b : "/";
        ra.addFlashAttribute("ok", n + " 님 이름으로 처리 기록이 남습니다. 방금 하려던 작업을 다시 눌러 주세요.");
        return "redirect:" + to;
    }

    @PostMapping("/who/clear")
    String clearWho(HttpServletRequest req) {
        var s = req.getSession(false);
        if (s != null) s.removeAttribute(Gate.NAME_ATTR);
        return "redirect:/";
    }

    // ---- 게시판 ----
    @GetMapping("/board")
    String board(@RequestParam(required = false) String kind, @RequestParam(defaultValue = "1") int page, Model m) {
        int size = 20, p = Math.max(1, page);
        long total = portal.postCount(kind);
        m.addAttribute("posts", portal.posts(kind, size, (p - 1) * size));
        m.addAttribute("kind", kind == null ? "" : kind); m.addAttribute("kinds", PortalService.KINDS);
        m.addAttribute("total", total); m.addAttribute("page", p); m.addAttribute("pages", Math.max(1, (total + size - 1) / size));
        return "board";
    }

    @GetMapping("/board/{id:\\d+}")
    String post(@PathVariable long id, Model m, Authentication auth) {
        Map<String, Object> p = portal.post(id);
        if (p == null) return "redirect:/board";
        m.addAttribute("p", p); m.addAttribute("kinds", PortalService.KINDS); m.addAttribute("files", portal.files(id));
        m.addAttribute("mine", !Gate.anonymous(auth) && (auth.getName().equals(p.get("created_by")) || isAdmin(auth)));
        return "board-post";
    }

    @GetMapping("/board/new")
    @PreAuthorize(WRITERS)
    String newPost(@RequestParam(defaultValue = "FREE") String kind, Model m, Authentication auth) {
        Map<String, Object> f = new HashMap<>(); f.put("kind", kind); f.put("title", ""); f.put("body", ""); f.put("pinned", false);
        return form(m, f, null, auth);
    }

    @GetMapping("/board/{id:\\d+}/edit")
    @PreAuthorize(WRITERS)
    String editPost(@PathVariable long id, Model m, Authentication auth) {
        Map<String, Object> p = portal.post(id);
        if (p == null) return "redirect:/board";
        return form(m, new HashMap<>(p), id, auth);
    }

    private String form(Model m, Map<String, Object> f, Long id, Authentication auth) {
        m.addAttribute("f", f); m.addAttribute("id", id); m.addAttribute("kinds", PortalService.KINDS); m.addAttribute("admin", isAdmin(auth));
        m.addAttribute("files", id == null ? List.of() : portal.files(id));
        return "board-form";
    }

    @PostMapping({"/board", "/board/{id:\\d+}"})
    @PreAuthorize(WRITERS)
    String savePost(@PathVariable(required = false) Long id, @RequestParam Map<String, String> p,
                    @RequestParam(name = "files", required = false) List<org.springframework.web.multipart.MultipartFile> files,
                    @RequestParam(name = "removeFile", required = false) List<Long> removeFile, Authentication auth, Model m, RedirectAttributes ra) {
        String err = portal.savePost(auth.getName(), isAdmin(auth), id, p, files == null ? List.of() : files, removeFile == null ? List.of() : removeFile);
        if (err != null) {
            Map<String, Object> f = new HashMap<>(p); f.put("pinned", "on".equals(p.get("pinned")));
            m.addAttribute("error", err);
            return form(m, f, id, auth);
        }
        ra.addFlashAttribute("ok", "저장했습니다.");
        return "redirect:/board";
    }

    /** 첨부 파일 내려받기. 게시판을 읽을 수 있으면 받을 수 있다. 브라우저가 열지 않고 저장하게 한다. */
    @GetMapping("/board/files/{fid:\\d+}")
    org.springframework.http.ResponseEntity<byte[]> boardFile(@PathVariable long fid) {
        Map<String, Object> f = portal.file(fid);
        if (f == null) return org.springframework.http.ResponseEntity.notFound().build();
        String name = java.net.URLEncoder.encode(String.valueOf(f.get("name")), java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .header("Content-Disposition", "attachment; filename*=UTF-8''" + name).header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .body((byte[]) f.get("data"));
    }

    @PostMapping("/board/{id:\\d+}/delete")
    @PreAuthorize(WRITERS)
    String deletePost(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        String err = portal.deletePost(auth.getName(), isAdmin(auth), id);
        ra.addFlashAttribute(err == null ? "ok" : "error", err == null ? "지웠습니다." : err);
        return "redirect:/board";
    }

    private static boolean isAdmin(Authentication a) { return a != null && a.getAuthorities().stream().anyMatch(g -> g.getAuthority().equals("ROLE_ADMIN")); }

    // ---- 관리자: 메뉴 관리 ----
    @GetMapping("/admin/menu")
    @PreAuthorize("hasRole('ADMIN')")
    String menus(Model m) {
        m.addAttribute("rows", portal.adminList()); m.addAttribute("aud", PortalService.AUDIENCE_LABEL);
        return "admin-menu";
    }

    @GetMapping({"/admin/menu/new", "/admin/menu/{id:\\d+}"})
    @PreAuthorize("hasRole('ADMIN')")
    String menuForm(@PathVariable(required = false) Long id, @RequestParam(required = false) Long parent, Model m) {
        Map<String, Object> f;
        if (id == null) {
            f = new HashMap<>(); f.put("title", ""); f.put("href", "/"); f.put("descr", ""); f.put("mark", ""); f.put("sort_no", 100);
            f.put("audience", "ALL"); f.put("status", "READY"); f.put("show_home", false); f.put("enabled", true); f.put("parent_id", parent);
        } else {
            Map<String, Object> r = portal.menu(id);
            if (r == null) return "redirect:/admin/menu";
            f = new HashMap<>(r);
        }
        return menuFormView(m, f, id);
    }

    private String menuFormView(Model m, Map<String, Object> f, Long id) {
        m.addAttribute("f", f); m.addAttribute("id", id); m.addAttribute("tops", portal.tops()); m.addAttribute("aud", PortalService.AUDIENCE_LABEL);
        return "admin-menu-form";
    }

    @PostMapping({"/admin/menu", "/admin/menu/{id:\\d+}"})
    @PreAuthorize("hasRole('ADMIN')")
    String saveMenu(@PathVariable(required = false) Long id, @RequestParam Map<String, String> p, Authentication auth, Model m, RedirectAttributes ra) {
        String err;
        try { err = portal.saveMenu(auth.getName(), id, p); } catch (NumberFormatException e) { err = "상위 메뉴 값이 올바르지 않습니다."; }
        if (err != null) {
            Map<String, Object> f = new HashMap<>();
            f.put("title", p.getOrDefault("title", "")); f.put("href", p.getOrDefault("href", "")); f.put("descr", p.getOrDefault("descr", "")); f.put("mark", p.getOrDefault("mark", ""));
            f.put("sort_no", p.getOrDefault("sortNo", "100")); f.put("audience", p.getOrDefault("audience", "ALL")); f.put("status", p.getOrDefault("status", "READY"));
            f.put("show_home", "on".equals(p.get("showHome"))); f.put("enabled", "on".equals(p.get("enabled")));
            Long par = null; try { par = p.getOrDefault("parentId", "").isBlank() ? null : Long.valueOf(p.get("parentId")); } catch (NumberFormatException ignore) { }
            f.put("parent_id", par);
            m.addAttribute("error", err);
            return menuFormView(m, f, id);
        }
        ra.addFlashAttribute("ok", "메뉴를 저장했습니다. 사이드바와 메인 화면에 바로 반영됩니다.");
        return "redirect:/admin/menu";
    }

    @PostMapping("/admin/menu/{id:\\d+}/delete")
    @PreAuthorize("hasRole('ADMIN')")
    String deleteMenu(@PathVariable long id, Authentication auth, RedirectAttributes ra) {
        String err = portal.deleteMenu(auth.getName(), id);
        ra.addFlashAttribute(err == null ? "ok" : "error", err == null ? "메뉴를 지웠습니다." : err);
        return "redirect:/admin/menu";
    }
}
