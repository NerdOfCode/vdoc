package vdoc.core;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class Fixtures {
    private Fixtures() {}

    static VDocument sample() {
        var label = new Node.Text("n3", new Bounds(20, 18, 80, 16), null, false, "Hello", 14, true, "#202124", null, null);
        var line = new Node.Line("n4", new Bounds(0, 59, 400, 1), Anchor.parse("stretch top"), false, "c1");
        var button = new Node.Box("n2", new Bounds(300, 12, 80, 28), Anchor.parse("right top"), false,
            "c0", null, 0, 6, new Style("#000000", null, null), List.of());
        var bar = new Node.Box("n1", new Bounds(0, 0, 400, 60), Anchor.parse("stretch top"), false,
            "#FFFFFF", null, 0, 0, null, List.of(label, button, line));
        var root = new Node.Box("n0", new Bounds(0, 0, 400, 300), Anchor.parse("stretch stretch"), false,
            "#F1F3F4", null, 0, 0, null, List.of(bar));
        Map<String, String> pal = new TreeMap<>(Map.of("c0", "#1A73E8", "c1", "#DADCE0"));
        return new VDocument(VDocument.FORMAT, new VDocument.Source(400, 300, null), "#F1F3F4",
            new TreeMap<>(pal), root, List.of(new Interaction("click", "n2", "toggle", "n3")));
    }
}
