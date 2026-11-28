package vdoc.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Infers resize anchors from geometry: how each node sits inside its parent. Wide shapes stretch,
 * things hugging the right edge stay right, centered or mid-floating things stay centered. Siblings
 * that share a row with small gaps (nav links, an icon and its label) get one anchor so they move
 * together. The root always stretches both ways.
 */
public final class Anchors {
    private Anchors() {}

    public static Node.Box infer(Node.Box root) {
        Node.Box inferred = (Node.Box) children(root);
        return (Node.Box) Nodes.withAnchor(inferred, new Anchor(Anchor.H.STRETCH, Anchor.V.STRETCH));
    }

    private static Node children(Node n) {
        if (!(n instanceof Node.Box parent) || parent.children().isEmpty()) return n;
        Bounds p = parent.bounds();
        List<Node> kids = parent.children();
        Anchor.H[] h = new Anchor.H[kids.size()];
        for (int i = 0; i < kids.size(); i++) {
            Node c = kids.get(i);
            boolean canStretch = !(c instanceof Node.Text) && !(c instanceof Node.Image);
            h[i] = horizontal(c.bounds(), p, canStretch);
        }
        int[] group = new int[kids.size()];
        for (int i = 0; i < group.length; i++) group[i] = i;
        for (int i = 0; i < kids.size(); i++) {
            for (int j = i + 1; j < kids.size(); j++) {
                if (h[i] == Anchor.H.STRETCH || h[j] == Anchor.H.STRETCH) continue;
                Bounds a = kids.get(i).bounds(), b = kids.get(j).bounds();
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
            unions.merge(r, kids.get(i).bounds(), Bounds::union);
            sizes.merge(r, 1, Integer::sum);
        }
        List<Node> out = new ArrayList<>();
        for (int i = 0; i < kids.size(); i++) {
            int r = root(group, i);
            Anchor.H hi = sizes.get(r) > 1 ? horizontal(unions.get(r), p, false) : h[i];
            Anchor a = new Anchor(hi, Anchor.V.TOP);
            Node c = Nodes.withAnchor(kids.get(i), a.equals(Anchor.DEFAULT) ? null : a);
            out.add(children(c));
        }
        return Nodes.withChildren(parent, out);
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
}
