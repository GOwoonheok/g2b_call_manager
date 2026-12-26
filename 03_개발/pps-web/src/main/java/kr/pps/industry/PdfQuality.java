package kr.pps.industry;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.encoding.DictionaryEncoding;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * PDF 를 올리기 전에 "글을 제대로 뽑을 수 있는 파일인지" 본다.
 * 인쇄용으로 만든 PDF 는 글꼴에 문자 대응표(ToUnicode)가 없고 글자 이름도 g123 같은 번호뿐이라,
 * 화면에는 글로 보여도 뽑으면 글자 코드만 나온다. 그런 글꼴로 찍힌 글자의 비율을 센다.
 */
public final class PdfQuality {
    private PdfQuality() {}

    /** pages: 전체 쪽수, sampled: 살펴본 쪽수, chars: 살펴본 글자 수, badPct: 뽑을 수 없는 글자의 비율(%). */
    public record Result(int pages, int sampled, long chars, int badPct) {}

    /** PDF 가 아니거나 읽지 못하면 null(검사 없이 그대로 진행). */
    public static Result check(MultipartFile file) {
        String n = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (!n.endsWith(".pdf")) return null;
        Path tmp = null;
        try {
            tmp = Files.createTempFile("pdfq", ".pdf");
            try (InputStream in = file.getInputStream()) { Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING); }
            return check(tmp);
        } catch (IOException | RuntimeException e) { return null; }
        finally { if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException e) { /* 임시 파일 */ } }
    }

    static Result check(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            int pages = doc.getNumberOfPages();
            if (pages == 0) return null;
            Counter c = new Counter();
            int step = Math.max(1, pages / 40), sampled = 0;          // 최대 40쪽 안팎을 고르게 본다
            for (int p = 1; p <= pages; p += step) {
                c.setStartPage(p); c.setEndPage(p);
                try { c.getText(doc); sampled++; } catch (IOException | RuntimeException e) { /* 그 쪽은 건너뛴다 */ }
            }
            return new Result(pages, sampled, c.total, c.total == 0 ? 0 : (int) Math.round(100.0 * c.bad / c.total));
        }
    }

    /** 글자가 깨지는 쪽 번호(1부터). 그 쪽 글자의 10% 이상이 뽑을 수 없는 글꼴이면 깨지는 쪽으로 본다. */
    static java.util.List<Integer> badPages(PDDocument doc) throws IOException {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        Counter c = new Counter();
        for (int p = 1; p <= doc.getNumberOfPages(); p++) {
            c.total = 0; c.bad = 0;
            c.setStartPage(p); c.setEndPage(p);
            try { c.getText(doc); } catch (IOException | RuntimeException e) { continue; }
            if (c.total >= 20 && c.bad * 10 >= c.total) out.add(p);
        }
        return out;
    }

    private static final class Counter extends PDFTextStripper {
        long total, bad;
        private final Map<PDFont, Boolean> seen = new IdentityHashMap<>();

        Counter() throws IOException { super(); }

        @Override protected void processTextPosition(TextPosition t) {
            String u = t.getUnicode();
            if (u == null || u.isBlank()) return;
            total++;
            if (seen.computeIfAbsent(t.getFont(), PdfQuality::unreadable)) bad++;
        }
    }

    /** 문자 대응표가 없고, 글자 이름으로도 문자를 알 수 없는 글꼴인가. */
    static boolean unreadable(PDFont f) {
        try {
            if (f == null || f.getCOSObject().containsKey(COSName.TO_UNICODE)) return false;
            if (!(f instanceof PDSimpleFont sf) || !(sf.getEncoding() instanceof DictionaryEncoding de)) return false;
            Map<Integer, String> diff = de.getDifferences();
            if (diff.isEmpty()) return false;
            GlyphList gl = GlyphList.getAdobeGlyphList();
            long unknown = diff.values().stream().filter(name -> gl.toUnicode(name) == null).count();
            return unknown * 2 >= diff.size();
        } catch (RuntimeException e) { return false; }
    }
}
