package vdoc.interpreter;

import vdoc.core.Bounds;
import vdoc.core.Rgb;

/** Estimates color, font size and weight of a text line from its pixels. */
final class TextStyler {
    private TextStyler() {}

    record TextStyle(int color, int background, int size, boolean bold) {}

    private static final String ASCENDERS = "bdfhklt";
    private static final String DESCENDERS = "gjpqy";

    static TextStyle style(Raster r, Bounds b, String text) {
        Bounds c = r.clip(b);
        int bg = r.ringMode(c);
        double maxD = 0;
        for (int y = c.y(); y < c.bottom(); y++)
            for (int x = c.x(); x < c.right(); x++) maxD = Math.max(maxD, Rgb.distance(r.get(x, y), bg));

        long sr = 0, sg = 0, sb = 0;
        int n = 0;
        boolean[] ink = new boolean[c.w() * c.h()];
        for (int y = c.y(); y < c.bottom(); y++) {
            for (int x = c.x(); x < c.right(); x++) {
                int px = r.get(x, y);
                double d = Rgb.distance(px, bg);
                if (d >= 0.5 * maxD) ink[(y - c.y()) * c.w() + (x - c.x())] = true;
                if (d >= 0.9 * maxD && maxD > 0) {
                    sr += Rgb.r(px); sg += Rgb.g(px); sb += Rgb.b(px); n++;
                }
            }
        }
        int color = n == 0 ? (Rgb.luma(bg) > 128 ? 0x000000 : 0xFFFFFF)
            : Rgb.of(Math.round((float) sr / n), Math.round((float) sg / n), Math.round((float) sb / n));
        int size = fontSize(c.h(), text);
        boolean bold = strokeWidth(ink, c.w(), c.h()) / size >= 0.17;
        return new TextStyle(color, bg, size, bold);
    }

    /**
     * Font size from ink height, using typical sans-serif proportions: ascender/cap height ≈ 0.73em,
     * x-height ≈ 0.53em, descender ≈ 0.21em. Pure arithmetic, so it does not depend on installed fonts.
     */
    static int fontSize(int inkHeight, String text) {
        boolean tall = false, desc = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isUpperCase(ch) || Character.isDigit(ch) || ASCENDERS.indexOf(ch) >= 0
                || "!?/\\|()[]{}'\"#$%&@".indexOf(ch) >= 0) tall = true;
            if (DESCENDERS.indexOf(ch) >= 0 || ",;()[]{}|".indexOf(ch) >= 0) desc = true;
        }
        double em = (tall ? 0.73 : 0.53) + (desc ? 0.21 : 0.0);
        return Math.max(4, (int) Math.round(inkHeight / em));
    }

    /** Mean horizontal run length of ink pixels, a proxy for stroke width. */
    static double strokeWidth(boolean[] ink, int w, int h) {
        long runs = 0, total = 0;
        for (int y = 0; y < h; y++) {
            int run = 0;
            for (int x = 0; x <= w; x++) {
                boolean on = x < w && ink[y * w + x];
                if (on) run++;
                else if (run > 0) { runs++; total += run; run = 0; }
            }
        }
        return runs == 0 ? 0 : (double) total / runs;
    }
}
