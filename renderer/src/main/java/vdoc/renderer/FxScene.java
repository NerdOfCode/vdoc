package vdoc.renderer;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.StrokeType;
import javafx.scene.text.Font;
import javafx.scene.text.FontSmoothingType;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextBoundsType;
import javafx.scene.transform.Scale;
import vdoc.core.Bounds;
import vdoc.core.Interaction;
import vdoc.core.LayoutEngine;
import vdoc.core.Node;
import vdoc.core.Reflow;
import vdoc.core.Style;
import vdoc.core.VDocument;

/**
 * Builds a JavaFX node graph from a {@link VDocument}. Each document node becomes a {@link Group}, so
 * hiding a node hides its subtree. All coordinates are absolute and are recomputed by
 * {@link #layout(double, double)} through {@link LayoutEngine}.
 *
 * <p>A paragraph shows its source lines while it has its source width. At any other width it hides
 * them and draws its words rewrapped, in the same fonts, colors and width scaling as the lines, and
 * tells the layout how tall that makes it.
 */
public final class FxScene {

    /** Font family used for text; "System" maps to the platform UI font. */
    public static final String DEFAULT_FONT = "System";

    private final VDocument doc;
    private final Pane canvas = new Pane();
    private final Map<String, Visual> visuals = new LinkedHashMap<>();
    /** Decoded images by their data, so image nodes that share data decode it once. */
    private final Map<String, Image> images = new HashMap<>();
    private final TextSelection selection;
    /** Follows {@code open} links; by default in the system browser. */
    private java.util.function.Consumer<String> linkHandler = FxScene::browse;
    private final String fontFamily;
    private int contentHeight;

    public FxScene(VDocument doc, boolean interactive, String fontFamily) {
        this.doc = doc;
        this.fontFamily = fontFamily;
        this.selection = interactive ? new TextSelection(canvas) : null;
        canvas.setBackground(new javafx.scene.layout.Background(
            new javafx.scene.layout.BackgroundFill(paint(doc.background()), null, null)));
        canvas.getChildren().add(build(doc.root()));
        if (interactive) wireInteractions();
        layout(doc.source().width(), doc.source().height());
    }

    public Pane canvas() { return canvas; }

    public TextSelection selection() { return selection; }

    /** Replaces what following a link does (the default opens it in the system browser). */
    public void onLink(java.util.function.Consumer<String> handler) { linkHandler = handler; }

    /**
     * Opens an absolute http(s), mailto or file URL in the system browser. Relative links, kept as
     * written when a local page was converted, have nothing to resolve against and are only logged.
     */
    static void browse(String url) {
        java.net.URI uri;
        try {
            uri = new java.net.URI(url);
        } catch (java.net.URISyntaxException e) {
            vdoc.core.Log.debug("view", "not a URL: %s", url);
            return;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("http", "https", "mailto", "file").contains(scheme)) {
            vdoc.core.Log.debug("view", "not opening relative or unsupported link %s", url);
            return;
        }
        // AWT and the FX thread must not wait on each other
        Thread.ofVirtual().start(() -> {
            try {
                if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(uri);
                else vdoc.core.Log.debug("view", "no desktop browser to open %s", url);
            } catch (java.io.IOException | RuntimeException e) {
                vdoc.core.Log.debug("view", "could not open %s: %s", url, e.getMessage());
            }
        });
    }

    /**
     * Repositions every node for the given viewport size. The canvas is at least the viewport's size,
     * and taller when rewrapped paragraphs need more room.
     */
    public void layout(double width, double height) {
        int w = (int) Math.round(width), h = (int) Math.round(height);
        LayoutEngine.Layout l = LayoutEngine.layout(doc, w, h, this::measure);
        l.bounds().forEach((id, b) -> visuals.get(id).place(b));
        contentHeight = l.contentHeight();
        int ch = l.bounds().get(doc.root().id()).h();
        canvas.setPrefSize(w, ch);
        canvas.setClip(new Rectangle(0, 0, w, ch));
    }

    /** Height of the content at the last {@link #layout} width, which can differ from the source height. */
    public int contentHeight() { return contentHeight; }

    private int measure(Node.Para p, int width) {
        return ((ParaVisual) visuals.get(p.id())).height(width);
    }

    /** Visibility of a node, as changed by interactions. */
    public boolean isVisible(String id) { return visuals.get(id).group.isVisible(); }

