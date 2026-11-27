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

    @JsonPropertyOrder({"width", "height", "sha256"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Source(int width, int height, String sha256) {}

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
