package vdoc.renderer;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vdoc.core.Anchor;
import vdoc.core.Bounds;
import vdoc.core.Interaction;
import vdoc.core.Node;
import vdoc.core.Style;
import vdoc.core.VDocument;

class RendererTest {

    @BeforeAll
    static void toolkit() {
        assumeTrue(FxRuntime.available(), "no JavaFX display available");
    }

    /** 300x200 page: a right-anchored blue button, a hidden panel, and a label. */
    static VDocument doc() {
        var label = new Node.Text("label", new Bounds(20, 20, 120, 18), null, false, "Hello world", 18, false, "#202124", null);
        var buttonText = new Node.Text("btnText", new Bounds(214, 22, 52, 12), Anchor.parse("center top"), false, "Toggle", 14, true, "#FFFFFF", null);
        var button = new Node.Box("button", new Bounds(200, 14, 80, 28), Anchor.parse("right top"), false,
            "c0", null, 0, 6, new Style("#0B57D0", null, null), List.of(buttonText));
        var panel = new Node.Box("panel", new Bounds(20, 60, 260, 120), Anchor.parse("stretch top"), true,
            "#FCE8E6", "#C5221F", 2, 8, null, List.of());
        var root = new Node.Box("root", new Bounds(0, 0, 300, 200), Anchor.parse("stretch stretch"), false,
            "#FFFFFF", null, 0, 0, null, List.of(label, button, panel));
        var pal = new TreeMap<String, String>();
        pal.put("c0", "#1A73E8");
        return new VDocument(VDocument.FORMAT, new VDocument.Source(300, 200, null), "#FFFFFF", pal, root,
            List.of(new Interaction("click", "button", "toggle", "panel"),
                    new Interaction("click", "button", "toggleStyle", null))).validate();
    }

    private static int rgb(BufferedImage img, int x, int y) { return img.getRGB(x, y) & 0xFFFFFF; }

