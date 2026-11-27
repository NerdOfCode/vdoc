package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class ImageDiffTest {

    private static BufferedImage img(Color bg, Color box) {
        BufferedImage im = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        var g = im.createGraphics();
        g.setColor(bg); g.fillRect(0, 0, 64, 64);
        g.setColor(box); g.fillRect(16, 16, 24, 24);
        g.dispose();
        return im;
    }

    @Test
    void identicalImagesScorePerfect() {
        var r = ImageDiff.compare(img(Color.WHITE, Color.BLUE), img(Color.WHITE, Color.BLUE));
        assertEquals(0.0, r.mae(), 1e-12);
        assertEquals(1.0, r.ssim(), 1e-9);
    }

    @Test
    void differentImagesScoreLower() {
        var r = ImageDiff.compare(img(Color.WHITE, Color.BLUE), img(Color.WHITE, Color.WHITE));
        assertTrue(r.mae() > 0);
        assertTrue(r.ssim() < 0.95, "ssim=" + r.ssim());
    }

    @Test
    void sizeMismatchRejected() {
        assertThrows(IllegalArgumentException.class,
            () -> ImageDiff.compare(new BufferedImage(2, 2, 1), new BufferedImage(3, 2, 1)));
    }
}
