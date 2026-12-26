package kr.pps.industry;

import org.springframework.format.annotation.DateTimeFormat;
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

/** 법령 업무함: 수집 → 식별 → 비교·판단 → 승인·반영을 한 화면의 단계 표시줄로 이어 준다. */
@Controller
@PreAuthorize("@gate.read()")
public class WorkController {
    private final ReportService rep;
    private final DetectionService det;
    private final LlmClient llm;
    private final LawRelayService relay;
    private final LawMatchService match;
    private final EmbedService embed;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public WorkController(ReportService rep, DetectionService det, LlmClient llm, LawRelayService relay, LawMatchService match, org.springframework.jdbc.core.JdbcTemplate jdbc, EmbedService embed) {
        this.rep = rep; this.det = det; this.llm = llm; this.relay = relay; this.match = match; this.jdbc = jdbc; this.embed = embed;
    }

    private static LocalDate from(LocalDate f) { return f == null ? LocalDate.now().minusDays(30) : f; }
    private static LocalDate to(LocalDate t) { return t == null ? LocalDate.now().plusDays(30) : t; }

    private static String qs(LocalDate f, LocalDate t, String q, int stage) {
        return "?from=" + f + "&to=" + t + "&stage=" + stage + (q == null || q.isBlank() ? "" : "&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
    }

    @GetMapping("/work")
    String list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int stage, @RequestParam(required = false) String kind, Model m) {
        LocalDate f = from(from), t = to(to);
        var w = rep.work(f, t, q, stage, kind);
        m.addAttribute("w", w); m.addAttribute("from", f); m.addAttribute("to", t); m.addAttribute("q", q == null ? "" : q);
        m.addAttribute("stage", stage); m.addAttribute("kind", kind == null ? "" : kind);
        m.addAttribute("aiOn", llm.enabled()); m.addAttribute("relayOn", relay.enabled());
        if (stage == 0) m.addAttribute("cases", match.cases(f, t, q, true));
        if (stage == 5) m.addAttribute("cases", match.cases(f, t, q, false).stream().filter(x -> ((Number) x.get("open")).longValue() == 0).toList());
        if (stage == 1) { m.addAttribute("refs", match.refStats()); m.addAttribute("emb", embed.stats()); }
        return "work";
    }

