package vdoc.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Root of a {@code .vdoc} file.
 *
 * <p>Color fields anywhere in the tree are either a literal {@code #RRGGBB} or a key into {@link #palette}.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonPropertyOrder({"format", "source", "background", "palette", "root", "interactions"})
public record VDocument(String format, Source source, String background,
                        SortedMap<String, String> palette, Node.Box root, List<Interaction> interactions) {

    public static final String FORMAT = "vdoc/1";

    /**
     * The captured image. {@code width}/{@code height} and all node coordinates are in image pixels;
     * {@code scale} is pixels per display point (2 for a Retina screenshot), omitted when 1.
     */
    @JsonPropertyOrder({"width", "height", "scale", "sha256"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Source(int width, int height, Double scale, String sha256) {
        public Source {
            if (scale != null && !(scale > 0)) throw new IllegalArgumentException("scale must be positive: " + scale);
            if (scale != null && scale == 1.0) scale = null;
        }

        public Source(int width, int height, String sha256) { this(width, height, null, sha256); }

        /** Pixels per display point; 1 when not recorded. */
        public double scaleOrOne() { return scale == null ? 1.0 : scale; }

        /** Size in display points. */
        public int pointWidth() { return (int) Math.round(width / scaleOrOne()); }
        public int pointHeight() { return (int) Math.round(height / scaleOrOne()); }
    }

    /** Same document with a different display scale. */
    public VDocument withScale(double scale) {
        return new VDocument(format, new Source(source.width(), source.height(), scale, source.sha256()),
            background, palette, root, interactions);
    }

    public VDocument {
        palette = palette == null ? new TreeMap<>() : new TreeMap<>(palette);
        interactions = interactions == null ? List.of() : List.copyOf(interactions);
    }

    /** Resolves a color reference (palette key or literal) to packed RGB, or empty for null. */
    public Optional<Integer> color(String ref) {
        if (ref == null || ref.isEmpty()) return Optional.empty();
        if (ref.startsWith("#")) return Optional.of(Rgb.parse(ref));
        String hex = palette.get(ref);
        if (hex == null) throw new IllegalArgumentException("unknown palette color: " + ref);
        return Optional.of(Rgb.parse(hex));
    }

    /** All nodes in depth-first pre-order, keyed by id. */
    public Map<String, Node> index() {
        Map<String, Node> out = new LinkedHashMap<>();
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            if (out.putIfAbsent(n.id(), n) != null) throw new IllegalStateException("duplicate id: " + n.id());
            List<Node> ch = n.children();
            for (int i = ch.size() - 1; i >= 0; i--) stack.push(ch.get(i));
        }
        return out;
    }

    /** Checks structural invariants; throws {@link IllegalStateException} on the first violation. */
    public VDocument validate() {
        if (!FORMAT.equals(format)) throw new IllegalStateException("unsupported format: " + format);
        Map<String, Node> idx = index();
        for (Node n : idx.values()) {
            switch (n) {
                case Node.Box b -> { color(b.fill()); color(b.stroke()); }
                case Node.Text t -> color(t.color());
                case Node.Line l -> color(l.color());
                case Node.Image i -> { }
            }
        }
        for (Interaction in : interactions) {
            if (!idx.containsKey(in.on())) throw new IllegalStateException("interaction on unknown node: " + in.on());
            if (!idx.containsKey(in.resolvedTarget()))
                throw new IllegalStateException("interaction targets unknown node: " + in.resolvedTarget());
        }
        return this;
    }
}
