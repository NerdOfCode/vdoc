package vdoc.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves node bounds for a viewport size different from the source image, using each node's
 * {@link Anchor} relative to its parent. Pure arithmetic and toolkit independent.
 *
 * <p>Paragraphs make heights content dependent: a {@link Node.Para} at a new width is as tall as its
 * rewrapped text, which only the renderer can {@link Measure measure}. When a node ends up taller or
 * shorter than it was placed, the siblings below it (top-anchored, overlapping it horizontally) move
 * with the lowest edge above them, and its parent grows or shrinks with it, the way block layout flows.
 */
public final class LayoutEngine {
    private LayoutEngine() {}

    /** Height of a paragraph rewrapped to {@code width}. */
    @FunctionalInterface
    public interface Measure {
        int height(Node.Para para, int width);
    }

    /**
     * @param bounds resolved bounds of every node, keyed by id, in document order
     * @param contentHeight height of the laid-out content, which can differ from the source height
     *     once paragraphs have rewrapped
     */
    public record Layout(Map<String, Bounds> bounds, int contentHeight) {}

    /** Siblings whose top is at most this far above a node's bottom still count as below it. */
    private static final int BELOW_TOLERANCE = 2;

    /** Resolved bounds without paragraph measurement: paragraphs keep their source height. */
    public static Map<String, Bounds> resolve(VDocument doc, int viewportW, int viewportH) {
        return layout(doc, viewportW, viewportH, null).bounds();
    }

    public static Map<String, Bounds> resolve(VDocument doc, int viewportW, int viewportH, Measure measure) {
        return layout(doc, viewportW, viewportH, measure).bounds();
    }

    /**
     * Lays out the document in a viewport. The root fills the viewport; if rewrapped paragraphs make the
     * content reach below the source height, the root grows to hold it. Space below the content in the
     * source (a page shorter than the window it was captured in) absorbs growth first, as a browser's
     * page is as tall as the window or its content, whichever is more.
     */
    public static Layout layout(VDocument doc, int viewportW, int viewportH, Measure measure) {
        Map<String, Bounds> out = new LinkedHashMap<>();
        Node.Box root = doc.root();
        reserve(root, out);
        Bounds viewport = new Bounds(0, 0, Math.max(0, viewportW), Math.max(0, viewportH));
        int[] bottoms = children(root, viewport, measure, out);
        int srcH = root.bounds().h();
        int content = bottoms == null ? srcH : Math.max(srcH, bottoms[1] - viewport.y());
        out.put(root.id(), content <= srcH ? viewport : new Bounds(0, 0, viewport.w(), Math.max(viewport.h(), content)));
        return new Layout(out, content);
    }

    /** Fixes the map's iteration order to document order before nodes are resolved out of order. */
    private static void reserve(Node n, Map<String, Bounds> out) {
        out.put(n.id(), null);
        for (Node c : n.children()) reserve(c, out);
    }

    /** Resolves a node already placed in its parent, then its subtree; returns its final bounds. */
    private static Bounds resolve(Node n, Bounds placed, Measure measure, Map<String, Bounds> out) {
        Bounds b = placed;
        if (n instanceof Node.Para p && measure != null && b.w() != p.bounds().w()) {
            b = new Bounds(b.x(), b.y(), b.w(), Math.max(1, measure.height(p, b.w())));
        }
        int[] bottoms = children(n, b, measure, out);
        int grow = bottoms == null ? 0 : bottoms[1] - bottoms[0];
        // a para's height comes from measuring it as a whole; its lines don't push each other
        if (grow != 0 && !(n instanceof Node.Para)) b = new Bounds(b.x(), b.y(), b.w(), Math.max(0, b.h() + grow));
        out.put(n.id(), b);
        return b;
    }

    /**
     * Places the children of {@code n} inside its resolved bounds, top to bottom, shifting each
     * top-anchored child by the change of the siblings above it. Returns the lowest child edge as
     * placed by the anchors alone and after flowing, or null without children. A box grows by the
     * difference, so it only grows when its content actually reaches further down.
     */
    private static int[] children(Node n, Bounds dst, Measure measure, Map<String, Bounds> out) {
        List<Node> kids = n.children();
        if (kids.isEmpty()) return null;
        Bounds src = n.bounds();
        boolean flow = !(n instanceof Node.Para);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < kids.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> kids.get(i).bounds().y()));

        int[] placedBottoms = new int[kids.size()], finalBottoms = new int[kids.size()];
        List<Integer> done = new ArrayList<>();
        int placedBottom = Integer.MIN_VALUE, finalBottom = Integer.MIN_VALUE;
        for (int i : order) {
            Node c = kids.get(i);
            Anchor a = Anchor.orDefault(c.anchor());
            Bounds placed = place(c.bounds(), a, src, dst);
            int shift = 0;
            if (flow && a.v() == Anchor.V.TOP) {
                // follow the lowest edge above: how far it moved is how far this one moves
                int above = Integer.MIN_VALUE, aboveNow = Integer.MIN_VALUE;
                for (int j : done) {
                    if (isAbove(kids.get(j).bounds(), c.bounds())) {
                        above = Math.max(above, placedBottoms[j]);
                        aboveNow = Math.max(aboveNow, finalBottoms[j]);
                    }
                }
                if (above != Integer.MIN_VALUE) shift = aboveNow - above;
            }
            Bounds b = resolve(c, placed.translate(0, shift), measure, out);
            placedBottoms[i] = placed.bottom();
            finalBottoms[i] = b.bottom();
            placedBottom = Math.max(placedBottom, placed.bottom());
            finalBottom = Math.max(finalBottom, b.bottom());
            done.add(i);
        }
        return new int[]{placedBottom, finalBottom};
    }

    /** True if {@code a} ends above {@code b} starts and they share some horizontal extent. */
    private static boolean isAbove(Bounds a, Bounds b) {
        return a.bottom() <= b.y() + BELOW_TOLERANCE && a.x() < b.right() && b.x() < a.right();
    }

    static Bounds place(Bounds c, Anchor a, Bounds ps, Bounds pd) {
        int[] hx = axis(c.x(), c.w(), ps.x(), ps.w(), pd.x(), pd.w(), switch (a.h()) {
            case LEFT -> Mode.START; case RIGHT -> Mode.END; case CENTER -> Mode.CENTER; case STRETCH -> Mode.STRETCH;
        });
        int[] vy = axis(c.y(), c.h(), ps.y(), ps.h(), pd.y(), pd.h(), switch (a.v()) {
            case TOP -> Mode.START; case BOTTOM -> Mode.END; case CENTER -> Mode.CENTER; case STRETCH -> Mode.STRETCH;
        });
        return new Bounds(hx[0], vy[0], hx[1], vy[1]);
    }

    private enum Mode { START, END, CENTER, STRETCH }

    /** One-dimensional placement; returns {position, size}. */
    private static int[] axis(int c, int cs, int p, int ps, int pd, int pds, Mode m) {
        int lead = c - p;
        int trail = (p + ps) - (c + cs);
        return switch (m) {
            case START -> new int[]{pd + lead, cs};
            case END -> new int[]{pd + pds - trail - cs, cs};
            case CENTER -> {
                // keep the child's offset from the parent's center
                double off = (c + cs / 2.0) - (p + ps / 2.0);
                yield new int[]{(int) Math.round(pd + pds / 2.0 + off - cs / 2.0), cs};
            }
            case STRETCH -> new int[]{pd + lead, Math.max(0, pds - lead - trail)};
        };
    }
}
