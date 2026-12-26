package kr.pps.industry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 시작할 때 (1) 기본 계정을 만들고 (2) 업종 테이블이 비어 있으면 반입 폴더의 TSV 3개를 적재하고 대사한다.
 * 기대 합계(설계서 04 §9.3): 업종 2,922(활성) · 이력 2,297 · 관계 이벤트 740(추가 465 + 삭제 275).
 */
@Component
public class DataImporter implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DataImporter.class);
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final String importDir;
    private final String bootstrapPassword;

    public DataImporter(JdbcTemplate jdbc, PasswordEncoder encoder,
                        @Value("${pps.import-dir}") String importDir,
                        @Value("${pps.bootstrap-password}") String bootstrapPassword) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.importDir = importDir;
        this.bootstrapPassword = bootstrapPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        bootstrapUsers();
        Long n = jdbc.queryForObject("select count(*) from industry", Long.class);
        if (n != null && n > 0) {
            log.info("업종 {}건이 이미 있어 적재를 건너뜁니다.", n);
            return;
        }
        Path dir = Path.of(importDir);
        Path ind = dir.resolve("industries.tsv"), his = dir.resolve("history.tsv"), rel = dir.resolve("relation.tsv");
        if (!Files.exists(ind) || !Files.exists(his) || !Files.exists(rel)) {
            log.warn("반입 파일이 없어 적재하지 않습니다: {}", dir);
            return;
        }
        importAll(ind, his, rel);
    }

    private void bootstrapUsers() {
        Long c = jdbc.queryForObject("select count(*) from app_user", Long.class);
        if (c != null && c > 0) return;
        if (bootstrapPassword == null || bootstrapPassword.length() < 12) {
            log.warn("PPS_BOOTSTRAP_PASSWORD(12자 이상)가 없어 기본 계정을 만들지 않습니다.");
            return;
        }
        String h = encoder.encode(bootstrapPassword);
        String[][] u = {
                {"admin", "관리자", "ADMIN"}};   // 같은 비밀번호를 쓰는 기본 계정을 여러 개 만들지 않는다(CWE-1392). 나머지는 관리자가 사용자 관리에서 만든다.
        for (String[] x : u) {
            jdbc.update("insert into app_user(username, display_name, password_hash, role) values (?,?,?,?)", x[0], x[1], h, x[2]);
        }
        log.info("관리자 계정 {}개를 만들었습니다. 첫 로그인 뒤 비밀번호를 바꾸세요.", u.length);
    }

    private static List<String[]> read(Path p) throws IOException {
        List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
        List<String[]> out = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) continue;
            out.add(lines.get(i).split("\t", -1));
        }
        return out;
    }

    private static String g(String[] a, int i) {
        return i < a.length ? a[i].strip() : "";
    }

    private static String nul(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static Integer toInt(String s) {
        if (s == null || s.isBlank()) return null;
        return (int) Double.parseDouble(s);
    }

    private static java.sql.Date toDate(String s) {
        return s == null || s.isBlank() ? null : java.sql.Date.valueOf(s.substring(0, 10));
    }

    void importAll(Path ind, Path his, Path rel) throws IOException {
        List<String[]> inds = read(ind), hist = read(his), rels = read(rel);

        // 분류: 활성 업종 파일 기준. 이름이 두 코드에 걸친 경우 작은 코드를 이름 매핑에 쓴다.
        Map<String, String> classByName = new TreeMap<>();
        Map<String, String> classes = new TreeMap<>();
        for (String[] r : inds) classes.put(g(r, 1), g(r, 2));
        for (Map.Entry<String, String> e : classes.entrySet()) classByName.putIfAbsent(e.getValue(), e.getKey());
        classes.forEach((c, n) -> jdbc.update("insert into classification(code, name) values (?,?)", c, n));

        Set<String> activeCodes = new HashSet<>();
        for (String[] r : inds) {
            activeCodes.add(g(r, 3));
            jdbc.update("""
                    insert into industry(code4, name, classification_code, basis_law, related_rule, validity, last_changed, status, legacy_no)
                    values (?,?,?,?,?,?,?,'ACTIVE',?)""",
                    g(r, 3), g(r, 4), g(r, 1), nul(g(r, 5)), nul(g(r, 6)), nul(g(r, 7)), toDate(g(r, 8)), toInt(g(r, 0)));
        }

        // 삭제 업종: 이력의 '업종삭제' 중 현재 활성 목록에 없는 코드(마지막 삭제 이벤트 기준).
        Map<String, String[]> deleted = new LinkedHashMap<>();
        java.util.regex.Pattern four = java.util.regex.Pattern.compile("\\b\\d{4}\\b");
        for (String[] r : hist) {
            if (!"업종삭제".equals(g(r, 5))) continue;
            java.util.regex.Matcher mt = four.matcher(g(r, 3));   // 복수 코드("3521, 1422")는 각각 삭제 업종으로
            while (mt.find()) {
                String c = mt.group();
                if (activeCodes.contains(c)) continue;
                String[] prev = deleted.get(c);
                if (prev == null || g(r, 4).compareTo(g(prev, 4)) >= 0) deleted.put(c, r);
            }
        }
        for (Map.Entry<String, String[]> de : deleted.entrySet()) {
            String[] r = de.getValue();
            String cc = classByName.get(g(r, 1));
            if (cc == null) {
                cc = "99";
                jdbc.update("insert into classification(code, name) values (?,?) on conflict do nothing", cc, "미분류(삭제 업종)");
            }
            jdbc.update("""
                    insert into industry(code4, name, classification_code, last_changed, status)
                    values (?,?,?,?,'DELETED')""", de.getKey(), g(r, 2).isBlank() ? "(이름 없음)" : g(r, 2), cc, toDate(g(r, 4)));
        }

        for (String[] r : hist) {
            jdbc.update("""
                    insert into industry_history(legacy_no, code4, industry_name, classification_name, change_date, change_type, change_detail, related_text)
                    values (?,?,?,?,?,?,?,?)""",
                    toInt(g(r, 0)), nul(g(r, 3)), nul(g(r, 2)), nul(g(r, 1)), toDate(g(r, 4)), g(r, 5), nul(g(r, 6)), nul(g(r, 7)));
        }
        for (String[] r : rels) {
            jdbc.update("""
                    insert into relation_event(legacy_no, restrict_code, restrict_name, allow_code, allow_name, reason, event_type, event_date)
                    values (?,?,?,?,?,?,?,?)""",
                    toInt(g(r, 0)), g(r, 1), nul(g(r, 2)), g(r, 3), nul(g(r, 4)), nul(g(r, 5)), g(r, 6), toDate(g(r, 7)));
        }

        long a = count("select count(*) from industry where status='ACTIVE'");
        long d = count("select count(*) from industry where status='DELETED'");
        long h = count("select count(*) from industry_history");
        long re = count("select count(*) from relation_event");
        long add = count("select count(*) from relation_event where event_type='추가'");
        long del = count("select count(*) from relation_event where event_type='삭제'");
        String report = "활성 업종=%d(기대 2922) 삭제 업종=%d 이력=%d(기대 2297) 관계 이벤트=%d(기대 740) 추가=%d(465) 삭제=%d(275)"
                .formatted(a, d, h, re, add, del);
        boolean ok = a == 2922 && h == 2297 && re == 740 && add == 465 && del == 275;
        log.info("적재 대사: {} → {}", report, ok ? "일치" : "불일치");
        jdbc.update("insert into audit_log(actor, action, target, detail) values ('system','IMPORT',?,?)", ok ? "OK" : "MISMATCH", report);
    }

    private long count(String sql) {
        Long v = jdbc.queryForObject(sql, Long.class);
        return v == null ? 0 : v;
    }
}
