package vdoc.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the {@code .vdoc} text format. Output is byte-stable: fixed statement and attribute order,
 * two-space indentation, LF line endings, defaults left out.
 *
 * <pre>
 * vdoc 1
 * source 640x420 @2x sha256:ed98…
 * background #F1F3F4
 * color c0 #FFFFFF
 *
 * box n0 0,0 640x420 anchor=stretch,stretch fill=#F1F3F4 {
 *   text n1 20,18 80x16 size=14 bold color=c0 "Hello"
 *   image n2 300,10 24x24 ref=img0
 *   para n3 20,40 300x34 align=center {
 *     text n4 22,40 296x14 size=14 color=c0 "A paragraph that wrapped"
 *     text n5 101,60 138x14 size=14 color=c0 "onto two lines"
 *   }
 * }
 *
 * on click n1 toggle n2
 * on click n4 open "https://example.com/docs"
 *
 * data img0 iVBORw0KGgo…
 * </pre>
 */
public final class VDocWriter {
    private VDocWriter() {}

    public static String write(VDocument doc) {
        StringBuilder out = new StringBuilder();
        out.append("vdoc 1\n");
        VDocument.Source s = doc.source();
        out.append("source ").append(s.width()).append('x').append(s.height());
        if (s.scale() != null) out.append(" @").append(number(s.scale())).append('x');
        if (s.sha256() != null) out.append(" sha256:").append(s.sha256());
        out.append('\n');
        out.append("background ").append(doc.background()).append('\n');
        doc.palette().forEach((k, v) -> out.append("color ").append(k).append(' ').append(v).append('\n'));
        out.append('\n');

        // identical images share one data entry
        Map<String, String> refs = new LinkedHashMap<>();
        node(out, doc.root(), 0, refs);

        if (!doc.interactions().isEmpty()) {
            out.append('\n');
            for (Interaction in : doc.interactions()) {
                out.append("on ").append(in.trigger()).append(' ').append(in.on()).append(' ').append(in.action());
                if (in.target() != null) out.append(' ').append(in.isLink() ? quote(in.target()) : in.target());
                out.append('\n');
            }
        }
        if (!refs.isEmpty()) {
            out.append('\n');
            refs.forEach((data, ref) -> out.append("data ").append(ref).append(' ').append(data).append('\n'));
        }
        return out.toString();
    }

    private static void node(StringBuilder out, Node n, int depth, Map<String, String> refs) {
        out.append("  ".repeat(depth));
        out.append(switch (n) {
            case Node.Box b -> "box";
            case Node.Para p -> "para";
            case Node.Text t -> "text";
            case Node.Line l -> "line";
            case Node.Image i -> "image";
        });
        Bounds b = n.bounds();
        out.append(' ').append(n.id())
            .append(' ').append(b.x()).append(',').append(b.y())
            .append(' ').append(b.w()).append('x').append(b.h());
        if (n.anchor() != null && !n.anchor().equals(Anchor.DEFAULT)) out.append(" anchor=").append(n.anchor().encode());
        if (n.hidden()) out.append(" hidden");
        switch (n) {
            case Node.Box box -> {
                attr(out, "fill", box.fill());
                if (box.stroke() != null) {
                    out.append(" stroke=").append(box.stroke());
                    if (box.strokeWidth() > 1) out.append('/').append(box.strokeWidth());
                }
                if (box.radius() != 0) out.append(" radius=").append(box.radius());
                alt(out, box.alt());
            }
            case Node.Para p -> {
                if (p.align() != Node.Para.Align.LEFT) out.append(" align=").append(p.align().encode());
            }
            case Node.Text t -> {
                if (t.size() != 0) out.append(" size=").append(t.size());
                if (t.bold()) out.append(" bold");
                attr(out, "color", t.color());
                alt(out, t.alt());
                out.append(' ').append(quote(t.text()));
            }
            case Node.Line l -> attr(out, "color", l.color());
            case Node.Image i -> out.append(" ref=").append(refs.computeIfAbsent(i.data(), d -> "img" + refs.size()));
        }
        if (!n.children().isEmpty()) {
            out.append(" {\n");
            for (Node c : n.children()) node(out, c, depth + 1, refs);
            out.append("  ".repeat(depth)).append('}');
        }
        out.append('\n');
    }

    private static void attr(StringBuilder out, String key, String value) {
        if (value != null) out.append(' ').append(key).append('=').append(value);
    }

    private static void alt(StringBuilder out, Style alt) {
        if (alt == null) return;
        attr(out, "alt.fill", alt.fill());
        attr(out, "alt.stroke", alt.stroke());
        attr(out, "alt.color", alt.color());
    }

    /** Double-quoted with backslash escapes for {@code "} {@code \} and control characters; all else verbatim. */
    static String quote(String s) {
        StringBuilder q = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> q.append("\\\"");
                case '\\' -> q.append("\\\\");
                case '\n' -> q.append("\\n");
                case '\r' -> q.append("\\r");
                case '\t' -> q.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7F) q.append(String.format(Locale.ROOT, "\\u%04X", (int) c));
                    else q.append(c);
                }
            }
        }
        return q.append('"').toString();
    }

    /** {@code 2} rather than {@code 2.0}; other values in shortest round-trip form. */
    static String number(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString((long) d) : Double.toString(d);
    }
}
