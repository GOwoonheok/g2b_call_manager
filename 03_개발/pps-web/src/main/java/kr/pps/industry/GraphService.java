package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.*;

/**
 * 업종 지식그래프(온톨로지). 개념(클래스): 분류·업종·법령. 관계: 속한다(업종→분류), 허용한다(제한 업종→허용 업종, 현재 유효한 포함관계),
 * 근거한다(업종→법령, 근거법령 문구에서 법령명 추출). 전부 업종 DB 에서 만들며 별도 저장소는 없다.
 */
@Service
public class GraphService {
    private static final int MAX_NODES = 140;
    private static final Pattern LAW = Pattern.compile("^\\s*(.+?)\\s*제\\s*\\d+조");
    private final JdbcTemplate jdbc;

    public GraphService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 이름 또는 코드로 업종 하나를 찾는다. */
    public Map<String, Object> find(String q) {
        if (q == null || q.isBlank()) return null;
        String s = q.strip();
        List<Map<String, Object>> r = jdbc.queryForList("select code4, name, classification_code, status from industry where code4=? or position(? in name)>0 order by (code4=?) desc, (name=?) desc, status, code4 limit 1", s, s, s, s);
        return r.isEmpty() ? null : r.get(0);
    }

    public static List<String> lawNames(String basis) {
        List<String> out = new ArrayList<>();
        if (basis == null) return out;
        for (String seg : basis.split("[;\\n]")) {
            Matcher m = LAW.matcher(seg);
            if (m.find()) { String n = m.group(1).strip(); if (n.length() >= 2 && n.length() <= 80 && !out.contains(n)) out.add(n); }
        }
        return out;
    }

    /** 전체 개요: 분류 노드(업종 수)와 분류 사이 포함관계 건수. */
    public Map<String, Object> overview() {
        List<Map<String, Object>> nodes = new ArrayList<>(), edges = new ArrayList<>();
        for (Map<String, Object> c : jdbc.queryForList("select c.code, c.name, count(i.id) n from classification c left join industry i on i.classification_code=c.code and i.status='ACTIVE' group by c.code, c.name having count(i.id)>0 order by c.code"))
            nodes.add(Map.of("id", "c" + c.get("code"), "label", c.get("code") + " " + c.get("name"), "type", "class", "size", c.get("n")));
        for (Map<String, Object> e : jdbc.queryForList("select a.classification_code s, b.classification_code t, count(*) n from v_relation_current r join industry a on a.code4=r.restrict_code join industry b on b.code4=r.allow_code group by 1,2 order by n desc limit 300"))
            edges.add(Map.of("s", "c" + e.get("s"), "t", "c" + e.get("t"), "type", "allows", "label", e.get("n") + "건"));
        return Map.of("nodes", nodes, "edges", edges, "mode", "overview");
    }

