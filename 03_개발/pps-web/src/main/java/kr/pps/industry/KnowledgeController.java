package kr.pps.industry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 지식관리: 기관특화 검색 서비스의 자료 관리(/admin/v1)를 플랫폼 화면으로 제공한다.
 * 조회는 누구나, 등록·교체·삭제·공개 전환·작업 조작은 로그인한 자료 담당·관리자만.
 */
@Controller
public class KnowledgeController {
    private static final String EDITORS = "hasAnyRole('AGENCY_ADMIN','ADMIN')";
    private static final Set<String> EXT = Set.of("pdf", "docx", "hwpx", "hwp", "xlsx", "xls", "csv", "txt", "md", "ppt", "pptx");
    private final AgencyClient agency;
    private final AuditService audit;

    private final PageRenderer pages;
    private final PdfOcrService ocr;
    private final KgService kg;

    public KnowledgeController(AgencyClient agency, AuditService audit, PageRenderer pages, PdfOcrService ocr, KgService kg) { this.agency = agency; this.audit = audit; this.pages = pages; this.ocr = ocr; this.kg = kg; }

    /** 발표 자료면 원본을 플랫폼에 보관한다(슬라이드를 그림으로 보여 주려고). 실패해도 등록은 이미 됐으므로 막지 않는다. */
    private void keepSlides(Payload pl, Map<String, Object> r, MultipartFile file, Authentication a) {
        if (pl.slides() <= 0 || !(r.get("doc_id") instanceof Number d) || !(r.get("version") instanceof Number v)) return;
        try { pages.saveSlideSource(d.longValue(), v.intValue(), file.getOriginalFilename(), pl.slides(), file.getSize(), () -> open(file), a.getName()); }
        catch (RuntimeException e) { /* 원본 보관 실패: 근거 보기는 글로 보여 준다 */ }
    }

    private static String who(Authentication a) { return Gate.anonymous(a) ? null : a.getName(); }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** 화면 공통. 연결되지 않았으면 false 를 돌려주고 안내만 보여 준다. */
    private boolean ready(Model m) {
        m.addAttribute("configured", agency.configured());
        return agency.configured();
    }

    @GetMapping("/kb")
    String overview(Authentication a, Model m) {
        if (ready(m)) try {
            m.addAttribute("st", agency.adminGet(who(a), "/stats"));
            m.addAttribute("recent", agency.adminGet(who(a), "/documents?page=1&size=5").getOrDefault("items", List.of()));
            m.addAttribute("jobs", agency.adminGet(who(a), "/jobs?page=1&size=5").getOrDefault("items", List.of()));
        } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb";
    }

    @GetMapping("/kb/docs")
    String docs(@RequestParam(required = false) String q, @RequestParam(required = false) String kind, @RequestParam(required = false) String status,
                @RequestParam(required = false) String visibility, @RequestParam(defaultValue = "1") int page, Authentication a, Model m) {
        m.addAttribute("q", q == null ? "" : q); m.addAttribute("kind", kind == null ? "" : kind); m.addAttribute("status", status == null ? "" : status);
        m.addAttribute("visibility", visibility == null ? "" : visibility); m.addAttribute("page", Math.max(1, page));
        m.addAttribute("items", List.of()); m.addAttribute("total", 0); m.addAttribute("pages", 1);
        if (ready(m)) try {
            StringBuilder p = new StringBuilder("/documents?size=20&page=" + Math.max(1, page));
            if (q != null && !q.isBlank()) p.append("&q=").append(enc(q.trim()));
            if ("a".equals(kind) || "b".equals(kind)) p.append("&kind=").append(kind);
            if (status != null && Set.of("scheduled", "queued", "running", "indexed", "failed", "disabled").contains(status)) p.append("&status=").append(status);
            if ("internal".equals(visibility) || "public".equals(visibility)) p.append("&visibility=").append(visibility);
            Map<String, Object> r = agency.adminGet(who(a), p.toString());
            long total = r.get("total") instanceof Number n ? n.longValue() : 0;
            m.addAttribute("items", r.getOrDefault("items", List.of())); m.addAttribute("total", total); m.addAttribute("pages", Math.max(1, (total + 19) / 20));
            boolean active = r.get("items") instanceof List<?> li && li.stream().anyMatch(o -> o instanceof Map<?, ?> jm && ("running".equals(jm.get("status")) || "queued".equals(jm.get("status"))));
            m.addAttribute("active", active);
        } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb-docs";
    }

