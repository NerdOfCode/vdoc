package vdoc.interpreter;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import vdoc.core.Anchor;
import vdoc.core.Bounds;
import vdoc.core.Node;
import vdoc.core.Rgb;
import vdoc.core.VDocument;

/**
 * Converts a screenshot into a {@link VDocument}. The pipeline is deterministic: the same pixels and
 * options always produce the same document.
 *
 * <ol>
 *   <li>OCR finds text lines, which are then painted out with their local background.</li>
 *   <li>The cleaned image is segmented into flat-color regions.</li>
 *   <li>Regions are classified as rectangles, outlines or rules.</li>
 *   <li>Pixels that none of these explain are kept as raster image fallbacks.</li>
 *   <li>Everything is nested by containment, anchored for resizing and given stable ids.</li>
 * </ol>
 */
public final class Interpreter {

    public record Options(int colorTolerance, int minSide, boolean imageFallback, int minImagePixels) {
        public static final Options DEFAULT = new Options(4, 6, true, 30);
    }

    private final TextDetector text;
    private final Options opt;

    public Interpreter(TextDetector text, Options options) {
        this.text = text;
        this.opt = options;
        OpenCvSupport.load();
    }

    public VDocument interpret(Path png) throws IOException {
        byte[] bytes = Files.readAllBytes(png);
        BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        if (img == null) throw new IOException("not a readable image: " + png);
        return interpret(img, sha256(bytes), detectScale(bytes));
    }

    public VDocument interpret(BufferedImage img, String sha256) {
        return interpret(img, sha256, 1.0);
    }

    /**
     * Pixels per display point from the image's recorded resolution: a 144 DPI Retina screenshot gives
     * 2. Rounded to quarter steps and clamped to [1, 4]; images without resolution metadata give 1.
     */
    public static double detectScale(byte[] imageBytes) {
        try (var in = ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(imageBytes))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return 1.0;
            var reader = readers.next();
            try {
                reader.setInput(in);
                var meta = reader.getImageMetadata(0);
                if (meta == null || !meta.isStandardMetadataFormatSupported()) return 1.0;
                var root = (javax.imageio.metadata.IIOMetadataNode) meta.getAsTree("javax_imageio_1.0");
                var nodes = root.getElementsByTagName("HorizontalPixelSize");
                if (nodes.getLength() == 0) return 1.0;
                double mmPerPixel = Double.parseDouble(((javax.imageio.metadata.IIOMetadataNode) nodes.item(0)).getAttribute("value"));
                if (!(mmPerPixel > 0)) return 1.0;
                double dpi = 25.4 / mmPerPixel;
                double scale = Math.round(dpi / 72.0 * 4) / 4.0;
                return Math.max(1.0, Math.min(4.0, scale));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return 1.0;
        }
    }