    /** 한 업종을 중심으로 depth(1~3)단계까지 허용 관계를 넓히고, 분류·법령 개념을 곁들인다. */
    public Map<String, Object> ego(String code, int depth, boolean withClass, boolean withLaw) {
        depth = Math.max(1, Math.min(3, depth));
        Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        Deque<String> q = new ArrayDeque<>(List.of(code));
        Map<String, Integer> dist = new HashMap<>(Map.of(code, 0));
        Set<String> seenEdge = new HashSet<>();
        boolean truncated = false;
        while (!q.isEmpty()) {
            String cur = q.poll();
            int d = dist.get(cur);
            if (d >= depth) continue;
            for (Map<String, Object> r : jdbc.queryForList("select restrict_code s, allow_code t, reason from v_relation_current where restrict_code=? or allow_code=?", cur, cur)) {
                String s = String.valueOf(r.get("s")).strip(), t = String.valueOf(r.get("t")).strip();
                if (seenEdge.add(s + ">" + t)) edges.add(Map.of("s", "i" + s, "t", "i" + t, "type", "allows", "label", r.get("reason") == null ? "" : String.valueOf(r.get("reason"))));
                for (String nx : List.of(s, t)) if (!dist.containsKey(nx)) {
                    if (dist.size() >= MAX_NODES) { truncated = true; continue; }
                    dist.put(nx, d + 1); q.add(nx);
                }
            }
        }
        if (dist.isEmpty()) dist.put(code, 0);
        Set<String> classes = new LinkedHashSet<>();
        Map<String, Set<String>> laws = new LinkedHashMap<>();
        List<Object> arg = new ArrayList<>(dist.keySet());
        String in = String.join(",", Collections.nCopies(arg.size(), "?"));
        for (Map<String, Object> i : jdbc.queryForList("select i.code4, i.name, i.status, i.classification_code cc, i.basis_law, c.name cn from industry i left join classification c on c.code=i.classification_code where i.code4 in (" + in + ")", arg.toArray())) {
            String c4 = String.valueOf(i.get("code4")).strip();
            nodes.put("i" + c4, new LinkedHashMap<>(Map.of("id", "i" + c4, "label", c4 + " " + i.get("name"), "type", "industry", "dist", dist.get(c4), "center", c4.equals(code),
                    "deleted", "DELETED".equals(i.get("status")), "cls", String.valueOf(i.get("cc")))));
            if (withClass) { classes.add(i.get("cc") + "|" + i.get("cn")); edges.add(Map.of("s", "i" + c4, "t", "c" + i.get("cc"), "type", "belongs", "label", "속한다")); }
            if (withLaw && dist.get(c4) <= 1) for (String ln : lawNames((String) i.get("basis_law"))) laws.computeIfAbsent(ln, k -> new LinkedHashSet<>()).add(c4);
        }
        for (String c : classes) { String[] p = c.split("\\|", 2); nodes.put("c" + p[0], new LinkedHashMap<>(Map.of("id", "c" + p[0], "label", p[0] + " " + p[1], "type", "class"))); }
        int ln = 0;
        for (var e : laws.entrySet()) {
            if (ln++ >= 40) break;
            nodes.put("l" + e.getKey(), new LinkedHashMap<>(Map.of("id", "l" + e.getKey(), "label", e.getKey(), "type", "law")));
            for (String c4 : e.getValue()) edges.add(Map.of("s", "i" + c4, "t", "l" + e.getKey(), "type", "cited", "label", "근거"));
        }
        edges.removeIf(e -> !nodes.containsKey(e.get("s")) || !nodes.containsKey(e.get("t")));
        return Map.of("nodes", new ArrayList<>(nodes.values()), "edges", edges, "mode", "ego", "truncated", truncated, "center", "i" + code);
    }

