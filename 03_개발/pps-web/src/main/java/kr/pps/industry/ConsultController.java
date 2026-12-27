package kr.pps.industry;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 민원상담 > 기관 상담 질문·매뉴얼 찾기. 기관특화 검색 서비스를 이 서버가 대신 부른다. 챗봇 형태: 근거를 찾고(ask) 그 근거만으로 핵심 답변을 만든다(answer). */
@Controller
public class ConsultController {
    private final AgencyClient agency;
    private final AuditService audit;

    private final LlmClient llm;
    private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();

    private static final String DRAFT_GUIDE = """
            당신은 조달청 상담사를 돕는 보조자입니다. 입력의 evidence 만 근거로 question 에 답합니다. evidence 의 type 은 기관 자료(내규·지침·매뉴얼), 업종 DB(업종의 근거법령), 법령 조문(법령 본문)입니다.
            법령 조문·업종 DB 근거가 질문과 관련 있으면 법적 근거로 함께 인용합니다. evidence 에서 확인되지 않는 내용은 추측하지 말고 "근거에서 확인되지 않습니다"라고 씁니다.
            evidence 는 검색이 관련도 높은 순으로 고른 것이고 score(0~1)는 질문과의 관련도입니다. 관련도가 높은 근거를 먼저 씁니다.
            규칙: 1) evidence 에 없는 사실·숫자·절차는 쓰지 않습니다. 항목은 evidence 의 문장과 용어를 되도록 그대로 살려 씁니다(뜻을 바꿔 풀어 쓰지 않습니다). 2) 근거가 부족하면 answer 에 무엇을 더 확인해야 하는지 적고 confidence 를 low 로 합니다.
            3) answer 는 핵심만 담은 마크다운입니다. 첫 줄은 결론 한 문장을 **굵게** 쓰고, 한 줄 띄운 뒤 "- " 로 시작하는 항목 2~5개로 요점(기준·금액·절차·예외)을 씁니다. 항목은 한 문장으로 짧게, 중요한 숫자·용어는 **굵게** 합니다. 인사말·맺음말·반복은 쓰지 않습니다.
            4) 각 항목 끝에 근거 번호를 [1], [2] 처럼 붙입니다. 근거가 여러 개면 [1][5] 처럼 하나씩 따로 적습니다([1, 5] 로 묶지 않습니다).
            표: 질문이 비교·구분별 정리·표를 요구하거나, 답이 두 가지 이상 대상을 같은 기준(금액·점수·기간·요건·절차 단계 등)으로 견주는 내용이면 3)의 항목 대신 마크다운 표로 씁니다(결론 한 문장 → 빈 줄 → 표). 표는 머리 행, 구분선(|---|---|), 자료 행 순서로 쓰고 칸은 3~4개 이내, 각 자료 행의 마지막 칸은 "근거" 칸으로 두어 근거 번호를 [1] 처럼 적습니다. 근거에 없는 대상은 표에 넣지 말고 표 아래에 한 줄로 "근거에서 확인되지 않습니다"라고 씁니다. 그런 내용이 아니면 표를 쓰지 않습니다.
            5) 개인정보·연락처는 쓰지 않습니다. 존댓말을 씁니다.
            6) 질문과 관계없는 evidence 는 쓰지 않고 used 에도 넣지 않습니다. 근거들이 서로 다르게 말하면 그 사실을 needs_check 에 적습니다.
            출력은 JSON 한 개: {"answer":"...","used":[1,2],"confidence":"high|medium|low","needs_check":"..."}""";

    private final PageRenderer pages;

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final EmbedService embed;
    private final KgService kg;

    public ConsultController(AgencyClient agency, AuditService audit, LlmClient llm, PageRenderer pages, org.springframework.jdbc.core.JdbcTemplate jdbc, EmbedService embed, KgService kg) {
        this.agency = agency; this.audit = audit; this.llm = llm; this.pages = pages; this.jdbc = jdbc; this.embed = embed; this.kg = kg;
    }

    /** 원본 PDF 의 한 쪽을 그림으로 돌려준다(근거 보기 화면의 img). */
    @GetMapping(value = "/consult/page/{docId}", produces = "image/png")
    org.springframework.http.ResponseEntity<byte[]> pageImage(@PathVariable long docId, @RequestParam int version, @RequestParam int n,
                                                             @RequestParam(defaultValue = "1") int z, Authentication auth) {
        try {
            PageRenderer.Page pg = pages.render(Gate.anonymous(auth) ? null : auth.getName(), docId, version, n, z);
            return org.springframework.http.ResponseEntity.ok().header("Cache-Control", "private, no-store").contentType(org.springframework.http.MediaType.IMAGE_PNG).body(pg.png());
        } catch (AgencyClient.AgencyException e) {
            return org.springframework.http.ResponseEntity.status(502).build();
        }
    }

    /** 보관해 둔 발표 자료 원본의 슬라이드 한 장을 그림으로 돌려준다. */
    @GetMapping(value = "/consult/slide/{docId}", produces = "image/png")
    org.springframework.http.ResponseEntity<byte[]> slideImage(@PathVariable long docId, @RequestParam int version, @RequestParam int n,
                                                              @RequestParam(defaultValue = "1") int z) {
        try {
            PageRenderer.Page pg = pages.renderSlide(docId, version, n, z);
            return org.springframework.http.ResponseEntity.ok().header("Cache-Control", "private, no-store").contentType(org.springframework.http.MediaType.IMAGE_PNG).body(pg.png());
        } catch (AgencyClient.AgencyException e) {
            return org.springframework.http.ResponseEntity.status(502).build();
        }
    }

