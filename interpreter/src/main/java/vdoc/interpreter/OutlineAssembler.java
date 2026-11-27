package vdoc.interpreter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import vdoc.core.Bounds;
import vdoc.core.Rgb;

/**
 * Rebuilds rounded outlines that segmentation split into four separate rules (anti-aliased corners
 * break the 1px stroke apart). Four rules of matching color that frame a rectangle become one ring.
 */
final class OutlineAssembler {
    private OutlineAssembler() {}

    record Result(List<Shape.Ring> rings, List<Shape.Rule> rules) {}

    static Result assemble(List<Shape.Rule> input) {
        List<Shape.Rule> hs = new ArrayList<>(), vs = new ArrayList<>();
        for (Shape.Rule r : input) (r.bounds().w() >= r.bounds().h() ? hs : vs).add(r);
        Comparator<Shape.Rule> order = Comparator.comparingInt((Shape.Rule r) -> r.bounds().y())
            .thenComparingInt(r -> r.bounds().x());
        hs.sort(order);
        vs.sort(order);
        boolean[] usedH = new boolean[hs.size()], usedV = new boolean[vs.size()];
        List<Shape.Ring> rings = new ArrayList<>();

        for (int ti = 0; ti < hs.size(); ti++) {
            if (usedH[ti]) continue;
            Bounds top = hs.get(ti).bounds();
            int color = hs.get(ti).color();
            for (int bi = ti + 1; bi < hs.size(); bi++) {
                if (usedH[bi]) continue;
                Bounds bot = hs.get(bi).bounds();
                if (bot.y() <= top.bottom() + 2 || !sameSpan(top.x(), top.w(), bot.x(), bot.w())
                    || Rgb.distance(color, hs.get(bi).color()) > 24) continue;
                int li = findSide(vs, usedV, top, bot, color, true);
                int ri = findSide(vs, usedV, top, bot, color, false);
                if (li < 0 || ri < 0) continue;
                Bounds l = vs.get(li).bounds(), r = vs.get(ri).bounds();
                Bounds box = top.union(bot).union(l).union(r);
                int inset = Math.max(top.x() - box.x(), l.y() - box.y());
                int radius = inset == 0 ? 0 : Math.min(inset + 1, Math.min(box.w(), box.h()) / 2);
                int thickness = Math.max(1, Math.min(top.h(), l.w()));
                rings.add(new Shape.Ring(box, color, thickness, radius));
                usedH[ti] = usedH[bi] = usedV[li] = usedV[ri] = true;
                break;
            }
        }
        List<Shape.Rule> rest = new ArrayList<>();
        for (int i = 0; i < hs.size(); i++) if (!usedH[i]) rest.add(hs.get(i));
        for (int i = 0; i < vs.size(); i++) if (!usedV[i]) rest.add(vs.get(i));
        rest.sort(order);
        return new Result(rings, rest);
    }

    private static boolean sameSpan(int x1, int w1, int x2, int w2) {
        return Math.abs(x1 - x2) <= 2 && Math.abs(w1 - w2) <= 2;
    }

    /** Index of the vertical rule closing the left (or right) side of the frame, or -1. */
    private static int findSide(List<Shape.Rule> vs, boolean[] used, Bounds top, Bounds bot, int color, boolean left) {
        int height = bot.bottom() - top.y();
        for (int i = 0; i < vs.size(); i++) {
            if (used[i]) continue;
            Bounds v = vs.get(i).bounds();
            if (Rgb.distance(color, vs.get(i).color()) > 24) continue;
            if (v.y() < top.y() || v.bottom() > bot.bottom() || v.h() < 0.4 * height) continue;
            int gap = left ? top.x() - v.right() : v.x() - top.right();
            if (gap < -1 || gap > Math.max(2, height / 2)) continue;
            // the side should sit symmetrically between top and bottom
            int above = v.y() - top.y(), below = bot.bottom() - v.bottom();
            if (Math.abs(above - below) > 2) continue;
            return i;
        }
        return -1;
    }
}