    @Test
    void refusesRenderSizesOverTheLimit() {
        var e = assertThrows(IllegalArgumentException.class,
            () -> PngRenderer.render(doc(), 100_000, 100_000, FxScene.DEFAULT_FONT));
        assertTrue(e.getMessage().contains("render size"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> PngRenderer.render(doc(), 20_000, 20_000, FxScene.DEFAULT_FONT));
    }

    @Test
    void paintsBoxesAndBackground() {
        BufferedImage img = PngRenderer.render(doc());
        assertEquals(300, img.getWidth());
        assertEquals(0xFFFFFF, rgb(img, 5, 195));
        assertEquals(0x1A73E8, rgb(img, 204, 38), "button fill");
        assertEquals(0xFFFFFF, rgb(img, 150, 120), "hidden panel not drawn");
    }

    @Test
    void drawsTextInsideItsBounds() {
        BufferedImage img = PngRenderer.render(doc());
        int ink = 0, outside = 0;
        for (int y = 0; y < 60; y++) {
            for (int x = 0; x < 190; x++) {
                boolean dark = (rgb(img, x, y) & 0xFF) < 128;
                boolean in = x >= 18 && x < 142 && y >= 18 && y < 40;
                if (dark && in) ink++;
                if (dark && !in) outside++;
            }
        }
        assertTrue(ink > 100, "label ink drawn: " + ink);
        assertEquals(0, outside, "no ink outside the label's bounds");
    }

    @Test
    void reflowsForWiderViewport() {
        BufferedImage img = PngRenderer.render(doc(), 500, 200, FxScene.DEFAULT_FONT);
        assertEquals(0x1A73E8, rgb(img, 404, 38), "right-anchored button moved by 200px");
        assertEquals(0xFFFFFF, rgb(img, 204, 38), "old button position now empty");
    }

    @Test
    void renderingIsDeterministic() {
        BufferedImage a = PngRenderer.render(doc()), b = PngRenderer.render(doc());
        assertArrayEquals(a.getRGB(0, 0, 300, 200, null, 0, 300), b.getRGB(0, 0, 300, 200, null, 0, 300));
    }

    @Test
    void clickInteractionsToggleVisibilityAndStyle() {
        FxRuntime.call(() -> {
            FxScene s = new FxScene(doc(), true, FxScene.DEFAULT_FONT);
            assertFalse(s.isVisible("panel"));
            s.click("button");
            assertTrue(s.isVisible("panel"));
            s.click("button");
            assertFalse(s.isVisible("panel"));
            return null;
        });
    }

    @Test
    void textIsSelectable() {
        FxRuntime.call(() -> {
            FxScene s = new FxScene(doc(), true, FxScene.DEFAULT_FONT);
            s.selection().select("label", 6, 11);
            assertEquals("world", s.selection().selectedText());
            s.selection().selectAll();
            assertEquals("Hello world\nToggle", s.selection().selectedText());
            return null;
        });
    }

    /** A 300x60 page holding one two-line paragraph and nothing below it. */
    static VDocument paragraph() {
        var l1 = new Node.Text("l1", new Bounds(20, 10, 250, 12), null, false, "The quick brown fox jumps over", 16, false, "#202124", null);
        var l2 = new Node.Text("l2", new Bounds(20, 32, 95, 12), null, false, "the lazy dog", 16, false, "c0", null);
        var para = new Node.Para("p", new Bounds(20, 10, 260, 34), Anchor.parse("stretch top"), false, null, List.of(l1, l2));
        var root = new Node.Box("root", new Bounds(0, 0, 300, 60), Anchor.parse("stretch stretch"), false,
            "#FFFFFF", null, 0, 0, null, List.of(para));
        var pal = new TreeMap<String, String>();
        pal.put("c0", "#1A73E8");
        return new VDocument(VDocument.FORMAT, new VDocument.Source(300, 60, null), "#FFFFFF", pal, root, List.of()).validate();
    }

    @Test
    void paragraphsRewrapAtOtherWidths() {
        FxRuntime.call(() -> {
            FxScene s = new FxScene(paragraph(), true, FxScene.DEFAULT_FONT);
            s.selection().selectAll();
            assertEquals("The quick brown fox jumps over\nthe lazy dog", s.selection().selectedText(), "source lines at source width");
            assertEquals(60, s.contentHeight());

            s.layout(150, 60);
            s.selection().selectAll();
            List<String> lines = List.of(s.selection().selectedText().split("\n"));
            assertTrue(lines.size() >= 3, "rewrapped into more lines: " + lines);
            assertEquals("The quick brown fox jumps over the lazy dog", String.join(" ", lines));
            assertTrue(s.contentHeight() > 60, "the page grows to hold them: " + s.contentHeight());

            s.layout(300, 60);
            s.selection().selectAll();
            assertEquals("The quick brown fox jumps over\nthe lazy dog", s.selection().selectedText(), "back to the source lines");
            return null;
        });
    }

    @Test
    void renderingWithOnlyAWidthFitsTheRewrappedContent() {
        BufferedImage img = PngRenderer.render(paragraph(), 150, 0, FxScene.DEFAULT_FONT);
        assertEquals(150, img.getWidth());
        assertTrue(img.getHeight() > 60, "taller than the source: " + img.getHeight());
        // the last rewrapped line is still painted, not cut off
        boolean ink = false;
        for (int y = img.getHeight() - 30; y < img.getHeight(); y++) {
            for (int x = 0; x < 150; x++) ink |= (rgb(img, x, y) & 0xFF) < 160;
        }
        assertTrue(ink, "ink near the bottom");
    }

    @Test
    void linksStayClickableAfterRewrapping() {
        VDocument p = paragraph();
        VDocument linked = new VDocument(p.format(), p.source(), p.background(), p.palette(), p.root(),
            List.of(Interaction.link("l2", "https://example.com/dog")));
        FxRuntime.call(() -> {
            FxScene s = new FxScene(linked, true, FxScene.DEFAULT_FONT);
            List<String> opened = new java.util.ArrayList<>();
            s.onLink(opened::add);
            s.click("l2");
            assertEquals(List.of("https://example.com/dog"), opened);

            s.layout(150, 60);
            List<javafx.scene.text.Text> dogs = s.canvas().lookupAll("Text").stream()
                .map(javafx.scene.text.Text.class::cast)
                .filter(t -> t.getText().contains("dog") && visible(t)).toList();
            assertEquals(1, dogs.size(), "one rewrapped segment shows the linked run");
            assertEquals(javafx.scene.Cursor.HAND, dogs.getFirst().getCursor());
            javafx.event.Event.fireEvent(dogs.getFirst(), new javafx.scene.input.MouseEvent(
                javafx.scene.input.MouseEvent.MOUSE_CLICKED, 1, 1, 1, 1, javafx.scene.input.MouseButton.PRIMARY, 1,
                false, false, false, false, true, false, false, true, false, true, null));
            assertEquals(2, opened.size(), "clicking the rewrapped words follows the link");
            return null;
        });
    }

    private static boolean visible(javafx.scene.Node n) {
        for (javafx.scene.Node p = n; p != null; p = p.getParent()) if (!p.isVisible()) return false;
        return true;
    }
}