    @GetMapping("/kb/docs/{id:\\d+}")
    String doc(@PathVariable long id, Authentication a, Model m, RedirectAttributes ra) {
        if (!ready(m)) return "redirect:/kb";
        try {
            m.addAttribute("d", agency.adminGet(who(a), "/documents/" + id));
            try { m.addAttribute("chunks", agency.adminGet(who(a), "/documents/" + id + "/chunks?page=1&size=5").getOrDefault("items", List.of())); }
            catch (AgencyClient.AgencyException e) { m.addAttribute("chunks", List.of()); }
            m.addAttribute("quality", quality(id, a));
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/kb/docs"; }
        return "kb-doc";
    }

    /** 글자 깨짐 점검: 청크를 최대 300개(앞·가운데·뒤 100개씩) 읽어, 글자 코드("/g123")로 깨진 조각의 비율을 센다. 문제없으면 null. */
    private Map<String, Object> quality(long id, Authentication a) {
        try {
            Map<String, Object> first = agency.adminGet(who(a), "/documents/" + id + "/chunks?page=1&size=100");
            long total = first.get("total") instanceof Number n ? n.longValue() : 0;
            List<Object> items = new ArrayList<>(first.get("items") instanceof List<?> l ? l : List.of());
            long pages = (total + 99) / 100;
            for (long p : new long[]{(pages + 1) / 2, pages}) if (p > 1 && items.size() < 300)
                if (agency.adminGet(who(a), "/documents/" + id + "/chunks?page=" + p + "&size=100").get("items") instanceof List<?> l) items.addAll(l);
            int n = 0, some = 0, heavy = 0;
            for (Object o : items) if (o instanceof Map<?, ?> c) {
                double g = ConsultController.garble(String.valueOf(c.get("text"))); n++;
                if (g > 0) some++; if (g >= ConsultController.GARBLE_LIMIT) heavy++;
            }
            if (n == 0 || some * 100 / n < 5) return null;
            return Map.of("sample", n, "total", total, "some", some * 100 / n, "heavy", heavy * 100 / n);
        } catch (RuntimeException e) { return null; }
    }

    /** 문서의 최근 처리 작업 진행률(화면이 몇 초마다 묻는다). */
    @GetMapping("/kb/docs/{id:\\d+}/progress")
    @org.springframework.web.bind.annotation.ResponseBody
    Map<String, Object> progress(@PathVariable long id, Authentication a) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            Object jid = agency.adminGet(who(a), "/documents/" + id).get("latest_job_id");
            if (jid == null) { out.put("status", "none"); return out; }
            jobView(out, agency.adminGet(who(a), "/jobs/" + jid));
        } catch (AgencyClient.AgencyException e) { out.put("error", "진행 상태를 읽지 못했습니다."); }
        return out;
    }

    private static void jobView(Map<String, Object> out, Map<String, Object> j) {
        for (String k : List.of("job_id", "status", "stage", "progress")) out.put(k, j.get(k));
        List<Map<String, Object>> steps = new ArrayList<>();
        if (j.get("steps") instanceof List<?> ls) for (Object o : ls) if (o instanceof Map<?, ?> s) {
            Map<String, Object> st = new LinkedHashMap<>(); st.put("stage", s.get("stage")); st.put("status", s.get("status")); st.put("progress", s.get("progress")); st.put("message", s.get("message")); steps.add(st);
        }
        out.put("steps", steps);
    }

    /** 작업 한 건의 진행률(작업 상세 화면이 몇 초마다 묻는다). */
    @GetMapping("/kb/jobs/{id:\\d+}/progress")
    @org.springframework.web.bind.annotation.ResponseBody
    Map<String, Object> jobProgress(@PathVariable long id, Authentication a) {
        Map<String, Object> out = new LinkedHashMap<>();
        try { jobView(out, agency.adminGet(who(a), "/jobs/" + id)); }
        catch (AgencyClient.AgencyException e) { out.put("error", "진행 상태를 읽지 못했습니다."); }
        return out;
    }

    @GetMapping("/kb/new")
    @PreAuthorize(EDITORS)
    String form(Authentication a, Model m) {
        if (ready(m)) try { m.addAttribute("me", agency.adminGet(who(a), "/me")); m.addAttribute("now", nowRule(a)); } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb-new";
    }

    /** 바로 처리 설정: {enabled, mb}. 관리자가 "지식 처리 설정"에서 정한 값이며, 읽지 못하면 바로 처리하지 않는다. */
    private Map<String, Object> nowRule(Authentication a) {
        try {
            Object s = agency.sysGet(a.getName(), "/settings/processing?org_code=" + agency.org()).get("settings");
            if (s instanceof Map<?, ?> sm && sm.get("now_max_file_mb") instanceof Number n)
                return Map.of("enabled", Boolean.TRUE.equals(sm.get("now_enabled")), "mb", n.intValue(), "start", String.valueOf(sm.get("window_start")), "chunks", String.valueOf(sm.get("now_max_chunks")));
        } catch (RuntimeException e) { /* 아래 기본값 */ }
        return Map.of("enabled", false, "mb", 0, "start", "", "chunks", "");
    }

    /** 처리 시점 정하기. auto 는 파일 크기가 설정한 상한 이하면 바로, 넘으면 밤에 처리한다. */
    private String runMode(String asked, long bytes, Authentication a) {
        if ("now".equals(asked)) return "now";
        if (!"auto".equals(asked)) return "night";
        Map<String, Object> r = nowRule(a);
        return (boolean) r.get("enabled") && bytes <= (int) r.get("mb") * 1024L * 1024 ? "now" : "night";
    }

    private static String sizeOf(long b) { return b >= 1024 * 1024 ? String.format("%.1fMB", b / 1048576.0) : Math.max(1, b / 1024) + "KB"; }

    private static String checkFile(MultipartFile f) {
        if (f == null || f.isEmpty()) return "파일을 고르세요.";
        String n = f.getOriginalFilename() == null ? "" : f.getOriginalFilename();
        int dot = n.lastIndexOf('.');
        if (dot < 0 || !EXT.contains(n.substring(dot + 1).toLowerCase())) return "올릴 수 있는 형식은 pdf, docx, hwpx, hwp, xlsx, xls, csv, txt, md, ppt, pptx 입니다.";
        if (f.getSize() > 100L * 1024 * 1024) return "파일은 100MB 까지 올릴 수 있습니다.";
        return null;
    }

    /** PDF 글꼴 검사: 글이 깨질 파일이면 안내 문구, 아니면 null. allow 가 true 면 검사하지 않는다. */
    private static String checkPdfText(MultipartFile f, boolean allow) {
        if (allow) return null;
        PdfQuality.Result q = PdfQuality.check(f);
        if (q == null || q.chars() < 200 || q.badPct() < 10) return null;
        return "이 PDF 는 글자의 약 " + q.badPct() + "%가 문자 정보 없는 글꼴로 되어 있어(" + q.sampled() + "쪽 표본), 등록하면 그 부분이 글자 코드(/g123)로 깨져 검색·답변에 쓸 수 없습니다. "
                + "\"깨지는 쪽을 AI 로 읽어서 등록(글자 인식)\"을 체크해 다시 올리거나, 원본 파일(hwp·hwpx·docx)로 올리세요. 그래도 그대로 올리려면 \"글자가 깨지는 PDF 도 등록\"을 체크하세요.";
    }

    /** 글자 인식으로 넘길 파일인가: 사용자가 골랐고, PDF 이며, 실제로 깨지는 파일일 때. */
    private boolean needsOcr(MultipartFile f, boolean ocr) {
        return ocr && checkPdfText(f, false) != null;
    }

    /** 글자 인식 작업을 맡기고 진행 화면으로 보낸다. 못 하면 안내 문구를 남기고 null. */
    private String startOcr(MultipartFile file, String title, String method, String path, Map<String, String> f, Authentication a, RedirectAttributes ra) {
        String why = ocr.unavailable();
        if (why != null) { ra.addFlashAttribute("error", why); return null; }
        try {
            PdfOcrService.Job j = ocr.submit(a.getName(), who(a), file.getOriginalFilename(), title, method, path, f, file.getInputStream());
            audit.log(a.getName(), "KB_OCR_START", String.valueOf(j.id), sizeOf(file.getSize()));
            ra.addFlashAttribute("ok", "글자 인식을 시작했습니다. 깨지는 쪽을 AI 가 읽은 뒤 자동으로 등록합니다. 이 화면을 닫아도 계속됩니다.");
            return "redirect:/kb/ocr/" + j.id;
        } catch (java.io.IOException e) { ra.addFlashAttribute("error", "파일을 받지 못했습니다."); return null; }
    }

    @GetMapping("/kb/ocr")
    @PreAuthorize(EDITORS)
    String ocrList(Model m) {
        m.addAttribute("items", ocr.list()); m.addAttribute("active", ocr.list().stream().anyMatch(PdfOcrService.Job::active));
        m.addAttribute("why", ocr.unavailable()); m.addAttribute("model", ocr.modelName());
        return "kb-ocr";
    }

    @GetMapping("/kb/ocr/{id:\\d+}")
    @PreAuthorize(EDITORS)
    String ocrOne(@PathVariable long id, Model m) {
        PdfOcrService.Job j = ocr.get(id);
        m.addAttribute("items", j == null ? List.of() : List.of(j)); m.addAttribute("active", j != null && j.active());
        m.addAttribute("why", ocr.unavailable()); m.addAttribute("model", ocr.modelName()); m.addAttribute("one", true);
        return "kb-ocr";
    }

    private static InputStream open(MultipartFile f) { try { return f.getInputStream(); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); } }

    /** 올릴 내용. 발표 자료(PPT·PPTX)는 슬라이드 글을 뽑은 .md 로 바꾼다. */
    private record Payload(String name, java.util.function.Supplier<InputStream> body, String note, int slides) {}

    private static Payload payload(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (!SlideText.isSlides(name)) return new Payload(name, () -> open(file), "", 0);
        SlideText.Result r;
        try (InputStream in = file.getInputStream()) { r = SlideText.convert(in, name); }
        catch (Exception e) { throw new AgencyClient.AgencyException("발표 자료를 읽지 못했습니다. 파일이 손상됐거나 암호가 걸려 있는지 확인하세요."); }
        if (r.chars() == 0) throw new AgencyClient.AgencyException("슬라이드에서 글을 찾지 못했습니다. 그림으로만 된 발표 자료는 PDF 로 바꿔 올리세요.");
        byte[] b = r.bytes();
        return new Payload(SlideText.mdName(name), () -> new java.io.ByteArrayInputStream(b), " 발표 자료 " + r.slides() + "장입니다. 검색에는 슬라이드의 글이 쓰이고, 근거 보기에서는 원본 슬라이드를 그림으로 보여 줍니다.", r.slides());
    }

    @PostMapping("/kb/docs")
    @PreAuthorize(EDITORS)
    String upload(@RequestParam MultipartFile file, @RequestParam String kind, @RequestParam(required = false) String title, @RequestParam(required = false) String category,
                  @RequestParam(defaultValue = "internal") String visibility, @RequestParam(defaultValue = "auto") String runMode,
                  @RequestParam(defaultValue = "false") boolean confirmDuplicate, @RequestParam(defaultValue = "false") boolean allowGarbled,
                  @RequestParam(name = "ocr", defaultValue = "false") boolean useOcr, Authentication a, RedirectAttributes ra) {
        String err = checkFile(file);
        boolean toOcr = err == null && needsOcr(file, useOcr);
        if (err == null && !toOcr) err = checkPdfText(file, allowGarbled);
        if (err == null && !Set.of("a", "b").contains(kind)) err = "자료 종류를 고르세요.";
        if (err != null) { ra.addFlashAttribute("error", err); return "redirect:/kb/new"; }
        try {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("kind", kind); f.put("title", title); f.put("category", category);
            f.put("visibility", "public".equals(visibility) ? "public" : "internal"); f.put("run_mode", runMode(runMode, file.getSize(), a));
            if (confirmDuplicate) f.put("confirm_duplicate", "true");
            if (toOcr) { String go = startOcr(file, title, "POST", "/documents", f, a, ra); return go != null ? go : "redirect:/kb/new"; }
            Payload pl = payload(file);
            Map<String, Object> r = agency.adminUpload(who(a), "POST", "/documents", f, pl.name(), pl.body());
            keepSlides(pl, r, file, a);
            audit.log(a.getName(), "KB_UPLOAD", String.valueOf(r.get("doc_id")), kind + "/" + f.get("visibility") + " · " + file.getSize() + "B");
            ra.addFlashAttribute("ok", "등록했습니다(" + sizeOf(file.getSize()) + "). " + ("now".equals(r.get("run_mode")) ? "바로 처리합니다." : "밤 처리 시간에 처리됩니다.") + pl.note() + noticeOf(r));
            return "redirect:/kb/docs/" + r.get("doc_id");
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/kb/new"; }
    }

    private static String noticeOf(Map<String, Object> r) {
        Object n = r.get("notice");
        return n instanceof Map<?, ?> nm && nm.get("message") != null ? " (" + nm.get("message") + ")" : "";
    }

    @PostMapping("/kb/docs/{id:\\d+}/replace")
    @PreAuthorize(EDITORS)
    String replace(@PathVariable long id, @RequestParam MultipartFile file, @RequestParam(defaultValue = "auto") String runMode, @RequestParam(defaultValue = "false") boolean allowGarbled,
                   @RequestParam(name = "ocr", defaultValue = "false") boolean useOcr, Authentication a, RedirectAttributes ra) {
        String err = checkFile(file);
        boolean toOcr = err == null && needsOcr(file, useOcr);
        if (err == null && !toOcr) err = checkPdfText(file, allowGarbled);
        if (err != null) { ra.addFlashAttribute("error", err); return "redirect:/kb/docs/" + id; }
        try {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("run_mode", runMode(runMode, file.getSize(), a));
            if (toOcr) { String go = startOcr(file, null, "PUT", "/documents/" + id + "/file", f, a, ra); return go != null ? go : "redirect:/kb/docs/" + id; }
            Payload pl = payload(file);
            Map<String, Object> r = agency.adminUpload(who(a), "PUT", "/documents/" + id + "/file", f, pl.name(), pl.body());
            if (pl.slides() > 0) { r = new HashMap<>(r); r.put("doc_id", id); }
            keepSlides(pl, r, file, a);
            audit.log(a.getName(), "KB_REPLACE", String.valueOf(id), "v" + r.get("version"));
            ra.addFlashAttribute("ok", "새 버전(v" + r.get("version") + ")을 올렸습니다(" + sizeOf(file.getSize()) + "). " + ("now".equals(f.get("run_mode")) && !(r.get("notice") instanceof Map) ? "바로 처리합니다." : "밤 처리 시간에 처리됩니다.") + " 처리가 끝나면 검색에 반영됩니다." + pl.note() + noticeOf(r));
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/docs/" + id;
    }

    /** act: public·internal(공개 구분), enable·disable(검색 포함 여부), reindex(다시 처리), delete(삭제). */
    @PostMapping("/kb/docs/{id:\\d+}/{act:public|internal|enable|disable|reindex|delete}")
    @PreAuthorize(EDITORS)
    String act(@PathVariable long id, @PathVariable String act, @RequestParam(required = false) String confirm, @RequestParam(defaultValue = "auto") String runMode, Authentication a, RedirectAttributes ra) {
        try {
            String msg;
            switch (act) {
                case "public", "internal" -> { agency.adminJson(who(a), "PATCH", "/documents/" + id, Map.of("visibility", act)); msg = act.equals("public") ? "공개로 바꿨습니다. 이제 민원인 검색에도 나옵니다." : "내부 전용으로 바꿨습니다."; }
                case "enable", "disable" -> { agency.adminJson(who(a), "PATCH", "/documents/" + id, Map.of("active", act.equals("enable"))); msg = act.equals("enable") ? "다시 검색에 포함했습니다." : "검색에서 뺐습니다(자료는 남아 있습니다)."; }
                case "reindex" -> {
                    long size = agency.adminGet(who(a), "/documents/" + id).get("file_size") instanceof Number n ? n.longValue() : Long.MAX_VALUE;
                    String mode = runMode(runMode, size, a);
                    Map<String, Object> r = agency.adminJson(who(a), "POST", "/documents/" + id + "/reindex", Map.of("run_mode", mode));
                    msg = ("now".equals(mode) && !(r.get("notice") instanceof Map) ? "지금 다시 임베딩합니다." : "밤 처리 시간에 다시 임베딩하도록 예약했습니다.") + noticeOf(r);
                }
                default -> {
                    if (!"삭제".equals(confirm)) { ra.addFlashAttribute("error", "삭제하려면 확인 칸에 '삭제'라고 적으세요."); return "redirect:/kb/docs/" + id; }
                    agency.adminJson(who(a), "DELETE", "/documents/" + id, null); pages.deleteSlideSource(id); kg.forget(id); msg = "문서를 삭제했습니다.";
                }
            }
            audit.log(a.getName(), "KB_" + act.toUpperCase(), String.valueOf(id), null);
            ra.addFlashAttribute("ok", msg);
            return act.equals("delete") ? "redirect:/kb/docs" : "redirect:/kb/docs/" + id;
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/kb/docs/" + id; }
    }

    /** 제목·분류 고치기. 파일 내용은 그대로이므로 다시 임베딩하지 않는다. */
    @PostMapping("/kb/docs/{id:\\d+}/info")
    @PreAuthorize(EDITORS)
    String info(@PathVariable long id, @RequestParam String title, @RequestParam(required = false) String category, Authentication a, RedirectAttributes ra) {
        String t = title == null ? "" : title.strip(), c = category == null ? "" : category.strip();
        if (t.isEmpty() || t.length() > 200 || c.length() > 60) { ra.addFlashAttribute("error", "제목은 1~200자, 분류는 60자까지 적을 수 있습니다."); return "redirect:/kb/docs/" + id; }
        try {
            Map<String, Object> body = new HashMap<>(); body.put("title", t); body.put("category", c.isEmpty() ? null : c);
            agency.adminJson(who(a), "PATCH", "/documents/" + id, body);
            audit.log(a.getName(), "KB_INFO", String.valueOf(id), null);
            ra.addFlashAttribute("ok", "제목·분류를 고쳤습니다.");
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/docs/" + id;
    }

    /** 파일 크기 설정: 바로 임베딩할 기준 크기만 따로 관리한다(값은 검색 서비스의 처리 설정에 저장). */
    @PreAuthorize(EDITORS)
    @GetMapping("/kb/filesize")
    String fileSize(Authentication a, Model m) {
        if (ready(m)) try { m.addAttribute("r", agency.sysGet(a.getName(), "/settings/processing" + "?org_code=" + agency.org())); }
        catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb-filesize";
    }

    @PreAuthorize(EDITORS)
    @PostMapping("/kb/filesize")
    String saveFileSize(@RequestParam Map<String, String> p, Authentication a, RedirectAttributes ra) {
        try {
            int mb = Integer.parseInt(p.getOrDefault("now_max_file_mb", "").trim());
            int chunks = Integer.parseInt(p.getOrDefault("now_max_chunks", "").trim());
            if (mb < 1 || mb > 100 || chunks < 10 || chunks > 2000) throw new IllegalArgumentException("range");
            Map<String, Object> cur = agency.sysGet(a.getName(), "/settings/processing" + "?org_code=" + agency.org());
            if (!(cur.get("settings") instanceof Map<?, ?> cs)) throw new AgencyClient.AgencyException("현재 설정을 읽지 못했습니다.");
            Map<String, Object> s = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : cs.entrySet()) s.put(String.valueOf(e.getKey()), e.getValue());
            Object before = s.put("now_max_file_mb", mb) + "MB·" + s.put("now_max_chunks", chunks) + "개";
            Map<String, Object> body = new LinkedHashMap<>(); body.put("settings", s); body.put("version", Integer.parseInt(p.getOrDefault("version", "").trim()));
            agency.sysJson(a.getName(), "PUT", "/settings/processing" + "?org_code=" + agency.org(), body);
            audit.log(a.getName(), "KB_FILESIZE_SAVE", null, before + " → " + mb + "MB·" + chunks + "개");
            ra.addFlashAttribute("ok", "저장했습니다. 이제 " + mb + "MB 이하이면서 청크 " + chunks + "개 이하인 자료는 바로, 넘으면 밤에 임베딩합니다.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("error", "파일 크기는 1~100MB, 청크 수는 10~2,000개 사이로 정하세요."); }
        catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/filesize";
    }

    @GetMapping("/kb/jobs")
    String jobs(@RequestParam(defaultValue = "1") int page, Authentication a, Model m) {
        m.addAttribute("items", List.of()); m.addAttribute("total", 0); m.addAttribute("pages", 1); m.addAttribute("page", Math.max(1, page));
        if (ready(m)) try {
            Map<String, Object> r = agency.adminGet(who(a), "/jobs?size=20&page=" + Math.max(1, page));
            long total = r.get("total") instanceof Number n ? n.longValue() : 0;
            m.addAttribute("items", r.getOrDefault("items", List.of())); m.addAttribute("total", total); m.addAttribute("pages", Math.max(1, (total + 19) / 20));
        } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb-jobs";
    }

    @GetMapping("/kb/jobs/{id:\\d+}")
    String job(@PathVariable long id, Authentication a, Model m, RedirectAttributes ra) {
        if (!ready(m)) return "redirect:/kb";
        try {
            m.addAttribute("j", agency.adminGet(who(a), "/jobs/" + id));
            try { m.addAttribute("logs", agency.adminGet(who(a), "/jobs/" + id + "/logs").getOrDefault("items", List.of())); }
            catch (AgencyClient.AgencyException e) { m.addAttribute("logs", List.of()); }
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/kb/jobs"; }
        return "kb-job";
    }

    @PostMapping("/kb/jobs/{id:\\d+}/{act:run-now|cancel|retry}")
    @PreAuthorize(EDITORS)
    String jobAct(@PathVariable long id, @PathVariable String act, Authentication a, RedirectAttributes ra) {
        try {
            agency.adminJson(who(a), "POST", "/jobs/" + id + "/" + act, null);
            audit.log(a.getName(), "KB_JOB_" + act.replace('-', '_').toUpperCase(), String.valueOf(id), null);
            ra.addFlashAttribute("ok", switch (act) { case "run-now" -> "지금 처리하도록 옮겼습니다."; case "cancel" -> "작업을 취소했습니다."; default -> "다시 시도합니다."; });
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/kb/jobs/" + id;
    }

    @GetMapping("/kb/search-test")
    String testForm(Model m) { ready(m); m.addAttribute("query", ""); return "kb-test"; }

    @PostMapping("/kb/search-test")
    String test(@RequestParam String query, Authentication a, Model m) {
        String q = query == null ? "" : query.trim();
        m.addAttribute("query", q);
        if (!ready(m)) return "kb-test";
        if (q.length() < 2 || q.length() > 500) { m.addAttribute("error", "질문을 2~500자로 적으세요."); return "kb-test"; }
        try {
            Map<String, Object> r = agency.adminJson(who(a), "POST", "/search-test", Map.of("query", q));
            m.addAttribute("timing", r.get("timing_ms"));
            Object res = r.get("results");
            m.addAttribute("ra", res instanceof Map<?, ?> rm && rm.get("a") instanceof List<?> l ? l : List.of());
            m.addAttribute("rb", res instanceof Map<?, ?> rm2 && rm2.get("b") instanceof List<?> l2 ? l2 : List.of());
            audit.log(a.getName(), "KB_SEARCH_TEST", null, q.length() + "자");
        } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "kb-test";
    }
}
