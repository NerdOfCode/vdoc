package vdoc.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Fixed resource limits of the format. A {@code .vdoc} is untrusted input: these bound what reading and
 * rendering one can allocate, and they are checked before the allocation they guard. They are part of the
 * format (see {@code docs/FORMAT.md}), not settings, so a file that reads on one machine reads on all of them.
 */
public final class Limits {
    private Limits() {}

    /** Size of a {@code .vdoc} file, in bytes (UTF-8). */
    public static final int MAX_FILE_BYTES = 64 << 20;
    /** Words, strings and braces in a file, which bounds what the parser keeps. */
    public static final int MAX_TOKENS = 2_000_000;
    /** Words and strings in one statement. */
    public static final int MAX_STATEMENT_TOKENS = 64;
    /** Nesting depth of nodes; the root box is at depth 1. */
    public static final int MAX_DEPTH = 256;
    /** Nodes in a document. */
    public static final int MAX_NODES = 100_000;
    /** Absolute value of any coordinate, size or integer attribute, so sums of them can't overflow. */
    public static final int MAX_COORD = 1 << 24;
    /** Width or height of the source and of a rendered image, in pixels and in points. */
    public static final int MAX_SIDE = 65_536;
    /** Pixels in the source and in a rendered image. */
    public static final long MAX_AREA = 1L << 27;
    /** Decoded pixels of one embedded image. */
    public static final long MAX_IMAGE_PIXELS = 1L << 25;
    /** Decoded pixels of all image nodes together, counting each reference to shared data. */
    public static final long MAX_TOTAL_IMAGE_PIXELS = 1L << 27;

    /** Throws {@link IllegalArgumentException} if a {@code width} by {@code height} canvas is too large. */
    public static void checkCanvas(String what, long width, long height) {
        if (width > MAX_SIDE || height > MAX_SIDE)
            throw new IllegalArgumentException(what + " " + width + "x" + height + " is larger than " + MAX_SIDE + " on a side");
        if (width * height > MAX_AREA)
            throw new IllegalArgumentException(what + " " + width + "x" + height + " has more than " + MAX_AREA + " pixels");
    }

    /**
     * Pixel count of a base64 PNG or JPEG, read from its header without decoding pixels.
     *
     * @param verify also check that all of the base64 decodes, not only the header
     * @throws IllegalArgumentException if it isn't valid base64, isn't a PNG or JPEG, or is over
     *     {@link #MAX_IMAGE_PIXELS}
     */
    public static long imagePixels(String base64, boolean verify) {
        InputStream in = Base64.getDecoder().wrap(new ByteArrayInputStream(base64.getBytes(StandardCharsets.ISO_8859_1)));
        String fmt = null;
        long w = 0, h = 0;
        // MemoryCacheImageInputStream, not ImageIO.createImageInputStream, which may cache to a temp file
        try (ImageInputStream iis = new MemoryCacheImageInputStream(in)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (readers.hasNext()) {
                ImageReader r = readers.next();
                try {
                    fmt = r.getFormatName().toLowerCase(Locale.ROOT);
                    if (fmt.equals("png") || fmt.equals("jpeg")) {
                        r.setInput(iis, true, true);
                        w = r.getWidth(0);
                        h = r.getHeight(0);
                        if (verify) in.transferTo(OutputStream.nullOutputStream());
                    }
                } finally {
                    r.dispose();
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("image data is not a readable PNG or JPEG ("
                + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")", e);
        }
        if (fmt == null) throw new IllegalArgumentException("image data is not a PNG or JPEG");
        if (!fmt.equals("png") && !fmt.equals("jpeg"))
            throw new IllegalArgumentException("image data is " + fmt + ", not a PNG or JPEG");
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("image data has an empty size");
        if (w * h > MAX_IMAGE_PIXELS)
            throw new IllegalArgumentException("image " + w + "x" + h + " has more than " + MAX_IMAGE_PIXELS + " pixels");
        return w * h;
    }

    /** Checks a whole document against the limits; throws {@link IllegalStateException} on the first one exceeded. */
    static void check(VDocument doc) {
        try {
            VDocument.Source s = doc.source();
            checkCanvas("source", s.width(), s.height());
            checkCanvas("source in points", Math.round(s.width() / s.scaleOrOne()), Math.round(s.height() / s.scaleOrOne()));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage());
        }
        record At(Node node, int depth) {}
        Deque<At> stack = new ArrayDeque<>();
        stack.push(new At(doc.root(), 1));
        Map<String, Long> pixels = new HashMap<>();
        int nodes = 0;
        long imagePixels = 0;
        while (!stack.isEmpty()) {
            At at = stack.pop();
            Node n = at.node();
            if (at.depth() > MAX_DEPTH) throw new IllegalStateException("nodes are nested deeper than " + MAX_DEPTH);
            if (++nodes > MAX_NODES) throw new IllegalStateException("more than " + MAX_NODES + " nodes");
            Bounds b = n.bounds();
            if (Math.abs((long) b.x()) > MAX_COORD || Math.abs((long) b.y()) > MAX_COORD || b.w() > MAX_COORD || b.h() > MAX_COORD)
                throw new IllegalStateException("node " + n.id() + " is outside +/-" + MAX_COORD);
            if (n instanceof Node.Image i) {
                long px;
                try {
                    px = pixels.computeIfAbsent(i.data(), d -> imagePixels(d, false));
                } catch (IllegalArgumentException e) {
                    throw new IllegalStateException("node " + n.id() + ": " + e.getMessage());
                }
                imagePixels += px;
                if (imagePixels > MAX_TOTAL_IMAGE_PIXELS)
                    throw new IllegalStateException("images have more than " + MAX_TOTAL_IMAGE_PIXELS + " pixels in all");
            }
            for (Node c : n.children()) stack.push(new At(c, at.depth() + 1));
        }
    }
}
