package kr.pps.industry;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 원본 PDF 의 한 쪽을 그림(PNG)으로 그린다. 상담사가 근거가 있는 실제 쪽을 그대로 보게 하려는 것이다.
 * 원본은 검색 서비스에서 받아 컨테이너의 임시 자리(/tmp)에 잠깐 두고, 10분 지나면 지운다.
 */
@Service
public class PageRenderer {
    private static final long MAX_FILE = 60L * 1024 * 1024, MAX_TOTAL = 150L * 1024 * 1024, TTL_MS = 10 * 60 * 1000;
    private final AgencyClient agency;
    private final Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "pps-pages");
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public PageRenderer(AgencyClient agency, org.springframework.jdbc.core.JdbcTemplate jdbc) { this.agency = agency; this.jdbc = jdbc; }

    // ---- 발표 자료(ppt·pptx): 플랫폼이 보관한 원본에서 슬라이드를 그림으로 그린다 ----

    /** 보관된 발표 자료 원본의 정보(file_name, slides). 없으면 null. */
    public java.util.Map<String, Object> slideSource(long docId, int version) {
        var l = jdbc.queryForList("select file_name, slides, size_bytes from kb_slide_source where doc_id=? and version=?", docId, version);
        return l.isEmpty() ? null : l.get(0);
    }

    public void saveSlideSource(long docId, int version, String fileName, int slides, long size, java.util.function.Supplier<InputStream> body, String who) {
        jdbc.update("delete from kb_slide_source where doc_id=? and version=?", docId, version);
        jdbc.update("insert into kb_slide_source(doc_id, version, file_name, slides, size_bytes, content, created_by) values (?,?,?,?,?,?,?)", ps -> {
            ps.setLong(1, docId); ps.setInt(2, version); ps.setString(3, fileName); ps.setInt(4, slides); ps.setLong(5, size);
            ps.setBinaryStream(6, body.get(), size); ps.setString(7, who);
        });
    }

    public void deleteSlideSource(long docId) {
        jdbc.update("delete from kb_slide_source where doc_id=?", docId);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "s" + docId + "-v*")) { for (Path p : ds) Files.deleteIfExists(p); } catch (IOException ignore) { }
    }

    /** 원본 발표 자료 파일(내려받기용). */
    public Path slideFile(long docId, int version) {
        String key = "s" + docId + "-v" + version;
        synchronized (locks.computeIfAbsent(key, k -> new Object())) {
            try {
                Files.createDirectories(dir);
                sweep();
                Path f = dir.resolve(key + ".bin");
                if (Files.exists(f)) { Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis())); return f; }
                Path tmp = Files.createTempFile(dir, key, ".part");
                Boolean found = jdbc.query("select content from kb_slide_source where doc_id=? and version=?", rs -> {
                    if (!rs.next()) return false;
                    try (InputStream in = rs.getBinaryStream(1)) { Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING); return true; }
                    catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                }, docId, version);
                if (!Boolean.TRUE.equals(found)) { Files.deleteIfExists(tmp); throw new AgencyClient.AgencyException("보관된 발표 자료 원본이 없습니다."); }
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
                return f;
            } catch (IOException | java.io.UncheckedIOException e) { throw new AgencyClient.AgencyException("발표 자료 원본을 읽지 못했습니다."); }
        }
    }

    /** n 은 1 부터. 슬라이드 한 장을 PNG 로 그린다. */
    public Page renderSlide(long docId, int version, int n, int zoom) {
        Path f = slideFile(docId, version);
        try (org.apache.poi.sl.usermodel.SlideShow<?, ?> show = org.apache.poi.sl.usermodel.SlideShowFactory.create(f.toFile(), null, true)) {
            var slides = show.getSlides();
            if (n < 1 || n > slides.size()) throw new AgencyClient.AgencyException("없는 슬라이드입니다.");
            java.awt.Dimension pg = show.getPageSize();
            double scale = (zoom >= 2 ? 1800.0 : 1100.0) / Math.max(1, pg.width);
            BufferedImage img = new BufferedImage((int) Math.round(pg.width * scale), (int) Math.round(pg.height * scale), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = img.createGraphics();
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.setRenderingHint(java.awt.RenderingHints.KEY_FRACTIONALMETRICS, java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                // 발표 자료가 쓰는 글꼴(맑은 고딕 등)은 서버에 없으므로 설치된 한글 글꼴로 바꿔 그린다.
                g.setRenderingHint(org.apache.poi.sl.draw.Drawable.FONT_MAP, java.util.Map.of("*", "NanumGothic"));
                g.setRenderingHint(org.apache.poi.sl.draw.Drawable.FONT_FALLBACK, java.util.Map.of("*", "NanumGothic"));
                g.setPaint(java.awt.Color.WHITE);
                g.fillRect(0, 0, img.getWidth(), img.getHeight());
                g.scale(scale, scale);
                slides.get(n - 1).draw(g);
            } finally { g.dispose(); }
            ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024);
            ImageIO.write(img, "png", out);
            return new Page(out.toByteArray(), slides.size());
        } catch (IOException | RuntimeException e) {
            if (e instanceof AgencyClient.AgencyException a) throw a;
            throw new AgencyClient.AgencyException("이 슬라이드를 그리지 못했습니다.");
        }
    }

    public record Page(byte[] png, int pages) {}

    /** n 은 1 부터. zoom 은 1(보통)·2(크게). */
    public Page render(String who, long docId, int version, int n, int zoom) {
        Path f = fetch(who, docId, version);
        try (PDDocument doc = Loader.loadPDF(f.toFile())) {
            int pages = doc.getNumberOfPages();
            if (n < 1 || n > pages) throw new AgencyClient.AgencyException("없는 쪽입니다.");
            BufferedImage img = new PDFRenderer(doc).renderImageWithDPI(n - 1, zoom >= 2 ? 170 : 110, ImageType.RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024);
            ImageIO.write(img, "png", out);
            return new Page(out.toByteArray(), pages);
        } catch (IOException e) { throw new AgencyClient.AgencyException("이 쪽을 그리지 못했습니다. 원본 파일 열기를 쓰세요."); }
    }

    private Path fetch(String who, long docId, int version) {
        String key = docId + "-v" + version;
        synchronized (locks.computeIfAbsent(key, k -> new Object())) {
            try {
                Files.createDirectories(dir);
                sweep();
                Path f = dir.resolve(key + ".pdf");
                if (Files.exists(f)) { Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis())); return f; }
                Path tmp = Files.createTempFile(dir, key, ".part");
                HttpResponse<InputStream> res = agency.open(who, docId, version, false);
                try (InputStream in = res.body()) {
                    long copied = 0; byte[] buf = new byte[64 * 1024]; int r;
                    try (var out = Files.newOutputStream(tmp)) {
                        while ((r = in.read(buf)) > 0) {
                            copied += r;
                            if (copied > MAX_FILE) throw new AgencyClient.AgencyException("파일이 커서(60MB 초과) 쪽 그림으로 보여 줄 수 없습니다. 원본 파일 열기를 쓰세요.");
                            out.write(buf, 0, r);
                        }
                    }
                } catch (RuntimeException | IOException e) { Files.deleteIfExists(tmp); throw e; }
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
                return f;
            } catch (IOException e) { throw new AgencyClient.AgencyException("원본을 가져오지 못했습니다."); }
        }
    }

    /** 오래된 것을 지우고, 전체가 상한을 넘으면 오래된 차례로 더 지운다. */
    private synchronized void sweep() throws IOException {
        long now = System.currentTimeMillis(), total = 0;
        java.util.List<Path> files = new java.util.ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) { for (Path p : ds) files.add(p); }
        files.sort(java.util.Comparator.comparingLong(p -> p.toFile().lastModified()));
        for (Path p : files) total += p.toFile().length();
        for (Path p : files) {
            long age = now - p.toFile().lastModified();
            if (age > TTL_MS || total > MAX_TOTAL - MAX_FILE) { total -= p.toFile().length(); Files.deleteIfExists(p); }
        }
    }
}
