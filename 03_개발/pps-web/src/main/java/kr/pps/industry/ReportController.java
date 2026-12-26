package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

/** AI 리포트: 날짜별 요약 · 시행 법령 · 업종 관련 법령 · 영향 업종 리스트(처리 대상) · 영향 업종 상세(항목별 처리) · 처리 내역. */
@Controller
@PreAuthorize("@gate.read()")
public class ReportController {
    private final ReportService rep;
    private final DetectionService det;
    private final LlmClient llm;
    private final LawRelayService relay;

    public ReportController(ReportService rep, DetectionService det, LlmClient llm, LawRelayService relay) {
        this.relay = relay; this.rep = rep; this.det = det; this.llm = llm;
    }

    private static LocalDate d(LocalDate v, LocalDate def) { return v == null ? def : v; }

    private static String qs(LocalDate from, LocalDate to, String q, String status, String kind) {
        StringBuilder sb = new StringBuilder("?from=" + from + "&to=" + to);
        if (q != null && !q.isBlank()) sb.append("&q=").append(URLEncoder.encode(q, StandardCharsets.UTF_8));
        if (status != null && !status.isBlank()) sb.append("&status=").append(status);
        if (kind != null && !kind.isBlank()) sb.append("&kind=").append(URLEncoder.encode(kind, StandardCharsets.UTF_8));
        return sb.toString();
    }

    @GetMapping("/report")
    String page(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(defaultValue = "summary") String tab, @RequestParam(required = false) String q,
                @RequestParam(required = false) String status, @RequestParam(required = false) String kind, Model m, Authentication auth) {
        from = d(from, LocalDate.now().minusDays(14));
        to = d(to, LocalDate.now().plusDays(14));
        if (to.isBefore(from)) to = from;
        if (!List.of("summary", "laws", "related", "industries", "detail", "history").contains(tab)) tab = "summary";
        if (tab.equals("detail")) {
            var first = rep.targets(from, to, q, status);
            if (first.isEmpty()) { tab = "industries"; m.addAttribute("error", "처리할 영향 업종이 없습니다."); }
            else return "redirect:/report/detail/" + first.get(0).get("src") + "/" + first.get(0).get("id") + qs(from, to, q, status, null);
        }
        m.addAttribute("from", from); m.addAttribute("to", to); m.addAttribute("tab", tab);
        m.addAttribute("q", q == null ? "" : q); m.addAttribute("status", status == null ? "" : status); m.addAttribute("kind", kind == null ? "" : kind);
        Map<String, Long> sc = rep.statusCounts(from, to);
        m.addAttribute("sc", sc);
        m.addAttribute("usage", rep.usage(from, to));
        m.addAttribute("aiOn", llm.enabled()); m.addAttribute("relayOn", relay.enabled());
        var laws = rep.laws(from, to, q);
        m.addAttribute("cnt", rep.tabCounts(laws, from, to, q, status));
        if (tab.equals("summary") || tab.equals("laws") || tab.equals("related")) {
            m.addAttribute("laws", laws);
            if (tab.equals("summary")) m.addAttribute("sums", rep.summaries(laws));
            if (tab.equals("related")) {
                var rl = rep.relatedLaws(laws);
                m.addAttribute("related", rl);
                m.addAttribute("relRows", rep.relatedRows(rl));
                List<Map<String, Object>> cmp = new ArrayList<>();
                for (var l : rl) if (((Number) l.get("impacts")).intValue() > 0 || ((Number) l.get("cands")).intValue() > 0) {
                    Map<String, Object> c = new LinkedHashMap<>(rep.lawCompare((String) l.get("mst")));
                    c.put("name", l.get("name"));
                    cmp.add(c);
                }
                m.addAttribute("cmp", cmp);
            }
        }
        if (tab.equals("industries")) {
            if (auth != null) rep.markSeen(auth.getName(), from, to);
            var all = rep.targets(from, to, q, status);
            Map<String, Long> kinds = new LinkedHashMap<>();
            for (String k : List.of("삭제", "수정", "신규", "검토", "확인")) kinds.put(k, 0L);
            for (var r : all) kinds.merge(kindKey((String) r.get("kind")), 1L, Long::sum);
            m.addAttribute("kinds", kinds);
            m.addAttribute("rows", kind == null || kind.isBlank() ? all : all.stream().filter(r -> kindKey((String) r.get("kind")).equals(kind)).toList());
        }
        if (tab.equals("history")) m.addAttribute("hist", rep.history(from, to));
        m.addAttribute("qsBase", qs(from, to, q, status, kind));
        return "report";
    }

