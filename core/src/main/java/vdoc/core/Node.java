package vdoc.core;

import java.util.List;

/** A visual primitive. Bounds are absolute, in source-image pixels. */
public sealed interface Node {

    String id();
    Bounds bounds();
    /** Null means {@link Anchor#DEFAULT}. */
    Anchor anchor();
    boolean hidden();

    default List<Node> children() { return List.of(); }

    /** Filled / stroked rectangle that may contain other nodes. */
    record Box(String id, Bounds bounds, Anchor anchor, boolean hidden,
               String fill, String stroke, int strokeWidth, int radius, Style alt,
               List<Node> children) implements Node {
        public Box {
            children = children == null ? List.of() : List.copyOf(children);
            // a stroke is at least 1px wide; without a stroke the width is meaningless
            strokeWidth = stroke == null ? 0 : Math.max(1, strokeWidth);
        }
    }

    /** A single line of text. {@code size} is the font size in pixels. */
    record Text(String id, Bounds bounds, Anchor anchor, boolean hidden,
                String text, int size, boolean bold, String color, Style alt) implements Node {
        public Text {
            if (text == null) throw new IllegalArgumentException("text node without text");
        }
    }

    /**
     * A paragraph: text lines that rewrap together when the paragraph's width changes. The children are
     * the lines (or runs of differently styled text within lines) as laid out at the source width, in
     * reading order, so at that width it renders exactly like plain text nodes.
     */
    record Para(String id, Bounds bounds, Anchor anchor, boolean hidden, Align align, List<Node> children) implements Node {
        public enum Align {
            LEFT, CENTER, RIGHT, JUSTIFY;

            public String encode() { return name().toLowerCase(java.util.Locale.ROOT); }

            public static Align parse(String s) { return valueOf(s.toUpperCase(java.util.Locale.ROOT)); }
        }

        public Para {
            align = align == null ? Align.LEFT : align;
            children = children == null ? List.of() : List.copyOf(children);
            for (Node c : children) {
                if (!(c instanceof Text)) throw new IllegalArgumentException("a para holds only text nodes");
            }
        }

        /** The children, typed. */
        public List<Text> runs() {
            return children.stream().map(Text.class::cast).toList();
        }
    }

    /** A horizontal or vertical rule; orientation follows from the bounds' aspect ratio. */
    record Line(String id, Bounds bounds, Anchor anchor, boolean hidden, String color) implements Node {}

    /** Raster fallback for regions that could not be vectorized. {@code data} is base64 PNG. */
    record Image(String id, Bounds bounds, Anchor anchor, boolean hidden, String data) implements Node {}
}
