package vdoc.core;

import java.util.Locale;

/**
 * How a node follows its parent when the viewport is resized. Written as {@code <horizontal>,<vertical>},
 * e.g. {@code stretch,top}; the vertical part defaults to {@code top}.
 */
public record Anchor(H h, V v) {

    public enum H { LEFT, RIGHT, CENTER, STRETCH }
    public enum V { TOP, BOTTOM, CENTER, STRETCH }

    public static final Anchor DEFAULT = new Anchor(H.LEFT, V.TOP);

    /** Shortest form: the vertical part is left out when it is {@code top}. */
    public String encode() {
        String hs = h.name().toLowerCase(Locale.ROOT);
        return v == V.TOP ? hs : hs + "," + v.name().toLowerCase(Locale.ROOT);
    }

    /** Parses {@code h}, {@code h,v} (a space also separates, for convenience in code). */
    public static Anchor parse(String s) {
        String[] p = s.trim().split("[,\\s]+");
        if (p.length == 0 || p.length > 2 || p[0].isEmpty()) throw new IllegalArgumentException("bad anchor: " + s);
        H h = H.valueOf(p[0].toUpperCase(Locale.ROOT));
        V v = p.length > 1 ? V.valueOf(p[1].toUpperCase(Locale.ROOT)) : V.TOP;
        return new Anchor(h, v);
    }

    public static Anchor orDefault(Anchor a) { return a == null ? DEFAULT : a; }
}