    /** Fires the click interactions bound to a node, as a click in the viewer would. */
    public void click(String id) {
        for (Interaction in : doc.interactions()) {
            if (Interaction.CLICK.equals(in.trigger()) && in.on().equals(id)) apply(in);
        }
    }

    private Group build(Node n) {
        Group g = new Group();
        Visual v = switch (n) {
            case Node.Box b -> boxVisual(b, g);
            case Node.Para p -> new ParaVisual(p, g);
            case Node.Text t -> new TextVisual(t, g);
            case Node.Line l -> lineVisual(l, g);
            case Node.Image i -> imageVisual(i, g);
        };
        visuals.put(n.id(), v);
        g.setVisible(!n.hidden());
        for (Node c : n.children()) v.host().getChildren().add(build(c));
        return g;
    }

    private Visual boxVisual(Node.Box b, Group g) {
        Rectangle r = new Rectangle();
        r.setArcWidth(2.0 * b.radius());
        r.setArcHeight(2.0 * b.radius());
        r.setStrokeType(StrokeType.INSIDE);
        g.getChildren().add(r);
        Visual v = new Visual(g) {
            @Override void place(Bounds bb) {
                r.setX(bb.x()); r.setY(bb.y()); r.setWidth(bb.w()); r.setHeight(bb.h());
            }
            @Override void restyle() {
                Style s = alt ? b.alt() : null;
                String fill = s != null && s.fill() != null ? s.fill() : b.fill();
                String stroke = s != null && s.stroke() != null ? s.stroke() : b.stroke();
                r.setFill(fill == null ? Color.TRANSPARENT : paint(fill));
                r.setStroke(stroke == null ? null : paint(stroke));
                r.setStrokeWidth(stroke == null ? 0 : Math.max(1, b.strokeWidth()));
            }
        };
        v.restyle();
        return v;
    }

    private Visual lineVisual(Node.Line l, Group g) {
        Rectangle r = new Rectangle();
        r.setFill(paint(l.color()));
        g.getChildren().add(r);
        return new Visual(g) {
            @Override void place(Bounds b) {
                r.setX(b.x()); r.setY(b.y()); r.setWidth(Math.max(1, b.w())); r.setHeight(Math.max(1, b.h()));
            }
        };
    }

    private Visual imageVisual(Node.Image i, Group g) {
        Image img = images.computeIfAbsent(i.data(), d -> new Image(new ByteArrayInputStream(Base64.getDecoder().decode(d))));
        ImageView iv = new ImageView(img);
        iv.setSmooth(true);
        g.getChildren().add(iv);
        return new Visual(g) {
            @Override void place(Bounds b) {
                iv.setX(b.x()); iv.setY(b.y()); iv.setFitWidth(b.w()); iv.setFitHeight(b.h());
            }
        };
    }

    /** One line of text, fitted to its recorded ink box. */
    private final class TextVisual extends Visual {
        final Node.Text t;
        final Text text = new Text();
        final Font font;
        /** Horizontal scale that matches the recorded line width. */
        final double sx;
        /** Distance from the top of the ink to the baseline. */
        final double ascent;
        private final double ox;
        private final Scale widthFit;

        TextVisual(Node.Text t, Group g) {
            super(g);
            this.t = t;
            text.setText(t.text());
            text.setBoundsType(TextBoundsType.VISUAL);
            text.setFontSmoothingType(FontSmoothingType.GRAY);
            Bounds src = t.bounds();
            font = fitFont(text, t, src);
            text.setFont(font);
            // offset from the text origin to its ink box at the fitted size
            text.setX(0);
            text.setY(0);
            var ink = text.getLayoutBounds();
            ox = -ink.getMinX();
            ascent = -ink.getMinY();
            // match the recorded line width; fonts differ between capture and render machines
            sx = ink.getWidth() > 0 && src.w() > 0 ? clamp(src.w() / ink.getWidth(), 0.8, 1.25) : 1;
            widthFit = new Scale(sx, 1);
            text.getTransforms().add(widthFit);
            g.getChildren().add(text);
            if (selection != null) selection.register(t.id(), text, g);
            restyle();
        }

        @Override void place(Bounds b) {
            text.setX(b.x() + ox);
            text.setY(b.y() + ascent);
            widthFit.setPivotX(b.x());
        }

        @Override void restyle() {
            text.setFill(paint(color()));
        }

        String color() {
            return alt && t.alt() != null && t.alt().color() != null ? t.alt().color() : t.color();
        }
    }