    public VDocument interpret(BufferedImage img, String sha256, double scale) {
        Raster src = Raster.of(img);
        int background = src.borderMode();
        int[] seq = {0};

        // 1. text
        List<TextLine> lines = text.detect(img);
        List<Draft> texts = new ArrayList<>();
        Raster cleaned = src.copy();
        boolean[] textMask = new boolean[src.w * src.h];
        for (TextLine line : lines) addText(line, src, cleaned, textMask, texts, seq);

        // 2-3. regions and shapes
        Segmenter.Result seg = Segmenter.segment(cleaned, opt.colorTolerance());
        ShapeClassifier classifier = new ShapeClassifier(seg.labels(), src.w);
        Draft root = new Draft(Draft.Kind.BOX, new Bounds(0, 0, src.w, src.h), seq[0]++);
        root.fill = background;
        List<Draft> boxes = new ArrayList<>();
        List<Draft> rules = new ArrayList<>();
        List<Shape.Rule> ruleShapes = new ArrayList<>();
        boolean[] explained = new boolean[seg.regions().size()];
        for (Segmenter.Region region : seg.regions()) {
            if (region.count() < 4) continue;
            var shape = classifier.classify(region, opt.minSide());
            if (shape.isEmpty()) continue;
            explained[region.label()] = true;
            switch (shape.get()) {
                case Shape.FilledRect f -> {
                    Draft d = new Draft(Draft.Kind.BOX, f.bounds(), seq[0]++);
                    d.fill = f.color();
                    d.radius = f.radius();
                    boxes.add(d);
                }
                case Shape.Ring g -> {
                    Draft d = new Draft(Draft.Kind.BOX, g.bounds(), seq[0]++);
                    d.stroke = g.color();
                    d.strokeWidth = g.thickness();
                    d.radius = g.radius();
                    boxes.add(d);
                }
                case Shape.Rule l -> ruleShapes.add(l);
            }
        }
        OutlineAssembler.Result outlines = OutlineAssembler.assemble(ruleShapes);
        for (Shape.Ring g : outlines.rings()) {
            Draft d = new Draft(Draft.Kind.BOX, g.bounds(), seq[0]++);
            d.stroke = g.color();
            d.strokeWidth = g.thickness();
            d.radius = g.radius();
            boxes.add(d);
        }
        for (Shape.Rule l : outlines.rules()) {
            Draft d = new Draft(Draft.Kind.LINE, l.bounds(), seq[0]++);
            d.color = l.color();
            rules.add(d);
        }

        // nest boxes, largest first, so every box knows its container
        boxes.sort(Comparator.comparingLong((Draft d) -> -d.bounds.area()).thenComparingInt(d -> d.seq));
        List<Draft> placed = new ArrayList<>();
        placed.add(root);
        for (Draft b : boxes) {
            container(placed, b.bounds, 1).children.add(b);
            placed.add(b);
        }

        // light text on dark fills is often missed by whole-page OCR: retry inside each dark box
        for (Draft b : boxes) {
            if (b.fill == null || Rgb.luma(b.fill) >= 160 || b.bounds.w() < 16 || b.bounds.h() < 10) continue;
            for (TextLine line : ocrInside(src, b)) {
                boolean dup = texts.stream().anyMatch(t -> t.bounds.intersects(line.bounds()));
                if (!dup) addText(line, src, null, textMask, texts, seq);
            }
        }

        // 4. raster fallback for what the shapes and text do not explain
        List<Draft> images = new ArrayList<>();
        if (opt.imageFallback()) {
            images = residualImages(src, seg, explained, textMask, placed, seq, scale, rules);
        }

        for (Draft r : rules) {
            // glyph stems that OCR later claimed as text are not rules
            boolean inText = texts.stream().anyMatch(t -> new Bounds(t.bounds.x() - 2, t.bounds.y() - 2,
                t.bounds.w() + 4, t.bounds.h() + 4).contains(r.bounds));
            if (!inText) container(placed, r.bounds, 1).children.add(r);
        }
        for (Draft im : images) container(placed, im.bounds, 1).children.add(im);
        for (Draft t : texts) container(placed, t.bounds, 2).children.add(t);

        // 5. cleanup, anchors, ids, palette
        normalize(root, background);
        anchor(root);
        root.anchor = Anchor.parse("stretch stretch");
        return emit(root, background, src, sha256).withScale(scale);
    }

    private static void addText(TextLine line, Raster src, Raster cleaned, boolean[] textMask,
                                List<Draft> texts, int[] seq) {
        TextStyler.TextStyle st = TextStyler.style(src, line.bounds(), line.text());
        Draft d = new Draft(Draft.Kind.TEXT, line.bounds(), seq[0]++);
        d.text = line.text();
        d.color = st.color();
        d.size = st.size();
        d.bold = st.bold();
        texts.add(d);
        Bounds pad = src.clip(new Bounds(line.bounds().x() - 2, line.bounds().y() - 2,
            line.bounds().w() + 4, line.bounds().h() + 4));
        if (cleaned != null) cleaned.fill(pad, src.ringMode(pad));
        for (int y = pad.y(); y < pad.bottom(); y++)
            java.util.Arrays.fill(textMask, y * src.w + pad.x(), y * src.w + pad.right(), true);
    }

