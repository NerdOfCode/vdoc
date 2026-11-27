package vdoc.core;

import java.util.Locale;

/** Helpers for packed 0xRRGGBB colors and their {@code #RRGGBB} form. */
public final class Rgb {
    private Rgb() {}

    public static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    public static int parse(String hex) {
        String s = hex.startsWith("#") ? hex.substring(1) : hex;
        if (s.length() != 6) throw new IllegalArgumentException("expected #RRGGBB: " + hex);
        return Integer.parseInt(s, 16);
    }

    public static int of(int r, int g, int b) {
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    public static int r(int rgb) { return (rgb >> 16) & 0xFF; }
    public static int g(int rgb) { return (rgb >> 8) & 0xFF; }
    public static int b(int rgb) { return rgb & 0xFF; }

    /** Euclidean RGB distance. */
    public static double distance(int a, int b) {
        int dr = r(a) - r(b), dg = g(a) - g(b), db = b(a) - b(b);
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    /** Rec. 601 luma, 0..255. */
    public static double luma(int rgb) {
        return 0.299 * r(rgb) + 0.587 * g(rgb) + 0.114 * b(rgb);
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
}