    /**
     * A paragraph. At its source width the child lines show as they are; at any other width they hide
     * and the words are rewrapped into a group of their own, which is rebuilt only when the width
     * changes.
     */
    private final class ParaVisual extends Visual {
        final Node.Para p;
        final Group lines = new Group();
        final Group flow = new Group();
        private List<TextVisual> runs;
        private List<Reflow.Word> words;
        /** Baseline pitch, the first baseline below the top, and the extent below the last baseline. */
        private double leading, top, tail;
        private int builtWidth = -1;

        ParaVisual(Node.Para p, Group g) {
            super(g);
            this.p = p;
            flow.setVisible(false);
            g.getChildren().addAll(lines, flow);
            if (selection != null) selection.reserve(p.id());
        }

        @Override Group host() { return lines; }

        /** Measures the runs; their visuals are built after this one, so this waits until first use. */
        private void prepare() {
            if (runs != null) return;
            runs = p.children().stream().map(c -> (TextVisual) visuals.get(c.id())).toList();
            Map<Font, Double> spaces = new java.util.HashMap<>();
            words = Reflow.words(p, new Reflow.Metrics() {
                @Override public double width(int run, String s) {
                    return advance(runs.get(run).font, s) * runs.get(run).sx;
                }

                @Override public double space(int run) {
                    Font f = runs.get(run).font;
                    return spaces.computeIfAbsent(f, k -> advance(k, "a a") - advance(k, "aa")) * runs.get(run).sx;
                }
            });
            // baselines of the source lines: runs on one line share a baseline
            List<Double> baselines = new ArrayList<>();
            double size = 0;
            for (TextVisual r : runs) {
                double base = r.t.bounds().y() + r.ascent;
                size = Math.max(size, r.font.getSize());
                if (baselines.isEmpty() || base - baselines.getLast() > 0.3 * r.font.getSize()) baselines.add(base);
            }
            if (baselines.isEmpty()) baselines.add((double) p.bounds().bottom());
            List<Double> pitches = new ArrayList<>();
            for (int i = 1; i < baselines.size(); i++) pitches.add(baselines.get(i) - baselines.get(i - 1));
            pitches.sort(null);
            leading = pitches.isEmpty() ? Math.round(1.3 * size) : pitches.get(pitches.size() / 2);
            top = baselines.getFirst() - p.bounds().y();
            tail = Math.max(0, p.bounds().bottom() - baselines.getLast());
        }

        int height(int width) {
            prepare();
            int n = Math.max(1, Reflow.lines(words, width).size());
            return (int) Math.ceil(top + (n - 1) * leading + tail);
        }

        @Override void place(Bounds b) {
            boolean reflow = b.w() != p.bounds().w();
            lines.setVisible(!reflow);
            flow.setVisible(reflow);
            if (!reflow) return;
            prepare();
            if (b.w() != builtWidth) rebuild(b.w());
            flow.setTranslateX(b.x());
            flow.setTranslateY(b.y());
        }

        /** Lays the words out at {@code width}, relative to the paragraph's top left corner. */
        private void rebuild(int width) {
            builtWidth = width;
            flow.getChildren().clear();
            List<Text> texts = new ArrayList<>();
            List<Reflow.Line> ls = Reflow.lines(words, width);
            for (int k = 0; k < ls.size(); k++) {
                Reflow.Line line = ls.get(k);
                double baseline = top + k * leading;
                int nw = line.words().size();
                boolean justify = p.align() == Node.Para.Align.JUSTIFY && k < ls.size() - 1 && nw > 1;
                double extra = justify ? (width - line.width()) / (nw - 1) : 0;
                double x = switch (p.align()) {
                    case LEFT, JUSTIFY -> 0;
                    case CENTER -> (width - line.width()) / 2;
                    case RIGHT -> width - line.width();
                };
                // consecutive words in one run share a Text; justified words are placed one by one
                StringBuilder seg = new StringBuilder();
                int segRun = -1;
                double segX = 0;
                for (int wi = 0; wi < nw; wi++) {
                    Reflow.Word word = line.words().get(wi);
                    if (wi > 0) x += word.space() + extra;
                    for (int pi = 0; pi < word.pieces().size(); pi++) {
                        Reflow.Piece piece = word.pieces().get(pi);
                        if (piece.run() == segRun && !justify) {
                            if (pi == 0) seg.append(' ');
                        } else {
                            if (segRun >= 0) texts.add(segment(seg.toString(), runs.get(segRun), segX, baseline));
                            seg.setLength(0);
                            segRun = piece.run();
                            segX = x;
                        }
                        seg.append(piece.text());
                        x += piece.width();
                    }
                }
                if (segRun >= 0) texts.add(segment(seg.toString(), runs.get(segRun), segX, baseline));
            }
            flow.getChildren().addAll(texts);
            if (selection != null) selection.replace(p.id(), texts, flow);
        }

