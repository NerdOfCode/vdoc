package vdoc.html;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vdoc.core.Node;
import vdoc.renderer.FxRuntime;

/** The URL path, against a stand-in "remote" site (tests must not depend on the internet). */
class RemoteConvertTest {

    static HttpServer site;
    static final List<String> userAgents = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(FxRuntime.available(), "no JavaFX display");
        site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        site.createContext("/", ex -> {
            userAgents.add(ex.getRequestHeaders().getFirst("User-Agent"));
            String path = ex.getRequestURI().getPath();
            String type = "text/html; charset=utf-8", body;
            if (path.equals("/app.js")) {
                type = "text/javascript";
                // renders late, the way a client-side app does
                body = "setTimeout(() => { document.getElementById('out').textContent = 'Rendered by script'; }, 300);";
            } else {
                body = "<!doctype html><html><head><script src=\"/app.js\" defer></script></head>"
                    + "<body style=\"font-family:Helvetica\"><h1>Remote page</h1><p id=\"out\">pending</p>"
                    + "<a href=\"/about\" style=\"display:block;width:120px\">About</a></body></html>";
            }
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", type);
            ex.sendResponseHeaders(200, b.length);
            try (var o = ex.getResponseBody()) { o.write(b); }
        });
        site.start();
    }

    @AfterAll
    static void stop() { if (site != null) site.stop(0); }

    private static URI url() { return URI.create("http://127.0.0.1:" + site.getAddress().getPort() + "/"); }

    @Test
    void convertsAPageFromAUrlAfterItsScriptsRender() throws Exception {
        var r = new HtmlConverter(HtmlConverter.Options.DEFAULT.withViewport(800, 600)).convert(url());
        assertTrue(r.settled());
        List<String> texts = r.document().index().values().stream()
            .filter(Node.Text.class::isInstance).map(n -> ((Node.Text) n).text()).toList();
        assertEquals(List.of("Remote page", "Rendered by script", "About"), texts);
        var link = r.document().interactions().getFirst();
        assertEquals(url().resolve("/about").toString(), link.target(), "remote links are stored absolute");
        assertTrue(r.blocked().isEmpty(), "nothing is blocked for URLs");
        assertNull(r.document().source().sha256(), "no source file to hash");
    }

    @Test
    void sendsASafariUserAgentByDefault() throws Exception {
        userAgents.clear();
        new HtmlConverter(HtmlConverter.Options.DEFAULT.withViewport(800, 600)).convert(url());
        assertTrue(userAgents.stream().allMatch(HtmlConverter.Options.SAFARI::equals), userAgents.toString());
        userAgents.clear();
        new HtmlConverter(HtmlConverter.Options.DEFAULT.withViewport(800, 600).withUserAgent("vdoc-test")).convert(url());
        assertTrue(userAgents.stream().allMatch("vdoc-test"::equals), userAgents.toString());
    }

    @Test
    void rejectsNonHttpUrlsAndRoot() {
        var c = new HtmlConverter(HtmlConverter.Options.DEFAULT);
        assertThrows(IllegalArgumentException.class, () -> c.convert(URI.create("ftp://example.com/x.html")));
        var withRoot = new HtmlConverter(HtmlConverter.Options.DEFAULT.withRoot(java.nio.file.Path.of(".")));
        assertThrows(IllegalArgumentException.class, () -> withRoot.convert(url()));
    }
}
