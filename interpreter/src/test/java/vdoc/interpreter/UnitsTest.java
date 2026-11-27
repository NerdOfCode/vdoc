package vdoc.interpreter;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import vdoc.core.Bounds;

class UnitsTest {

    @Test
    void fontSizeFromInkHeight() {
        assertEquals(24, TextStyler.fontSize(23, "Sign in"));   // cap + descender ≈ 0.94em
        assertEquals(15, TextStyler.fontSize(8, "a"));          // x-height only ≈ 0.53em
    }

    @Test
    void radiusFromAreaDeficit() {
        // a 100x40 rounded rect of radius 10 loses (4 - π)·r² ≈ 86 px
        assertEquals(10, ShapeClassifier.estimateRadius(100, 40, 4000 - 86));
        assertEquals(0, ShapeClassifier.estimateRadius(100, 40, 4000));
    }

    @Test
    void groupsWordsIntoLines() {
        var words = List.of(
            new TextLine(new Bounds(10, 10, 40, 12), "Hello", 90),
            new TextLine(new Bounds(55, 10, 40, 12), "world", 90),
            new TextLine(new Bounds(200, 10, 30, 12), "Far", 90),
            new TextLine(new Bounds(10, 40, 30, 12), "Next", 90));
        var lines = TesseractTextDetector.groupLines(words);
        assertEquals(List.of("Hello world", "Far", "Next"), lines.stream().map(TextLine::text).toList());
        assertEquals(new Bounds(10, 10, 85, 12), lines.getFirst().bounds());
    }

    @Test
    void assemblesFourRulesIntoOutline() {
        int c = 0xDADCE0;
        var rules = List.of(
            new Shape.Rule(new Bounds(5, 0, 90, 1), c),
            new Shape.Rule(new Bounds(5, 39, 90, 1), c),
            new Shape.Rule(new Bounds(0, 5, 1, 30), c),
            new Shape.Rule(new Bounds(99, 5, 1, 30), c),
            new Shape.Rule(new Bounds(0, 80, 100, 1), c));
        var r = OutlineAssembler.assemble(rules);
        assertEquals(1, r.rings().size());
        assertEquals(new Bounds(0, 0, 100, 40), r.rings().getFirst().bounds());
        assertEquals(1, r.rules().size(), "the separate divider stays a rule");
    }

    @Test
    void rejectsSymbolNoise() {
        assertFalse(TesseractTextDetector.plausible("—"));
        assertFalse(TesseractTextDetector.plausible("|~%"));
        assertTrue(TesseractTextDetector.plausible("OK"));
        assertTrue(TesseractTextDetector.plausible("password?"));
    }
}
