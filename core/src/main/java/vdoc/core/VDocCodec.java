package vdoc.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes {@code .vdoc} files. See {@link VDocWriter} for the format. */
public final class VDocCodec {
    private VDocCodec() {}

    public static String format(VDocument doc) { return VDocWriter.write(doc); }

    /** @throws VDocParser.ParseException with a line and column on malformed input */
    public static VDocument parse(String text) { return VDocParser.parse(text); }

    /** Writes the document after {@link VDocument#validate()}, so a file is never written that wouldn't read back. */
    public static void write(VDocument doc, Path path) throws IOException {
        doc.validate();
        Files.writeString(path, format(doc), StandardCharsets.UTF_8);
    }

    /**
     * Reads at most {@link Limits#MAX_FILE_BYTES}, so an oversized file (or an endless one, like a pipe)
     * is rejected without being loaded.
     */
    public static VDocument read(Path path) throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path)) {
            bytes = in.readNBytes(Limits.MAX_FILE_BYTES + 1);
        }
        if (bytes.length > Limits.MAX_FILE_BYTES)
            throw new VDocParser.ParseException(1, 1, "file is larger than " + (Limits.MAX_FILE_BYTES >> 20) + " MiB");
        String text = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString();
        return parse(text);
    }
}
