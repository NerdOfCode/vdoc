package vdoc.interpreter;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.Word;
import vdoc.core.Bounds;
import vdoc.core.Log;

/** OCR through Tess4J. Words are recognized individually and then grouped into lines. */
public final class TesseractTextDetector implements TextDetector {

    private static final List<String> NATIVE_DIRS = List.of("/opt/homebrew/lib", "/usr/local/lib", "/usr/lib");
    private static final List<String> TESSDATA_DIRS = List.of(
        "/opt/homebrew/share/tessdata", "/usr/local/share/tessdata",
        "/usr/share/tesseract-ocr/5/tessdata", "/usr/share/tesseract-ocr/4.00/tessdata", "/usr/share/tessdata");

    private final Path tessdata;
    private final String language;
    private final float minConfidence;

    public TesseractTextDetector(Path tessdata, String language, float minConfidence) {
        this.tessdata = tessdata;
        this.language = language;
        this.minConfidence = minConfidence;
        if (System.getProperty("jna.library.path") == null) {
            System.setProperty("jna.library.path", String.join(java.io.File.pathSeparator, NATIVE_DIRS));
        }
    }

    /** Finds tessdata from VDOC_TESSDATA, TESSDATA_PREFIX, or common install locations. */
    public static Optional<Path> locateTessdata() {
        for (String env : List.of("VDOC_TESSDATA", "TESSDATA_PREFIX")) {
            String v = System.getenv(env);
            if (v != null && !v.isBlank()) {
                Path p = Path.of(v);
                if (Files.isDirectory(p.resolve("tessdata"))) p = p.resolve("tessdata");
                if (Files.isDirectory(p)) return Optional.of(p);
            }
        }
        return TESSDATA_DIRS.stream().map(Path::of).filter(p -> Files.isRegularFile(p.resolve("eng.traineddata"))).findFirst();
    }

