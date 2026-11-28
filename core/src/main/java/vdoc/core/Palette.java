package vdoc.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Moves every literal color in a document into a palette: most-used color first as {@code c0}, ties
 * broken by value, so the result is deterministic.
 */
public final class Palette {
    private Palette() {}

    public static VDocument compact(VDocument doc) {
        Map<String, Integer> usage = new TreeMap<>();
        Nodes.mapColors(doc.root(), c -> {
            usage.merge(hex(doc, c), 1, Integer::sum);
            return c;
        });
        List<String> ordered = new ArrayList<>(usage.keySet());
        ordered.sort(Comparator.comparingInt((String c) -> -usage.get(c)).thenComparingInt(Rgb::parse));
        Map<String, String> keyOf = new TreeMap<>();
        TreeMap<String, String> palette = new TreeMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            keyOf.put(ordered.get(i), "c" + i);
            palette.put("c" + i, ordered.get(i));
        }
        Node.Box root = (Node.Box) Nodes.mapColors(doc.root(), c -> keyOf.get(hex(doc, c)));
        return new VDocument(doc.format(), doc.source(), doc.background(), palette, root, doc.interactions());
    }

    private static String hex(VDocument doc, String ref) {
        return Rgb.hex(doc.color(ref).orElseThrow());
    }
}
