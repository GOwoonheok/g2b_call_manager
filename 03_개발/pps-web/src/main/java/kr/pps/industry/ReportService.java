package kr.pps.industry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

/**
 * AI 리포트: 날짜(시행일)별로 법제처 법령을 업종 DB와 연결해 '관리해야 할 대상'을 식별하고, 상세 카드에서 항목별로 처리한다.
 * 대상 = ① 신규 업종 후보(detect_candidate) ② 영향 업종(impact_target: 근거 조문 변경·법령 폐지).
 * 수용해도 업종 DB 가 바로 바뀌지 않고 변경 요청서(초안)가 만들어져 기존 2인 승인 절차를 탄다.
 */
@Service
public class ReportService {
    public static final List<String> KEYS = List.of("name", "classification_code", "basis_law", "related_rule", "validity");
    /** 상세 카드에 나오는 항목(기준 사이트 순서). 뒤쪽 일곱 개는 AI 추천 없이 담당자가 직접 채운다. */
    public static final List<String> CARD_KEYS = List.of("name", "previous_names", "classification_code", "code11", "basis_law", "category_types", "related_rule",
            "permit_documents", "authority", "related_industries", "validity", "notes");
    private static String labelOf(String k) { return ChangeService.LABELS.getOrDefault(k, k); }
    private static int maxOf(String k) { return MAXLEN.getOrDefault(k, switch (k) { case "code11" -> 11; case "authority", "category_types" -> 200; case "related_industries" -> 500; case "previous_names" -> 2000; default -> 4000; }); }
    static final Map<String, String> LABEL = Map.of("code4", "4자리 코드", "name", "업종명", "classification_code", "분류", "basis_law", "근거법령",
            "related_rule", "관련규정", "validity", "유효기간");
    static final Map<String, Integer> MAXLEN = Map.of("name", 300, "classification_code", 4, "basis_law", 300, "related_rule", 500, "validity", 200);

    private final JdbcTemplate jdbc;
    private final DetectionService det;
    private final LawGateway law;
    private final LlmClient llm;
    private final ChangeService changes;
    private final AuditService audit;
    private final ObjectMapper json = new ObjectMapper();

    public ReportService(JdbcTemplate jdbc, DetectionService det, LawGateway law, LlmClient llm, ChangeService changes, AuditService audit) {
        this.jdbc = jdbc; this.det = det; this.law = law; this.llm = llm; this.changes = changes; this.audit = audit;
    }

    private static final String RDATE = "coalesce(v.effective_date, v.fetched_at::date)";

