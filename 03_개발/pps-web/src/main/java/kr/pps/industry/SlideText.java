package kr.pps.industry;

import org.apache.poi.sl.usermodel.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * PPT·PPTX 의 슬라이드 글을 마크다운 글로 바꾼다.
 * 검색 서비스가 발표 자료 형식을 받지 않으므로, 플랫폼이 글만 뽑아 .md 로 올린다(그림·도형 모양은 담기지 않는다).
 */
final class SlideText {
    private SlideText() {}

    record Result(byte[] bytes, int slides, int chars) {}

    static boolean isSlides(String fileName) {
        String n = fileName == null ? "" : fileName.toLowerCase();
        return n.endsWith(".ppt") || n.endsWith(".pptx");
    }

    static String mdName(String fileName) {
        String n = fileName == null ? "slides" : fileName;
        int dot = n.lastIndexOf('.');
        return (dot > 0 ? n.substring(0, dot) : n) + ".md";
    }

    static Result convert(InputStream in, String fileName) throws Exception {
        StringBuilder sb = new StringBuilder();
        int count = 0, chars = 0;
        try (SlideShow<?, ?> show = SlideShowFactory.create(in)) {
            String base = mdName(fileName);
            sb.append("# ").append(base, 0, base.length() - 3).append("\n\n");
            for (Slide<?, ?> s : show.getSlides()) {
                count++;
                StringBuilder body = new StringBuilder();
                String title = clean(s.getTitle());
                walk(s.getShapes(), body, title);
                try {
                    Notes<?, ?> notes = s.getNotes();
                    if (notes != null) {
                        StringBuilder nb = new StringBuilder();
                        for (List<? extends TextParagraph<?, ?, ?>> ps : notes.getTextParagraphs())
                            for (TextParagraph<?, ?, ?> p : ps) { String t = clean(text(p)); if (!t.isEmpty() && !t.matches("\\d+")) nb.append(t).append('\n'); }
                        if (nb.length() > 0) body.append("\n발표자 메모:\n").append(nb);
                    }
                } catch (RuntimeException ignore) { /* 메모를 못 읽어도 본문은 살린다 */ }
                sb.append("## 슬라이드 ").append(count).append(title.isEmpty() ? "" : " · " + title).append("\n\n");
                sb.append(body.length() == 0 ? "(글 없음)\n" : body).append('\n');
                chars += body.length();
            }
        }
        return new Result(sb.toString().getBytes(StandardCharsets.UTF_8), count, chars);
    }

    private static void walk(List<? extends Shape<?, ?>> shapes, StringBuilder out, String title) {
        for (Shape<?, ?> sh : shapes) {
            if (sh instanceof GroupShape<?, ?> g) walk(g.getShapes(), out, title);
            else if (sh instanceof TableShape<?, ?> t) {
                for (int r = 0; r < t.getNumberOfRows(); r++) {
                    StringBuilder row = new StringBuilder("|");
                    for (int c = 0; c < t.getNumberOfColumns(); c++) {
                        TableCell<?, ?> cell = t.getCell(r, c);
                        row.append(' ').append(cell == null ? "" : clean(cell.getText()).replace('\n', ' ').replace('|', '/')).append(" |");
                    }
                    out.append(row).append('\n');
                    if (r == 0) { out.append('|'); for (int c = 0; c < t.getNumberOfColumns(); c++) out.append(" --- |"); out.append('\n'); }
                }
                out.append('\n');
            } else if (sh instanceof TextShape<?, ?> ts) {
                String t = clean(ts.getText());
                if (!t.isEmpty() && !t.equals(title)) out.append(t).append("\n\n");
            }
        }
    }

    private static String text(TextParagraph<?, ?, ?> p) {
        StringBuilder b = new StringBuilder();
        for (TextRun r : p.getTextRuns()) { String t = r.getRawText(); if (t != null) b.append(t); }
        return b.toString();
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\u000b', '\n').replace("\r", "").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
    }
}