    /** OCR on a box's interior, binarized against the box's own fill so contrast is always dark-on-white. */
    private List<TextLine> ocrInside(Raster src, Draft box) {
        Bounds b = box.bounds;
        int fill = box.fill;
        double maxD = 0;
        for (int y = b.y(); y < b.bottom(); y++)
            for (int x = b.x(); x < b.right(); x++)
                if (ShapeClassifier.insideRounded(x - b.x(), y - b.y(), b.w(), b.h(), box.radius))
                    maxD = Math.max(maxD, Rgb.distance(src.get(x, y), fill));
        if (maxD < 40) return List.of();
        int pad = 8;
        int[] px = new int[(b.w() + 2 * pad) * (b.h() + 2 * pad)];
        java.util.Arrays.fill(px, 0xFFFFFF);
        int cw = b.w() + 2 * pad;
        for (int y = 0; y < b.h(); y++) {
            for (int x = 0; x < b.w(); x++) {
                if (!ShapeClassifier.insideRounded(x, y, b.w(), b.h(), box.radius)) continue;
                double d = Rgb.distance(src.get(b.x() + x, b.y() + y), fill);
                int v = (int) Math.round(255 * (1 - Math.min(1, d / maxD)));
                px[(y + pad) * cw + x + pad] = Rgb.of(v, v, v);
            }
        }
        List<TextLine> out = new ArrayList<>();
        for (TextLine l : text.detect(new Raster(cw, b.h() + 2 * pad, px).toImage())) {
            Bounds lb = l.bounds().translate(b.x() - pad, b.y() - pad);
            out.add(new TextLine(src.clip(lb), l.text(), l.confidence()));
        }
        return out;
    }

    /** Smallest already-placed box containing {@code b} (with tolerance), falling back to the root. */
    private static Draft container(List<Draft> placed, Bounds b, int tol) {
        Draft best = placed.getFirst();
        for (Draft p : placed) {
            Bounds pb = p.bounds;
            Bounds grown = new Bounds(pb.x() - tol, pb.y() - tol, pb.w() + 2 * tol, pb.h() + 2 * tol);
            if (grown.contains(b) && !pb.equals(b) && pb.area() <= best.bounds.area()) best = p;
        }
        return best;
    }

    private static Integer effectiveFill(Draft d, Map<Draft, Draft> parents, int background) {
        for (Draft x = d; x != null; x = parents.get(x)) if (x.fill != null) return x.fill;
        return background;
    }

