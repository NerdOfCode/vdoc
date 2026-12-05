package vdoc.html;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import vdoc.core.Log;

/**
 * Serves one directory on 127.0.0.1 so a page loads as it would from a web server: ES modules,
 * {@code fetch} of local files and absolute paths like {@code /assets/app.js} all work, which they do
 * not from {@code file://}. HTML responses get {@code inject} placed at the top of {@code <head>}.
 * Unknown extensionless paths fall back to the entry page, as SPA servers do for client-side routes.
 */
final class LocalServer implements AutoCloseable {

    private static final Map<String, String> TYPES = Map.ofEntries(
        Map.entry("html", "text/html; charset=utf-8"), Map.entry("htm", "text/html; charset=utf-8"),
        Map.entry("js", "text/javascript; charset=utf-8"), Map.entry("mjs", "text/javascript; charset=utf-8"),
        Map.entry("cjs", "text/javascript; charset=utf-8"), Map.entry("css", "text/css; charset=utf-8"),
        Map.entry("json", "application/json; charset=utf-8"), Map.entry("map", "application/json; charset=utf-8"),
        Map.entry("txt", "text/plain; charset=utf-8"), Map.entry("xml", "application/xml"),
        Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
        Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"),
        Map.entry("avif", "image/avif"), Map.entry("ico", "image/x-icon"), Map.entry("bmp", "image/bmp"),
        Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"), Map.entry("ttf", "font/ttf"),
        Map.entry("otf", "font/otf"), Map.entry("wasm", "application/wasm"), Map.entry("mp4", "video/mp4"),
        Map.entry("webm", "video/webm"), Map.entry("mp3", "audio/mpeg"));

    private static final Pattern HEAD = Pattern.compile("<head\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML = Pattern.compile("<html\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private final Path root;
    private final Path entry;
    private final String inject;
    private final HttpServer server;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicLong lastActivity = new AtomicLong(System.nanoTime());

    LocalServer(Path root, Path entry, String inject) throws IOException {
        this(root, entry, inject, 0);
    }

    /** @param port loopback port to listen on; 0 picks a free one */
    LocalServer(Path root, Path entry, String inject, int port) throws IOException {
        this.root = root.toRealPath();
        this.entry = entry.toRealPath();
        if (!this.entry.startsWith(this.root)) throw new IllegalArgumentException(entry + " is not inside " + root);
        this.inject = inject;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", this::handle);
        server.start();
        Log.debug("server", "serving %s on %s", this.root, uriOf(this.root).resolve("/"));
    }

    URI uriOf(Path file) {
        StringBuilder path = new StringBuilder();
        for (Path part : root.relativize(file)) path.append('/').append(encode(part.toString()));
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    URI entryUri() { return uriOf(entry); }

    /** True when no request is open and none started or finished within {@code quietNanos}. */
    boolean idle(long quietNanos) {
        return inFlight.get() == 0 && System.nanoTime() - lastActivity.get() >= quietNanos;
    }

    private void handle(HttpExchange ex) throws IOException {
        inFlight.incrementAndGet();
        lastActivity.set(System.nanoTime());
        try (ex) {
            if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
                send(ex, 405, "text/plain", new byte[0]);
                return;
            }
            Path file = resolve(ex.getRequestURI().getRawPath());
            if (file == null) {
                Log.debug("server", "%s %s -> 404", ex.getRequestMethod(), ex.getRequestURI());
                send(ex, 404, "text/plain; charset=utf-8", "not found".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String ext = extension(file);
            String type = TYPES.getOrDefault(ext, "application/octet-stream");
            byte[] body = Files.readAllBytes(file);
            if (ext.equals("html") || ext.equals("htm")) body = injectInto(new String(body, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            send(ex, 200, type, "HEAD".equals(ex.getRequestMethod()) ? null : body);
            Log.debug("server", "%s %s -> 200 %s, %d bytes%s", ex.getRequestMethod(), ex.getRequestURI(), type.split(";")[0],
                body.length, file.equals(entry) && !ex.getRequestURI().getPath().endsWith(entry.getFileName().toString())
                    ? " (client-side route, served the entry page)" : "");
        } catch (IOException | UncheckedIOException e) {
            try { send(ex, 500, "text/plain", new byte[0]); } catch (IOException ignored) { }
        } finally {
            lastActivity.set(System.nanoTime());
            inFlight.decrementAndGet();
        }
    }

    /** Maps a request path to a file under the root, or null; never escapes the root. */
    Path resolve(String rawPath) {
        String path = URLDecoder.decode(rawPath == null ? "/" : rawPath, StandardCharsets.UTF_8);
        if (path.indexOf('\0') >= 0) return null;
        Path p = root.resolve(path.replaceFirst("^/+", "")).normalize();
        if (!p.startsWith(root)) return null;
        try {
            if (Files.isDirectory(p)) p = p.resolve("index.html");
            if (Files.isRegularFile(p)) {
                Path real = p.toRealPath();
                return real.startsWith(root) ? real : null;
            }
        } catch (IOException e) {
            return null;
        }
        // client-side route (no extension): serve the entry page
        String last = p.getFileName() == null ? "" : p.getFileName().toString();
        return last.contains(".") ? null : entry;
    }

    String injectInto(String html) {
        Matcher m = HEAD.matcher(html);
        if (m.find()) return html.substring(0, m.end()) + inject + html.substring(m.end());
        m = HTML.matcher(html);
        if (m.find()) return html.substring(0, m.end()) + "<head>" + inject + "</head>" + html.substring(m.end());
        return inject + html;
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, body == null ? -1 : body.length);
        if (body != null) try (OutputStream out = ex.getResponseBody()) { out.write(body); }
    }

    private static String extension(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String encode(String segment) {
        return java.net.URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String resource(String name) {
        try (InputStream in = LocalServer.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("missing resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() { server.stop(0); }
}
