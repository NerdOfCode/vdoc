package vdoc.core;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes {@code .vdoc} JSON. Output is byte-stable: fixed key order, LF line endings. */
public final class VDocCodec {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    private static final ObjectWriter WRITER;
    static {
        DefaultIndenter indent = new DefaultIndenter("  ", "\n");
        DefaultPrettyPrinter pp = new DefaultPrettyPrinter()
            .withObjectIndenter(indent).withArrayIndenter(indent);
        WRITER = MAPPER.writer(pp);
    }

    private VDocCodec() {}

    public static String toJson(VDocument doc) {
        try {
            return WRITER.writeValueAsString(doc) + "\n";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static VDocument fromJson(String json) {
        try {
            return MAPPER.readValue(json, VDocument.class).validate();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void write(VDocument doc, Path path) throws IOException {
        Files.writeString(path, toJson(doc), StandardCharsets.UTF_8);
    }

    public static VDocument read(Path path) throws IOException {
        return fromJson(Files.readString(path, StandardCharsets.UTF_8));
    }
}