    static String kindKey(String k) {
        if (k.startsWith("삭제")) return "삭제";
        if (k.startsWith("수정") || k.startsWith("기존 업종 정보 수정")) return "수정";
        if (k.startsWith("신규")) return "신규";
        if (k.startsWith("검토")) return "검토";
        return "확인";
    }

    @GetMapping("/report/excel")
    ResponseEntity<byte[]> excel(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String q,
                                 @RequestParam(required = false) String status) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"report_targets_" + from + "_" + to + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(rep.excel(from, to, q, status));
    }

    @PostMapping("/report/collect")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String collect(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Authentication a, RedirectAttributes ra) {
        try { ra.addFlashAttribute("ok", rep.collect(a.getName(), from, to)); }
        catch (LawGateway.LawException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/report" + qs(from, to, null, null, null);
    }

    @PostMapping("/report/relay")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String relay(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Authentication a, RedirectAttributes ra) {
        try { ra.addFlashAttribute("ok", relay.startAsync(a.getName())); }
        catch (LawGateway.LawException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/report" + qs(from, to, null, null, null);
    }

    /** 영향 업종 리스트에서 여러 건을 골라 한 번에 반려. */
    @PostMapping("/report/reject-bulk")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String rejectBulk(@RequestParam(required = false) List<String> ids, @RequestParam(defaultValue = "") String note,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Authentication a, RedirectAttributes ra) {
        int n = 0;
        try {
            if (ids == null || ids.isEmpty()) throw new ChangeService.RuleException("반려할 업종을 선택해주세요.");
            if (note.strip().length() < 4) throw new ChangeService.RuleException("반려 사유를 4자 이상 적어 주세요.");
            for (String s : ids) {
                String[] p = s.split(":");
                if (p.length != 2 || !List.of("imp", "cand").contains(p[0]) || !p[1].matches("\\d{1,12}")) continue;
                rep.reject(a.getName(), p[0], Long.parseLong(p[1]), note.strip());
                n++;
            }
            ra.addFlashAttribute("ok", n + "건을 반려했습니다.");
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage() + (n > 0 ? " (앞의 " + n + "건은 반려됨)" : ""));
        }
        return "redirect:/report?tab=industries&from=" + from + "&to=" + to;
    }

    @PostMapping("/report/ai-batch")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String aiBatch(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Authentication a, RedirectAttributes ra) {
        int n = det.aiBatch(a.getName(), 30) + det.aiBatchImpact(a.getName(), 30);
        ra.addFlashAttribute("ok", n == 0 ? "AI 판단을 기다리는 대상이 없습니다." : n + "건을 AI 판단 대기열에 넣었습니다(백그라운드). 잠시 뒤 새로고침하세요.");
        return "redirect:/report" + qs(from, to, null, null, null) + "&tab=industries";
    }

    // ---------------- 영향 업종 상세 ----------------
    @GetMapping("/report/detail/{src:imp|cand}/{id:\\d+}")
    String detail(@PathVariable String src, @PathVariable long id, @RequestParam(defaultValue = "0") int p, Authentication auth,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                  @RequestParam(required = false) String q, @RequestParam(required = false) String status, Model m) {
        from = d(from, LocalDate.now().minusDays(14));
        to = d(to, LocalDate.now().plusDays(14));
        var dm = rep.detail(src, id, p);
        if (dm == null) return "redirect:/report?tab=industries";
        rep.markSeen(auth.getName(), from, to);
        m.addAttribute("d", dm);
        m.addAttribute("nb", rep.neighbors(src, id, from, to, q, status));
        m.addAttribute("from", from); m.addAttribute("to", to); m.addAttribute("q", q == null ? "" : q); m.addAttribute("status", status == null ? "" : status);
        m.addAttribute("listQs", qs(from, to, q, status, null) + "&tab=industries");
        m.addAttribute("tab", "detail");
        m.addAttribute("cnt", rep.tabCounts(rep.laws(from, to, q), from, to, q, status));
        m.addAttribute("sc", rep.statusCounts(from, to));
        return "report-detail";
    }

    @GetMapping("/report/detail/{src:imp|cand}/{id:\\d+}/excel")
    ResponseEntity<byte[]> cardExcel(@PathVariable String src, @PathVariable long id, @RequestParam(defaultValue = "0") int p) {
        var dm = rep.detail(src, id, p);
        if (dm == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"report_detail_" + src + "_" + id + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(rep.cardExcel(dm));
    }

    private String back(String src, long id, int p, LocalDate from, LocalDate to, String q, String status) {
        return "/report/detail/" + src + "/" + id + qs(from, to, q, status, null) + "&p=" + p;
    }

    @PostMapping("/report/detail/{src:imp|cand}/{id:\\d+}/accept")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String accept(@PathVariable String src, @PathVariable long id, @RequestParam Map<String, String> form, Authentication a, RedirectAttributes ra) {
        LocalDate from = LocalDate.parse(form.getOrDefault("from", LocalDate.now().minusDays(14).toString()));
        LocalDate to = LocalDate.parse(form.getOrDefault("to", LocalDate.now().plusDays(14).toString()));
        int p = parseInt(form.get("p"));
        try {
            long cr = rep.accept(a.getName(), src, id, p, form.get("action"), form);
            ra.addFlashAttribute("ok", rep.direct() ? "업종 DB 에 반영했습니다(변경발생일이 뒤 날짜면 그날 반영). 변경 내역 #" + cr : "변경 요청서 #" + cr + "(초안)을 만들었습니다. 내용을 확인하고 제출하세요.");
            return "redirect:/requests/" + cr;
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:" + back(src, id, p, from, to, form.get("q"), form.get("status"));
        }
    }

    @PostMapping("/report/detail/{src:imp|cand}/{id:\\d+}/{act:reject|hold|nochange|delete}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String act(@PathVariable String src, @PathVariable long id, @PathVariable String act, @RequestParam Map<String, String> form, Authentication a, RedirectAttributes ra) {
        LocalDate from = LocalDate.parse(form.getOrDefault("from", LocalDate.now().minusDays(14).toString()));
        LocalDate to = LocalDate.parse(form.getOrDefault("to", LocalDate.now().plusDays(14).toString()));
        int p = parseInt(form.get("p"));
        String note = form.get("note");
        try {
            switch (act) {
                case "reject" -> { rep.reject(a.getName(), src, id, note); ra.addFlashAttribute("ok", "반려했습니다. 사유가 기록되었습니다."); }
                case "hold" -> { rep.hold(a.getName(), src, id, note); ra.addFlashAttribute("ok", "보류했습니다."); }
                case "nochange" -> { rep.confirmNoChange(a.getName(), src, id, note); ra.addFlashAttribute("ok", "확인 완료(변경 없음)로 종료했습니다."); }
                default -> {
                    if (!src.equals("imp")) throw new ChangeService.RuleException("영향 업종 대상만 삭제 요청서를 만들 수 있습니다.");
                    long cr = rep.requestDelete(a.getName(), id, note);
                    ra.addFlashAttribute("ok", "삭제 요청서 #" + cr + "(초안)을 만들었습니다.");
                    return "redirect:/requests/" + cr;
                }
            }
            return "redirect:/report" + qs(from, to, form.get("q"), form.get("status"), null) + "&tab=industries";
        } catch (ChangeService.RuleException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:" + back(src, id, p, from, to, form.get("q"), form.get("status"));
        }
    }

    @PostMapping("/report/detail/{src:imp|cand}/{id:\\d+}/ai")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String ai(@PathVariable String src, @PathVariable long id, @RequestParam Map<String, String> form, Authentication a, RedirectAttributes ra) {
        if (src.equals("imp")) det.judgeImpactNow(a.getName(), id); else det.judgeNow(a.getName(), id);
        ra.addFlashAttribute("ok", "AI 판단을 다시 실행했습니다.");
        return "redirect:" + back(src, id, parseInt(form.get("p")), LocalDate.parse(form.getOrDefault("from", LocalDate.now().minusDays(14).toString())),
                LocalDate.parse(form.getOrDefault("to", LocalDate.now().plusDays(14).toString())), form.get("q"), form.get("status"));
    }

    private static int parseInt(String s) {
        try { return s == null ? 0 : Integer.parseInt(s); } catch (Exception e) { return 0; }
    }
}
