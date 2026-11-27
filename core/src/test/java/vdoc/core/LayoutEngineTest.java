package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class LayoutEngineTest {

    @Test
    void identityAtSourceSize() {
        VDocument doc = Fixtures.sample();
        Map<String, Bounds> r = LayoutEngine.resolve(doc, 400, 300);
        doc.index().forEach((id, n) -> assertEquals(n.bounds(), r.get(id), id));
    }

    @Test
    void anchorsFollowWiderViewport() {
        Map<String, Bounds> r = LayoutEngine.resolve(Fixtures.sample(), 600, 300);
        assertEquals(new Bounds(0, 0, 600, 60), r.get("n1"), "stretch bar");
        assertEquals(new Bounds(500, 12, 80, 28), r.get("n2"), "right-anchored button keeps right margin");
        assertEquals(new Bounds(20, 18, 80, 16), r.get("n3"), "left text stays put");
        assertEquals(new Bounds(0, 59, 600, 1), r.get("n4"), "rule stretches");
    }

    @Test
    void centerKeepsOffsetFromCenter() {
        Bounds b = LayoutEngine.place(new Bounds(150, 0, 100, 10), Anchor.parse("center top"),
            new Bounds(0, 0, 400, 100), new Bounds(0, 0, 800, 100));
        assertEquals(new Bounds(350, 0, 100, 10), b);
    }

    @Test
    void stretchNeverGoesNegative() {
        Bounds b = LayoutEngine.place(new Bounds(20, 0, 360, 10), Anchor.parse("stretch top"),
            new Bounds(0, 0, 400, 100), new Bounds(0, 0, 30, 100));
        assertEquals(0, b.w());
    }
}
