package vdoc.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/**
 * How a node follows its parent when the viewport is resized. Serialized compactly as
 * {@code "<horizontal> <vertical>"}, e.g. {@code "stretch top"}.
 */
public record Anchor(H h, V v) {

    public enum H { LEFT, RIGHT, CENTER, STRETCH }
    public enum V { TOP, BOTTOM, CENTER, STRETCH }

    public static final Anchor DEFAULT = new Anchor(H.LEFT, V.TOP);

    @JsonValue
    public String encode() {
        return h.name().toLowerCase(Locale.ROOT) + " " + v.name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static Anchor parse(String s) {
        String[] p = s.trim().split("\\s+");
        H h = H.valueOf(p[0].toUpperCase(Locale.ROOT));
        V v = p.length > 1 ? V.valueOf(p[1].toUpperCase(Locale.ROOT)) : V.TOP;
        return new Anchor(h, v);
    }

    public static Anchor orDefault(Anchor a) { return a == null ? DEFAULT : a; }
}
