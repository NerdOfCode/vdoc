package vdoc.interpreter;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vdoc.core.Node;
import vdoc.core.VDocument;
import vdoc.fixtures.FixtureGenerator;

class ScaleTest {

    static Interpreter interp;

    @BeforeAll
    static void setUp() {
        TextDetector td = TesseractTextDetector.available()
            ? new TesseractTextDetector(TesseractTextDetector.locateTessdata().orElseThrow(), "eng", 50)
            : TextDetector.NONE;
        interp = new Interpreter(td, Interpreter.Options.DEFAULT);
    }

    /** Encodes a PNG with a pHYs chunk declaring the given DPI, as macOS screenshots carry. */
    static byte[] pngWithDpi(BufferedImage img, double dpi) throws Exception {
        var writer = ImageIO.getImageWritersByFormatName("png").next();
        var param = writer.getDefaultWriteParam();
        var meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), param);
        // write pHYs through the native PNG tree: the JDK's standard-tree writer inverts pixel size
        String ppm = Long.toString(Math.round(dpi / 0.0254));
        var phys = new IIOMetadataNode("pHYs");
        phys.setAttribute("pixelsPerUnitXAxis", ppm);
        phys.setAttribute("pixelsPerUnitYAxis", ppm);
        phys.setAttribute("unitSpecifier", "meter");
        var root = new IIOMetadataNode("javax_imageio_png_1.0");
        root.appendChild(phys);
        meta.mergeTree("javax_imageio_png_1.0", root);
        var out = new ByteArrayOutputStream();
        try (var ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(img, null, meta), param);
        }
        writer.dispose();
        return out.toByteArray();
    }

    @Test
    void detectsScaleFromPngResolution() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        assertEquals(2.0, Interpreter.detectScale(pngWithDpi(img, 144)));
        assertEquals(1.0, Interpreter.detectScale(pngWithDpi(img, 72)));
        assertEquals(1.5, Interpreter.detectScale(pngWithDpi(img, 108)));
        var plain = new ByteArrayOutputStream();
        ImageIO.write(img, "png", plain);
        assertEquals(1.0, Interpreter.detectScale(plain.toByteArray()), "no pHYs chunk");
        assertEquals(1.0, Interpreter.detectScale(new byte[]{1, 2, 3}), "not an image");
    }

    @Test
    void recordsScaleOnTheDocument() {
        BufferedImage img = FixtureGenerator.article(2).image();
        assertEquals(2.0, interp.interpret(img, "x", 2.0).source().scaleOrOne());
        assertNull(interp.interpret(img, "x", 1.0).source().scale());
    }

    @Test
    void openOutlinesBecomeRulesNotAPageSizedImage() {
        var f = FixtureGenerator.article(2);
        VDocument doc = interp.interpret(f.image(), "x", 2.0);
        long pageArea = (long) f.image().getWidth() * f.image().getHeight();
        var nodes = doc.index().values();
        for (Node n : nodes) {
            if (n instanceof Node.Image) {
                assertTrue(n.bounds().area() < pageArea / 50, "oversized raster fallback " + n.bounds());
            }
        }
        // header rule at y=104 (52pt @2x), spanning the page
        assertTrue(nodes.stream().anyMatch(n -> n instanceof Node.Line l
            && Math.abs(l.bounds().y() - 104) <= 2 && l.bounds().w() > 1200), "header rule");
        // the card's sides, cut off by the bottom edge, are vertical rules
        long sides = nodes.stream().filter(n -> n instanceof Node.Line l && l.bounds().h() > 400).count();
        assertEquals(2, sides, "card side rules");
        // the card fill is still a box
        assertTrue(nodes.stream().anyMatch(n -> n instanceof Node.Box b && b.fill() != null
            && Math.abs(b.bounds().x() - 160) <= 4 && Math.abs(b.bounds().y() - 168) <= 4), "card fill");
    }

    @Test
    void hugeNotchedRegionIsNotARoundedBox() {
        VDocument doc = interp.interpret(FixtureGenerator.article(2).image(), "x", 2.0);
        for (Node n : doc.index().values()) {
            if (n instanceof Node.Box b) assertTrue(b.radius() <= 30, "implausible radius " + b.radius() + " on " + b.bounds());
        }
    }
}
