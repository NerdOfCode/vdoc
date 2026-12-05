package vdoc.html;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vdoc.core.ImageDiff;
import vdoc.core.Node;
import vdoc.core.Rgb;
import vdoc.core.VDocCodec;
import vdoc.core.VDocument;
import vdoc.renderer.FxRuntime;
import vdoc.renderer.PngRenderer;

class HtmlConverterTest {

    @TempDir static Path site;

    static final String STATIC = """
        <!doctype html><html><head><meta charset="utf-8"><style>
          body { margin:0; font-family: Helvetica, sans-serif; background:#F6F7F9; color:#1F2328 }
          .card { background:#FFFFFF; border:1px solid #D0D7DE; border-radius:12px; margin:24px; padding:20px }
          .tag { text-transform:uppercase; font-size:12px; font-weight:700; color:#0969DA }
          .badge { background: oklch(0.6 0.2 25); color:#FFFFFF; padding:2px 8px; border-radius:99px }
          input { font-size:15px; padding:8px; border:1px solid #D0D7DE }
          .split { border-top:3px solid #CF222E; border-bottom:1px solid #D0D7DE; height:20px }
          .bottom { margin-top:1400px; padding:24px }
        </style></head><body>
          <div class="card">
            <div class="tag">Release notes</div>
            <h1>Exact “text” — wins ✓</h1>
            <p style="width:300px">This paragraph is long enough that it has to wrap onto more than one line in the card.</p>
            <ol><li>First step</li><li>Second step</li></ol>
            <input placeholder="you@example.com"> <span class="badge">Stable</span>
            <img src="dot.png" width="20" height="20">
            <svg width="24" height="24"><circle cx="12" cy="12" r="10" fill="#2DA44E"/></svg>
            <div class="split"></div>
          </div>
          <p dir="rtl" lang="ar" style="width:300px;margin:24px">هذا النطاق مخصص للاستخدام في أمثلة التوثيق دون الحاجة إلى إذن مسبق.</p>
          <div class="bottom">End of page</div>
        </body></html>""";

    static final String SPA = """
        <!doctype html><html><head><meta charset="utf-8"></head><body style="font-family:Helvetica">
          <div id="root">Loading…</div>
          <script type="module">
            const data = await (await fetch('/api/items.json')).json();
            setTimeout(() => {
              document.getElementById('root').innerHTML =
                data.map(d => `<p>${d}</p>`).join('') +
                `<p id="date">${new Date().toISOString().slice(0, 10)}</p>` +
                `<p id="rand">${Math.random().toFixed(6)}</p>`;
            }, 200);
          </script>
        </body></html>""";

    static final String OFFLINE = """
        <!doctype html><html><body><p>Still converts</p>
          <img src="https://example.com/remote.png">
          <script>fetch('https://example.org/track').catch(() => {});</script>
        </body></html>""";

    static final String LINKS = """
        <!doctype html><html><head><meta charset="utf-8"><style>
          body { margin:24px; font-family: Helvetica, sans-serif; font-size:16px; width:420px }
          .card { display:block; background:#EEF2FF; border-radius:8px; padding:12px; margin-top:16px }
        </style></head><body>
          <p>Read the <a href="docs/intro.html">introduction to the format</a>, then see what the
             <a href="https://example.com/spec?v=1&amp;x=2">full specification</a> says about how very
             long links like <a href="guide.html">this one, which goes on and on until it wraps</a> work.</p>
          <p><a href="#">Placeholder</a> and <a href="javascript:void(0)">script</a> links are dropped.</p>
          <a class="card" href="/cards/1"><b>Linked card</b><br>Its text sits inside the link.</a>
        </body></html>""";

    static HtmlConverter converter;

    @BeforeAll
    static void setUp() throws Exception {
        assumeTrue(FxRuntime.available(), "no JavaFX display");
        Files.writeString(site.resolve("static.html"), STATIC);
        Files.writeString(site.resolve("spa.html"), SPA);
        Files.writeString(site.resolve("offline.html"), OFFLINE);
        Files.writeString(site.resolve("links.html"), LINKS);
        Files.createDirectories(site.resolve("api"));
        Files.writeString(site.resolve("api/items.json"), "[\"Alpha item\", \"Beta item\"]");
        BufferedImage dot = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
        var g = dot.createGraphics();
        g.setColor(new java.awt.Color(0x8250DF));
        g.fillRect(0, 0, 20, 20);
        g.dispose();
        ImageIO.write(dot, "png", site.resolve("dot.png").toFile());
        converter = new HtmlConverter(HtmlConverter.Options.DEFAULT.withViewport(800, 600).withJavascript(true));
    }

    private static List<Node> nodes(VDocument d) { return List.copyOf(d.index().values()); }

