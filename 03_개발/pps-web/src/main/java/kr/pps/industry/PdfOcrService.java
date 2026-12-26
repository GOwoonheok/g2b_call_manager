package kr.pps.industry;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 글자가 깨지는 PDF(문자 대응표 없는 글꼴)를 등록 전에 고친다.
 * 깨지는 쪽만 그림으로 바꿔 AI 엔진(그림을 읽는 모델)에게 글자를 옮겨 적게 하고, 그 글을 보이지 않는 글자층으로 얹는다.
 * 멀쩡한 쪽은 원본 그대로 둔다. 쪽 번호가 그대로라 "해당 쪽 열기"가 맞고, 고친 PDF 를 검색 서비스에 올린다.
 * 한 쪽을 통째로 읽히면 지어낸 글이 섞여서, 빈 줄을 따라 여러 조각으로 잘라 읽힌다.
 * 작업은 메모리에만 있다 — 서버를 다시 켜면 진행 중이던 작업은 사라지므로 다시 올려야 한다.
 */
@Service
public class PdfOcrService {
    private static final String PROMPT = "이 문서 조각 이미지에 보이는 글자를 위에서 아래 순서로 그대로 옮겨 적으세요. "
            + "요약·설명·추측을 덧붙이지 말고, 표는 행마다 한 줄로 칸을 | 로 구분하세요. 읽을 수 없는 글자는 □ 로 적으세요. 글자가 없으면 아무것도 적지 마세요.";
    private static final int READ_DPI = 300, SHOW_DPI = 130, STRIP = 560, STRIP_MIN = 380, STRIP_MAX = 640;
    private static final String[] FONTS = {"/usr/share/fonts/truetype/nanum/NanumGothic.ttf", "/usr/share/fonts/truetype/nanum/NanumBarunGothic.ttf"};

    /** 화면에 보여 줄 작업 상태. status: wait·run·done·fail */
    public static final class Job {
        public final long id; public final String owner, fileName, title; public final LocalDateTime started = LocalDateTime.now();
        public volatile String status = "wait", message = "차례를 기다립니다.";
        public volatile int pages, target, read, failed; public volatile Long docId; public volatile LocalDateTime ended;
        final String who, method, path; final Map<String, String> fields; final Path file;
        Job(long id, String owner, String who, String fileName, String title, String method, String path, Map<String, String> fields, Path file) {
            this.id = id; this.owner = owner; this.who = who; this.fileName = fileName; this.title = title; this.method = method; this.path = path; this.fields = fields; this.file = file;
        }
        public int pct() { return "done".equals(status) ? 100 : target == 0 ? 0 : Math.min(99, 100 * read / target); }
        public boolean active() { return "wait".equals(status) || "run".equals(status); }
    }

