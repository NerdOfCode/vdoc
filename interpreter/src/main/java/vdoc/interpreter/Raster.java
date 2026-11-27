package vdoc.interpreter;

import java.awt.image.BufferedImage;
import vdoc.core.Bounds;
import vdoc.core.Rgb;

/** Mutable packed-RGB pixel buffer. */
final class Raster {
    final int w, h;
    final int[] px;

    Raster(int w, int h, int[] px) {
        if (px.length != w * h) throw new IllegalArgumentException("pixel count mismatch");
        this.w = w; this.h = h; this.px = px;
    }

    static Raster of(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] p = img.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < p.length; i++) {
            int a = p[i] >>> 24;
            if (a == 255) { p[i] &= 0xFFFFFF; continue; }
            // composite translucent pixels onto white, deterministically
            int r = (Rgb.r(p[i]) * a + 255 * (255 - a)) / 255;
            int g = (Rgb.g(p[i]) * a + 255 * (255 - a)) / 255;
            int b = (Rgb.b(p[i]) * a + 255 * (255 - a)) / 255;
            p[i] = Rgb.of(r, g, b);
        }
        return new Raster(w, h, p);
    }

    Raster copy() { return new Raster(w, h, px.clone()); }

    int get(int x, int y) { return px[y * w + x]; }

    BufferedImage toImage() {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, px, 0, w);
        return img;
    }

    BufferedImage crop(Bounds b) {
        BufferedImage img = new BufferedImage(b.w(), b.h(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < b.h(); y++)
            img.setRGB(0, y, b.w(), 1, px, (b.y() + y) * w + b.x(), w);
        return img;
    }

    Bounds clip(Bounds b) {
        int x0 = Math.max(0, b.x()), y0 = Math.max(0, b.y());
        int x1 = Math.min(w, b.right()), y1 = Math.min(h, b.bottom());
        return new Bounds(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
    }

    void fill(Bounds b, int rgb) {
        Bounds c = clip(b);
        for (int y = c.y(); y < c.bottom(); y++)
            java.util.Arrays.fill(px, y * w + c.x(), y * w + c.right(), rgb);
    }

    /** Most frequent color on the 1px ring just outside {@code b} (clipped to the image). */
    int ringMode(Bounds b) {
        Bounds r = clip(new Bounds(b.x() - 1, b.y() - 1, b.w() + 2, b.h() + 2));
        java.util.Map<Integer, Integer> counts = new java.util.TreeMap<>();
        for (int x = r.x(); x < r.right(); x++) {
            counts.merge(get(x, r.y()), 1, Integer::sum);
            counts.merge(get(x, r.bottom() - 1), 1, Integer::sum);
        }
        for (int y = r.y() + 1; y < r.bottom() - 1; y++) {
            counts.merge(get(r.x(), y), 1, Integer::sum);
            counts.merge(get(r.right() - 1, y), 1, Integer::sum);
        }
        return mode(counts);
    }

    /** Most frequent color along the image border. */
    int borderMode() { return ringMode(new Bounds(1, 1, Math.max(0, w - 2), Math.max(0, h - 2))); }

    static int mode(java.util.Map<Integer, Integer> counts) {
        int best = 0xFFFFFF, n = -1;
        for (var e : counts.entrySet()) if (e.getValue() > n) { n = e.getValue(); best = e.getKey(); }
        return best;
    }
}
