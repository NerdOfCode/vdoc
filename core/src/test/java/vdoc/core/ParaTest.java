package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The {@code para} node: format, and how its measured height flows through the layout. */
class ParaTest {

    private static Node.Text text(String id, int x, int y, int w, String s) {
        return new Node.Text(id, new Bounds(x, y, w, 12), null, false, s, 14, false, "#202124", null);
    }

    private static final Anchor STRETCH = Anchor.parse("stretch top");

    /**
     * A card holding a two-line paragraph, a caption below it and a badge beside it; a footer below
     * the card; and a sidebar next to the card that nothing pushes.
     */
    static VDocument page() {
        var para = new Node.Para("p", new Bounds(20, 20, 260, 32), STRETCH, false, Node.Para.Align.LEFT, List.of(
            text("l1", 20, 20, 258, "The quick brown fox jumps over"),
            text("l2", 20, 40, 120, "the lazy dog")));
        var caption = text("cap", 20, 70, 80, "Caption");
        var badge = new Node.Box("badge", new Bounds(290, 20, 20, 20), Anchor.parse("right top"), false,
            "#FF0000", null, 0, 0, null, List.of());
        var card = new Node.Box("card", new Bounds(0, 0, 320, 100), STRETCH, false, "#FFFFFF", null, 0, 0, null,
            List.of(para, badge, caption));
        var side = new Node.Box("side", new Bounds(340, 0, 60, 300), Anchor.parse("right top"), false,
            "#EEEEEE", null, 0, 0, null, List.of());
        var footer = text("foot", 20, 120, 60, "Footer");
        var root = new Node.Box("root", new Bounds(0, 0, 400, 300), Anchor.parse("stretch stretch"), false,
            null, null, 0, 0, null, List.of(card, side, footer));
        return new VDocument(VDocument.FORMAT, new VDocument.Source(400, 300, null), "#FFFFFF", new TreeMap<>(), root, List.of());
    }

    @Test
    void writesAndParsesParas() {
        VDocument doc = page();
        String out = VDocCodec.format(doc);
        assertTrue(out.contains("""
                para p 20,20 260x32 anchor=stretch {
                  text l1 20,20 258x12 size=14 color=#202124 "The quick brown fox jumps over"
                  text l2 20,40 120x12 size=14 color=#202124 "the lazy dog"
                }
            """), out);
        assertEquals(doc, VDocCodec.parse(out));

        String centered = out.replace("para p 20,20 260x32 anchor=stretch {", "para p 20,20 260x32 align=center {");
        var p = (Node.Para) VDocCodec.parse(centered).index().get("p");
        assertEquals(Node.Para.Align.CENTER, p.align());
        assertEquals(centered, VDocCodec.format(VDocCodec.parse(centered)));
    }

    @Test
    void paraRejectsNonTextChildren() {
        var line = new Node.Line("x", new Bounds(0, 0, 1, 1), null, false, "#000000");
        assertThrows(IllegalArgumentException.class,
            () -> new Node.Para("p", new Bounds(0, 0, 9, 9), null, false, null, List.<Node>of(line)));
    }

    /** Fake measurement: one 20px line per 130px of width the text needs (260px of text in all). */
    private static final LayoutEngine.Measure LINES = (p, w) -> 12 + 20 * ((259 + w) / w - 1);

    @Test
    void unchangedWidthKeepsSourceGeometry() {
        VDocument doc = page();
        var l = LayoutEngine.layout(doc, 400, 300, LINES);
        doc.index().forEach((id, n) -> assertEquals(n.bounds(), l.bounds().get(id), id));
        assertEquals(300, l.contentHeight());
    }

