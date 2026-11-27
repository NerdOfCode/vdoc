package vdoc.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolves node bounds for a viewport size different from the source image, using each node's
 * {@link Anchor} relative to its parent. Pure arithmetic and toolkit independent.
 */
public final class LayoutEngine {
    private LayoutEngine() {}

    /** Returns resolved bounds for every node, keyed by id, in document order. */
    public static Map<String, Bounds> resolve(VDocument doc, int viewportW, int viewportH) {
        Map<String, Bounds> out = new LinkedHashMap<>();
        Node.Box root = doc.root();
        Bounds rootResolved = new Bounds(0, 0, Math.max(0, viewportW), Math.max(0, viewportH));
        out.put(root.id(), rootResolved);
        for (Node c : root.children()) walk(c, root.bounds(), rootResolved, out);
        return out;
    }

    private static void walk(Node n, Bounds parentSrc, Bounds parentDst, Map<String, Bounds> out) {
        Bounds dst = place(n.bounds(), Anchor.orDefault(n.anchor()), parentSrc, parentDst);
        out.put(n.id(), dst);
        for (Node c : n.children()) walk(c, n.bounds(), dst, out);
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