    private static List<String> texts(VDocument d) {
        return nodes(d).stream().filter(Node.Text.class::isInstance).map(n -> ((Node.Text) n).text()).toList();
    }

    @Test
    void textIsExactAndInReadingOrder() throws Exception {
        VDocument doc = converter.convert(site.resolve("static.html")).document();
        List<String> t = texts(doc);
        int i = t.indexOf("RELEASE NOTES");
        assertTrue(i >= 0, "text-transform applied: " + t);
        assertEquals("Exact “text” — wins ✓", t.get(i + 1));
        String paragraph = String.join(" ", t.subList(i + 2, t.indexOf("1.")));
        assertEquals("This paragraph is long enough that it has to wrap onto more than one line in the card.", paragraph);
        assertTrue(t.indexOf("1.") + 1 == t.indexOf("First step"), "list markers precede their items: " + t);
        assertTrue(t.indexOf("2.") + 1 == t.indexOf("Second step"));
        assertTrue(t.contains("you@example.com"), "placeholder");
        assertTrue(t.contains("Stable"));
        assertEquals("End of page", t.getLast(), "the whole page, not just the viewport");
        // right-to-left text groups into whole lines, in logical order
        List<String> rtl = t.stream().filter(x -> x.contains("ال")).toList();
        assertTrue(rtl.size() >= 2 && rtl.size() <= 3, "a few lines, not one node per word: " + rtl);
        assertEquals("هذا النطاق مخصص للاستخدام في أمثلة التوثيق دون الحاجة إلى إذن مسبق.", String.join(" ", rtl));
    }

    @Test
    void wrappedBlocksBecomeParagraphs() throws Exception {
        VDocument doc = converter.convert(site.resolve("static.html")).document();
        List<Node.Para> paras = nodes(doc).stream().filter(Node.Para.class::isInstance).map(Node.Para.class::cast).toList();
        assertEquals(1, paras.size(), "only the wrapped paragraph; not the one-line heading or the right-to-left text: " + paras);
        Node.Para p = paras.getFirst();
        assertTrue(p.runs().size() >= 2);
        assertEquals("This paragraph is long enough that it has to wrap onto more than one line in the card.",
            String.join(" ", p.runs().stream().map(Node.Text::text).toList()));
        assertEquals(Node.Para.Align.LEFT, p.align());
        assertEquals(300, p.bounds().w(), "as wide as the block's content box");
    }

    @Test
    void hyperlinksBecomeOpenInteractions() throws Exception {
        VDocument doc = converter.convert(site.resolve("links.html")).document();
        var idx = doc.index();
        java.util.Map<String, List<String>> textsByUrl = new java.util.LinkedHashMap<>();
        for (var in : doc.interactions()) {
            assertTrue(in.isLink(), in.toString());
            String text = idx.get(in.on()) instanceof Node.Text t ? t.text() : idx.get(in.on()).getClass().getSimpleName();
            textsByUrl.computeIfAbsent(in.target(), k -> new java.util.ArrayList<>()).add(text);
        }
        assertEquals(List.of("docs/intro.html", "https://example.com/spec?v=1&x=2", "guide.html", "/cards/1"),
            List.copyOf(textsByUrl.keySet()), "local links as written, external ones absolute, placeholders dropped");
        assertEquals("introduction to the format", String.join(" ", textsByUrl.get("docs/intro.html")));
        assertTrue(textsByUrl.get("guide.html").size() >= 2, "a link that wraps is linked on every line");
        assertEquals("this one, which goes on and on until it wraps", String.join(" ", textsByUrl.get("guide.html")));
        assertEquals(List.of("Box"), textsByUrl.get("/cards/1"), "a linked card is one link on its box, not one per child");
        assertEquals(doc, vdoc.core.VDocCodec.parse(vdoc.core.VDocCodec.format(doc)));
    }

    @Test
    void stylesComeFromComputedCss() throws Exception {
        VDocument doc = converter.convert(site.resolve("static.html")).document();
        Node.Box card = nodes(doc).stream().filter(n -> n instanceof Node.Box b && b.radius() == 12)
            .map(Node.Box.class::cast).findFirst().orElseThrow();
        assertEquals(0xFFFFFF, doc.color(card.fill()).orElseThrow());
        assertEquals(0xD0D7DE, doc.color(card.stroke()).orElseThrow());
        assertEquals(1, card.strokeWidth());
        assertEquals(24, card.bounds().x());
        Node.Text h1 = nodes(doc).stream().filter(n -> n instanceof Node.Text t && t.text().startsWith("Exact"))
            .map(Node.Text.class::cast).findFirst().orElseThrow();
        assertEquals(32, h1.size());
        assertTrue(h1.bold());
        // oklch(0.6 0.2 25) is a red; check it was converted, not dropped
        Node.Box badge = nodes(doc).stream().filter(n -> n instanceof Node.Box b && b.radius() > 5 && b.bounds().h() < 30)
            .map(Node.Box.class::cast).findFirst().orElseThrow();
        int c = doc.color(badge.fill()).orElseThrow();
        assertTrue(Rgb.r(c) > 180 && Rgb.g(c) < 110 && Rgb.b(c) < 110, Rgb.hex(c));
        // unequal borders become separate rules
        assertTrue(nodes(doc).stream().anyMatch(n -> n instanceof Node.Line l && l.bounds().h() == 3
            && doc.color(l.color()).orElseThrow() == 0xCF222E), "3px top border");
    }

