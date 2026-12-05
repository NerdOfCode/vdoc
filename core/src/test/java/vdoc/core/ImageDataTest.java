package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ImageDataTest {

    /** Smooth gradients with sensor-like noise: what photos look like to a compressor. */
    private static BufferedImage photo(int w, int h, int type) {
        BufferedImage img = new BufferedImage(w, h, type);
        Random rnd = new Random(42);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = (int) (128 + 100 * Math.sin(x / 37.0) + rnd.nextInt(20)) & 0xFF;
                int g = (int) (128 + 100 * Math.cos(y / 23.0) + rnd.nextInt(20)) & 0xFF;
                int b = (x * y / 97 + rnd.nextInt(20)) & 0xFF;
                img.setRGB(x, y, 0xFF000000 | r << 16 | g << 8 | b);
            }
        }
        return img;
    }

    /** A flat UI piece: a filled rounded rectangle with a border. */
    private static BufferedImage flat(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(0x1A73E8));
        g.fillRoundRect(10, 10, w - 20, h - 20, 24, 24);
        g.setColor(new Color(0xDADCE0));
        g.drawRoundRect(10, 10, w - 20, h - 20, 24, 24);
        g.dispose();
        return img;
    }

    @Test
    void photosBecomeJpeg() {
        String data = ImageData.encode(photo(300, 200, BufferedImage.TYPE_INT_RGB));
        assertEquals(ImageData.Format.JPEG, ImageData.format(data));
        assertTrue(data.length() * 2 < java.util.Base64.getEncoder().encodeToString(ImageData.png(photo(300, 200, BufferedImage.TYPE_INT_RGB))).length());
    }

    @Test
    void flatGraphicsAndIconsStayPng() {
        assertEquals(ImageData.Format.PNG, ImageData.format(ImageData.encode(flat(400, 300))));
        assertEquals(ImageData.Format.PNG, ImageData.format(ImageData.encode(photo(24, 24, BufferedImage.TYPE_INT_RGB))));
    }

    @Test
    void translucentImagesStayPng() {
        BufferedImage img = photo(300, 200, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(5, 5, 0x80FFFFFF);
        assertEquals(ImageData.Format.PNG, ImageData.format(ImageData.encode(img)));
        // fully opaque ARGB is fine to JPEG
        assertEquals(ImageData.Format.JPEG, ImageData.format(ImageData.encode(photo(300, 200, BufferedImage.TYPE_INT_ARGB))));
    }

    @Test
    void encodingIsDeterministic() {
        assertEquals(ImageData.encode(photo(300, 200, BufferedImage.TYPE_INT_RGB)),
            ImageData.encode(photo(300, 200, BufferedImage.TYPE_INT_RGB)));
        assertEquals(ImageData.encode(flat(100, 80)), ImageData.encode(flat(100, 80)));
    }
}
