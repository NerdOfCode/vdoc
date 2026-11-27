package vdoc.renderer;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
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
import vdoc.core.Style;
import vdoc.core.VDocument;

/**
 * Builds a JavaFX node graph from a {@link VDocument}. Each document node becomes a {@link Group}, so
 * hiding a node hides its subtree. All coordinates are absolute and are recomputed by
 * {@link #layout(double, double)} through {@link LayoutEngine}.
 */
public final class FxScene {

    /** Font family used for text; "System" maps to the platform UI font. */
    public static final String DEFAULT_FONT = "System";

    private final VDocument doc;
    private final Pane canvas = new Pane();
    private final Map<String, Visual> visuals = new LinkedHashMap<>();
    private final TextSelection selection;
    private final String fontFamily;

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

    /** Repositions every node for the given viewport size. */
    public void layout(double width, double height) {
        int w = (int) Math.round(width), h = (int) Math.round(height);
        Map<String, Bounds> resolved = LayoutEngine.resolve(doc, w, h);
        resolved.forEach((id, b) -> visuals.get(id).place(b));
        canvas.setPrefSize(w, h);
        canvas.setClip(new Rectangle(0, 0, w, h));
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
            case Node.Text t -> textVisual(t, g);
            case Node.Line l -> lineVisual(l, g);
            case Node.Image i -> imageVisual(i, g);
        };
        visuals.put(n.id(), v);
        g.setVisible(!n.hidden());
        for (Node c : n.children()) g.getChildren().add(build(c));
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
        Image img = new Image(new ByteArrayInputStream(Base64.getDecoder().decode(i.data())));
        ImageView iv = new ImageView(img);
        iv.setSmooth(true);
        g.getChildren().add(iv);
        return new Visual(g) {
            @Override void place(Bounds b) {
                iv.setX(b.x()); iv.setY(b.y()); iv.setFitWidth(b.w()); iv.setFitHeight(b.h());
            }
        };
    }

    private Visual textVisual(Node.Text t, Group g) {
        Text text = new Text(t.text());
        text.setBoundsType(TextBoundsType.VISUAL);
        text.setFontSmoothingType(FontSmoothingType.GRAY);
        Bounds src = t.bounds();
        text.setFont(fitFont(text, t, src));
        // offset from the text origin to its ink box at the fitted size
        text.setX(0);
        text.setY(0);
        var ink = text.getLayoutBounds();
        double ox = -ink.getMinX(), oy = -ink.getMinY();
        // match the recorded line width; fonts differ between capture and render machines
        double sx = ink.getWidth() > 0 && src.w() > 0 ? clamp(src.w() / ink.getWidth(), 0.8, 1.25) : 1;
        Scale widthFit = new Scale(sx, 1);
        text.getTransforms().add(widthFit);
        g.getChildren().add(text);
        if (selection != null) selection.register(t.id(), text, g);
        Visual v = new Visual(g) {
            @Override void place(Bounds b) {
                text.setX(b.x() + ox);
                text.setY(b.y() + oy);
                widthFit.setPivotX(b.x());
            }
            @Override void restyle() {
                String c = alt && t.alt() != null && t.alt().color() != null ? t.alt().color() : t.color();
                text.setFill(paint(c));
            }
        };
        v.restyle();
        return v;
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
            Group g = visuals.get(in.on()).group;
            g.setCursor(Cursor.HAND);
            g.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_CLICKED, e -> {
                if (e.isStillSincePress()) {
                    apply(in);
                    e.consume();
                }
            });
        }
    }

    private void apply(Interaction in) {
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
        void restyle() { }
        final void toggleStyle() { alt = !alt; restyle(); }
    }
}