    @Test
    void imagesAndSvgBecomeRasterCrops() throws Exception {
        VDocument doc = converter.convert(site.resolve("static.html")).document();
        List<Node.Image> images = nodes(doc).stream().filter(Node.Image.class::isInstance).map(Node.Image.class::cast).toList();
        assertEquals(2, images.size(), "img and svg");
        Node.Image img = images.stream().filter(i -> i.bounds().w() == 20).findFirst().orElseThrow();
        BufferedImage px = ImageIO.read(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(img.data())));
        assertEquals(40, px.getWidth(), "rasters are kept at 2x for sharp display");
        assertEquals(0x8250DF, px.getRGB(20, 20) & 0xFFFFFF);
    }

    @Test
    void reconstructionMatchesWebKit() throws Exception {
        var r = converter.convert(site.resolve("static.html"));
        assertTrue(r.document().source().height() > 1400, "full page height");
        BufferedImage rendered = PngRenderer.render(r.document());
        double ssim = ImageDiff.compare(r.reference(), rendered).ssim();
        assertTrue(ssim > 0.9, "ssim " + ssim);
    }

    @Test
    void conversionIsDeterministic() throws Exception {
        String a = VDocCodec.format(converter.convert(site.resolve("spa.html")).document());
        String b = VDocCodec.format(converter.convert(site.resolve("spa.html")).document());
        assertEquals(a, b);
    }

    @Test
    void scriptedPagesRenderWithFrozenClockAndSeededRandom() throws Exception {
        var r = converter.convert(site.resolve("spa.html"));
        assertTrue(r.settled());
        List<String> t = texts(r.document());
        assertTrue(t.containsAll(List.of("Alpha item", "Beta item")), t.toString());
        assertTrue(t.contains("2026-01-01"), "frozen Date: " + t);
        assertFalse(t.contains("Loading…"));
    }

    @Test
    void scriptsAreOffByDefault() throws Exception {
        assertFalse(HtmlConverter.Options.DEFAULT.javascript());
        var r = new HtmlConverter(HtmlConverter.Options.DEFAULT.withViewport(800, 600))
            .convert(site.resolve("spa.html"));
        assertEquals(List.of("Loading…"), texts(r.document()));
        assertEquals(1, r.scriptsSkipped());
        assertEquals(0, converter.convert(site.resolve("spa.html")).scriptsSkipped(), "nothing skipped with --js");
    }

    @Test
    void localPagesCannotReachOtherLoopbackServices() throws Exception {
        var hits = new java.util.concurrent.atomic.AtomicInteger();
        var other = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        other.createContext("/", ex -> { hits.incrementAndGet(); ex.sendResponseHeaders(204, -1); ex.close(); });
        other.start();
        try {
            int port = other.getAddress().getPort();
            Files.writeString(site.resolve("probe.html"), "<!doctype html><html><body><p>Probe</p>"
                + "<img src=\"http://127.0.0.1:" + port + "/img.png\">"
                + "<img src=\"http://localhost:" + port + "/img2.png\">"
                + "<script>fetch('http://127.0.0.1:" + port + "/api').catch(() => {});</script></body></html>");
            var r = converter.convert(site.resolve("probe.html"));
            assertEquals(0, hits.get(), "the other loopback server was reached");
            assertTrue(r.blocked().contains("http://127.0.0.1:" + port + "/img.png"), r.blocked().toString());
            assertTrue(r.blocked().contains("http://127.0.0.1:" + port + "/api"), r.blocked().toString());
        } finally {
            other.stop(0);
        }
    }

    @Test
    void remoteRequestsAreBlockedAndReported() throws Exception {
        var r = converter.convert(site.resolve("offline.html"));
        assertTrue(texts(r.document()).contains("Still converts"));
        assertTrue(r.blocked().contains("https://example.com/remote.png"), r.blocked().toString());
        assertTrue(r.blocked().contains("https://example.org/track"), r.blocked().toString());
    }
}
