package vdoc.interpreter;

import java.util.ArrayList;
import java.util.List;
import vdoc.core.Bounds;
import vdoc.core.Rgb;

/**
 * Splits a raster into connected regions of near-constant color. Regions are grown by 8-connected flood
 * fill from a seed pixel; a pixel joins when every channel is within {@code tolerance} of the seed, so
 * anti-aliased ramps cannot chain two different colors together. Labels are assigned in scan order, so the
 * result is deterministic.
 */
final class Segmenter {

    /** A connected region. {@code color} is the mean color. */
    record Region(int label, Bounds bounds, int count, int color) {}

    record Result(int[] labels, List<Region> regions) {}

    private Segmenter() {}

    static Result segment(Raster r, int tolerance) {
        int w = r.w, h = r.h, n = w * h;
        int[] px = r.px;
        int[] labels = new int[n];
        java.util.Arrays.fill(labels, -1);
        int[] stack = new int[n];
        List<Region> regions = new ArrayList<>();
        for (int start = 0; start < n; start++) {
            if (labels[start] >= 0) continue;
            int label = regions.size();
            int seed = px[start];
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1, count = 0;
            long sr = 0, sg = 0, sb = 0;
            int sp = 0;
            stack[sp++] = start;
            labels[start] = label;
            while (sp > 0) {
                int i = stack[--sp];
                int x = i % w, y = i / w, c = px[i];
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                count++;
                sr += Rgb.r(c); sg += Rgb.g(c); sb += Rgb.b(c);
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        if ((dx == 0 && dy == 0) || nx < 0 || nx >= w) continue;
                        int j = ny * w + nx;
                        if (labels[j] < 0 && close(px[j], seed, tolerance)) {
                            labels[j] = label;
                            stack[sp++] = j;
                        }
                    }
                }
            }
            int color = Rgb.of(Math.round((float) sr / count), Math.round((float) sg / count), Math.round((float) sb / count));
            regions.add(new Region(label, new Bounds(minX, minY, maxX - minX + 1, maxY - minY + 1), count, color));
        }
        return new Result(labels, regions);
    }

    static boolean close(int a, int b, int tol) {
        return Math.abs(Rgb.r(a) - Rgb.r(b)) <= tol
            && Math.abs(Rgb.g(a) - Rgb.g(b)) <= tol
            && Math.abs(Rgb.b(a) - Rgb.b(b)) <= tol;
    }

}