    // ================= 법령 포함구조: 법률 ⊃ 시행령 ⊃ 시행규칙 =================
    static String norm(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").strip(); }

    static String baseOf(String n) {
        return norm(n).replaceAll("\\s*시행규칙$", "").replaceAll("\\s*시행령$", "").strip();
    }

    static int levelOf(String n) { String s = norm(n); return s.matches(".*시행규칙$") ? 3 : (s.matches(".*시행령$") ? 2 : 1); }

    /** 업종 근거 법령에서 법령명별 업종 수를 센다(법령 저장본의 이름도 포함). */
    private Map<String, Integer> lawCounts() {
        Map<String, Integer> c = new HashMap<>();
        for (String b : jdbc.queryForList("select basis_law from industry where status='ACTIVE' and basis_law is not null", String.class)) {
            Set<String> seen = new HashSet<>();
            for (String n : lawNames(b)) if (seen.add(norm(n))) c.merge(norm(n), 1, Integer::sum);
        }
        for (String n : jdbc.queryForList("select distinct name from law_version", String.class)) c.putIfAbsent(norm(n), 0);
        return c;
    }

    /** 포함구조 표: 묶음(법률 기준)별로 법률·시행령·시행규칙 행을 낸다. onlyGroups=true 면 하위 법령이 있는 묶음만. */
    public List<Map<String, Object>> lawTree(String q, boolean onlyGroups) {
        Map<String, Integer> counts = lawCounts();
        Map<String, Map<Integer, String>> groups = new TreeMap<>();
        for (String n : counts.keySet()) groups.computeIfAbsent(baseOf(n), k -> new TreeMap<>()).put(levelOf(n), n);
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map.Entry<String, Map<Integer, String>>> ordered = new ArrayList<>(groups.entrySet());
        ordered.sort((x, y) -> Integer.compare(total(y.getValue(), counts), total(x.getValue(), counts)));
        for (var g : ordered) {
            if (onlyGroups && g.getValue().size() < 2) continue;
            if (q != null && !q.isBlank() && !g.getKey().contains(q.strip())) continue;
            for (int lv = 1; lv <= 3; lv++) {
                String nm = g.getValue().get(lv);
                if (nm == null && lv == 1) nm = g.getKey();
                if (nm == null) continue;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("base", g.getKey()); r.put("name", nm); r.put("level", lv);
                r.put("count", counts.getOrDefault(nm, 0)); r.put("known", counts.containsKey(nm));
                r.put("lvLabel", lv == 1 ? "법률(모법)" : (lv == 2 ? "시행령" : "시행규칙"));
                out.add(r);
            }
            if (out.size() > 600) break;
        }
        return out;
    }

    private static int total(Map<Integer, String> g, Map<String, Integer> counts) { return g.values().stream().mapToInt(n -> counts.getOrDefault(n, 0)).sum(); }

    /** 한 묶음의 포함구조 그래프: 법령 노드(계층 고정) + 그 법령을 근거로 하는 업종. */
    public Map<String, Object> lawGraph(String base) {
        base = norm(base);
        List<Map<String, Object>> nodes = new ArrayList<>(), edges = new ArrayList<>();
        Map<String, Integer> counts = lawCounts();
        String[] names = {base, null, null};
        for (String k : counts.keySet()) if (baseOf(k).equals(base) && levelOf(k) > 1) names[levelOf(k) - 1] = k;
        String parent = null;
        for (int lv = 0; lv < 3; lv++) {
            String n = names[lv];
            if (n == null) continue;
            nodes.add(new LinkedHashMap<>(Map.of("id", "l" + n, "label", n, "type", "law", "level", lv + 1, "count", counts.getOrDefault(n, 0), "unknown", !counts.containsKey(n))));
            if (parent != null) edges.add(Map.of("s", "l" + parent, "t", "l" + n, "type", "contains", "label", "포함"));
            parent = n;
        }
        int cap = 0;
        for (Map<String, Object> i : jdbc.queryForList("select code4, name, basis_law from industry where status='ACTIVE' and position(? in basis_law)>0 order by code4 limit 400", base)) {
            for (String ln : lawNames((String) i.get("basis_law"))) {
                String n = norm(ln);
                if (!n.equals(names[0]) && !n.equals(names[1]) && !n.equals(names[2])) continue;
                if (cap >= 60) break;
                String id = "i" + String.valueOf(i.get("code4")).strip();
                if (nodes.stream().noneMatch(x -> x.get("id").equals(id))) { nodes.add(new LinkedHashMap<>(Map.of("id", id, "label", id.substring(1) + " " + i.get("name"), "type", "industry", "dist", 1))); cap++; }
                edges.add(Map.of("s", id, "t", "l" + n, "type", "cited", "label", "근거"));
            }
        }
        return Map.of("nodes", nodes, "edges", edges, "mode", "law", "truncated", cap >= 60);
    }

    /** 접근성·인쇄용 표: 한 업종의 직접 관계. */
    public List<Map<String, Object>> directRelations(String code) {
        return jdbc.queryForList("select restrict_code, restrict_name, allow_code, allow_name, reason, event_date from v_relation_current where restrict_code=? or allow_code=? order by restrict_code, allow_code", code, code);
    }
}
