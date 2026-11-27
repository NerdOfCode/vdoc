package vdoc.interpreter;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import vdoc.core.Anchor;
import vdoc.core.Bounds;
import vdoc.core.Node;
import vdoc.core.Rgb;
import vdoc.core.VDocCodec;
import vdoc.core.VDocument;
import vdoc.fixtures.FixtureGenerator;
import vdoc.fixtures.FixtureGenerator.Fixture;

class InterpreterTest {

    static boolean ocr;
    static Interpreter withOcr, withoutOcr;

    @BeforeAll
    static void setUp() {
        ocr = TesseractTextDetector.available();
        TextDetector td = ocr
            ? new TesseractTextDetector(TesseractTextDetector.locateTessdata().orElseThrow(), "eng", 50)
            : TextDetector.NONE;
        withOcr = new Interpreter(td, Interpreter.Options.DEFAULT);
        withoutOcr = new Interpreter(TextDetector.NONE, Interpreter.Options.DEFAULT);
    }

    static Stream<Fixture> fixtures() { return FixtureGenerator.all().stream(); }

    private static List<Node> nodes(VDocument doc) { return List.copyOf(doc.index().values()); }

    private static boolean near(Bounds a, int x, int y, int w, int h, int tol) {
        return Math.abs(a.x() - x) <= tol && Math.abs(a.y() - y) <= tol
            && Math.abs(a.right() - (x + w)) <= tol && Math.abs(a.bottom() - (y + h)) <= tol;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void detectsEveryRectangle(Fixture f) {
        VDocument doc = withOcr.interpret(f.image(), "test");
        for (var r : f.rects()) {
            var match = nodes(doc).stream()
                .filter(n -> n instanceof Node.Box b && near(b.bounds(), r.x(), r.y(), r.w(), r.h(), 2))
                .map(Node.Box.class::cast)
                .findFirst();
            assertTrue(match.isPresent(), () -> f.name() + ": no box near " + r);
            Node.Box b = match.get();
            assertTrue(Rgb.distance(doc.color(b.fill()).orElseThrow(), r.fill()) <= 8, () -> "fill of " + b);
            if (r.stroke() >= 0) {
                assertTrue(Rgb.distance(doc.color(b.stroke()).orElseThrow(), r.stroke()) <= 12, () -> "stroke of " + b);
            } else {
                assertNull(b.stroke(), () -> "unexpected stroke on " + b);
            }
            assertTrue(Math.abs(b.radius() - r.radius()) <= 3, () -> "radius of " + b + " vs " + r.radius());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void recognizesText(Fixture f) {
        assumeTrue(ocr, "tesseract not installed");
        VDocument doc = withOcr.interpret(f.image(), "test");
        List<Node.Text> texts = nodes(doc).stream().filter(Node.Text.class::isInstance).map(Node.Text.class::cast).toList();
        for (var l : f.labels()) {
            var t = texts.stream().filter(x -> x.text().equals(l.text())).findFirst();
            assertTrue(t.isPresent(), () -> f.name() + ": missing text '" + l.text() + "' in " + texts.stream().map(Node.Text::text).toList());
            assertEquals(l.bold(), t.get().bold(), () -> "weight of '" + l.text() + "'");
            assertTrue(Rgb.distance(doc.color(t.get().color()).orElseThrow(), l.color()) <= 40, () -> "color of '" + l.text() + "'");
            assertTrue(Math.abs(t.get().size() - l.size()) <= Math.max(2, l.size() * 0.2), () -> "size of '" + l.text() + "' = " + t.get().size());
        }
        assertEquals(f.labels().size(), texts.size(), () -> "extra text nodes: " + texts.stream().map(Node.Text::text).toList());
        assertTrue(nodes(doc).stream().noneMatch(Node.Image.class::isInstance), "no raster fallback needed when all text is read");
    }

    @Test
    void nestsByContainment() {
        assumeTrue(ocr, "tesseract not installed");
        VDocument doc = withOcr.interpret(FixtureGenerator.login().image(), "test");
        Node.Box card = (Node.Box) doc.root().children().getFirst();
        assertTrue(near(card.bounds(), 170, 40, 300, 340, 1), card.bounds().toString());
        Node.Box email = (Node.Box) card.children().stream().filter(Node.Box.class::isInstance).findFirst().orElseThrow();
        assertEquals("Email address", ((Node.Text) email.children().getFirst()).text());
    }

    @Test
    void textAppearsInReadingOrder() {
        assumeTrue(ocr, "tesseract not installed");
        VDocument doc = withOcr.interpret(FixtureGenerator.login().image(), "test");
        List<String> texts = nodes(doc).stream().filter(Node.Text.class::isInstance).map(n -> ((Node.Text) n).text()).toList();
        assertEquals(List.of("Sign in", "Email address", "Password", "Continue", "Forgot password?"), texts);
    }

    @Test
    void outputIsDeterministic() {
        Fixture f = FixtureGenerator.navbar();
        String a = VDocCodec.format(withOcr.interpret(f.image(), "x"));
        String b = VDocCodec.format(withOcr.interpret(f.image(), "x"));
        assertEquals(a, b);
        assertEquals(a, VDocCodec.format(VDocCodec.parse(a)), "stable through a round trip");
    }

    @Test
    void withoutOcrTextFallsBackToImages() {
        VDocument doc = withoutOcr.interpret(FixtureGenerator.cards().image(), "x");
        assertTrue(nodes(doc).stream().noneMatch(Node.Text.class::isInstance));
        assertTrue(nodes(doc).stream().anyMatch(Node.Image.class::isInstance));
    }

    @Test
    void anchorsFollowPlacement() {
        VDocument doc = withOcr.interpret(FixtureGenerator.navbar().image(), "x");
        Node.Box bar = (Node.Box) doc.root().children().getFirst();
        assertEquals(Anchor.parse("stretch,top"), bar.anchor());
        Node.Box signUp = (Node.Box) bar.children().getFirst();
        assertEquals(Anchor.parse("right,top"), signUp.anchor());
    }
}