    @Test
    void tallerParaPushesContentBelowAndGrowsItsParent() {
        // 140px narrower: the card is 180 wide and the para 120, so its 260px of text need 3 lines (+20)
        var l = LayoutEngine.layout(page(), 260, 300, LINES).bounds();
        assertEquals(new Bounds(20, 20, 120, 52), l.get("p"), "para measured at its new width");
        assertEquals(new Bounds(20, 90, 80, 12), l.get("cap"), "caption below the para moves down");
        assertEquals(new Bounds(150, 20, 20, 20), l.get("badge"), "badge beside the para stays");
        assertEquals(new Bounds(0, 0, 180, 120), l.get("card"), "card grows with its content");
        assertEquals(new Bounds(20, 140, 60, 12), l.get("foot"), "footer below the card moves down");
        assertEquals(new Bounds(200, 0, 60, 300), l.get("side"), "sidebar beside the card is not pushed");
        assertEquals(new Bounds(20, 20, 258, 12), l.get("l1"), "source lines keep their geometry");
    }

    @Test
    void shorterParaPullsContentUp() {
        var l = LayoutEngine.layout(page(), 700, 300, LINES);
        assertEquals(12, l.bounds().get("p").h(), "fits on one line");
        assertEquals(50, l.bounds().get("cap").y());
        assertEquals(80, l.bounds().get("card").h());
        assertEquals(100, l.bounds().get("foot").y());
        assertEquals(300, l.bounds().get("root").h(), "the root never gets shorter than the viewport");
        assertEquals(300, l.contentHeight(), "the sidebar still reaches the bottom");
    }

    /** The page with a short sidebar, and its source height cut to {@code height}. */
    private static VDocument shortSidebar(int height) {
        var side = new Node.Box("side", new Bounds(340, 0, 60, 100), null, false, "#EEEEEE", null, 0, 0, null, List.of());
        VDocument doc = page();
        List<Node> kids = new java.util.ArrayList<>(doc.root().children());
        kids.set(1, side);
        var root = new Node.Box("root", new Bounds(0, 0, 400, height), doc.root().anchor(), false, null, null, 0, 0, null, kids);
        return new VDocument(doc.format(), new VDocument.Source(400, height, null), doc.background(), doc.palette(), root, List.of());
    }

    @Test
    void contentGrowingPastTheSourceHeightGrowsTheRoot() {
        // the footer ends at 132; the page is 140 tall, so 20px of growth goes 12px past it
        var l = LayoutEngine.layout(shortSidebar(140), 260, 140, LINES);
        assertEquals(152, l.contentHeight());
        assertEquals(152, l.bounds().get("root").h());
        assertEquals(new Bounds(0, 0, 260, 400), LayoutEngine.layout(shortSidebar(140), 260, 400, LINES).bounds().get("root"),
            "a taller viewport still holds it");
    }

    @Test
    void spaceBelowTheContentAbsorbsGrowth() {
        // a page captured in a 300px window with content ending at 132: 20px more still fits
        var l = LayoutEngine.layout(shortSidebar(300), 260, 300, LINES);
        assertEquals(300, l.contentHeight());
        assertEquals(300, l.bounds().get("root").h());
    }

    @Test
    void contentMovesUpPastUnchangedSiblingsHigherUp() {
        // a header bar above the card doesn't change; the para in the card shrinks, so the footer rises
        var bar = new Node.Box("bar", new Bounds(0, -40, 400, 30), STRETCH, false, "#000000", null, 0, 0, null, List.of());
        VDocument doc = page();
        List<Node> kids = new java.util.ArrayList<>(doc.root().children());
        kids.addFirst(bar);
        VDocument withBar = new VDocument(doc.format(), doc.source(), doc.background(), doc.palette(),
            Nodes.withChildren(doc.root(), kids), List.of());
        var l = LayoutEngine.layout(withBar, 700, 300, LINES).bounds();
        assertEquals(100, l.get("foot").y());
    }

    @Test
    void withoutMeasurementParasKeepTheirHeight() {
        Map<String, Bounds> r = LayoutEngine.resolve(page(), 270, 300);
        assertEquals(new Bounds(20, 20, 130, 32), r.get("p"));
        assertEquals(70, r.get("cap").y());
    }

    @Test
    void boundsComeBackInDocumentOrder() {
        VDocument doc = page();
        assertEquals(List.copyOf(doc.index().keySet()),
            List.copyOf(LayoutEngine.layout(doc, 260, 300, LINES).bounds().keySet()));
    }
}