    /** 보관해 둔 발표 자료 원본(ppt·pptx)을 내려받는다. */
    @GetMapping("/consult/slide/{docId}/file")
    org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> slideFile(@PathVariable long docId, @RequestParam int version, Authentication auth) {
        Map<String, Object> src = pages.slideSource(docId, version);
        if (src == null) return org.springframework.http.ResponseEntity.notFound().build();
        try {
            java.nio.file.Path f = pages.slideFile(docId, version);
            audit.log(auth.getName(), "CONSULT_DOWNLOAD", String.valueOf(docId), "발표 자료 원본");
            return org.springframework.http.ResponseEntity.ok().header("Cache-Control", "private, no-store")
                    .header("Content-Disposition", org.springframework.http.ContentDisposition.attachment().filename(String.valueOf(src.get("file_name")), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                    .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM).body(new org.springframework.core.io.FileSystemResource(f));
        } catch (AgencyClient.AgencyException e) { return org.springframework.http.ResponseEntity.status(502).build(); }
    }

    private static String who(Authentication a) { return Gate.anonymous(a) ? null : a.getName(); }

    private void common(Model m) {
        m.addAttribute("configured", agency.configured());
        m.addAttribute("tokenReady", agency.tokenReady());
        m.addAttribute("aiOn", llm.enabled());
        m.addAttribute("level", "normal");
        // 검색 서비스가 시험용(모델 없는) 모드로 떠 있으면 관련도 점수가 낱말 겹침일 뿐이라는 것을 화면에 알린다.
        if (agency.configured()) try {
            Object md = agency.health().get("models");
            m.addAttribute("liteMode", md instanceof Map<?, ?> mm && ("lite".equals(mm.get("embedder")) || "lite".equals(mm.get("reranker"))));
        } catch (AgencyClient.AgencyException e) { m.addAttribute("liteMode", false); }
    }

    @GetMapping("/consult")
    String form(Model m) {
        common(m);
        return "consult";
    }

    private static final String CARDS_ATTR = "consultCards", CARDS_ID = "consultCardsId";

    /** 챗봇 1단계: 근거 찾기. 질문은 주소에 남지 않도록 POST 로 받고, 원문은 기록하지 않는다. 찾은 근거는 2단계(답변)를 위해 세션에만 잠시 둔다. */
    @PostMapping(value = "/consult/ask", produces = "application/json")
    @ResponseBody
    Map<String, Object> ask(@RequestParam String query, @RequestParam(defaultValue = "a") String kind, @RequestParam(defaultValue = "internal") String scope,
                            @RequestParam(defaultValue = "normal") String level, @RequestParam(defaultValue = "8") int topk,
                            @RequestParam(defaultValue = "true") boolean law, Authentication auth, jakarta.servlet.http.HttpSession session) {
        int topK = topk <= 5 ? 5 : topk >= 12 ? 12 : 8;
        Map<String, Object> out = new LinkedHashMap<>();
        // 근거 기준: 리랭커 점수 하한. strict 0.7 이상, normal 0.5 이상, wide 는 걸러 내지 않음.
        String lv = "strict".equals(level) || "wide".equals(level) ? level : "normal";
        Double threshold = lv.equals("strict") ? Double.valueOf(0.7) : lv.equals("normal") ? Double.valueOf(0.5) : null;
        String q = query == null ? "" : query.trim();
        boolean internal = !"public".equals(scope);
        String kd = "b".equals(kind) ? "b" : "a";
        if (!agency.configured()) { out.put("error", "기관특화 검색 서비스가 아직 연결되지 않았습니다."); return out; }
        if (q.length() < 2 || q.length() > 500) { out.put("error", "질문을 2~500자로 적으세요."); return out; }
        try {
            long t0 = System.currentTimeMillis();
            // 글이 깨진 조각(PDF 글꼴 문제로 "/g123" 같은 코드만 남은 것)을 걸러 내도 근거가 모자라지 않게 넉넉히 받아 온다.
            List<Map<String, Object>> found = agency.search(who(auth), kd, q, internal, Math.min(20, topK + 8), threshold);
            List<Map<String, Object>> chunks = new ArrayList<>(), broken = new ArrayList<>();
            for (Map<String, Object> c : found) (garble(String.valueOf(c.getOrDefault("text", ""))) >= GARBLE_LIMIT ? broken : chunks).add(c);
            int garbled = broken.size();
            if (chunks.size() > topK) chunks = new ArrayList<>(chunks.subList(0, topK));
            for (Map<String, Object> c : broken) { if (chunks.size() >= topK) break; chunks.add(c); }   // 읽을 수 있는 것이 모자라면 깨진 것도 표시만 한다
            List<Map<String, Object>> cards = new ArrayList<>();
            int no = 0, given = 0;
            for (Map<String, Object> c : chunks) {
                Map<String, Object> md = c.get("metadata") instanceof Map<?, ?> x ? castMap(x) : Map.of();
                Map<String, Object> card = new LinkedHashMap<>();
                card.put("no", ++no); card.put("type", "DOC");
                if (c.get("vector_score") instanceof Number v) card.put("vpct", Math.round(v.doubleValue() * 100));
                card.put("title", String.valueOf(c.getOrDefault("title", "")));
                String raw = String.valueOf(c.getOrDefault("text", ""));
                double gb = garble(raw);
                card.put("text", gb > 0 ? clean(raw) : raw);
                if (gb >= 0.05) card.put("garbled", Math.round(gb * 100));
                double rs = c.get("rerank_score") instanceof Number n ? n.doubleValue() : 0;
                card.put("score", rs);
                card.put("pct", Math.round(rs * 100)); card.put("grade", rs >= 0.7 ? "high" : rs >= 0.5 ? "mid" : "low");
                // AI 에는 관련도 50% 이상인 상위 5건만 준다. "넓게"로 찾은 낮은 관련도의 근거는 사람이 살펴보는 용도로만 보여 준다.
                card.put("llm", rs >= 0.5 && gb < GARBLE_LIMIT && ++given <= 5);
                card.put("file", md.get("file_name")); card.put("page", md.get("page")); card.put("section", md.get("section_path"));
                card.put("docId", md.get("doc_id")); card.put("version", md.get("version"));
                card.put("internal", "internal".equals(md.get("visibility")));
                java.util.regex.Matcher cm = java.util.regex.Pattern.compile("-(\\d+)$").matcher(String.valueOf(c.getOrDefault("chunk_id", "")));
                if (cm.find()) card.put("chunkNo", Integer.parseInt(cm.group(1)));
                String fn = md.get("file_name") == null ? "" : md.get("file_name").toString().toLowerCase();
                card.put("pdf", fn.endsWith(".pdf") && md.get("page") != null && md.get("doc_id") != null);
                cards.add(card);
            }
            int docs = cards.size();
            // 지식그래프: 질문에 나온 제도·조문에 이어진 관계(기준값·예외·절차 등)의 출처 문단을 근거에 더한다. 실패해도 검색 결과는 그대로 쓴다.
            int kgN = 0;
            try { for (Map<String, Object> kc : kg.cards(q, kd, internal, cards)) { kc.put("no", ++no); cards.add(kc); kgN++; } }
            catch (RuntimeException e) { /* 그래프 없이 진행 */ }
            out.put("kg", kgN);
            if (law) linked(auth, q, cards);
            out.put("docs", docs); out.put("garbled", garbled); out.put("topK", topK); out.put("embedOn", embed.enabled());
            String sid = java.util.UUID.randomUUID().toString();
            session.setAttribute(CARDS_ATTR, cards); session.setAttribute(CARDS_ID, sid);
            out.put("sid", sid); out.put("cards", cards); out.put("ms", System.currentTimeMillis() - t0);
            out.put("level", lv); out.put("aiOn", llm.enabled());
            audit.log(auth.getName(), "CONSULT_SEARCH", kd + "/" + (internal ? "internal" : "public"), q.length() + "자 · " + cards.size() + "건");
        } catch (AgencyClient.AgencyException e) { out.put("error", e.getMessage()); }
        return out;
    }

    /**
     * 법령 연계 근거. ① 업종 DB: 질문과 뜻이 가까운 업종의 근거법령·관련규정(임베딩) ② 법령 조문: 질문·기관 자료·업종 DB 에 나온 "○○법 제N조" 중 본문을 보관한 조문.
     * 본문이 없는 조문은 참조로만 보여 주고 AI 에는 주지 않는다(없는 내용을 지어내지 않게).
     */
    private void linked(Authentication auth, String q, List<Map<String, Object>> cards) {
        int no = cards.size();
        StringBuilder refText = new StringBuilder(q).append('\n');
        for (Map<String, Object> c : cards) if (Boolean.TRUE.equals(c.get("llm"))) refText.append(c.get("text")).append('\n');
        int ind = 0;
        // 업종 찾기: ① 질문에 업종 이름이 그대로 들어 있는 것(이름 일치) ② 질문의 구절과 뜻이 가까운 것(임베딩).
        Map<String, Double> found = new LinkedHashMap<>();
        String flat = q.replaceAll("[\\s·ㆍ()\\-]", "");
        for (String c4 : jdbc.queryForList("""
                select code4 from industry where status='ACTIVE' and length(name) >= 4
                  and length(regexp_replace(regexp_replace(name, '\\(.*\\)', '', 'g'), '[\\s·ㆍ\\-]', '', 'g')) >= 4
                  and position(regexp_replace(regexp_replace(name, '\\(.*\\)', '', 'g'), '[\\s·ㆍ\\-]', '', 'g') in ?) > 0 order by length(name) desc limit 3""", String.class, flat)) found.put(c4, 1.0);
        for (EmbedService.Hit h : embed.nearest(auth.getName(), LawMatchService.phrases("", q), found.keySet(), 3)) found.putIfAbsent(h.code4(), h.score());
        for (Map.Entry<String, Double> fe : found.entrySet()) {
            if (ind >= 4) break;
            final double sc = fe.getValue();
            List<Map<String, Object>> rows = jdbc.queryForList("select i.code4, i.name, i.basis_law, i.related_rule, i.validity, c.name as cls from industry i left join classification c on c.code=i.classification_code where i.code4=? and i.status='ACTIVE'", fe.getKey());
            if (rows.isEmpty()) continue;
            Map<String, Object> r = rows.get(0);
            StringBuilder t = new StringBuilder("업종명: ").append(r.get("name")).append(" (업종코드 ").append(r.get("code4")).append(")");
            if (r.get("cls") != null) t.append("\n분류: ").append(r.get("cls"));
            if (r.get("basis_law") != null) { t.append("\n근거법령: ").append(r.get("basis_law")); refText.append(r.get("basis_law")).append('\n'); }
            if (r.get("related_rule") != null) t.append("\n관련규정: ").append(r.get("related_rule"));
            if (r.get("validity") != null) t.append("\n유효기간: ").append(r.get("validity"));
            Map<String, Object> card = new LinkedHashMap<>();
            card.put("no", ++no); card.put("type", "IND"); card.put("llm", ++ind <= 3);
            card.put("title", r.get("name") + " (" + r.get("code4") + ")"); card.put("text", t.toString());
            card.put("score", sc); card.put("pct", Math.round(sc * 100)); card.put("grade", sc >= 0.7 ? "high" : "mid"); card.put("exact", sc >= 1.0);
            card.put("code4", r.get("code4")); card.put("file", "업종 DB");
            cards.add(card);
        }
        Set<String> seen = new HashSet<>();
        int withText = 0, total = 0;
        for (LawMatchService.Ref ref : LawMatchService.parseRefs(refText.toString())) {
            String name = KgService.tidyLaw(ref.lawName()), label = ref.label() == null ? "" : ref.label().strip();
            if (name.isEmpty() || !seen.add(name.replace(" ", "") + "|" + label) || ++total > 6) continue;
            List<Map<String, Object>> u = label.isEmpty() ? List.of() : jdbc.queryForList("""
                    select u.text, u.title, v.mst, v.name, v.effective_date from law_unit u join law_version v using(mst)
                    where replace(v.name,' ','')=? and u.label=? order by v.effective_date desc nulls last limit 1""", name.replace(" ", ""), label);
            Map<String, Object> card = new LinkedHashMap<>();
            card.put("no", ++no); card.put("type", "LAW");
            card.put("title", name + (label.isEmpty() ? "" : " " + label));
            java.util.regex.Matcher jm = java.util.regex.Pattern.compile("제\\d+조(?:의\\d+)?").matcher(label);
            card.put("lawUrl", "https://www.law.go.kr/법령/" + name.replace(" ", "") + (jm.find() ? "/" + jm.group() : ""));
            if (!u.isEmpty()) {
                String t = String.valueOf(u.get(0).get("text"));
                card.put("text", t); card.put("mst", u.get(0).get("mst")); card.put("llm", ++withText <= 3);
                card.put("file", "법령 조문(보관본" + (u.get(0).get("effective_date") == null ? "" : " · 시행 " + u.get(0).get("effective_date")) + ")");
                card.put("pct", 100); card.put("grade", "high"); card.put("exact", true);
            } else {
                card.put("text", "이 조문의 본문은 보관되어 있지 않습니다. 법령 화면이나 국가법령정보센터에서 원문을 확인하세요. (AI 답변에는 쓰지 않았습니다.)");
                card.put("llm", false); card.put("noText", true); card.put("file", "법령 참조(본문 미보관)");
            }
            cards.add(card);
        }
    }

    /**
     * 답변을 근거와 대조한다(환각 점검). 줄마다 ① 근거 번호가 있는지 ② 번호가 실제로 준 근거인지 ③ 줄에 나온 숫자가 그 근거 본문에 있는지 본다.
     * 통과하지 못한 줄은 화면에 표시해 담당자가 확인하게 한다. 답변을 고치지는 않는다.
     */
    /** 마크다운 표의 구분선(|---|---|). */
    static final java.util.regex.Pattern TABLE_SEP = java.util.regex.Pattern.compile("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$");

    static Map<String, Object> verify(String answer, Map<Integer, String> sent) {
        List<Map<String, Object>> issues = new ArrayList<>();
        java.util.regex.Pattern cite = java.util.regex.Pattern.compile("\\[(\\d{1,2})\\]"), num = java.util.regex.Pattern.compile("\\d[\\d,.]*\\d|\\d");
        int idx = -1, checked = 0, supported = 0;
        String all = String.join("\n", sent.values()).replace(" ", "");
        List<Object[]> head = new ArrayList<>();
        String[] lines = answer.replace("\r", "").split("\n");
        for (int li = 0; li < lines.length; li++) {
            String t = lines[li].strip();
            if (t.isEmpty()) continue;
            idx++;
            // 표: 구분선과 머리 행(바로 다음 줄이 구분선)은 대조하지 않고, 자료 행은 항목처럼 근거 번호를 요구한다.
            boolean row = t.startsWith("|");
            if (row) {
                if (TABLE_SEP.matcher(t).matches()) continue;
                String nx = "";
                for (int k = li + 1; k < lines.length; k++) if (!lines[k].isBlank()) { nx = lines[k].strip(); break; }
                if (TABLE_SEP.matcher(nx).matches()) continue;
            }
            boolean item = row || t.matches("^([-*•]|\\d+[.)])\\s+.*");
            StringBuilder ev = new StringBuilder();
            List<Integer> bad = new ArrayList<>();
            int cites = 0;
            java.util.regex.Matcher m = cite.matcher(t);
            while (m.find()) { cites++; int n = Integer.parseInt(m.group(1)); if (sent.containsKey(n)) ev.append(sent.get(n)).append('\n'); else bad.add(n); }
            checked++;
            String why = null;
            // 줄에 나온 "○○법 제N조"는 가리킨 근거(번호가 없으면 준 근거 전체)에 있어야 한다.
            String scope = (cites == 0 ? all : ev.toString()).replace(" ", "");
            String plain = t.replace("*", "").replaceFirst("^([-•]|\\d+[.)])\\s+", "").replaceFirst("^[^:：\\[]{1,14}[:：]\\s*", "");
            for (LawMatchService.Ref rf : LawMatchService.parseRefs(plain)) {
                // 법령 이름은 앞에 다른 말이 붙어 잡힐 수 있어 마지막 낱말(예: 폐기물관리법, 진흥법)로 본다.
                String[] words = rf.lawName().strip().split("\\s+");
                String ln = words[words.length - 1], lb = rf.label() == null ? "" : rf.label().replace(" ", "");
                if (!scope.contains(ln) || (!lb.isEmpty() && !scope.contains(lb))) { why = "법령 " + ln + " " + lb + " 이(가) 근거에 없습니다"; break; }
            }
            if (why != null) { issues.add(Map.of("line", idx, "why", why)); continue; }
            if (!item && cites == 0) { head.add(new Object[]{idx, plain}); continue; }   // 번호 없는 결론 줄: 뒤 항목이 뒷받침하는지 끝에서 본다
            if (cites == 0) {
                // 근거 번호를 빼먹은 항목: 준 근거 가운데 이 내용이 실제로 들어 있는 것을 찾아 그 근거와 맞춰 본다.
                Integer found = locate(plain, sent, num);
                if (found != null) { issues.add(Map.of("line", idx, "why", "근거 번호가 없어 근거 [" + found + "] 과 맞춰 보았습니다", "soft", true)); supported++; continue; }
                why = "근거 번호가 없습니다";
            }
            else if (!bad.isEmpty()) why = "주지 않은 근거 번호 " + bad + " 를 가리킵니다";
            else {
                String hay = ev.toString().replace(",", "").replace(" ", "");
                List<String> miss = new ArrayList<>();
                java.util.regex.Matcher nm = num.matcher(cite.matcher(t).replaceAll(" ").replaceFirst("^\\s*\\d+[.)]\\s+", ""));
                while (nm.find()) { String v = nm.group().replace(",", ""); if (!hay.contains(v) && !miss.contains(nm.group())) miss.add(nm.group()); }
                if (!miss.isEmpty()) why = "숫자 " + String.join(", ", miss) + " 이(가) 가리킨 근거 본문에 없습니다";
                else {
                    // 내용 대조: 줄의 글자 쌍이 가리킨 근거 본문에 얼마나 들어 있는지 본다. 낮으면 다른 근거에 있는지 찾아 알려 준다.
                    String body = cite.matcher(plain).replaceAll("");
                    double cov = cover(body, ev.toString());
                    if (cov < MIN_COVER) {
                        Integer other = null;
                        for (Map.Entry<Integer, String> se : sent.entrySet()) if (cover(body, se.getValue()) >= MIN_COVER) { other = se.getKey(); break; }
                        if (other != null) { issues.add(Map.of("line", idx, "why", "이 내용은 근거 [" + other + "] 에 있습니다(번호가 다름)", "soft", true)); supported++; continue; }
                        why = "가리킨 근거 본문에서 이 내용을 확인하지 못했습니다(일치 " + Math.round(cov * 100) + "%)";
                    }
                }
            }
            if (why != null) issues.add(Map.of("line", idx, "why", why)); else supported++;
        }
        // 항목이 하나도 통과하지 못했으면(짧게 문장으로만 답한 경우 등) 번호 없는 문장도 근거에서 찾아 본다.
        if (supported == 0) for (Object[] hd : head) {
            Integer found = locate((String) hd[1], sent, num);
            if (found != null) { issues.add(Map.of("line", hd[0], "why", "근거 번호가 없어 근거 [" + found + "] 과 맞춰 보았습니다", "soft", true)); supported++; }
            else issues.add(Map.of("line", hd[0], "why", "뒷받침하는 근거 항목이 없습니다"));
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("checked", checked); v.put("supported", supported); v.put("issues", issues);
        v.put("hard", issues.stream().filter(i -> !Boolean.TRUE.equals(i.get("soft"))).count());
        v.put("ok", issues.isEmpty() && supported > 0);
        return v;
    }

    /** 이 비율 이상 깨진 조각은 AI 에 주지 않는다. */
    static final double GARBLE_LIMIT = 0.3;
    private static final Pattern GLYPH = Pattern.compile("/g\\d+|[\\uE000-\\uF8FF]");

    /** 글이 깨진 정도(0~1): 글꼴에 문자 대응표가 없는 PDF 에서 문자 대신 나온 글자 코드("/g123")와 사용자 정의 영역 문자의 비율. */
    public static double garble(String t) {
        if (t == null || t.isEmpty()) return 0;
        Matcher m = GLYPH.matcher(t); int bad = 0, codes = 0;
        while (m.find()) { bad += m.end() - m.start(); codes++; }
        if (codes == 0) return 0;
        // 코드 하나가 글자 하나였으므로, 원래 글자 수 기준으로 본다: 깨진 글자 / (읽히는 글자 + 깨진 글자)
        int readable = t.replaceAll("\\s", "").length() - bad;
        return (double) codes / Math.max(1, readable + codes);
    }

    /** 깨진 글자 코드를 빼고 읽을 수 있는 글만 남긴다(빠진 자리는 □ 로 표시). */
    public static String clean(String t) { return GLYPH.matcher(t).replaceAll("□").replaceAll("□{2,}", "□").replaceAll("[ \\t]{2,}", " "); }

    /** a 의 글자 쌍(2글자) 가운데 b 에 들어 있는 비율(0~1). 띄어쓰기·문장부호는 빼고 본다. */
    /** 모델이 근거 번호를 [1, 5] 처럼 묶어 적으면 [1][5] 로 푼다(gemma4 가 이렇게 적는다). 대조와 화면의 번호 단추는 [n] 하나씩만 읽는다. */
    static String splitCites(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(\\d{1,2}(?:\\s*[,，·]\\s*\\d{1,2})+)\\]").matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            StringBuilder r = new StringBuilder();
            for (String n : m.group(1).split("\\s*[,，·]\\s*")) r.append('[').append(n.strip()).append(']');
            m.appendReplacement(sb, r.toString());
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 줄의 글자 쌍이 근거 본문에 이만큼(0~1) 들어 있어야 그 근거로 뒷받침된다고 본다. 숫자·법령 조문은 따로 정확히 대조한다. */
    static final double MIN_COVER = 0.5;
    /** 모델이 "근거에 답이 없다"고 쓴 표현. */
    static final java.util.regex.Pattern ABSENT = java.util.regex.Pattern.compile("확인되지 않|명시되어 있지 않|나와 있지 않|포함되어 있지 않|찾을 수 없");

    /** 근거 번호가 없는 줄의 내용이 들어 있는 근거를 찾는다(글자 쌍 60% 이상 + 줄의 숫자가 모두 그 근거에 있음). 없으면 null. */
    static Integer locate(String body, Map<Integer, String> sent, java.util.regex.Pattern num) {
        if (ABSENT.matcher(body).find() || body.replaceAll("[\\s\\p{Punct}]", "").length() < 8) return null;
        Integer best = null; double bc = 0;
        for (Map.Entry<Integer, String> se : sent.entrySet()) { double c = cover(body, se.getValue()); if (c > bc) { bc = c; best = se.getKey(); } }
        if (best == null || bc < 0.6) return null;
        String hay = sent.get(best).replace(",", "").replace(" ", "");
        java.util.regex.Matcher nm = num.matcher(body);
        while (nm.find()) if (!hay.contains(nm.group().replace(",", ""))) return null;
        return best;
    }

    /** 대조를 통과하지 못한 까닭을 종류별로 센 한 줄(내용은 담지 않는다). */
    static String whySummary(Map<String, Object> vr) {
        Map<String, Integer> c = new LinkedHashMap<>();
        @SuppressWarnings("unchecked") List<Map<String, Object>> is = (List<Map<String, Object>>) vr.get("issues");
        for (Map<String, Object> i : is) {
            if (Boolean.TRUE.equals(i.get("soft"))) continue;
            String w = String.valueOf(i.get("why"));
            String k = w.startsWith("근거 번호가 없") ? "근거 번호 없음" : w.startsWith("숫자") ? "근거에 없는 숫자" : w.startsWith("법령") ? "근거에 없는 법령·조문"
                    : w.startsWith("주지 않은") ? "없는 근거 번호" : w.startsWith("뒷받침하는") ? "근거와 맞는 문장 없음" : "근거 본문과 내용이 다름";
            c.merge(k, 1, Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        c.forEach((k, v) -> parts.add(k + " " + v + "줄"));
        return parts.isEmpty() ? "확인된 줄 없음" : String.join(" · ", parts);
    }

    static double cover(String a, String b) {
        String x = a.replaceAll("[\\s\\p{Punct}·ㆍ“”‘’]", ""), y = b.replaceAll("[\\s\\p{Punct}·ㆍ“”‘’]", "");
        if (x.length() < 2) return 1;
        int hit = 0, n = 0;
        for (int i = 0; i + 2 <= x.length(); i++) { n++; if (y.contains(x.substring(i, i + 2))) hit++; }
        return n == 0 ? 1 : (double) hit / n;
    }

    /** 챗봇 2단계: 1단계에서 찾은 근거만으로 핵심 답변을 만든다. 근거 본문은 검색 서비스가 개인정보를 가린 뒤의 글이다. */
    @PostMapping(value = "/consult/answer", produces = "application/json")
    @ResponseBody
    Map<String, Object> answer(@RequestParam String sid, @RequestParam String query, Authentication auth, jakarta.servlet.http.HttpSession session) {
        Map<String, Object> out = new LinkedHashMap<>();
        String q = query == null ? "" : query.trim();
        @SuppressWarnings("unchecked") List<Map<String, Object>> cards = sid.equals(session.getAttribute(CARDS_ID)) ? (List<Map<String, Object>>) session.getAttribute(CARDS_ATTR) : null;
        if (cards == null) { out.put("error", "근거를 다시 찾아야 합니다. 질문을 한 번 더 보내 주세요."); return out; }
        if (q.length() < 2 || q.length() > 500) { out.put("error", "질문을 2~500자로 적으세요."); return out; }
        if (cards.isEmpty()) { out.put("error", "기준을 넘는 근거가 없어 답변을 만들지 않았습니다. 근거 없이 답을 지어내지 않습니다."); return out; }
        if (!llm.enabled()) { out.put("error", "AI 엔진이 꺼져 있어 답변을 만들 수 없습니다. 오른쪽 근거를 보고 직접 답하세요."); return out; }
        try {
            var in = json.createObjectNode();
            in.put("question", q);
            var ev = in.putArray("evidence");
            Map<Integer, String> sent = new LinkedHashMap<>();
            for (Map<String, Object> c : cards) {
                if (!Boolean.TRUE.equals(c.get("llm"))) continue;
                int n = (Integer) c.get("no");
                sent.put(n, c.get("title") + "\n" + c.get("text"));      // 대조할 때는 제목(법령명·조문)도 근거로 본다
                var o = ev.addObject();
                o.put("no", n); o.put("title", String.valueOf(c.get("title")));
                o.put("type", "DOC".equals(c.get("type")) ? "기관 자료" : "IND".equals(c.get("type")) ? "업종 DB" : "KG".equals(c.get("type")) ? "지식그래프(기관 자료에서 뽑은 사실과 그 원문)" : "법령 조문");
                if (c.get("score") instanceof Number sc) o.put("score", sc.doubleValue());
                String t = String.valueOf(c.get("text"));
                o.put("text", t.length() > 900 ? t.substring(0, 900) : t);
            }
            if (sent.isEmpty()) { out.put("error", "AI 에 줄 만큼 관련도가 높은 근거(50% 이상)가 없어 답변을 만들지 않았습니다. 근거 없이 답을 지어내지 않습니다."); return out; }
            LlmClient.Result res = llm.chatJson(auth.getName(), "consult", DRAFT_GUIDE, json.writeValueAsString(in));
            var o = json.readTree(res.text());
            String ans = splitCites(o.path("answer").asText("").strip());
            if (ans.isEmpty()) { out.put("error", "AI 가 답변을 만들지 못했습니다. 오른쪽 근거를 보고 직접 답하세요."); return out; }
            out.put("answer", ans.length() > 4000 ? ans.substring(0, 4000) : ans);
            String conf = o.path("confidence").asText("low");
            out.put("confidence", List.of("high", "medium", "low").contains(conf) ? conf : "low");
            out.put("needsCheck", o.path("needs_check").asText(""));
            out.put("model", llm.model()); out.put("ms", res.millis());
            List<Integer> used = new ArrayList<>();
            List<String> refs = new ArrayList<>();
            o.path("used").forEach(x -> { int i = x.asInt(0); if (i >= 1 && i <= cards.size() && !used.contains(i)) { used.add(i); Map<String, Object> c = cards.get(i - 1); refs.add("[" + i + "] " + (c.get("file") != null ? c.get("file") : c.get("title")) + (c.get("page") != null ? " " + c.get("page") + "쪽" : "")); } });
            out.put("used", used); out.put("refs", String.join("; ", refs));
            Map<String, Object> vr = verify(ans, sent);
            out.put("verify", vr);
            // 근거 번호가 하나도 맞지 않는 답변은 근거로 뒷받침되지 않은 것이므로 보여 주지 않는다.
            if (((Number) vr.get("supported")).intValue() == 0) {
                out.remove("answer");
                String need = o.path("needs_check").asText("").strip(), whyNot = whySummary(vr);
                if (need.matches("(?i)none|null|n/a|없음|해당 ?없음|-|\\.+")) need = "";   // 모델이 빈 값 대신 적는 말
                boolean absent = ABSENT.matcher(ans).find();
                // 두 경우를 나눠 알린다: ① 근거에 답이 없다고 모델이 스스로 쓴 경우 ② 답은 썼지만 근거와 맞는 줄이 없는 경우.
                if (absent) out.put("error", "근거는 찾았지만 그 안에 이 질문의 답이 나와 있지 않습니다(AI 도 \"근거에서 확인되지 않는다\"고 답했습니다)."
                        + (need.isEmpty() ? "" : " 더 확인할 것: " + (need.length() > 200 ? need.substring(0, 200) : need))
                        + " 오른쪽 근거를 직접 살펴보거나, 자료 종류·범위를 바꾸거나, 답이 담긴 자료를 지식관리에 등록해 주세요.");
                else out.put("error", "AI 가 답변을 썼지만 찾은 근거와 맞춰 보니 확인되는 줄이 없어 보여 주지 않습니다(" + whyNot + "). 표현을 바꿔 다시 묻거나 오른쪽 근거를 직접 확인하세요.");
                out.put("blocked", absent ? "absent" : "unsupported");
                audit.log(auth.getName(), "CONSULT_AI_BLOCKED", absent ? "absent" : "unsupported", llm.model() + " · " + whyNot);
                return out;
            }
            audit.log(auth.getName(), "CONSULT_AI_DRAFT", String.valueOf(out.get("confidence")), llm.model());
        } catch (Exception e) { out.put("error", "AI 답변을 만들지 못했습니다. 오른쪽 근거를 보고 직접 답하세요."); }
        return out;
    }

    /**
     * 근거 보기: 문서의 처리된 본문(검색 단위)을 보여 주고, 찾은 근거 대목을 표시한다.
     * 쪽 번호가 있는 자료(PDF 등)는 자료의 쪽 단위로(dp), 쪽이 없는 자료는 검색 단위 10개씩(p) 앞뒤로 넘긴다.
     */
    @GetMapping("/consult/view/{docId:\\d+}")
    String view(@PathVariable long docId, @RequestParam(required = false) Integer version, @RequestParam(required = false) Integer chunk,
                @RequestParam(required = false) Integer dp, @RequestParam(required = false) Integer p,
                @RequestParam(defaultValue = "1") int z, Authentication auth, Model m, org.springframework.web.servlet.mvc.support.RedirectAttributes ra) {
        if (!agency.configured()) return "redirect:/consult";
        String who = Gate.anonymous(auth) ? null : auth.getName();
        try {
            Map<String, Object> d = agency.adminGet(who, "/documents/" + docId);
            int ver = version != null ? version : (d.get("active_version") instanceof Number n ? n.intValue() : 1);
            String base = "/documents/" + docId + "/chunks?version=" + ver;
            int docPages = d.get("pages") instanceof Number n ? n.intValue() : 0;
            Map<String, Object> slideSrc = this.pages.slideSource(docId, ver);
            boolean slideMode = slideSrc != null;
            boolean byPage = slideMode || dp != null || (docPages > 0 && chunk == null && p == null);
            Map<String, Object> r;
            int page, pages;
            if (slideMode) {
                // 발표 자료: 검색에는 글만 뽑은 문서가 쓰였고, 화면에는 보관해 둔 원본의 슬라이드를 그림으로 보여 준다.
                // 청크가 어느 슬라이드의 것인지는 변환할 때 넣은 "슬라이드 N" 제목(section_path)으로 안다.
                pages = ((Number) slideSrc.get("slides")).intValue();
                java.util.regex.Pattern sp = java.util.regex.Pattern.compile("슬라이드\\s*(\\d+)");
                List<Map<String, Object>> all = new ArrayList<>();
                for (int lp = 1; lp <= 5; lp++) {
                    Map<String, Object> one = agency.adminGet(who, base + "&size=100&page=" + lp);
                    if (!(one.get("items") instanceof List<?> l) || l.isEmpty()) break;
                    for (Object o : l) if (o instanceof Map<?, ?> x) all.add(castMap(x));
                    if (l.size() < 100) break;
                }
                Map<Object, Integer> slideOf = new HashMap<>();
                for (Map<String, Object> c : all) {
                    java.util.regex.Matcher mt = sp.matcher(String.valueOf(c.getOrDefault("section_path", "")));
                    if (!mt.find()) mt = sp.matcher(String.valueOf(c.getOrDefault("text", "")));
                    if (mt.reset().find()) slideOf.put(c.get("chunk_no"), Integer.parseInt(mt.group(1)));
                }
                Integer hitSlide = chunk == null ? null : slideOf.get(chunk);
                page = dp != null ? dp : hitSlide != null ? hitSlide : 1;
                page = Math.max(1, Math.min(page, pages));
                final int cur = page;
                List<Map<String, Object>> mine = all.stream().filter(c -> Integer.valueOf(cur).equals(slideOf.get(c.get("chunk_no")))).toList();
                r = Map.of("items", mine);
            } else if (byPage) {
                page = Math.max(1, dp == null ? 1 : dp);
                if (docPages > 0) page = Math.min(page, docPages);
                r = agency.adminGet(who, base + "&doc_page=" + page + "&size=100");
                pages = Math.max(docPages, page);
            } else {
                int size = 10;
                page = p != null && p > 0 ? p : 1;
                r = agency.adminGet(who, base + "&size=" + size + "&page=" + page);
                if (chunk != null && p == null) {
                    // 청크 번호가 0 부터인지 1 부터인지에 기대지 않도록, 첫 쪽의 첫 번호를 보고 근거가 있는 쪽을 구한다.
                    int first = r.get("items") instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> f && f.get("chunk_no") instanceof Number n ? n.intValue() : 0;
                    int want = Math.max(1, (chunk - first) / size + 1);
                    if (want != page) { page = want; r = agency.adminGet(who, base + "&size=" + size + "&page=" + page); }
                }
                long total = r.get("total") instanceof Number n ? n.longValue() : 0;
                pages = (int) Math.max(1, (total + size - 1) / size);
            }
            String name = String.valueOf(d.getOrDefault("file_name", "")).toLowerCase();
            m.addAttribute("d", d); m.addAttribute("ver", ver); m.addAttribute("chunk", chunk); m.addAttribute("byPage", byPage);
            m.addAttribute("page", page); m.addAttribute("pages", pages);
            m.addAttribute("items", r.getOrDefault("items", List.of()));
            m.addAttribute("viewable", name.endsWith(".pdf") || name.endsWith(".txt") || name.endsWith(".md"));
            m.addAttribute("pdf", name.endsWith(".pdf"));
            m.addAttribute("slideMode", slideMode);
            m.addAttribute("srcName", slideMode ? slideSrc.get("file_name") : d.get("file_name"));
            m.addAttribute("z", z == 2 ? 2 : 1);
            if (dp == null && p == null) audit.log(auth.getName(), "CONSULT_EVIDENCE_VIEW", String.valueOf(docId), chunk == null ? null : "#" + chunk);
            return "consult-view";
        } catch (AgencyClient.AgencyException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/consult"; }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> x) { return (Map<String, Object>) x; }

    @GetMapping("/consult/manuals")
    String manuals(@RequestParam(required = false) String kind, @RequestParam(required = false) String q, @RequestParam(defaultValue = "1") int page,
                   Authentication auth, Model m) {
        common(m);
        m.addAttribute("kind", kind == null ? "" : kind); m.addAttribute("q", q == null ? "" : q); m.addAttribute("page", Math.max(1, page));
        m.addAttribute("items", List.of()); m.addAttribute("total", 0); m.addAttribute("pages", 1);
        if (!agency.configured()) return "consult-manuals";
        try {
            Map<String, Object> r = agency.documents(who(auth), kind, q, page, 20);
            m.addAttribute("items", r.getOrDefault("items", List.of()));
            long total = r.get("total") instanceof Number n ? n.longValue() : 0;
            m.addAttribute("total", total); m.addAttribute("pages", Math.max(1, (total + 19) / 20));
        } catch (AgencyClient.AgencyException e) { m.addAttribute("error", e.getMessage()); }
        return "consult-manuals";
    }

    /** 원본 열기·내려받기. 서명 주소 발급과 바이트 전달을 이 서버가 한다. */
    @GetMapping("/consult/open/{docId:\\d+}")
    void open(@PathVariable long docId, @RequestParam(required = false) Integer version, @RequestParam(defaultValue = "false") boolean dl,
              Authentication auth, HttpServletResponse res) throws java.io.IOException {
        if (!agency.configured()) { res.sendError(404); return; }
        try {
            HttpResponse<InputStream> up = agency.open(who(auth), docId, version, dl);
            audit.log(auth.getName(), dl ? "CONSULT_DOWNLOAD" : "CONSULT_VIEW", String.valueOf(docId), version == null ? null : "v" + version);
            res.setContentType(up.headers().firstValue("content-type").orElse("application/octet-stream"));
            up.headers().firstValue("content-disposition").ifPresent(v -> res.setHeader("Content-Disposition", v));
            res.setHeader("Cache-Control", "no-store");
            try (InputStream in = up.body()) { in.transferTo(res.getOutputStream()); }
        } catch (AgencyClient.AgencyException e) {
            res.setStatus(502); res.setContentType("text/plain; charset=utf-8"); res.getWriter().write(e.getMessage());
        }
    }
}