        private Text segment(String s, TextVisual run, double x, double baseline) {
            Text t = new Text(x, baseline, s);
            t.setFont(run.font);
            t.setFontSmoothingType(FontSmoothingType.GRAY);
            t.setFill(paint(run.color()));
            t.getTransforms().add(new Scale(run.sx, 1, x, 0));
            // rewrapped words keep their line's links and other clicks
            if (selection != null) {
                for (Interaction in : doc.interactions()) {
                    if (Interaction.CLICK.equals(in.trigger()) && in.on().equals(run.t.id())) clickable(t, in);
                }
            }
            return t;
        }
    }

    /** Advance width of {@code s} in {@code font}. */
    private static double advance(Font font, String s) {
        Text m = new Text(s);
        m.setFont(font);
        return m.getLayoutBounds().getWidth();
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /**
     * Picks a font size whose ink height matches the recorded bounds. Width is matched afterwards with
     * a horizontal scale, so only a grossly too-wide line shrinks the font itself.
     */
    private Font fitFont(Text probe, Node.Text t, Bounds b) {
        FontWeight weight = t.bold() ? FontWeight.BOLD : FontWeight.NORMAL;
        double base = t.size() > 0 ? t.size() : Math.max(8, b.h());
        probe.setFont(Font.font(fontFamily, weight, base));
        var ink = probe.getLayoutBounds();
        double size = base;
        if (ink.getHeight() > 0 && b.h() > 0) size = base * b.h() / ink.getHeight();
        probe.setFont(Font.font(fontFamily, weight, size));
        ink = probe.getLayoutBounds();
        if (b.w() > 0 && ink.getWidth() > b.w() * 1.25) size *= b.w() * 1.25 / ink.getWidth();
        size = Math.max(base * 0.6, Math.min(base * 1.6, size));
        return Font.font(fontFamily, weight, size);
    }

    private void wireInteractions() {
        for (Interaction in : doc.interactions()) {
            if (!Interaction.CLICK.equals(in.trigger())) continue;
            clickable(visuals.get(in.on()).group, in);
        }
    }

    /** Makes a node fire an interaction when clicked, with a hand cursor, and the URL on hover for links. */
    private void clickable(javafx.scene.Node n, Interaction in) {
        n.setCursor(Cursor.HAND);
        handCursor(n);
        if (in.isLink()) javafx.scene.control.Tooltip.install(n, new javafx.scene.control.Tooltip(in.target()));
        n.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_CLICKED, e -> {
            if (e.isStillSincePress()) {
                apply(in);
                e.consume();
            }
        });
    }

    /** Selectable text sets its own text cursor; inside something clickable it shows the hand instead. */
    private static void handCursor(javafx.scene.Node n) {
        if (n instanceof Text) n.setCursor(Cursor.HAND);
        if (n instanceof javafx.scene.Parent p) p.getChildrenUnmodifiable().forEach(FxScene::handCursor);
    }

    private void apply(Interaction in) {
        if (in.isLink()) {
            linkHandler.accept(in.target());
            return;
        }
        Visual target = visuals.get(in.resolvedTarget());
        switch (in.action()) {
            case "toggle" -> target.group.setVisible(!target.group.isVisible());
            case "show" -> target.group.setVisible(true);
            case "hide" -> target.group.setVisible(false);
            case "toggleStyle" -> target.toggleStyle();
            default -> throw new IllegalArgumentException("unknown action: " + in.action());
        }
    }

    private Paint paint(String ref) {
        int rgb = doc.color(ref).orElseThrow(() -> new IllegalArgumentException("missing color"));
        return Color.rgb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
    }

    /** Ids of all text nodes in document order. */
    public List<String> textIds() {
        List<String> out = new ArrayList<>();
        doc.index().forEach((id, n) -> { if (n instanceof Node.Text) out.add(id); });
        return out;
    }

    private abstract static class Visual {
        final Group group;
        /** True while the node shows its {@code alt} style. */
        boolean alt;
        Visual(Group group) { this.group = group; }
        abstract void place(Bounds b);
        /** Where the visuals of the node's children go. */
        Group host() { return group; }
        void restyle() { }
        final void toggleStyle() { alt = !alt; restyle(); }
    }
}
