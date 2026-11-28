package vdoc.html;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalServerTest {

    @TempDir Path dir;

    private LocalServer server() throws Exception {
        Path site = Files.createDirectories(dir.resolve("site"));
        Files.writeString(site.resolve("index.html"), "<html><head><title>t</title></head><body>hi</body></html>");
        Files.writeString(site.resolve("app.js"), "x()");
        Files.writeString(dir.resolve("secret.txt"), "do not serve");
        return new LocalServer(site, site.resolve("index.html"), "<script>INJECTED</script>");
    }

    private static HttpResponse<String> get(LocalServer s, String path) throws Exception {
        URI base = s.entryUri();
        return HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
            .send(HttpRequest.newBuilder(base.resolve(path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void servesFilesAndInjectsIntoHtml() throws Exception {
        try (LocalServer s = server()) {
            var page = get(s, "/index.html");
            assertEquals(200, page.statusCode());
            assertTrue(page.body().startsWith("<html><head><script>INJECTED</script><title>"), page.body());
            var js = get(s, "/app.js");
            assertEquals("x()", js.body());
            assertTrue(js.headers().firstValue("content-type").orElse("").startsWith("text/javascript"));
        }
    }

    @Test
    void neverEscapesTheRoot() throws Exception {
        try (LocalServer s = server()) {
            assertNull(s.resolve("/../secret.txt"));
            assertNull(s.resolve("/%2e%2e/secret.txt"));
            assertNull(s.resolve("/..%2fsecret.txt"));
            assertEquals(404, get(s, "/missing.css").statusCode());
        }
    }

    @Test
    void clientSideRoutesFallBackToTheEntryPage() throws Exception {
        try (LocalServer s = server()) {
            var r = get(s, "/settings/profile");
            assertEquals(200, r.statusCode());
            assertTrue(r.body().contains("INJECTED"));
        }
    }

    @Test
    void injectsWithoutAHead() throws Exception {
        try (LocalServer s = server()) {
            assertEquals("<html><head>X</head><body>", new LocalServer(dir.resolve("site"), dir.resolve("site/index.html"), "X")
                .injectInto("<html><body>"));
            assertEquals("<script>INJECTED</script><p>bare", s.injectInto("<p>bare"));
        }
    }

    @Test
    void miniJsonReadsExtractorOutput() {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) MiniJson.parse(
            "{\"w\":800,\"items\":[{\"t\":\"a \\\"q\\\" \\u00e9\",\"bold\":true,\"r\":[1.5,-2,3e1,0]}],\"n\":null}");
        assertEquals(800.0, m.get("w"));
        @SuppressWarnings("unchecked")
        Map<String, Object> item = ((List<Map<String, Object>>) m.get("items")).getFirst();
        assertEquals("a \"q\" é", item.get("t"));
        assertEquals(List.of(1.5, -2.0, 30.0, 0.0), item.get("r"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{\"a\":1"));
    }
}
