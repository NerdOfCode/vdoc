package vdoc.core;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Encodes raster crops for {@code data} statements. Icons, glyphs and flat UI pieces stay lossless PNG;
 * opaque photographic crops, where PNG is many times larger than it needs to be, become JPEG. Both
 * encoders are deterministic, so the same crop always gives the same bytes.
 */
public final class ImageData {
    private ImageData() {}

    /** Below this PNG size a crop is kept as PNG regardless; JPEG would save little. */
    static final int JPEG_MIN_PNG_BYTES = 12 * 1024;
    /** JPEG is used only when it is at most this fraction of the PNG, which flat graphics never reach. */
    static final double JPEG_MAX_RATIO = 0.5;
    static final float JPEG_QUALITY = 0.85f;

    public enum Format { PNG, JPEG }

    /** Base64 of the crop as PNG, or as JPEG when it is opaque and that is much smaller. */
    public static String encode(BufferedImage img) {
        byte[] png = png(img);
        byte[] best = png;
        if (png.length >= JPEG_MIN_PNG_BYTES && opaque(img)) {
            byte[] jpeg = jpeg(img);
            if (jpeg.length <= JPEG_MAX_RATIO * png.length) best = jpeg;
        }
        return Base64.getEncoder().encodeToString(best);
    }

    /** The format of encoded data, from its leading bytes. */
    public static Format format(String base64) {
        byte[] head = Base64.getDecoder().decode(base64.substring(0, Math.min(base64.length(), 12)));
        return head.length >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 ? Format.JPEG : Format.PNG;
    }

    static byte[] png(BufferedImage img) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageWriter w = ImageIO.getImageWritersByFormatName("png").next();
            ImageWriteParam p = w.getDefaultWriteParam();
            if (p.canWriteCompressed()) {
                p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                p.setCompressionQuality(0f); // smallest output: deflate level 9
            }
            write(w, p, img, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] jpeg(BufferedImage img) {
        BufferedImage rgb = img;
        if (img.getType() != BufferedImage.TYPE_INT_RGB && img.getType() != BufferedImage.TYPE_3BYTE_BGR) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            rgb.setRGB(0, 0, img.getWidth(), img.getHeight(), img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth()), 0, img.getWidth());
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = w.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(JPEG_QUALITY);
            write(w, p, rgb, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(ImageWriter w, ImageWriteParam p, BufferedImage img, ByteArrayOutputStream out) throws IOException {
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            w.setOutput(ios);
            w.write(null, new IIOImage(img, null, null), p);
        } finally {
            w.dispose();
        }
    }

    private static boolean opaque(BufferedImage img) {
        if (!img.getColorModel().hasAlpha()) return true;
        int[] px = img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
        for (int v : px) if ((v >>> 24) != 0xFF) return false;
        return true;
    }
}
