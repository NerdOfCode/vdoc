package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class VDocCodecTest {

    @Test
    void roundTripPreservesDocument() {
        VDocument doc = Fixtures.sample();
        String json = VDocCodec.toJson(doc);
        VDocument back = VDocCodec.fromJson(json);
        assertEquals(doc, back);
    }

    @Test
    void serializationIsByteStable() {
        String a = VDocCodec.toJson(Fixtures.sample());
        String b = VDocCodec.toJson(VDocCodec.fromJson(a));
        assertEquals(a, b);
        assertFalse(a.contains("\r"));
    }

    @Test
    void omitsDefaultsButKeepsZeroCoordinates() {
        String json = VDocCodec.toJson(Fixtures.sample());
        assertTrue(json.contains("\"x\" : 0"), json);
        assertFalse(json.contains("\"hidden\""), json);
        assertFalse(json.contains("\"strokeWidth\""), json);
        assertTrue(json.contains("\"anchor\" : \"right top\""), json);
    }

    @Test
    void rejectsUnknownInteractionTarget() {
        String json = VDocCodec.toJson(Fixtures.sample()).replace("\"target\" : \"n3\"", "\"target\" : \"nope\"");
        assertThrows(IllegalStateException.class, () -> VDocCodec.fromJson(json));
    }

    @Test
    void resolvesPaletteColors() {
        VDocument doc = Fixtures.sample();
        assertEquals(0x1A73E8, doc.color("c0").orElseThrow());
        assertEquals(0x202124, doc.color("#202124").orElseThrow());
        assertTrue(doc.color(null).isEmpty());
    }

    @Test
    void scaleIsOmittedAtOneAndKeptOtherwise() {
        VDocument doc = Fixtures.sample();
        assertFalse(VDocCodec.toJson(doc).contains("scale"));
        assertFalse(VDocCodec.toJson(doc.withScale(1)).contains("scale"));
        VDocument retina = VDocCodec.fromJson(VDocCodec.toJson(doc.withScale(2)));
        assertEquals(2.0, retina.source().scaleOrOne());
        assertEquals(200, retina.source().pointWidth());
    }
}
