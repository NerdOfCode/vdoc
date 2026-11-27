package vdoc.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes {@code .vdoc} files. See {@link VDocWriter} for the format. */
public final class VDocCodec {
    private VDocCodec() {}

    public static String format(VDocument doc) { return VDocWriter.write(doc); }

    /** @throws VDocParser.ParseException with a line and column on malformed input */
    public static VDocument parse(String text) { return VDocParser.parse(text); }

    public static void write(VDocument doc, Path path) throws IOException {
        Files.writeString(path, format(doc), StandardCharsets.UTF_8);
    }

    public static VDocument read(Path path) throws IOException {
        return parse(Files.readString(path, StandardCharsets.UTF_8));
    }
}
