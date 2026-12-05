package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A {@code .vdoc} is untrusted input: every limit fails as a ParseException, before the allocation it guards. */
class LimitsTest {

    private static final String HEAD = "vdoc 1\nsource 100x100\n";

    private static VDocParser.ParseException fails(String src, String message) {
        var e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.parse(src));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        return e;
    }

    private static String nested(int depth) {
        return HEAD + "box 0,0 1x1 {\n".repeat(depth) + "}\n".repeat(depth);
    }

    @Test
    void nestingDepth() {
        assertNotNull(VDocCodec.parse(nested(Limits.MAX_DEPTH)));
        var e = fails(nested(Limits.MAX_DEPTH + 1), "nested deeper than " + Limits.MAX_DEPTH);
        assertEquals(Limits.MAX_DEPTH + 3, e.line);
        fails(nested(100_000), "nested deeper"); // would overflow the stack without the limit
    }

    @Test
    void nodeCount() {
        String lines = "line 0,0 1x1\n".repeat(Limits.MAX_NODES - 1);
        assertNotNull(VDocCodec.parse(HEAD + "box 0,0 1x1 {\n" + lines + "}\n"));
        fails(HEAD + "box 0,0 1x1 {\n" + lines + "line 0,0 1x1\n}\n", "more than " + Limits.MAX_NODES + " nodes");
    }

    @Test
    void tokensInTheFile() {
        StringBuilder sb = new StringBuilder(HEAD);
        for (int i = 0; i < Limits.MAX_TOKENS / 3 + 1; i++) sb.append("color c").append(i).append(" #000000\n");
        fails(sb.append("box 0,0 1x1\n").toString(), "more than " + Limits.MAX_TOKENS + " words");
    }

    @Test
    void wordsInOneStatement() {
        fails(HEAD + "box 0,0 1x1" + " hidden".repeat(Limits.MAX_STATEMENT_TOKENS) + "\n", "words in one statement");
    }

    /** Numbers too big for an int used to escape as NumberFormatException, without a position. */
    @ParameterizedTest
    @ValueSource(strings = {
        "box 0,0 99999999999x1", "box -99999999999,0 1x1", "box 0,0 16777217x1",
        "box 0,0 1x1 radius=99999999999", "box 0,0 1x1 stroke=#000000/99999999999"})
    void numbersOutOfRange(String node) {
        fails(HEAD + node + "\n", "out of range");
    }

    @Test
    void sourceSize() {
        fails("vdoc 1\nsource 100000x10\n", "larger than " + Limits.MAX_SIDE);
        fails("vdoc 1\nsource 20000x20000\n", "more than " + Limits.MAX_AREA + " pixels");
        fails("vdoc 1\nsource 1000x1000 @0.01x\n", "source in points");
        assertNotNull(VDocCodec.parse("vdoc 1\nsource 2560x40000 @2x\nbox 0,0 1x1\n"));
    }

    @Test
    void imageHeaderIsCheckedBeforeDecoding() {
        String bomb = b64(pngHeader(50_000, 50_000)); // a few dozen bytes, 10 GB decoded
        fails(doc(1, bomb), "has more than " + Limits.MAX_IMAGE_PIXELS + " pixels");
        assertNotNull(VDocCodec.parse(doc(1, b64(pngHeader(4096, 4096)))));
    }

    @Test
    void sharedImageDataCountsEveryReference() {
        String img = b64(pngHeader(4096, 4096)); // 2^24 pixels; the budget is 2^27
        assertNotNull(VDocCodec.parse(doc(8, img)));
        fails(doc(9, img), "pixels in all");
    }

    @Test
    void imageDataMustBeAPngOrJpeg() {
        assertNotNull(VDocCodec.parse(doc(1, ImageData.encode(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB)))));
        fails(doc(1, "R0lGODlhAQABAAAAACw="), "not a PNG or JPEG");
        fails(doc(1, b64("hello, world".getBytes())), "not a PNG or JPEG");
        String png = b64(pngHeader(2, 2));
        fails(doc(1, png.substring(0, png.length() - 4) + "!!!!"), "not a readable PNG or JPEG");
    }

    @Test
    void readStopsAtTheFileLimit(@TempDir Path dir) throws IOException {
        Path big = dir.resolve("big.vdoc");
        byte[] bytes = new byte[Limits.MAX_FILE_BYTES + 1];
        java.util.Arrays.fill(bytes, (byte) '\n');
        Files.write(big, bytes);
        var e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.read(big));
        assertTrue(e.getMessage().contains("larger than 64 MiB"), e.getMessage());
    }

    @Test
    void readStillRejectsMalformedUtf8(@TempDir Path dir) throws IOException {
        Path bad = dir.resolve("bad.vdoc");
        Files.write(bad, new byte[]{'v', 'd', 'o', 'c', ' ', '1', '\n', (byte) 0xC3, '\n'});
        assertThrows(CharacterCodingException.class, () -> VDocCodec.read(bad));
    }

    /** Documents built in code get the same checks, so producers never write a file that won't read back. */
    @Test
    void validateAppliesTheLimitsWithoutRecursion() {
        Node.Box inner = new Node.Box("b0", new Bounds(0, 0, 1, 1), null, false, null, null, 0, 0, null, List.of());
        for (int i = 1; i < 50_000; i++)
            inner = new Node.Box("b" + i, new Bounds(0, 0, 1, 1), null, false, null, null, 0, 0, null, List.of(inner));
        var doc = new VDocument(VDocument.FORMAT, new VDocument.Source(10, 10, null), "#FFFFFF", new TreeMap<>(), inner, List.of());
        var e = assertThrows(IllegalStateException.class, doc::validate);
        assertTrue(e.getMessage().contains("nested deeper"), e.getMessage());

        var far = new Node.Line("l", new Bounds(Limits.MAX_COORD + 1, 0, 1, 1), null, false, "#000000");
        var root = new Node.Box("r", new Bounds(0, 0, 1, 1), null, false, null, null, 0, 0, null, List.of(far));
        var doc2 = new VDocument(VDocument.FORMAT, new VDocument.Source(10, 10, null), "#FFFFFF", new TreeMap<>(), root, List.of());
        assertThrows(IllegalStateException.class, doc2::validate);
    }

    // ---------------------------------------------------------------- helpers

    private static String doc(int refs, String base64) {
        return HEAD + "box 0,0 100x100 {\n" + "image 0,0 10x10 ref=img\n".repeat(refs) + "}\ndata img " + base64 + "\n";
    }

    private static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }

    /** A PNG signature, an IHDR claiming {@code w}x{@code h} RGB and IEND, with no pixel data at all. */
    static byte[] pngHeader(int w, int h) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        chunk(out, "IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) 8).put((byte) 2)
            .put((byte) 0).put((byte) 0).put((byte) 0).array());
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(type.getBytes());
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(type.getBytes());
        out.writeBytes(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