    // ================= 법령 목록 · 업종 관련 법령 =================
    public List<Map<String, Object>> laws(LocalDate from, LocalDate to, String q) {
        List<Object> a = new ArrayList<>(List.of(java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)));
        String qs = "";
        if (q != null && !q.isBlank()) { qs = " and position(? in v.name) > 0"; a.add(q.strip()); }
        List<Map<String, Object>> rows = jdbc.queryForList("select v.mst, v.name, v.kind, v.authority, v.promulgation_no, v.amendment_type, v.revision_reason, v.source, v.scanned_at, v.units_loaded, " + RDATE + " as rdate, "
                + "(select count(*) from impact_target t where t.mst=v.mst) as impacts, "
                + "(select count(*) from impact_target t where t.mst=v.mst and t.kind='근거조문변경') as hits, "
                + "(select count(*) from detect_candidate c where c.mst=v.mst) as cands "
                + "from law_version v where " + RDATE + " between ? and ?" + qs + " order by rdate desc, v.name limit 400", a.toArray());
        for (Map<String, Object> r : rows) {
            r.put("repeal", String.valueOf(r.get("amendment_type")).contains("폐지"));
            r.put("citing", det.affectedIndustries((String) r.get("name"), (String) r.get("mst"), 5000).size());
            r.put("compared", det.prevMst((String) r.get("mst")) != null);
        }
        return rows;
    }

    /** 날짜별 요약 문장. 숫자 정의는 하나로 고정(폐지는 시행과 별도 집계). */
    public List<Map<String, Object>> summaries(List<Map<String, Object>> laws) {
        Map<Object, List<Map<String, Object>>> byDate = new TreeMap<>(Comparator.comparing(Object::toString).reversed());
        for (Map<String, Object> l : laws) byDate.computeIfAbsent(l.get("rdate"), k -> new ArrayList<>()).add(l);
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : byDate.entrySet()) {
            List<Map<String, Object>> ls = e.getValue();
            long repeal = ls.stream().filter(x -> Boolean.TRUE.equals(x.get("repeal"))).count();
            long tracked = ls.stream().filter(x -> ((Number) x.get("citing")).intValue() > 0).count();
            long hits = ls.stream().mapToLong(x -> ((Number) x.get("hits")).longValue()).sum();
            long impacts = ls.stream().mapToLong(x -> ((Number) x.get("impacts")).longValue()).sum();
            long cands = ls.stream().mapToLong(x -> ((Number) x.get("cands")).longValue()).sum();
            long notCompared = ls.stream().filter(x -> ((Number) x.get("citing")).intValue() > 0 && !Boolean.TRUE.equals(x.get("compared")) && !Boolean.TRUE.equals(x.get("repeal"))).count();
            String t = "기존 업종 DB를 기반으로 분석한 결과, " + e.getKey() + "일자 저장된 법령은 " + ls.size() + "건(폐지 " + repeal + "건은 별도)입니다. 그중 업종의 근거 법령으로 등록된 법령은 "
                    + tracked + "건이고, 근거 조문이 바뀌었거나 폐지되어 관리가 필요한 업종은 " + impacts + "건(근거 조문 변경 법령 " + hits + "건 포함)입니다. 신규 업종 후보 조문은 " + cands + "건입니다."
                    + (notCompared > 0 ? " 직전 버전이 저장되지 않아 조문 비교를 못 한 법령이 " + notCompared + "건 있습니다." : "");
            out.add(Map.of("date", e.getKey(), "text", t, "laws", ls.size(), "impacts", impacts, "cands", cands));
        }
        return out;
    }

    // ================= 처리 대상(관리 대상) =================
    private static int prio(String kind) {
        return switch (kind) {
            case "삭제 검토(법령 폐지)" -> 0;
            case "수정 검토(근거 조문 변경)", "수정 검토(관련규정 변경)" -> 1;
            case "신규 업종 등록" -> 2;
            case "검토 필요(동일 업종 의심)", "기존 업종 정보 수정", "검토 필요(이름이 조문에 나옴)" -> 3;
            case "확인(법 전체 근거)" -> 4;
            default -> 5;
        };
    }

    static String kindName(String k) {
        return switch (k) {
            case "법령폐지" -> "삭제 검토(법령 폐지)";
            case "근거조문변경" -> "수정 검토(근거 조문 변경)";
            case "관련규정변경" -> "수정 검토(관련규정 변경)";
            case "유사검토" -> "검토 필요(이름이 조문에 나옴)";
            case "개정확인" -> "확인(바뀐 조문 미확인)";
            default -> "확인(법 전체 근거)";
        };
    }

    /** status: ""(처리 필요=대기+보류) · ALL · NEW · HOLD · REGISTERED · DISMISSED */
    public List<Map<String, Object>> targets(LocalDate from, LocalDate to, String q, String status) {
        List<Map<String, Object>> out = new ArrayList<>();
        String st = status == null ? "" : status;
        String stSql = st.isEmpty() ? " in ('NEW','HOLD')" : (st.equals("ALL") ? " is not null" : " = '" + (List.of("NEW", "HOLD", "REGISTERED", "DISMISSED").contains(st) ? st : "NEW") + "'");
        Object[] base = {java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)};
        boolean hasQ = q != null && !q.isBlank();
        for (Map<String, Object> r : jdbc.queryForList("select t.*, " + RDATE + " as rdate from impact_target t join law_version v on v.mst=t.mst where " + RDATE + " between ? and ? and t.status" + stSql
                + (hasQ ? " and (position(? in t.law_name)>0 or position(? in coalesce(t.industry_name,''))>0 or t.code4=?)" : "") + " order by t.id limit 600",
                hasQ ? new Object[]{base[0], base[1], q.strip(), q.strip(), q.strip()} : base)) {
            String k = (String) r.get("kind");
            String kind = kindName(k);
            String what = switch (k) {
                case "법령폐지" -> "근거 법령이 폐지되었습니다.";
                case "근거조문변경" -> "근거 조문 " + r.get("hit_labels") + " 이(가) 바뀌었습니다.";
                case "관련규정변경" -> "관련규정에 적어 둔 " + r.get("cited") + " 이(가) 바뀌었습니다.";
                case "유사검토" -> String.valueOf(r.get("link_note"));
                case "개정확인" -> "법령이 개정됐지만 어느 조문이 바뀌었는지 확인하지 못했습니다. 원문으로 확인하세요.";
                default -> "법령 일부가 개정되었습니다. 법 전체를 근거로 적은 업종입니다.";
            };
            JsonNode ai = det.parseNode((String) r.get("ai_json"));
            if ("DONE".equals(r.get("ai_status")) && !ai.path("summary").asText("").isEmpty()) what = ai.path("summary").asText();
            out.add(row("imp", r, kind, what, (String) r.get("law_name"), String.valueOf(r.get("cited")), (String) r.get("code4"), (String) r.get("industry_name"), (String) r.get("ai_status")));
        }
        for (Map<String, Object> r : jdbc.queryForList("select c.*, " + RDATE + " as rdate from detect_candidate c join law_version v on v.mst=c.mst where " + RDATE + " between ? and ? and c.status" + stSql
                + (hasQ ? " and (position(? in c.law_name)>0 or position(? in coalesce(c.ai_json,''))>0)" : "") + " order by c.id limit 600",
                hasQ ? new Object[]{base[0], base[1], q.strip(), q.strip()} : base)) {
            String kind = det.label((String) r.get("ai_status"), (String) r.get("ai_json"));
            if (kind.startsWith("관련 없음") && !st.equals("ALL")) continue;
            JsonNode ai = det.parseNode((String) r.get("ai_json"));
            String what = "DONE".equals(r.get("ai_status")) ? ai.path("summary").asText("") : "키워드 점수 " + r.get("score") + " — AI 판단 전입니다.";
            String name = ai.path("proposals").isEmpty() ? null : ai.path("proposals").get(0).path("name").asText(null);
            out.add(row("cand", r, kind, what, (String) r.get("law_name"), (String) r.get("unit_label"), null, name, (String) r.get("ai_status")));
        }
        out.sort(Comparator.<Map<String, Object>>comparingInt(x -> prio((String) x.get("kind"))).thenComparing(x -> String.valueOf(x.get("date")), Comparator.reverseOrder()));
        return out;
    }

    private Map<String, Object> row(String src, Map<String, Object> r, String kind, String what, String law, String article, String code, String name, String aiStatus) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("src", src); m.put("id", r.get("id")); m.put("date", r.get("rdate")); m.put("kind", kind); m.put("what", what);
        m.put("law", law); m.put("article", article); m.put("code4", code); m.put("name", name == null ? "" : name);
        m.put("status", r.get("status")); m.put("decisionKind", r.get("decision_kind")); m.put("crId", r.get("change_request_id"));
        m.put("aiStatus", aiStatus);
        return m;
    }

    public Map<String, Long> statusCounts(LocalDate from, LocalDate to) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String s : List.of("NEW", "HOLD", "REGISTERED", "DISMISSED")) m.put(s, 0L);
        for (String tbl : List.of("impact_target", "detect_candidate")) {
            String c = tbl.equals("impact_target") ? "t" : "c";
            jdbc.query("select " + c + ".status, count(*) from " + tbl + " " + c + " join law_version v on v.mst=" + c + ".mst where " + RDATE + " between ? and ? group by " + c + ".status",
                    rs -> { m.merge(rs.getString(1), rs.getLong(2), Long::sum); }, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        }
        return m;
    }

    // ================= 처리 내역(관리) =================
    public List<Map<String, Object>> history(LocalDate from, LocalDate to) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("select t.*, " + RDATE + " as rdate from impact_target t join law_version v on v.mst=t.mst where " + RDATE + " between ? and ? and t.status<>'NEW' order by t.decided_at desc nulls last limit 400",
                java.sql.Date.valueOf(from), java.sql.Date.valueOf(to))) out.add(hist("imp", r, r.get("kind") + " · " + r.get("code4") + " " + r.get("industry_name"), (String) r.get("law_name")));
        for (Map<String, Object> r : jdbc.queryForList("select c.*, " + RDATE + " as rdate from detect_candidate c join law_version v on v.mst=c.mst where " + RDATE + " between ? and ? and c.status<>'NEW' order by c.decided_at desc nulls last limit 400",
                java.sql.Date.valueOf(from), java.sql.Date.valueOf(to))) out.add(hist("cand", r, "신규 후보 · " + r.get("unit_label"), (String) r.get("law_name")));
        out.sort(Comparator.comparing((Map<String, Object> x) -> String.valueOf(x.get("at"))).reversed());
        return out;
    }

    private Map<String, Object> hist(String src, Map<String, Object> r, String target, String lawName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("src", src); m.put("id", r.get("id")); m.put("date", r.get("rdate")); m.put("target", target); m.put("law", lawName);
        m.put("kind", r.get("decision_kind") == null ? "-" : r.get("decision_kind")); m.put("note", r.get("decision_note")); m.put("by", r.get("decided_by"));
        m.put("at", r.get("decided_at") == null ? "" : r.get("decided_at")); m.put("crId", r.get("change_request_id"));
        m.put("choices", summarizeChoices((String) r.get("choices_json")));
        return m;
    }

    private String summarizeChoices(String cj) {
        if (cj == null) return "";
        try {
            StringBuilder sb = new StringBuilder();
            json.readTree(cj).fields().forEachRemaining(e -> {
                String c = e.getValue().path("choice").asText();
                sb.append(LABEL.getOrDefault(e.getKey(), e.getKey())).append(':').append(c.equals("apply") ? "추천 적용" : (c.equals("edit") ? "직접 수정" : "기존 유지")).append(' ');
            });
            return sb.toString().strip();
        } catch (Exception e) { return ""; }
    }

    /** 처리 현황: 전체 수용·일부 수용·반려·보류·확인 완료·대기 건수와 활용률(수용 ÷ 결정한 건). */
    public Map<String, Object> usage(LocalDate from, LocalDate to) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String k : List.of("전체수용", "일부수용", "반려", "확인완료", "보류")) m.put(k, 0L);
        long open = 0;
        for (String tbl : List.of("impact_target", "detect_candidate")) {
            String c = tbl.equals("impact_target") ? "t" : "c";
            Object[] a = {java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)};
            jdbc.query("select " + c + ".decision_kind, count(*) from " + tbl + " " + c + " join law_version v on v.mst=" + c + ".mst where " + RDATE + " between ? and ? and " + c + ".decision_kind is not null group by 1",
                    rs -> { m.merge(rs.getString(1), rs.getLong(2), Long::sum); }, a);
            Long n = jdbc.queryForObject("select count(*) from " + tbl + " " + c + " join law_version v on v.mst=" + c + ".mst where " + RDATE + " between ? and ? and " + c + ".status='NEW'", Long.class, a);
            open += n == null ? 0 : n;
        }
        long decided = m.get("전체수용") + m.get("일부수용") + m.get("반려") + m.get("확인완료");
        Map<String, Object> out = new LinkedHashMap<>(m);
        out.put("대기", open);
        out.put("rate", decided == 0 ? "-" : Math.round((m.get("전체수용") + m.get("일부수용")) * 100.0 / decided) + "%");
        return out;
    }

    // ================= 상세 카드 =================
    private String className(String code) {
        if (code == null || code.isBlank()) return "";
        return jdbc.queryForList("select name from classification where code=?", code).stream().findFirst().map(x -> code + " " + x.get("name")).orElse(code);
    }

    private String nextCode() {
        return jdbc.queryForObject("select lpad((coalesce(max(code4::int),0)+1)::text,4,'0') from industry where code4 ~ '^[0-9]{4}$' and code4 < '9000'", String.class);
    }

    /** 카드 모델. mode: MODIFY(기존 업종 수정) · NEW(신규 업종) · DELETE(법령 폐지) · NONE(처리할 추천 없음) */
    public Map<String, Object> detail(String src, long id, int p) {
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, String> old = new LinkedHashMap<>(), rec = new LinkedHashMap<>();
        String mode, kind, title, targetCode = null, aiStatus, aiNote = null, summary = "", evidence = "", reason = "", lawName, mst;
        Map<String, Object> rowm;
        List<Map<String, Object>> diff = List.of();
        List<Map<String, Object>> proposals = List.of();
        if (src.equals("imp")) {
            rowm = det.impact(id);
            if (rowm == null) return null;
            mst = (String) rowm.get("mst"); lawName = (String) rowm.get("law_name");
            targetCode = (String) rowm.get("code4");
            Map<String, Object> ind = det.industryRow(targetCode);
            if (ind != null) for (String k : CARD_KEYS) old.put(k, ind.get(k) == null ? "" : String.valueOf(ind.get(k)));
            JsonNode ai = det.parseNode((String) rowm.get("ai_json"));
            aiStatus = (String) rowm.get("ai_status"); aiNote = (String) rowm.get("ai_note");
            diff = withSegs(det.impactDiff(rowm));
            if ("법령폐지".equals(rowm.get("kind"))) { mode = "DELETE"; kind = "삭제 검토(법령 폐지)"; summary = "근거 법령이 폐지되었습니다. 업종을 삭제하거나 근거를 바꿔야 하는지 확인하세요."; }
            else {
                mode = "MODIFY"; kind = kindName(String.valueOf(rowm.get("kind")));
                if ("DONE".equals(aiStatus)) {
                    summary = ai.path("summary").asText(""); evidence = ai.path("evidence").asText(""); reason = ai.path("reason").asText("");
                    ai.path("changes").fields().forEachRemaining(e -> rec.put(e.getKey(), e.getValue().asText()));
                }
            }
            title = "[" + kind + "] " + rowm.get("industry_name");
        } else {
            rowm = det.candidate(id);
            if (rowm == null) return null;
            mst = (String) rowm.get("mst"); lawName = (String) rowm.get("law_name");
            aiStatus = (String) rowm.get("ai_status"); aiNote = (String) rowm.get("ai_note");
            JsonNode ai = det.parseNode((String) rowm.get("ai_json"));
            List<Map<String, Object>> ps = new ArrayList<>();
            for (JsonNode x : ai.path("proposals")) ps.add(new ObjectMapper().convertValue(x, Map.class));
            proposals = ps;
            summary = ai.path("summary").asText("");
            kind = det.label(aiStatus, (String) rowm.get("ai_json"));
            mode = "NONE";
            if (!ps.isEmpty()) {
                Map<String, Object> pr = ps.get(Math.min(Math.max(p, 0), ps.size() - 1));
                evidence = String.valueOf(pr.get("evidence")); reason = String.valueOf(pr.get("reason"));
                String basis = lawName + " " + rowm.get("unit_label");
                String sc = pr.get("similar_code4") == null ? null : String.valueOf(pr.get("similar_code4"));
                if ("NEW".equals(pr.get("action"))) {
                    mode = "NEW"; targetCode = nextCode();
                    rec.put("name", String.valueOf(pr.get("name")));
                    Map<String, Object> sim = sc == null ? null : det.industryRow(sc);
                    rec.put("classification_code", sim == null ? "" : String.valueOf(sim.get("classification_code")));
                    rec.put("basis_law", basis.length() > 300 ? basis.substring(0, 300) : basis);
                    String au = jdbc.queryForList("select authority from law_version where mst=?", String.class, mst).stream().filter(Objects::nonNull).findFirst().orElse("");
                    if (!au.isBlank()) rec.put("authority", au);
                    java.util.regex.Matcher pm = PERMIT.matcher(evidence + " " + det.unitText(rowm));
                    if (pm.find()) rec.put("category_types", pm.group(1));
                } else if (sc != null && det.industryRow(sc) != null) {
                    mode = "MODIFY"; targetCode = sc;
                    Map<String, Object> ind = det.industryRow(sc);
                    for (String k : CARD_KEYS) old.put(k, ind.get(k) == null ? "" : String.valueOf(ind.get(k)));
                    String cur = old.get("basis_law");
                    if (!cur.replace(" ", "").contains(basis.replace(" ", ""))) rec.put("basis_law", (cur.isBlank() ? "" : cur + "; ") + basis);
                    title = null;
                }
            }
            title = "[" + kind + "] " + (rec.get("name") != null ? rec.get("name") : (old.get("name") != null && !old.get("name").isEmpty() ? old.get("name") : (targetCode == null ? lawName : targetCode)));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean isNew = mode.equals("NEW");
        int recCount = 0;
        for (String k : CARD_KEYS) {
            String o = old.getOrDefault(k, ""), r = rec.getOrDefault(k, "");
            String change = r.isEmpty() ? "-" : (o.isEmpty() ? "추가" : (o.equals(r) ? "변동없음" : "수정"));
            if (r.isEmpty() && !o.isEmpty()) change = "변동없음";
            boolean differs = !r.isEmpty() && !r.equals(o);
            if (differs) recCount++;
            Map<String, Object> rw = new LinkedHashMap<>();
            rw.put("key", k); rw.put("label", k.equals("classification_code") ? "분류" : labelOf(k)); rw.put("max", maxOf(k));
            rw.put("init", r.isEmpty() ? o : r);
            rw.put("old", k.equals("classification_code") ? className(o) : o); rw.put("oldRaw", o);
            rw.put("rec", k.equals("classification_code") ? className(r) : r); rw.put("recRaw", r);
            rw.put("change", change); rw.put("hasRec", differs); rw.put("hasKeep", !isNew);
            rw.put("choice", differs ? "apply" : (isNew ? "edit" : "keep"));
            rows.add(rw);
        }
        // 추천이 비어 있는 신규 업종 항목을 법령 정보로 채운다(담당자가 확인해서 고른다).
        m.put("src", src); m.put("id", id); m.put("mode", mode); m.put("kind", kind); m.put("title", title); m.put("rows", rows);
        List<String> others = new ArrayList<>();
        for (int i = 0; i < proposals.size(); i++) if (i != Math.min(Math.max(p, 0), proposals.size() - 1)) others.add(String.valueOf(proposals.get(i).get("name")));
        String article = String.valueOf(src.equals("imp") ? rowm.get("cited") : rowm.get("unit_label"));
        List<Map<String, Object>> card = fullCard(rows, mode, targetCode, old, rec, String.join(", ", others), mst,
                (summary.isBlank() ? lawName + " " + article + " 개정에 따른 업종 정보 확인" : summary));
        m.put("card", card);
        m.put("changed", card.stream().filter(x -> List.of("추가", "수정").contains(x.get("change"))).count());
        m.put("same", card.stream().filter(x -> "변동없음".equals(x.get("change"))).count());
        m.put("reasons", List.of("신규등록", "업종세분화", "업종명 변경", "기타"));
        m.put("recCount", recCount); m.put("targetCode", targetCode); m.put("lawName", lawName); m.put("mst", mst);
        m.put("summary", summary); m.put("evidence", evidence); m.put("reason", reason); m.put("aiStatus", aiStatus); m.put("aiNote", aiNote);
        m.put("diff", diff); m.put("proposals", proposals); m.put("p", p);
        m.put("status", rowm.get("status")); m.put("decisionKind", rowm.get("decision_kind")); m.put("decisionNote", rowm.get("decision_note"));
        m.put("decidedBy", rowm.get("decided_by")); m.put("crId", rowm.get("change_request_id")); m.put("unitLabel", rowm.get("unit_label"));
        m.put("decidedAt", rowm.get("decided_at"));
        m.put("choices", parseMap((String) rowm.get("choices_json")));
        m.put("classes", det.classifications());
        m.put("aiOn", llm.enabled());
        m.put("text", src.equals("cand") ? det.unitText(rowm) : "");
        m.put("cited", rowm.get("cited"));
        return m;
    }

    private static Map<String, Object> info(String key, String label, String o, String r) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("key", key); x.put("label", label); x.put("type", "info"); x.put("old", o == null ? "" : o); x.put("rec", r == null ? "" : r);
        String oo = (String) x.get("old"), rr = (String) x.get("rec");
        x.put("change", rr.isEmpty() ? (oo.isEmpty() ? "-" : "변동없음") : (oo.isEmpty() ? "추가" : (oo.equals(rr) ? "변동없음" : "수정")));
        return x;
    }

    private static String onlyName(String codeAndName) { int i = codeAndName.indexOf(' '); return i < 0 ? codeAndName : codeAndName.substring(i + 1); }

    /** 기준 사이트의 영향 업종 상세와 같은 순서의 항목(23개). 고를 수 있는 항목(field)과 보여 주기만 하는 항목(info), 반영 정보(code4·date·reason·detail)로 나뉜다. */
    private List<Map<String, Object>> fullCard(List<Map<String, Object>> rows, String mode, String targetCode, Map<String, String> old, Map<String, String> rec,
                                               String otherNames, String mst, String detail) {
        Map<String, Map<String, Object>> f = new HashMap<>();
        for (Map<String, Object> r : rows) { r.put("type", "field"); f.put((String) r.get("key"), r); }
        boolean isNew = mode.equals("NEW");
        String oBasis = old.getOrDefault("basis_law", ""), rBasis = rec.getOrDefault("basis_law", "");
        Map<String, String> fo = follow(oBasis), fr = follow(rBasis);
        List<Map<String, Object>> c = new ArrayList<>();
        c.add(f.get("name"));
        c.add(info("cand_name", "후보업종명", "", otherNames));
        c.add(f.get("previous_names"));
        Map<String, Object> cls = f.get("classification_code");
        cls.put("label", "분류명"); cls.put("old", onlyName((String) cls.get("old"))); cls.put("rec", onlyName((String) cls.get("rec")));
        c.add(cls);
        c.add(info("class_code", "분류코드", old.getOrDefault("classification_code", ""), rec.getOrDefault("classification_code", "")));
        Map<String, Object> code = info("code4", "4자리 코드", isNew ? "" : targetCode, isNew ? targetCode : "");
        if (isNew) code.put("type", "code4");
        c.add(code);
        c.add(f.get("code11"));
        c.add(f.get("basis_law"));
        c.add(info("law_id", "법령ID", fo.get("law_id"), rBasis.isEmpty() ? "" : fr.get("law_id")));
        c.add(info("jo", "조문번호", fo.get("jo"), rBasis.isEmpty() ? "" : fr.get("jo")));
        c.add(f.get("category_types"));
        c.add(f.get("related_rule"));
        c.add(f.get("permit_documents"));
        c.add(f.get("authority"));
        String incl = "";
        if (!isNew && targetCode != null) {
            List<String> al = jdbc.queryForList("select i.name || '(' || r.allow_code || ')' from v_relation_current r join industry i on i.code4=r.allow_code where r.restrict_code=? order by r.allow_code", String.class, targetCode);
            if (!al.isEmpty()) incl = "허용업종 " + al.size() + "개: " + String.join(", ", al.subList(0, Math.min(5, al.size()))) + (al.size() > 5 ? " 외" : "");
        }
        c.add(info("inclusion", "포함관계", incl, ""));
        c.add(info("inclusion_reason", "포함관계 변경사유", "", ""));
        c.add(f.get("related_industries"));
        c.add(f.get("validity"));
        c.add(info("url", "URL", fo.get("url"), rBasis.isEmpty() ? "" : fr.get("url")));
        String eff = jdbc.queryForList("select coalesce(effective_date, fetched_at::date)::text from law_version where mst=?", String.class, mst).stream().findFirst().orElse("");
        Map<String, Object> cd = info("change_date", "변경발생일", "", eff); cd.put("type", "date"); c.add(cd);
        String nameRec = rec.getOrDefault("name", "");
        Map<String, Object> cr = info("change_reason", "변경사유", "", isNew ? "신규등록" : (!nameRec.isEmpty() && !nameRec.equals(old.get("name")) ? "업종명 변경" : "기타"));
        cr.put("type", "reason"); c.add(cr);
        Map<String, Object> dt = info("change_detail", "변경사유 상세", "", detail.length() > 300 ? detail.substring(0, 300) : detail); dt.put("type", "detail"); c.add(dt);
        c.add(f.get("notes"));
        c.removeIf(Objects::isNull);
        return c;
    }

    /** 근거법령에서 따라오는 값: 법령ID · 조문번호(6자리) · 법제처 주소. */
    public Map<String, String> follow(String basis) {
        Map<String, String> f = new HashMap<>(Map.of("law_id", "", "jo", "", "url", ""));
        if (basis == null || basis.isBlank()) return f;
        List<LawMatchService.Ref> refs = LawMatchService.parseRefs(basis);
        if (refs.isEmpty()) return f;
        LawMatchService.Ref r = refs.get(0);
        String name = r.lawName().strip();
        java.util.regex.Matcher jm = java.util.regex.Pattern.compile("제(\\d+)조(?:의(\\d+))?").matcher(r.label() == null ? "" : r.label());
        String art = "";
        if (jm.find()) {
            f.put("jo", String.format("%04d%02d", Integer.parseInt(jm.group(1)), jm.group(2) == null ? 0 : Integer.parseInt(jm.group(2))));
            art = "/" + jm.group();
        }
        f.put("url", "https://www.law.go.kr/법령/" + name.replace(" ", "") + art);
        f.put("law_id", jdbc.queryForList("select law_id from law_version where replace(name,' ','')=? and law_id not like 'IMP%' order by effective_date desc nulls last limit 1",
                String.class, name.replace(" ", "")).stream().findFirst().orElse(""));
        return f;
    }

    private static final java.util.regex.Pattern PERMIT = java.util.regex.Pattern.compile("(등록|지정|신고|허가|인가|면허|승인|인증|인정)(?:을|를)?\\s*(?:하여야|하려는|하고자|받아야|받으려는|받은|할 수|한 자|하는 자|하도록)");

    /** 탭 옆에 붙이는 건수(기준 사이트와 같은 자리). */
    public Map<String, Integer> tabCounts(List<Map<String, Object>> laws, LocalDate from, LocalDate to, String q, String status) {
        Map<String, Integer> c = new LinkedHashMap<>();
        c.put("laws", laws.size());
        c.put("related", relatedRows(relatedLaws(laws)).size());
        c.put("industries", targets(from, to, q, status).size());
        return c;
    }

    public List<Map<String, Object>> relatedLaws(List<Map<String, Object>> laws) {
        return laws.stream().filter(l -> ((Number) l.get("impacts")).intValue() > 0 || ((Number) l.get("cands")).intValue() > 0 || ((Number) l.get("citing")).intValue() > 0).toList();
    }

    /** 영향 업종 상세 한 건의 엑셀(항목 · 기존 데이터 · 변경여부 · 추천 데이터). */
    public byte[] cardExcel(Map<String, Object> d) {
        List<List<String>> rows = new ArrayList<>();
        @SuppressWarnings("unchecked") List<Map<String, Object>> card = (List<Map<String, Object>>) d.get("card");
        for (Map<String, Object> r : card) rows.add(List.of(String.valueOf(r.get("label")), String.valueOf(r.get("old")), String.valueOf(r.get("change")), String.valueOf(r.get("rec"))));
        return XlsxWriter.build("영향 업종 상세", List.of("항목", "기존 데이터", "변경여부", "추천 데이터"), rows);
    }

    private Map<String, Object> parseMap(String s) {
        try { return s == null ? Map.of() : json.readValue(s, Map.class); } catch (Exception e) { return Map.of(); }
    }

    /** 이전·다음 카드(처리 대상 목록과 같은 순서). */
    public Map<String, Map<String, Object>> neighbors(String src, long id, LocalDate from, LocalDate to, String q, String status) {
        List<Map<String, Object>> l = targets(from, to, q, status);
        int idx = -1;
        for (int i = 0; i < l.size(); i++) if (l.get(i).get("src").equals(src) && ((Number) l.get(i).get("id")).longValue() == id) idx = i;
        Map<String, Map<String, Object>> r = new HashMap<>();
        r.put("pos", Map.of("i", idx + 1, "n", l.size()));
        if (idx > 0) r.put("prev", l.get(idx - 1));
        if (idx >= 0 && idx + 1 < l.size()) r.put("next", l.get(idx + 1));
        return r;
    }

    // ================= 처리 =================
    private String table(String src) { return src.equals("imp") ? "impact_target" : "detect_candidate"; }

    private void mark(String src, long id, String status, String kind, String choicesJson, String note, Long cr, String actor) {
        int n = jdbc.update("update " + table(src) + " set status=?, decision_kind=?, choices_json=?, decision_note=?, change_request_id=coalesce(?, change_request_id), decided_by=?, decided_at=now() where id=? and status in ('NEW','HOLD','DISMISSED')",
                status, kind, choicesJson, note == null || note.isBlank() ? null : note.strip(), cr, actor, id);
        if (n == 0) throw new ChangeService.RuleException("이미 요청서로 등록된 대상입니다.");
        audit.log(actor, "REPORT_" + kind, (src.equals("imp") ? "IMP-" : "CAND-") + id, cr == null ? null : "CR-" + cr);
    }

    @Transactional
    public void reject(String actor, String src, long id, String note) {
        if (note == null || note.strip().length() < 4) throw new ChangeService.RuleException("반려 사유를 4자 이상 입력해 주세요(필수).");
        mark(src, id, "DISMISSED", "반려", null, note, null, actor);
    }

    @Transactional
    public void hold(String actor, String src, long id, String note) { mark(src, id, "HOLD", "보류", null, note, null, actor); }

    /** 영향 업종을 검토한 결과 변경이 필요 없을 때(요청서 없이 종료). */
    @Transactional
    public void confirmNoChange(String actor, String src, long id, String note) {
        mark(src, id, "DISMISSED", "확인완료", null, note == null || note.isBlank() ? "검토 결과 변경 없음" : note, null, actor);
    }

    /** 추천 전체 수용(action=all) 또는 선택 내용 반영(action=selected) → 변경 요청서(초안). */
    @Transactional
    public long accept(String actor, String src, long id, int p, String action, Map<String, String> form) {
        Map<String, Object> d = detail(src, id, p);
        if (d == null) throw new ChangeService.RuleException("대상을 찾을 수 없습니다.");
        if (!List.of("NEW", "HOLD").contains(String.valueOf(d.get("status")))) throw new ChangeService.RuleException("이미 처리된 대상입니다.");
        String mode = (String) d.get("mode");
        boolean all = "all".equals(action);
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) d.get("rows");
        if (all && ((Number) d.get("recCount")).intValue() == 0) throw new ChangeService.RuleException("추천 값이 없어 전체 수용할 수 없습니다. 항목별로 고른 뒤 '선택 내용 반영'을 누르세요.");
        if (mode.equals("NONE") || mode.equals("DELETE")) throw new ChangeService.RuleException("이 대상은 항목별 반영이 아니라 삭제 요청서 또는 반려·확인 완료로 처리합니다.");
        Map<String, String> fields = new LinkedHashMap<>();
        Map<String, Map<String, String>> choices = new LinkedHashMap<>();
        int appliedAll = 0, recKeys = 0;
        for (Map<String, Object> r : rows) {
            String k = (String) r.get("key");
            boolean hasRec = Boolean.TRUE.equals(r.get("hasRec"));
            if (hasRec) recKeys++;
            String choice = all ? (hasRec ? "apply" : "keep") : form.getOrDefault("choice_" + k, "keep");
            if (!List.of("keep", "apply", "edit").contains(choice)) throw new ChangeService.RuleException("선택 값이 올바르지 않습니다.");
            if (choice.equals("apply") && !hasRec) choice = "keep";
            String value = null;
            if (choice.equals("apply")) { value = (String) r.get("recRaw"); if (hasRec) appliedAll++; }
            else if (choice.equals("edit")) {
                value = form.getOrDefault("edit_" + k, "").strip();
                if (value.length() > (Integer) r.get("max")) throw new ChangeService.RuleException(r.get("label") + " 은(는) " + r.get("max") + "자 이하로 입력하세요.");
            }
            if (value != null && !value.isEmpty() && !(mode.equals("MODIFY") && value.equals(r.get("oldRaw")))) fields.put(k, value);
            choices.put(k, Map.of("choice", choice, "value", value == null ? "" : value));
        }
        String reason = form.getOrDefault("change_detail", form.getOrDefault("reason", "")).strip();
        String head = form.getOrDefault("change_reason", "").strip();
        if (!head.isEmpty() && !List.of("신규등록", "업종세분화", "업종명 변경", "기타").contains(head)) throw new ChangeService.RuleException("변경사유를 선택해주세요.");
        LocalDate eff = null;
        String cdv = form.getOrDefault("change_date", "").strip();
        if (!cdv.isEmpty()) {
            try { LocalDate x = LocalDate.parse(cdv); if (x.isAfter(LocalDate.now())) eff = x; }
            catch (java.time.format.DateTimeParseException e) { throw new ChangeService.RuleException("변경발생일을 날짜로 입력하세요."); }
        }
        String lawName = (String) d.get("lawName");
        String article = src.equals("imp") ? String.valueOf(d.get("cited")) : String.valueOf(d.get("unitLabel"));
        String basis = lawName + " " + article;
        String why = (head.isEmpty() ? "" : head + ": ") + (reason.isEmpty() ? lawName + " 개정에 따른 업종 정보 확인" : reason) + " (AI 리포트 " + (src.equals("imp") ? "영향 업종 #" : "후보 #") + id + ")";
        long cr;
        String kind;
        if (mode.equals("NEW")) {
            String code = form.getOrDefault("code4", (String) d.get("targetCode")).strip();
            cr = changes.create(actor, "NEW", code, null, fields, why, basis.length() > 300 ? basis.substring(0, 300) : basis, eff, false);
        } else {
            if (fields.isEmpty()) throw new ChangeService.RuleException("변경할 항목이 없습니다. 변경이 필요 없으면 '확인 완료(변경 없음)'를 누르세요.");
            cr = changes.create(actor, "MODIFY", (String) d.get("targetCode"), null, fields, why, basis.length() > 300 ? basis.substring(0, 300) : basis, eff, false);
        }
        long edits = choices.values().stream().filter(c -> c.get("choice").equals("edit")).count();
        kind = (appliedAll == recKeys && recKeys > 0 && edits == 0 && fields.size() == recKeys) ? "전체수용" : "일부수용";
        mark(src, id, "REGISTERED", kind, json.valueToTree(choices).toString(), reason, cr, actor);
        finish(actor, cr);
        return cr;
    }

    /** 관리자 1명 방식이면 만든 요청서를 곧바로 제출·승인해 업종 DB 에 반영한다. 승인 분리 방식이면 초안으로 둔다. */
    public boolean direct() { return !changes.fourEyes(); }

    private void finish(String actor, long cr) {
        if (changes.fourEyes()) return;
        changes.submit(actor, cr);
        changes.decide(actor, cr, "approve", null);
    }

    /** 신규 후보를 신규등록 화면에서 등록했을 때 후보를 처리 완료로 표시한다. */
    @Transactional
    public void registered(String actor, long candId, long cr) {
        Map<String, Object> c = det.candidate(candId);
        if (c == null || !List.of("NEW", "HOLD").contains(String.valueOf(c.get("status")))) return;
        mark("cand", candId, "REGISTERED", "일부수용", null, "신규등록 화면에서 등록", cr, actor);
    }

    /** 법령 폐지 영향 업종 → 삭제 요청서(초안). */
    @Transactional
    public long requestDelete(String actor, long id, String reason) {
        Map<String, Object> t = det.impact(id);
        if (t == null) throw new ChangeService.RuleException("대상을 찾을 수 없습니다.");
        if (!"법령폐지".equals(t.get("kind"))) throw new ChangeService.RuleException("법령 폐지 대상만 삭제 요청서를 만들 수 있습니다.");
        String why = (reason == null || reason.isBlank() ? t.get("law_name") + " 폐지에 따른 업종 삭제 검토" : reason.strip()) + " (AI 리포트 영향 업종 #" + id + ")";
        long cr = changes.create(actor, "DELETE", (String) t.get("code4"), null, new LinkedHashMap<>(), why, String.valueOf(t.get("law_name")), null, false);
        mark("imp", id, "REGISTERED", "전체수용", null, reason, cr, actor);
        finish(actor, cr);
        return cr;
    }

    // ================= 업종 관련 법령 · 조문 비교 =================
    /** 단어 단위 비교. old 쪽에는 삭제(del), new 쪽에는 추가(ins) 표시를 붙인다(화면에서 색으로 구분). */
    static Map<String, List<Map<String, String>>> wordDiff(String a, String b) {
        String[] x = a == null || a.isBlank() ? new String[0] : a.strip().split("\\s+");
        String[] y = b == null || b.isBlank() ? new String[0] : b.strip().split("\\s+");
        int n = x.length, m = y.length;
        List<Map<String, String>> o = new ArrayList<>(), w = new ArrayList<>();
        if ((long) n * m > 360_000) {
            for (String s : x) o.add(Map.of("t", s, "k", "del"));
            for (String s : y) w.add(Map.of("t", s, "k", "ins"));
            return Map.of("old", o, "new", w);
        }
        int[][] l = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) l[i][j] = x[i].equals(y[j]) ? l[i + 1][j + 1] + 1 : Math.max(l[i + 1][j], l[i][j + 1]);
        int i = 0, j = 0;
        while (i < n && j < m) {
            if (x[i].equals(y[j])) { o.add(Map.of("t", x[i], "k", "same")); w.add(Map.of("t", y[j], "k", "same")); i++; j++; }
            else if (l[i + 1][j] >= l[i][j + 1]) o.add(Map.of("t", x[i++], "k", "del"));
            else w.add(Map.of("t", y[j++], "k", "ins"));
        }
        while (i < n) o.add(Map.of("t", x[i++], "k", "del"));
        while (j < m) w.add(Map.of("t", y[j++], "k", "ins"));
        return Map.of("old", o, "new", w);
    }

    private List<Map<String, Object>> withSegs(List<Map<String, Object>> diff) {
        for (Map<String, Object> d : diff) {
            Map<String, List<Map<String, String>>> s = wordDiff((String) d.get("oldText"), (String) d.get("newText"));
            d.put("oldSegs", s.get("old")); d.put("newSegs", s.get("new"));
        }
        return diff;
    }

    /** 업종 관련 법령 탭: 법령×조문 1행(근거 + 관련 업종 수 또는 신규 후보). 조문 비교(신구)는 법령별로 따로 가져온다(lawCompare). */
    public List<Map<String, Object>> relatedRows(List<Map<String, Object>> laws) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> l : laws) {
            String mst = (String) l.get("mst");
            String am = String.valueOf(l.get("amendment_type"));
            String kind = am.contains("타법") ? "타법개정" : (am.contains("제정") ? "제정" : "일부개정");
            Map<String, Integer> byLabel = new LinkedHashMap<>();
            for (Map<String, Object> t : jdbc.queryForList("select kind, hit_labels from impact_target where mst=?", mst)) {
                if ("법령폐지".equals(t.get("kind"))) byLabel.merge("(법령 폐지)", 1, Integer::sum);
                else if ("법령개정".equals(t.get("kind"))) byLabel.merge("(법 전체)", 1, Integer::sum);
                else for (String lb : String.valueOf(t.get("hit_labels")).split(",\\s*")) if (!lb.isBlank()) byLabel.merge(lb, 1, Integer::sum);
            }
            for (var e : byLabel.entrySet()) {
                Long caseId = jdbc.queryForList("select id from law_change where mst=? and label=?", Long.class, mst, e.getKey()).stream().findFirst().orElse(null);
                Map<String, Object> row = new LinkedHashMap<>(Map.of("date", l.get("rdate"), "mst", mst, "kind", kind, "law", l.get("name"), "article", e.getKey(), "type", "imp",
                        "basis", "관련 업종이 " + e.getValue() + "개 있습니다.", "count", e.getValue()));
                row.put("caseId", caseId);
                out.add(row);
            }
            for (Map<String, Object> c : jdbc.queryForList("select id, unit_label, ai_status, ai_json from detect_candidate where mst=? order by id", mst)) {
                String lab = det.label((String) c.get("ai_status"), (String) c.get("ai_json"));
                if (lab.startsWith("관련 없음")) continue;
                JsonNode ai = det.parseNode((String) c.get("ai_json"));
                List<String> names = new ArrayList<>();
                for (JsonNode p : ai.path("proposals")) names.add(p.path("name").asText());
                String basis = "신규 업종 후보" + (names.isEmpty() ? " 조문(AI 판단 전 · 키워드 점검 필요)" : " “" + String.join(", ", names) + "”: " + ai.path("summary").asText(""));
                Map<String, Object> row = new LinkedHashMap<>(Map.of("date", l.get("rdate"), "mst", mst, "kind", kind, "law", l.get("name"), "article", String.valueOf(c.get("unit_label")), "type", "cand",
                        "basis", basis, "count", 0));
                row.put("candId", c.get("id"));
                out.add(row);
            }
        }
        return out;
    }

    /** 법령 하나의 신구조문대비(변경된 조문만). 직전 버전이 없으면 빈 목록. */
    public Map<String, Object> lawCompare(String mst) {
        Map<String, Object> r = new LinkedHashMap<>();
        String prev = det.prevMst(mst);
        r.put("compared", prev != null);
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> labels = det.changedLabels(mst);
        if (labels != null) {
            int n = 0;
            for (String lb : labels) {
                if (n++ >= 30) break;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("label", lb);
                m.put("newText", jdbc.queryForList("select text from law_unit where mst=? and label=?", mst, lb).stream().findFirst().map(x -> String.valueOf(x.get("text"))).orElse(""));
                m.put("oldText", jdbc.queryForList("select text from law_unit where mst=? and label=?", prev, lb).stream().findFirst().map(x -> String.valueOf(x.get("text"))).orElse(""));
                out.add(m);
            }
            r.put("total", labels.size());
        }
        r.put("diff", withSegs(out));
        return r;
    }

    // ================= 대시보드(담당자 시작 화면) =================
    private static String kindKeyOf(String k) {
        if (k.startsWith("삭제")) return "삭제";
        if (k.startsWith("수정") || k.startsWith("기존 업종 정보 수정")) return "수정";
        if (k.startsWith("신규")) return "신규";
        if (k.startsWith("검토")) return "검토";
        return "확인";
    }

    /** 범위 안의 리포트 날짜를 '확인함'으로 기록한다(리포트가 있는 날만). */
    public void markSeen(String user, LocalDate from, LocalDate to) {
        if (user == null || Gate.ANON.equals(user)) return;
        if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 62) return;
        jdbc.update("""
                insert into report_seen(username, rdate)
                select ?, d from (select distinct %s as d from law_version v where %s between ? and ?) x
                on conflict (username, rdate) do update set seen_at=now()""".formatted(RDATE, RDATE), user, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
    }

    /** 홈 대시보드: 처리해야 할 대상 · 확인하지 않은 리포트 · 달력 · 연계 상태. */
    public Map<String, Object> dashboard(String user, java.time.YearMonth ym) {
        Map<String, Object> d = new LinkedHashMap<>();
        LocalDate today = LocalDate.now();
        // 1) 처리해야 할 대상(대기·보류) 종류별
        List<Map<String, Object>> open = targets(today.minusDays(120), today.plusDays(60), null, "");
        Map<String, Long> kinds = new LinkedHashMap<>();
        for (String k : List.of("삭제", "수정", "신규", "검토", "확인")) kinds.put(k, 0L);
        for (Map<String, Object> r : open) kinds.merge(kindKeyOf((String) r.get("kind")), 1L, Long::sum);
        d.put("kinds", kinds); d.put("openTotal", open.size());
        d.put("top", open.stream().limit(6).toList());
        // 2) 확인하지 않은 리포트: 최근 14일 중 리포트(법령)가 있고 내가 아직 열어 보지 않은 날
        Set<LocalDate> seen = new HashSet<>();
        jdbc.query("select rdate from report_seen where username=?", rs -> { seen.add(rs.getDate(1).toLocalDate()); }, user);
        Map<LocalDate, long[]> perDay = new TreeMap<>(Comparator.reverseOrder());
        jdbc.query("select " + RDATE + " d, count(*) from law_version v where " + RDATE + " between ? and ? group by 1",
                rs -> { perDay.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new long[3])[0] = rs.getLong(2); }, java.sql.Date.valueOf(today.minusDays(14)), java.sql.Date.valueOf(today));
        for (String tbl : List.of("impact_target", "detect_candidate")) {
            String c = tbl.equals("impact_target") ? "t" : "c";
            jdbc.query("select " + RDATE + " d, count(*) from " + tbl + " " + c + " join law_version v on v.mst=" + c + ".mst where " + c + ".status in ('NEW','HOLD') and " + RDATE + " between ? and ? group by 1",
                    rs -> { perDay.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new long[3])[1] += rs.getLong(2); }, java.sql.Date.valueOf(today.minusDays(14)), java.sql.Date.valueOf(today));
        }
        List<Map<String, Object>> unseen = new ArrayList<>();
        for (var e : perDay.entrySet())
            if (!seen.contains(e.getKey())) unseen.add(Map.of("date", e.getKey(), "laws", e.getValue()[0], "open", e.getValue()[1]));
        d.put("unseen", unseen);
        // 3) 달력(월)
        Map<LocalDate, long[]> cal = new HashMap<>();
        LocalDate first = ym.atDay(1), last = ym.atEndOfMonth();
        jdbc.query("select " + RDATE + " d, count(*) from law_version v where " + RDATE + " between ? and ? group by 1",
                rs -> { cal.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new long[2])[0] = rs.getLong(2); }, java.sql.Date.valueOf(first), java.sql.Date.valueOf(last));
        for (String tbl : List.of("impact_target", "detect_candidate")) {
            String c = tbl.equals("impact_target") ? "t" : "c";
            jdbc.query("select " + RDATE + " d, count(*) from " + tbl + " " + c + " join law_version v on v.mst=" + c + ".mst where " + c + ".status in ('NEW','HOLD') and " + RDATE + " between ? and ? group by 1",
                    rs -> { cal.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new long[2])[1] += rs.getLong(2); }, java.sql.Date.valueOf(first), java.sql.Date.valueOf(last));
        }
        List<List<Map<String, Object>>> weeks = new ArrayList<>();
        List<Map<String, Object>> week = new ArrayList<>();
        for (int i = 0; i < first.getDayOfWeek().getValue() % 7; i++) week.add(null);
        for (LocalDate x = first; !x.isAfter(last); x = x.plusDays(1)) {
            long[] c = cal.getOrDefault(x, new long[2]);
            week.add(Map.of("day", x.getDayOfMonth(), "date", x, "laws", c[0], "open", c[1], "today", x.equals(today), "seen", seen.contains(x)));
            if (week.size() == 7) { weeks.add(week); week = new ArrayList<>(); }
        }
        if (!week.isEmpty()) { while (week.size() < 7) week.add(null); weeks.add(week); }
        d.put("weeks", weeks); d.put("ym", ym); d.put("prevYm", ym.minusMonths(1)); d.put("nextYm", ym.plusMonths(1));
        // 4) 연계 상태
        Map<String, Object> st = new LinkedHashMap<>(law.status());
        List<Map<String, Object>> lastCollect = jdbc.queryForList("select ts, status, error from law_call_log where purpose='collect' order by id desc limit 1");
        st.put("lastCollect", lastCollect.isEmpty() ? null : lastCollect.get(0));
        d.put("law", st); d.put("aiOn", llm.enabled()); d.put("profile", llm.profileName());
        d.put("jobs", jdbc.queryForList("select job, started_at, status, result from job_run order by id desc limit 6"));
        d.put("aiPending", jdbc.queryForObject("select (select count(*) from impact_target where ai_status in ('PENDING','FAILED') and status='NEW') + (select count(*) from detect_candidate where ai_status in ('PENDING','FAILED') and status='NEW')", Long.class));
        return d;
    }

    // ================= 법령 업무함: ① 수집 → ② 식별 → ③ 비교·판단 → ④ 승인·반영 =================
    /** 한 건의 단계. 2=AI 분석 대기, 3=사람이 판단, 4=요청서 승인·반영 중, 5=완료(반영·반려·확인). */
    static int stageOf(Map<String, Object> r, Map<Long, String> crStatus) {
        String st = (String) r.get("status");
        if ("DISMISSED".equals(st)) return 5;
        if ("REGISTERED".equals(st)) {
            Object cr = r.get("crId");
            String cs = cr == null ? null : crStatus.get(((Number) cr).longValue());
            return cs == null || cs.equals("APPLIED") || cs.equals("REJECTED") ? 5 : 4;
        }
        String ai = String.valueOf(r.get("aiStatus"));
        return ("PENDING".equals(ai) || "RUNNING".equals(ai)) && "NEW".equals(st) ? 2 : 3;
    }

    /** 업무함 목록(모든 단계)과 단계별 건수. 열 때 stage 로 거른다(0=전체 진행 중). */
    public Map<String, Object> work(LocalDate from, LocalDate to, String q, int stage, String kind) {
        List<Map<String, Object>> all = targets(from, to, q, "ALL");
        Map<Long, String> crs = new HashMap<>();
        List<Long> ids = all.stream().map(x -> x.get("crId")).filter(Objects::nonNull).map(x -> ((Number) x).longValue()).distinct().toList();
        if (!ids.isEmpty()) jdbc.query("select id, status from change_request where id in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
                rs -> { crs.put(rs.getLong(1), rs.getString(2)); }, ids.toArray());
        int[] cnt = new int[6];
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : all) {
            int s = stageOf(r, crs);
            cnt[s]++;
            r.put("stage", s); r.put("crStatus", r.get("crId") == null ? null : crs.get(((Number) r.get("crId")).longValue()));
            r.put("kindKey", ReportController.kindKey((String) r.get("kind")));
            boolean show = stage == 0 ? s >= 2 && s <= 4 : s == stage;
            if (show && (kind == null || kind.isBlank() || kind.equals(r.get("kindKey")))) rows.add(r);
        }
        Long laws = jdbc.queryForObject("select count(*) from law_version v where " + RDATE + " between ? and ?", Long.class, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        List<Map<String, Object>> last = jdbc.queryForList("select ts, purpose, status from law_call_log where purpose in ('collect','search','relay-search','relay-unit') order by id desc limit 1");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows); out.put("c1", laws == null ? 0 : laws); out.put("c2", cnt[2]); out.put("c3", cnt[3]); out.put("c4", cnt[4]); out.put("c5", cnt[5]);
        out.put("lastCollect", last.isEmpty() ? null : last.get(0));
        out.put("next", cnt[3] > 0 ? 3 : (cnt[2] > 0 ? 2 : (cnt[4] > 0 ? 4 : 0)));
        return out;
    }

    /** 카드의 '왜 잡혔나' 근거: 걸린 키워드·문구·점수·비슷한 기존 업종. */
    public Map<String, Object> evidence(String src, long id) {
        Map<String, Object> e = new LinkedHashMap<>();
        if (src.equals("cand")) {
            Map<String, Object> c = det.candidate(id);
            if (c == null) return e;
            e.put("matched", det.parse((String) c.get("matched_json"))); e.put("phrases", det.parse((String) c.get("phrases_json")));
            e.put("score", c.get("score")); e.put("changeType", c.get("change_type"));
            e.put("why", "이 조문에서 탐지 키워드가 모여(점수 " + c.get("score") + ") 업종으로 등록할 기관·사업이 있는지 살펴볼 대상이 되었습니다.");
        } else {
            Map<String, Object> t = det.impact(id);
            if (t == null) return e;
            e.put("matched", List.of()); e.put("phrases", List.of()); e.put("score", null); e.put("changeType", t.get("kind"));
            e.put("why", switch (String.valueOf(t.get("kind"))) {
                case "법령폐지" -> "업종의 근거 법령 '" + t.get("law_name") + "' 이(가) 폐지되었습니다.";
                case "근거조문변경" -> "업종의 근거법령에 적힌 조문과 이번에 바뀐 조문이 같습니다(" + t.get("law_name") + " " + t.get("hit_labels") + ").";
                case "관련규정변경" -> "업종의 관련규정에 적힌 조문과 이번에 바뀐 조문이 같습니다(" + t.get("law_name") + " " + t.get("cited") + ").";
                case "유사검토" -> t.get("link_note") + " (점수 " + t.get("score") + ")";
                case "개정확인" -> "업종이 적어 둔 법령 '" + t.get("law_name") + "' 이(가) 개정됐습니다. 바뀐 조문을 확인하지 못해 업종이 적은 조문(" + t.get("cited") + ")이 바뀌었는지 직접 봐야 합니다.";
                default -> "조문 없이 법령 이름만 근거로 적은 업종입니다. 법령 일부가 바뀌었습니다.";
            });
            e.put("link", t.get("link")); e.put("changeId", t.get("change_id"));
        }
        return e;
    }

    /** 분기(세분화): 한 업종에서 새 업종 여러 개를 만드는 요청서(초안)를 새 업종마다 하나씩 만든다. */
    @Transactional
    public List<Long> subdivide(String actor, String src, long id, String srcCode, List<String[]> news, String reason) {
        if (!src.equals("imp") && !src.equals("cand")) throw new ChangeService.RuleException("잘못된 대상입니다.");
        if (srcCode == null || !srcCode.matches("\\d{4}")) throw new ChangeService.RuleException("나눌 기존 업종코드(4자리)를 입력하세요.");
        Map<String, Object> d = detail(src, id, 0);
        if (d == null || !List.of("NEW", "HOLD").contains(String.valueOf(d.get("status")))) throw new ChangeService.RuleException("이미 처리된 대상입니다.");
        if (news.isEmpty()) throw new ChangeService.RuleException("새 업종 이름과 코드를 한 줄 이상 입력하세요.");
        String basis = d.get("lawName") + " " + (src.equals("imp") ? d.get("cited") : d.get("unitLabel"));
        String why = (reason == null || reason.isBlank() ? d.get("lawName") + " 개정에 따른 업종 분기" : reason.strip()) + " (법령 업무함 " + (src.equals("imp") ? "영향 업종 #" : "후보 #") + id + ")";
        List<Long> crs = new ArrayList<>();
        for (String[] n : news) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("new_code4", n[0].strip()); f.put("name", n[1].strip());
            crs.add(changes.create(actor, "SUBDIVIDE", srcCode, null, f, why, basis.length() > 300 ? basis.substring(0, 300) : basis, null, false));
        }
        String choices = json.valueToTree(Map.of("분기", Map.of("choice", "apply", "value", news.stream().map(x -> x[0] + " " + x[1]).toList().toString()))).toString();
        mark(src, id, "REGISTERED", "일부수용", choices, "분기 " + news.size() + "건: " + reason, crs.get(0), actor);
        return crs;
    }

    // ================= 수집(법제처 → 저장 → 탐지 → AI) =================
    /** 시행일 범위의 법령을 받아 저장하고, 조문을 가져와(업종 근거 법령 우선) 탐지·영향 업종 식별까지 한다. */
    public String collect(String actor, LocalDate from, LocalDate to) {
        if (!law.live()) throw new LawGateway.LawException("법제처 연계가 꺼져 있거나 인증값이 없습니다. 관리자 화면(법제처 연계 설정)에서 설정하세요.");
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 62) throw new LawGateway.LawException("기간은 62일 이내로 지정하세요.");
        int saved = law.fetchEffective(actor, from, to);
        List<String> todo = jdbc.queryForList("""
                select v.mst from law_version v where not v.units_loaded and v.source='law_api' and coalesce(v.effective_date, v.fetched_at::date) between ? and ?
                 order by exists(select 1 from industry i where i.status='ACTIVE' and position(replace(v.name,' ','') in replace(coalesce(i.basis_law,''),' ','')) > 0) desc, v.effective_date, v.mst""",
                String.class, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        int loaded = 0, skipped = 0;
        for (String mst : todo) {
            if (law.remainingCalls() <= 5) { skipped = todo.size() - loaded; break; }
            try { law.loadUnits(actor, mst); loaded++; } catch (LawGateway.LawException e) { skipped++; }
        }
        int cands = det.scanPending(actor);
        int ai = llm.enabled() ? det.aiBatch(actor, 30) + det.aiBatchImpact(actor, 30) : 0;
        audit.log(actor, "REPORT_COLLECT", from + "~" + to, "법령 " + saved + " 조문 " + loaded + " 후보 " + cands);
        return "법령 " + saved + "건을 저장했고 조문 " + loaded + "건을 가져왔습니다" + (skipped > 0 ? "(호출 상한 등으로 " + skipped + "건 남음)" : "") + ". 후보 " + cands + "건"
                + (ai > 0 ? ", AI 판단 " + ai + "건을 백그라운드로 시작했습니다." : ".");
    }

    @Scheduled(cron = "0 0 6 * * *")
    public void daily() {
        JobLog.run(jdbc, "법제처 수집", () -> law.live() ? collect("system", LocalDate.now().minusDays(1), LocalDate.now().plusDays(14)) : "건너뜀: 법제처 연계가 꺼져 있거나 인증값이 없습니다.");
    }

    // ================= 엑셀 =================
    public byte[] excel(LocalDate from, LocalDate to, String q, String status) {
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, Object> r : targets(from, to, q, status)) {
            rows.add(List.of(String.valueOf(r.get("date")), String.valueOf(r.get("kind")), String.valueOf(r.get("law")), String.valueOf(r.get("article")),
                    r.get("code4") == null ? "" : String.valueOf(r.get("code4")), String.valueOf(r.get("name")), String.valueOf(r.get("what")),
                    String.valueOf(r.get("status")), r.get("decisionKind") == null ? "" : String.valueOf(r.get("decisionKind"))));
        }
        return XlsxWriter.build("처리 대상", List.of("리포트 날짜", "구분", "법령명칭", "조문", "업종코드", "업종명", "분석 및 추천 내용", "상태", "처리"), rows);
    }
}
