package kr.pps.industry;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 업종명 유사도(문자 2-gram 자카드). 설계 04 DR-05 의 "동일·유사 업종" 검사와 AI 입력의 '닮은 기존 업종'에 쓴다. */
@Service
public class SimilarService {
    public record Hit(String code4, String name, String status, double score) {}

    private final JdbcTemplate jdbc;

    public SimilarService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static String norm(String s) {
        return s == null ? "" : s.replaceAll("[\\s·ㆍ()\\[\\]「」,.-]", "").toLowerCase();
    }

    static Set<String> grams(String s) {
        String n = norm(s);
        Set<String> g = new HashSet<>();
        if (n.length() < 2) { if (!n.isEmpty()) g.add(n); return g; }
        for (int i = 0; i + 2 <= n.length(); i++) g.add(n.substring(i, i + 2));
        return g;
    }

    public static double similarity(String a, String b) {
        Set<String> x = grams(a), y = grams(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        int inter = 0;
        for (String g : x) if (y.contains(g)) inter++;
        double jac = inter / (double) (x.size() + y.size() - inter);
        String na = norm(a), nb = norm(b);
        if (na.equals(nb)) return 1.0;
        if (na.contains(nb) || nb.contains(na)) jac = Math.max(jac, 0.8);   // 포함 관계는 높게(세분화 후보)
        return jac;
    }

    public List<Hit> similar(String name, String excludeCode, int k, double min) {
        List<Hit> hits = new ArrayList<>();
        jdbc.query("select code4, name, status from industry", rs -> {
            String code = rs.getString(1);
            if (code.equals(excludeCode)) return;
            double s = similarity(name, rs.getString(2));
            if (s >= min) hits.add(new Hit(code, rs.getString(2), rs.getString(3), Math.round(s * 100) / 100.0));
        });
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() > k ? hits.subList(0, k) : hits;
    }
}