    private final LlmClient llm;
    private final AgencyClient agency;
    private final AuditService audit;
    private final String model;
    private final AtomicLong seq = new AtomicLong();
    private final Map<Long, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "pdf-ocr"); t.setDaemon(true); return t; });

    public PdfOcrService(LlmClient llm, AgencyClient agency, AuditService audit, @Value("${PPS_OCR_MODEL:}") String model) {
        this.llm = llm; this.agency = agency; this.audit = audit; this.model = model.trim();
    }

    /** 쓸 수 있으면 null, 아니면 이유. */
    public String unavailable() {
        if (!llm.enabled()) return "AI 엔진이 꺼져 있거나 활성 프로필이 없어 글자 인식을 할 수 없습니다.";
        if ("GOV".equals(llm.kind())) return "가리기 전 원문 그림은 기관 밖 AI 로 보내지 않습니다. 내부 AI 엔진(LOCAL·VLLM)이 활성일 때만 글자 인식을 할 수 있습니다.";
        if (fontFile() == null) return "서버에 한글 글꼴이 없어 글자 인식 결과를 담을 수 없습니다.";
        return null;
    }

    public String modelName() { return model.isEmpty() ? llm.model() : model; }

    /** 올린 파일을 맡아 두고 차례대로 처리한다. */
    public Job submit(String owner, String who, String fileName, String title, String method, String path, Map<String, String> fields, InputStream in) throws IOException {
        Path f = Files.createTempFile("pdfocr", ".pdf");
        try (in) { Files.copy(in, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        Job j = new Job(seq.incrementAndGet(), owner, who, fileName, title == null || title.isBlank() ? fileName : title, method, path, new HashMap<>(fields), f);
        jobs.put(j.id, j);
        if (jobs.size() > 30) jobs.values().stream().filter(x -> !x.active()).min(Comparator.comparingLong(x -> x.id)).ifPresent(x -> jobs.remove(x.id));
        pool.submit(() -> run(j));
        return j;
    }

    public Job get(long id) { return jobs.get(id); }
    public List<Job> list() { return jobs.values().stream().sorted(Comparator.comparingLong((Job x) -> x.id).reversed()).toList(); }

    private void run(Job j) {
        j.status = "run"; j.message = "깨지는 쪽을 찾는 중입니다.";
        Path out = null;
        try {
            out = Files.createTempFile("pdfocr-out", ".pdf");
            convert(j, out);
            j.message = "고친 파일을 검색 서비스에 올리는 중입니다.";
            final Path of = out;
            Map<String, Object> r = agency.adminUpload(j.who, j.method, j.path, j.fields, j.fileName, () -> {
                try { return Files.newInputStream(of); } catch (IOException e) { throw new UncheckedIOException(e); }
            });
            Object d = r.get("doc_id");
            if (d instanceof Number n) j.docId = n.longValue();
            else if (j.path.matches("/documents/\\d+/file")) j.docId = Long.parseLong(j.path.replaceAll("\\D+", ""));
            j.status = "done";
            j.message = "깨지는 " + j.target + "쪽을 읽어 등록했습니다." + (j.failed > 0 ? " 그중 " + j.failed + "쪽은 일부를 읽지 못했습니다." : "")
                    + ("now".equals(r.get("run_mode")) ? " 바로 임베딩합니다." : " 밤 처리 시간에 임베딩됩니다.");
            audit.log(j.owner, "KB_OCR", String.valueOf(j.docId), j.target + "/" + j.pages + "쪽 · 실패 " + j.failed + " · " + modelName());
        } catch (Exception e) {
            j.status = "fail";
            j.message = e instanceof AgencyClient.AgencyException || e instanceof LlmClient.LlmException || e instanceof OcrStop ? e.getMessage() : "처리 중 오류가 났습니다(" + e.getClass().getSimpleName() + ").";
            audit.log(j.owner, "KB_OCR_FAIL", j.fileName == null ? "-" : String.valueOf(j.id), e.getClass().getSimpleName());
        } finally {
            j.ended = LocalDateTime.now();
            try { Files.deleteIfExists(j.file); if (out != null) Files.deleteIfExists(out); } catch (IOException e) { /* 임시 파일 */ }
        }
    }

    private static final class OcrStop extends RuntimeException { OcrStop(String m) { super(m); } }

    private void convert(Job j, Path out) throws IOException {
        try (PDDocument src = Loader.loadPDF(j.file.toFile()); PDDocument dst = new PDDocument()) {
            j.pages = src.getNumberOfPages();
            List<Integer> bad = PdfQuality.badPages(src);
            j.target = bad.size();
            if (bad.isEmpty()) throw new OcrStop("깨지는 쪽을 찾지 못했습니다. 글자 인식 없이 그대로 등록하세요.");
            PDFont font = PDType0Font.load(dst, new File(fontFile()));
            PDFRenderer render = new PDFRenderer(src);
            int errors = 0;
            for (int p = 1; p <= j.pages; p++) {
                if (!bad.contains(p)) { dst.importPage(src.getPage(p - 1)); continue; }
                j.message = p + "쪽을 읽는 중입니다 (" + (j.read + 1) + "/" + j.target + ").";
                BufferedImage big = render.renderImageWithDPI(p - 1, READ_DPI, ImageType.RGB);
                StringBuilder text = new StringBuilder();
                boolean miss = false;
                for (int[] s : strips(big)) {
                    String t = readStrip(j, big.getSubimage(0, s[0], big.getWidth(), s[1] - s[0]));
                    if (t == null) { miss = true; if (++errors >= 8 && j.read == 0) throw new OcrStop("AI 엔진이 그림을 읽지 못합니다. 그림 입력을 받는 모델(예: gemma4)이 등록돼 있는지 확인하세요."); }
                    else if (!t.isBlank()) text.append(t).append('\n');
                }
                if (miss) j.failed++;
                addPage(dst, font, render.renderImageWithDPI(p - 1, SHOW_DPI, ImageType.RGB), text.toString());
                j.read++;
            }
            dst.save(out.toFile());
        }
    }

    /** 한 조각을 읽는다. 실패하면 한 번 더 해 보고, 그래도 안 되면 null. */
    private String readStrip(Job j, BufferedImage img) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "png", b);
        for (int i = 0; i < 2; i++) {
            try {
                String t = llm.vision(j.owner, "kb-ocr", PROMPT, b.toByteArray(), model);
                if (!looped(t)) return tidy(t);
            } catch (LlmClient.LlmException e) { /* 다시 한 번 */ }
        }
        return null;
    }

    /** 같은 줄이 여러 번 되풀이되면 모델이 헛돈 것이다. */
    static boolean looped(String t) {
        Map<String, Integer> seen = new HashMap<>();
        for (String l : t.split("\n")) { String k = l.strip(); if (k.length() >= 8 && seen.merge(k, 1, Integer::sum) >= 4) return true; }
        return false;
    }

    static String tidy(String t) {
        StringBuilder sb = new StringBuilder();
        for (String l : t.split("\n")) {
            String k = l.strip();
            if (k.isEmpty() || k.startsWith("```")) continue;
            sb.append(k).append('\n');
        }
        return sb.toString().strip();
    }

    /** 빈 줄(글자가 거의 없는 가로줄)을 따라 자른 조각의 [시작, 끝) 목록. 글자가 없는 조각은 뺀다. */
    static List<int[]> strips(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        boolean[] blank = new boolean[h];
        int limit = Math.max(2, w / 4 / 100);                       // 4픽셀마다 봐서 어두운 점이 1% 미만이면 빈 줄(표 세로선은 허용)
        for (int y = 0; y < h; y++) {
            int dark = 0;
            for (int x = 0; x < w; x += 4) { int c = img.getRGB(x, y); if (((c >> 16 & 255) + (c >> 8 & 255) + (c & 255)) < 384) dark++; }
            blank[y] = dark < limit;
        }
        List<int[]> out = new ArrayList<>();
        int y = 0;
        while (y < h) {
            while (y < h && blank[y]) y++;
            if (y >= h) break;
            int end = Math.min(h, y + STRIP);
            if (end < h) {
                int best = -1;
                for (int c = Math.min(h - 1, y + STRIP_MAX); c >= y + STRIP_MIN; c--) if (blank[c] && (best < 0 || Math.abs(c - (y + STRIP)) < Math.abs(best - (y + STRIP)))) best = c;
                if (best > 0) end = best;
            }
            int from = Math.max(0, y - 6), to = Math.min(h, end + 6);
            out.add(new int[]{from, to});
            y = end;
        }
        return out;
    }

    private static void addPage(PDDocument dst, PDFont font, BufferedImage show, String text) throws IOException {
        float w = show.getWidth() * 72f / SHOW_DPI, h = show.getHeight() * 72f / SHOW_DPI;
        PDPage page = new PDPage(new PDRectangle(w, h));
        dst.addPage(page);
        PDImageXObject img = JPEGFactory.createFromImage(dst, show, 0.75f);
        String[] lines = text.isEmpty() ? new String[0] : text.split("\n");
        try (PDPageContentStream cs = new PDPageContentStream(dst, page)) {
            cs.drawImage(img, 0, 0, w, h);
            if (lines.length > 0) {
                float lead = Math.min(9f, (h - 20) / lines.length), size = Math.max(1f, Math.min(6f, lead * 0.8f));
                cs.beginText();
                cs.setRenderingMode(RenderingMode.NEITHER);            // 보이지 않는 글자층: 검색·복사용
                cs.setFont(font, size);
                cs.newLineAtOffset(10, h - 10 - size);
                // 빈칸 글자는 글꼴에 따라 문자 대응이 어긋나므로 쓰지 않고, 낱말마다 자리를 옮겨 적는다(뽑을 때 띄어쓰기로 읽힌다).
                for (String l : lines) {
                    float x = 0;
                    for (String word : l.split("\\s+")) {
                        String t = safe(font, word).replace(" ", "");
                        if (t.isEmpty()) continue;
                        cs.showText(t);
                        float dx = font.getStringWidth(t) / 1000f * size + size * 0.6f;
                        cs.newLineAtOffset(dx, 0);
                        x += dx;
                    }
                    cs.newLineAtOffset(-x, -lead);
                }
                cs.endText();
            }
        }
    }

    /** 글꼴에 없는 글자는 빈칸으로 바꾼다(없는 글자를 쓰면 PDF 를 만들 수 없다). */
    private static String safe(PDFont font, String s) {
        try { font.encode(s); return s; } catch (IOException | RuntimeException e) { /* 한 글자씩 본다 */ }
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(cp -> {
            String c = new String(Character.toChars(cp));
            try { font.encode(c); sb.append(c); } catch (IOException | RuntimeException e) { sb.append(' '); }
        });
        return sb.toString();
    }

    private static String fontFile() {
        for (String f : FONTS) if (Files.isReadable(Path.of(f))) return f;
        return null;
    }
}