    private List<Draft> residualImages(Raster src, Segmenter.Result seg, boolean[] explained, boolean[] textMask,
                                       List<Draft> placed, int[] seq, double scale, List<Draft> rules) {
        // a region whose color matches the fill of the box it sits in is just background
        Map<Draft, Draft> parents = parentMap(placed.getFirst());
        int[] background = {placed.getFirst().fill};
        for (Segmenter.Region region : seg.regions()) {
            if (explained[region.label()]) continue;
            Draft box = container(placed, region.bounds(), 0);
            int fill = effectiveFill(box, parents, background[0]);
            if (Rgb.distance(region.color(), fill) <= 10) explained[region.label()] = true;
        }
        int w = src.w, h = src.h;
        byte[] mask = new byte[w * h];
        int[] labels = seg.labels();
        for (int i = 0; i < mask.length; i++) {
            if (!explained[labels[i]] && !textMask[i]) mask[i] = (byte) 255;
        }
        Mat m = new Mat(h, w, CvType.CV_8UC1);
        m.put(0, 0, mask);
        // long thin strokes (borders cut off by the image edge, separators) become rules, not images
        rules.addAll(extractStrokes(src, m, scale, seq));
        // drop anti-aliasing seams, then join the parts of an icon or photo
        int seam = (int) Math.round(1 + scale);
        int join = (int) Math.round(5 * scale);
        Mat open = new Mat();
        Imgproc.morphologyEx(m, open, Imgproc.MORPH_OPEN,
            Imgproc.getStructuringElement(Imgproc.MORPH_RECT, new Size(seam, seam)));
        Mat grown = new Mat();
        Imgproc.dilate(open, grown, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, new Size(join, join)));
        Mat lbl = new Mat(), stats = new Mat(), centroids = new Mat();
        int n = Imgproc.connectedComponentsWithStats(grown, lbl, stats, centroids, 8, CvType.CV_32S);
        byte[] openData = new byte[w * h];
        open.get(0, 0, openData);
        List<Draft> out = new ArrayList<>();
        for (int i = 1; i < n; i++) {
            int x = (int) stats.get(i, Imgproc.CC_STAT_LEFT)[0];
            int y = (int) stats.get(i, Imgproc.CC_STAT_TOP)[0];
            int bw = (int) stats.get(i, Imgproc.CC_STAT_WIDTH)[0];
            int bh = (int) stats.get(i, Imgproc.CC_STAT_HEIGHT)[0];
            Bounds b = src.clip(new Bounds(x, y, bw, bh));
            if (b.w() < 4 || b.h() < 4) continue;
            int count = 0;
            for (int yy = b.y(); yy < b.bottom(); yy++)
                for (int xx = b.x(); xx < b.right(); xx++) if (openData[yy * w + xx] != 0) count++;
            if (count < opt.minImagePixels()) continue;
            // a sparse page-sized web of leftover seams is not content worth a raster copy
            if ((double) count / b.area() < 0.03 && b.area() > 0.02 * (double) w * h) continue;
            Draft d = new Draft(Draft.Kind.IMAGE, b, seq[0]++);
            d.imageData = png(src.crop(b));
            out.add(d);
        }
        for (Mat x : List.of(m, open, grown, lbl, stats, centroids)) x.release();
        out.sort(Comparator.comparingInt((Draft d) -> d.bounds.y()).thenComparingInt(d -> d.bounds.x()));
        return out;
    }

    /**
     * Pulls long horizontal and vertical strokes out of {@code mask} (modified in place) and returns
     * them as line drafts colored from the source pixels.
     */
    private static List<Draft> extractStrokes(Raster src, Mat mask, double scale, int[] seq) {
        int length = (int) Math.round(24 * scale);
        int maxThick = (int) Math.round(3 * scale);
        List<Draft> out = new ArrayList<>();
        for (boolean horizontal : new boolean[]{true, false}) {
            Mat runs = new Mat();
            Size k = horizontal ? new Size(length, 1) : new Size(1, length);
            Imgproc.morphologyEx(mask, runs, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, k));
            Mat lbl = new Mat(), stats = new Mat(), cent = new Mat();
            int n = Imgproc.connectedComponentsWithStats(runs, lbl, stats, cent, 8, CvType.CV_32S);
            int[] labels = new int[src.w * src.h];
            lbl.get(0, 0, labels);
            byte[] clear = new byte[src.w * src.h];
            for (int i = 1; i < n; i++) {
                Bounds b = new Bounds((int) stats.get(i, Imgproc.CC_STAT_LEFT)[0], (int) stats.get(i, Imgproc.CC_STAT_TOP)[0],
                    (int) stats.get(i, Imgproc.CC_STAT_WIDTH)[0], (int) stats.get(i, Imgproc.CC_STAT_HEIGHT)[0]);
                int thick = horizontal ? b.h() : b.w();
                if (thick > maxThick) continue;
                long r = 0, g = 0, bl = 0;
                int cnt = 0;
                for (int y = b.y(); y < b.bottom(); y++) {
                    for (int x = b.x(); x < b.right(); x++) {
                        int idx = y * src.w + x;
                        if (labels[idx] != i) continue;
                        int c = src.px[idx];
                        r += Rgb.r(c); g += Rgb.g(c); bl += Rgb.b(c);
                        cnt++;
                        clear[idx] = 1;
                    }
                }
                Draft d = new Draft(Draft.Kind.LINE, b, seq[0]++);
                d.color = Rgb.of(Math.round((float) r / cnt), Math.round((float) g / cnt), Math.round((float) bl / cnt));
                out.add(d);
            }
            byte[] data = new byte[src.w * src.h];
            mask.get(0, 0, data);
            for (int i = 0; i < data.length; i++) if (clear[i] != 0) data[i] = 0;
            mask.put(0, 0, data);
            for (Mat x : List.of(runs, lbl, stats, cent)) x.release();
        }
        out.sort(Comparator.comparingInt((Draft d) -> d.bounds.y()).thenComparingInt(d -> d.bounds.x()));
        return out;
    }

    private static Map<Draft, Draft> parentMap(Draft root) {
        Map<Draft, Draft> m = new java.util.IdentityHashMap<>();
        java.util.ArrayDeque<Draft> q = new java.util.ArrayDeque<>(List.of(root));
        while (!q.isEmpty()) {
            Draft d = q.pop();
            for (Draft c : d.children) { m.put(c, d); q.push(c); }
        }
        return m;
    }

    /**
     * Merges an outline with the filled region just inside it, and removes boxes that paint the
     * same color as whatever is behind them.
     */
    private static void normalize(Draft d, int inheritedFill) {
        int myFill = d.fill != null ? d.fill : inheritedFill;
        if (d.stroke != null && d.fill == null) {
            Bounds inner = d.bounds.inset(d.strokeWidth);
            for (Draft c : List.copyOf(d.children)) {
                if (c.isBox() && c.stroke == null && c.fill != null && near(c.bounds, inner, 2)) {
                    d.fill = c.fill;
                    myFill = c.fill;
                    int at = d.children.indexOf(c);
                    d.children.remove(at);
                    d.children.addAll(at, c.children);
                }
            }
        }
        List<Draft> out = new ArrayList<>();
        for (Draft c : d.children) {
            normalize(c, myFill);
            boolean redundant = c.isBox() && c.stroke == null && c.fill != null
                && Rgb.distance(c.fill, myFill) <= 6;
            if (redundant) out.addAll(c.children);
            else out.add(c);
        }
        d.children.clear();
        d.children.addAll(out);
        // reading order, so the file reads like the page; children also paint in this order
        d.children.sort(Comparator
            .comparingInt((Draft c) -> c.bounds.y())
            .thenComparingInt(c -> c.bounds.x())
            .thenComparingLong(c -> -c.bounds.area())
            .thenComparingInt(c -> c.seq));
        keepTextOnTop(d.children);
    }

    /** Moves a text after any later sibling that overlaps it, so no shape is painted over the text. */
    private static void keepTextOnTop(List<Draft> kids) {
        for (int i = 0; i < kids.size(); i++) {
            Draft t = kids.get(i);
            if (t.kind != Draft.Kind.TEXT) continue;
            int last = -1;
            for (int j = i + 1; j < kids.size(); j++) {
                if (kids.get(j).kind != Draft.Kind.TEXT && kids.get(j).bounds.intersects(t.bounds)) last = j;
            }
            if (last > i) {
                kids.remove(i);
                kids.add(last, t);
                i--;
            }
        }
    }

    private static boolean near(Bounds a, Bounds b, int tol) {
        return Math.abs(a.x() - b.x()) <= tol && Math.abs(a.y() - b.y()) <= tol
            && Math.abs(a.right() - b.right()) <= tol && Math.abs(a.bottom() - b.bottom()) <= tol;
    }

    /**
     * Heuristic anchors from how a child sits inside its parent. Items sharing a row with small gaps
     * (a group of nav links, an icon next to its label) get one anchor so they move together.
     */
    private static void anchor(Draft parent) {
        Bounds p = parent.bounds;
        List<Draft> kids = parent.children;
        Anchor.H[] h = new Anchor.H[kids.size()];
        for (int i = 0; i < kids.size(); i++) {
            Draft c = kids.get(i);
            boolean canStretch = c.kind != Draft.Kind.TEXT && c.kind != Draft.Kind.IMAGE;
            h[i] = horizontal(c.bounds, p, canStretch);
        }
        // row groups: union-find over non-stretched siblings that overlap vertically and sit close
        int[] group = new int[kids.size()];
        for (int i = 0; i < group.length; i++) group[i] = i;
        for (int i = 0; i < kids.size(); i++) {
            for (int j = i + 1; j < kids.size(); j++) {
                if (h[i] == Anchor.H.STRETCH || h[j] == Anchor.H.STRETCH) continue;
                Bounds a = kids.get(i).bounds, b = kids.get(j).bounds;
                int overlap = Math.min(a.bottom(), b.bottom()) - Math.max(a.y(), b.y());
                int gap = Math.max(a.x(), b.x()) - Math.min(a.right(), b.right());
                if (overlap > 0.5 * Math.min(a.h(), b.h()) && gap <= 4 * Math.min(a.h(), b.h())) {
                    int ri = root(group, i), rj = root(group, j);
                    group[Math.max(ri, rj)] = Math.min(ri, rj);
                }
            }
        }
        Map<Integer, Bounds> unions = new TreeMap<>();
        Map<Integer, Integer> sizes = new TreeMap<>();
        for (int i = 0; i < kids.size(); i++) {
            int r = root(group, i);
            unions.merge(r, kids.get(i).bounds, Bounds::union);
            sizes.merge(r, 1, Integer::sum);
        }
        for (int i = 0; i < kids.size(); i++) {
            int r = root(group, i);
            if (sizes.get(r) > 1) h[i] = horizontal(unions.get(r), p, false);
        }
        for (int i = 0; i < kids.size(); i++) {
            Draft c = kids.get(i);
            Bounds b = c.bounds;
            int top = b.y() - p.y(), bottom = p.bottom() - b.bottom();
            Anchor.V v = bottom < top && bottom <= 0.05 * p.h() && parent.anchor != null
                && parent.anchor.v() == Anchor.V.STRETCH ? Anchor.V.BOTTOM : Anchor.V.TOP;
            Anchor a = new Anchor(h[i], v);
            c.anchor = a.equals(Anchor.DEFAULT) ? null : a;
            anchor(c);
        }
    }

    private static int root(int[] g, int i) {
        while (g[i] != i) i = g[i];
        return i;
    }

    static Anchor.H horizontal(Bounds b, Bounds p, boolean canStretch) {
        int left = b.x() - p.x(), right = p.right() - b.right();
        if (canStretch && (b.w() >= 0.9 * p.w()
            || (left <= 0.1 * p.w() && right <= 0.1 * p.w() && b.w() > 0.5 * p.w()))) return Anchor.H.STRETCH;
        boolean balanced = Math.abs(left - right) <= Math.max(3, 0.04 * p.w());
        boolean floating = left > 0.25 * p.w() && right > 0.25 * p.w();
        if ((balanced && left > 0.05 * p.w()) || floating) return Anchor.H.CENTER;
        return right < left ? Anchor.H.RIGHT : Anchor.H.LEFT;
    }

    private static VDocument emit(Draft root, int background, Raster src, String sha256) {
        // palette: every color used, most frequent first
        Map<Integer, Integer> usage = new TreeMap<>();
        countColors(root, usage);
        List<Integer> ordered = new ArrayList<>(usage.keySet());
        ordered.sort(Comparator.comparingInt((Integer c) -> -usage.get(c)).thenComparingInt(c -> c));
        Map<Integer, String> keyOf = new TreeMap<>();
        TreeMap<String, String> palette = new TreeMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            String key = "c" + i;
            keyOf.put(ordered.get(i), key);
            palette.put(key, Rgb.hex(ordered.get(i)));
        }
        int[] next = {0};
        Node.Box rootNode = (Node.Box) toNode(root, keyOf::get, next);
        return new VDocument(VDocument.FORMAT, new VDocument.Source(src.w, src.h, sha256),
            Rgb.hex(background), palette, rootNode, List.of());
    }

    private static void countColors(Draft d, Map<Integer, Integer> usage) {
        switch (d.kind) {
            case BOX -> {
                if (d.fill != null) usage.merge(d.fill, 1, Integer::sum);
                if (d.stroke != null) usage.merge(d.stroke, 1, Integer::sum);
            }
            case TEXT, LINE -> usage.merge(d.color, 1, Integer::sum);
            case IMAGE -> { }
        }
        for (Draft c : d.children) countColors(c, usage);
    }

    private static Node toNode(Draft d, java.util.function.Function<Integer, String> key, int[] next) {
        String id = "n" + next[0]++;
        return switch (d.kind) {
            case BOX -> {
                List<Node> ch = new ArrayList<>();
                for (Draft c : d.children) ch.add(toNode(c, key, next));
                yield new Node.Box(id, d.bounds, d.anchor, false,
                    d.fill == null ? null : key.apply(d.fill), d.stroke == null ? null : key.apply(d.stroke),
                    d.stroke == null ? 0 : d.strokeWidth, d.radius, null, ch);
            }
            case TEXT -> new Node.Text(id, d.bounds, d.anchor, false, d.text, d.size, d.bold, key.apply(d.color), null);
            case LINE -> new Node.Line(id, d.bounds, d.anchor, false, key.apply(d.color));
            case IMAGE -> new Node.Image(id, d.bounds, d.anchor, false, d.imageData);
        };
    }

    private static String png(BufferedImage img) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

}