    /** True if the native library and English data can be loaded. */
    public static boolean available() {
        if (locateTessdata().isEmpty()) return false;
        try {
            new TesseractTextDetector(locateTessdata().get(), "eng", 0)
                .detect(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public List<TextLine> detect(BufferedImage image) {
        Raster r = Raster.of(image);
        int scale = Math.max(r.w, r.h) <= 2000 ? 2 : 1;
        OpenCvSupport.load();
        BufferedImage gray = OpenCvSupport.grayForOcr(r, scale);

        Tesseract t = new Tesseract();
        t.setDatapath(tessdata.toString());
        t.setLanguage(language);
        t.setOcrEngineMode(ITessAPI.TessOcrEngineMode.OEM_LSTM_ONLY);
        t.setPageSegMode(ITessAPI.TessPageSegMode.PSM_SPARSE_TEXT);
        t.setVariable("user_defined_dpi", String.valueOf(96 * scale));
        t.setVariable("debug_file", "/dev/null");

        // second pass on the negative catches light text on dark fills
        Log.debug("ocr", "tesseract %s, lang %s, %dx upscale, %dx%d", tessdata, language, scale, r.w, r.h);
        List<TextLine> normal = words(t, gray, scale, r), inverted = words(t, invert(gray), scale, r);
        Log.debug("ocr", "words: %d normal pass, %d inverted pass", normal.size(), inverted.size());
        List<TextLine> candidates = new ArrayList<>(normal);
        candidates.addAll(inverted);
        candidates.sort(Comparator.comparingDouble((TextLine w) -> -w.confidence())
            .thenComparingInt(w -> w.bounds().y()).thenComparingInt(w -> w.bounds().x())
            .thenComparing(TextLine::text));
        List<TextLine> words = new ArrayList<>();
        for (TextLine c : candidates) {
            boolean dup = false;
            for (TextLine k : words) if (overlaps(c.bounds(), k.bounds())) { dup = true; break; }
            if (!dup) words.add(c);
        }
        return groupLines(words);
    }

    private List<TextLine> words(Tesseract t, BufferedImage gray, int scale, Raster r) {
        List<TextLine> out = new ArrayList<>();
        for (Word w : t.getWords(gray, ITessAPI.TessPageIteratorLevel.RIL_WORD)) {
            String text = w.getText() == null ? "" : w.getText().strip();
            if (w.getConfidence() < minConfidence || !plausible(text)) {
                if (!text.isEmpty()) Log.debug("ocr", "rejected word \"%s\" conf %.0f", Log.clip(text, 30), w.getConfidence());
                continue;
            }
            Rectangle bb = w.getBoundingBox();
            int x0 = Math.floorDiv(bb.x, scale), y0 = Math.floorDiv(bb.y, scale);
            int x1 = Math.ceilDiv(bb.x + bb.width, scale), y1 = Math.ceilDiv(bb.y + bb.height, scale);
            Bounds b = r.clip(new Bounds(x0, y0, x1 - x0, y1 - y0));
            if (b.h() < 5 || b.w() < 2) continue;
            out.add(new TextLine(b, text, w.getConfidence()));
        }
        return out;
    }

    private static BufferedImage invert(BufferedImage gray) {
        BufferedImage out = new BufferedImage(gray.getWidth(), gray.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        byte[] a = ((java.awt.image.DataBufferByte) gray.getRaster().getDataBuffer()).getData();
        byte[] b = ((java.awt.image.DataBufferByte) out.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < a.length; i++) b[i] = (byte) ~a[i];
        return out;
    }

    /** True if the boxes share more than a third of the smaller one's area. */
    private static boolean overlaps(Bounds a, Bounds b) {
        int ix = Math.min(a.right(), b.right()) - Math.max(a.x(), b.x());
        int iy = Math.min(a.bottom(), b.bottom()) - Math.max(a.y(), b.y());
        if (ix <= 0 || iy <= 0) return false;
        return (long) ix * iy * 3 > Math.min(a.area(), b.area());
    }

    static boolean plausible(String s) {
        if (s.isEmpty()) return false;
        long alnum = s.codePoints().filter(Character::isLetterOrDigit).count();
        if (alnum == 0) return false;
        return s.length() < 3 || alnum * 2 >= s.length();
    }

    /** Merges words that share a baseline and sit close together into lines. */
    static List<TextLine> groupLines(List<TextLine> words) {
        List<TextLine> sorted = new ArrayList<>(words);
        sorted.sort(Comparator.comparingInt((TextLine w) -> w.bounds().x()).thenComparingInt(w -> w.bounds().y()));
        List<List<TextLine>> lines = new ArrayList<>();
        for (TextLine w : sorted) {
            List<TextLine> target = null;
            for (List<TextLine> line : lines) {
                TextLine last = line.getLast();
                Bounds a = last.bounds(), b = w.bounds();
                int overlap = Math.min(a.bottom(), b.bottom()) - Math.max(a.y(), b.y());
                int gap = b.x() - a.right();
                int hRef = Math.max(lineHeight(line), b.h());
                if (overlap >= 0.5 * Math.min(a.h(), b.h()) && gap >= -2 && gap <= 0.6 * hRef
                    && Math.abs(lineHeight(line) - b.h()) <= 0.6 * hRef) {
                    target = line;
                    break;
                }
            }
            if (target == null) lines.add(target = new ArrayList<>());
            target.add(w);
        }
        List<TextLine> out = new ArrayList<>();
        for (List<TextLine> line : lines) {
            Bounds u = line.getFirst().bounds();
            StringBuilder sb = new StringBuilder();
            float conf = 0;
            for (TextLine w : line) {
                u = u.union(w.bounds());
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(w.text());
                conf += w.confidence();
            }
            out.add(new TextLine(u, sb.toString(), conf / line.size()));
        }
        out.sort(Comparator.comparingInt((TextLine l) -> l.bounds().y()).thenComparingInt(l -> l.bounds().x()));
        return out;
    }

    private static int lineHeight(List<TextLine> line) {
        int h = 0;
        for (TextLine w : line) h = Math.max(h, w.bounds().h());
        return h;
    }
}