    @GetMapping("/work/{src:imp|cand}/{id:\\d+}")
    String card(@PathVariable String src, @PathVariable long id, @RequestParam(defaultValue = "0") int p,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int stage, Model m) {
        LocalDate f = from(from), t = to(to);
        var d = rep.detail(src, id, p);
        if (d == null) return "redirect:/work";
        var w = rep.work(f, t, q, stage, null);
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) w.get("rows");
        int idx = -1;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).get("src").equals(src) && ((Number) rows.get(i).get("id")).longValue() == id) idx = i;
        m.addAttribute("d", d); m.addAttribute("ev", rep.evidence(src, id)); m.addAttribute("w", w);
        m.addAttribute("prev", idx > 0 ? rows.get(idx - 1) : null); m.addAttribute("next", idx >= 0 && idx + 1 < rows.size() ? rows.get(idx + 1) : null);
        m.addAttribute("from", f); m.addAttribute("to", t); m.addAttribute("q", q == null ? "" : q); m.addAttribute("stage", stage);
        Map<String, Object> row = src.equals("imp") ? det.impact(id) : det.candidate(id);
        m.addAttribute("verify", match.verify(row));
        m.addAttribute("changeId", row.get("change_id"));
        return "work-detail";
    }

    private String card(String src, long id, int p, Map<String, String> form) {
        LocalDate f = LocalDate.parse(form.getOrDefault("from", from(null).toString())), t = LocalDate.parse(form.getOrDefault("to", to(null).toString()));
        int stage = 0;
        try { stage = Integer.parseInt(form.getOrDefault("stage", "0")); } catch (Exception ignore) { }
        return "redirect:/work/" + src + "/" + id + qs(f, t, form.get("q"), stage) + "&p=" + p;
    }

    // ---------- 바뀐 조문 묶음: 변경 내용 · AI 분석 · 관련 업종 · 업종 DB 반영 확인을 한 화면에서 ----------
    @GetMapping("/work/case/{id:\\d+}")
    String caseView(@PathVariable long id, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Model m) {
        Map<String, Object> ch = match.changeWithTexts(id);
        if (ch == null) return "redirect:/work";
        var segs = ReportService.wordDiff((String) ch.get("old_text"), (String) ch.get("new_text"));
        List<Map<String, Object>> ts = match.targetsOf(id);
        Map<String, Long> cnt = new LinkedHashMap<>();
        for (String k : List.of("NONE", "HOLD", "DRAFT", "WAIT", "FIX", "APPLIED", "DIFF", "REJECTED", "CLOSED")) cnt.put(k, 0L);
        for (Map<String, Object> t : ts) cnt.merge(String.valueOf(((Map<?, ?>) t.get("verify")).get("state")), 1L, Long::sum);
        m.addAttribute("ch", ch); m.addAttribute("oldSegs", segs.get("old")); m.addAttribute("newSegs", segs.get("new"));
        m.addAttribute("ai", match.node((String) ch.get("ai_json"))); m.addAttribute("targets", ts); m.addAttribute("cnt", cnt);
        m.addAttribute("from", from(from)); m.addAttribute("to", to(to)); m.addAttribute("aiOn", llm.enabled());
        return "work-case";
    }

    @PostMapping("/work/case/{id:\\d+}/ai")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String caseAi(@PathVariable long id, Authentication a, RedirectAttributes ra) {
        match.judgeNow(a.getName(), id);
        Map<String, Object> ch = match.change(id);
        ra.addFlashAttribute("DONE".equals(ch.get("ai_status")) ? "ok" : "error", "DONE".equals(ch.get("ai_status")) ? "AI 분석을 마쳤습니다. 아래 업종별 판단을 확인하세요." : "AI 분석을 하지 못했습니다: " + ch.get("ai_note"));
        return "redirect:/work/case/" + id;
    }

    /** 고른 업종을 한꺼번에 처리한다. 추천 수용은 AI 추천 값이 있는 건만 요청서(초안)를 만든다. */
    @PostMapping("/work/case/{id:\\d+}/bulk")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String caseBulk(@PathVariable long id, @RequestParam(required = false) List<Long> ids, @RequestParam String act, @RequestParam(required = false) String note,
                    Authentication a, RedirectAttributes ra) {
        if (ids == null || ids.isEmpty()) { ra.addFlashAttribute("error", "처리할 업종을 먼저 고르세요."); return "redirect:/work/case/" + id; }
        int ok = 0; List<String> fails = new ArrayList<>();
        for (Long tid : ids) {
            Map<String, Object> t = det.impact(tid);
            if (t == null || t.get("change_id") == null || ((Number) t.get("change_id")).longValue() != id) continue;
            try {
                switch (act) {
                    case "hold" -> rep.hold(a.getName(), "imp", tid, note);
                    case "reject" -> rep.reject(a.getName(), "imp", tid, note);
                    case "nochange" -> rep.confirmNoChange(a.getName(), "imp", tid, note);
                    case "accept" -> rep.accept(a.getName(), "imp", tid, 0, "all", new HashMap<>(Map.of("reason", note == null ? "" : note)));
                    default -> throw new ChangeService.RuleException("알 수 없는 처리입니다.");
                }
                ok++;
            } catch (ChangeService.RuleException e) { if (fails.size() < 3) fails.add(t.get("code4") + ": " + e.getMessage()); else if (fails.size() == 3) fails.add("…"); }
        }
        String what = switch (act) { case "hold" -> "보류"; case "reject" -> "반려"; case "nochange" -> "변경 없음으로 종료"; default -> "변경 요청서(초안) 작성"; };
        if (ok > 0) ra.addFlashAttribute("ok", ok + "건을 " + what + " 처리했습니다." + (act.equals("accept") ? " 요청서를 제출하고 다른 담당자가 승인하면 업종 DB 에 반영됩니다." : ""));
        if (!fails.isEmpty()) ra.addFlashAttribute("error", "처리하지 못한 건: " + String.join(" / ", fails));
        return "redirect:/work/case/" + id;
    }

    /** 업종의 법령·조문 색인을 다시 만들고, 아직 묶음이 없는 저장 법령에서 관련 업종을 다시 찾는다. */
    @PostMapping("/work/rematch")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String rematch(Authentication a, RedirectAttributes ra) {
        int refs = match.rebuildRefs(), n = 0, laws = 0;
        for (String mst : jdbc.queryForList("select v.mst from law_version v where v.units_loaded and not exists (select 1 from law_change c where c.mst=v.mst) order by v.fetched_at", String.class)) {
            int k = match.scan(a.getName(), mst);
            if (k > 0) laws++;
            n += k;
        }
        ra.addFlashAttribute("ok", "업종 색인 " + refs + "건을 다시 만들었고, 법령 " + laws + "건에서 관련 업종 " + n + "건을 새로 찾았습니다.");
        return "redirect:/work";
    }

    private static int num(String s) { try { return s == null ? 0 : Integer.parseInt(s); } catch (Exception e) { return 0; } }

    /** 매일 자동 실행(수집→식별→AI 분석)을 지금 한 번 돌린다. 백그라운드로 시작하고 결과는 홈의 자동 실행 현황에 남는다. */
    @PostMapping("/work/run")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String runNow(RedirectAttributes ra) {
        Thread t = new Thread(() -> { rep.daily(); det.daily(); }, "run-now");
        t.setDaemon(true); t.start();
        ra.addFlashAttribute("ok", "자동 실행을 지금 시작했습니다. 홈의 '자동 실행 현황'에서 결과를 확인하세요.");
        return "redirect:/";
    }

    @PostMapping("/work/{src:imp|cand}/{id:\\d+}/{act:accept|reject|hold|nochange|delete|ai|subdivide}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    String act(@PathVariable String src, @PathVariable long id, @PathVariable String act, @RequestParam Map<String, String> form, Authentication a, RedirectAttributes ra) {
        int p = num(form.get("p"));
        try {
            switch (act) {
                case "accept" -> { long cr = rep.accept(a.getName(), src, id, p, form.get("action"), form); ra.addFlashAttribute("ok", "변경 요청서 #" + cr + "(초안)을 만들었습니다. '승인·반영' 단계에서 제출·승인합니다."); }
                case "reject" -> { rep.reject(a.getName(), src, id, form.get("note")); ra.addFlashAttribute("ok", "반려했습니다. 사유가 기록되었습니다."); }
                case "hold" -> { rep.hold(a.getName(), src, id, form.get("note")); ra.addFlashAttribute("ok", "보류했습니다. 업무함에 남아 있습니다."); }
                case "nochange" -> { rep.confirmNoChange(a.getName(), src, id, form.get("note")); ra.addFlashAttribute("ok", "해당 없음(변경 없음)으로 종료했습니다."); }
                case "delete" -> { long cr = rep.requestDelete(a.getName(), id, form.get("note")); ra.addFlashAttribute("ok", "삭제 요청서 #" + cr + "(초안)을 만들었습니다."); }
                case "ai" -> { if (src.equals("imp")) det.judgeImpactNow(a.getName(), id); else det.judgeNow(a.getName(), id); ra.addFlashAttribute("ok", "AI 분석을 다시 실행했습니다."); }
                default -> {
                    List<String[]> news = new ArrayList<>();
                    for (int i = 1; i <= 3; i++) { String c = form.getOrDefault("nc" + i, "").strip(), n = form.getOrDefault("nn" + i, "").strip(); if (!c.isEmpty() || !n.isEmpty()) news.add(new String[]{c, n}); }
                    var crs = rep.subdivide(a.getName(), src, id, form.getOrDefault("srcCode", "").strip(), news, form.get("note"));
                    ra.addFlashAttribute("ok", "분기 요청서 " + crs.size() + "건(초안)을 만들었습니다: #" + crs.get(0) + (crs.size() > 1 ? " 외" : ""));
                }
            }
        } catch (ChangeService.RuleException | LlmClient.LlmException e) { ra.addFlashAttribute("error", e.getMessage()); }
        return card(src, id, p, form);
    }
}
