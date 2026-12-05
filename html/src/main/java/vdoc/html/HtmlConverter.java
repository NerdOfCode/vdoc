package vdoc.html;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.net.URI;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.WritableImage;
import javafx.scene.transform.Scale;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import vdoc.core.Anchors;
import vdoc.core.Bounds;
import vdoc.core.ImageData;
import vdoc.core.Interaction;
import vdoc.core.Log;
import vdoc.core.Node;
import vdoc.core.Palette;
import vdoc.core.VDocument;
import vdoc.renderer.FxRuntime;

/**
 * Converts a local HTML page into a {@link VDocument} by reading the laid-out DOM in JavaFX's embedded
 * WebKit. Text, colors, borders and radii come straight from computed styles; images, SVG, canvas,
 * icon glyphs and CSS background images are kept as raster crops.
 *
 * <p>Page scripts are off unless {@link Options#javascript()} is set. A local page ({@link #convert(Path)})
 * is served from 127.0.0.1 and can reach nothing but that server; with scripts on, the clock is frozen and
 * {@code Math.random} seeded before they run, so it converts the same way each time. A remote page
 * ({@link #convert(URI)}) loads straight from its server with network access to its own origin and to
 * public addresses only (see {@link NetworkGuard}); nothing can be injected ahead of its scripts, so its
 * output can differ between runs. Conversion waits until the DOM and the network have been quiet for
 * {@link Options#settleMillis()}, or until {@link Options#timeoutMillis()}, which bounds only that wait.
 *
 * <p>The page runs in this JVM. Its limits are filters inside the process, not an OS sandbox.
 */
public final class HtmlConverter {

    static {
        // the legacy loader honors ProxySelector, which is how NetworkGuard blocks remote requests;
        // must be set before WebKit initializes
        System.setProperty("com.sun.webkit.useHTTP2Loader", "false");
    }

    /**
     * @param userAgent sent with every request; null keeps WebKit's own ("JavaFX … PPC Mac OS X")
     * @param serverPort loopback port for a local page's server; 0 picks a free one
     * @param egressProxy for URLs: send every request through this HTTP proxy (an {@link EgressProxy})
     *                    instead of connecting directly; null connects directly
     */
    public record Options(int width, int height, boolean javascript, long timeoutMillis, long settleMillis,
                          int maxHeight, int imageScale, Path root, String userAgent, int serverPort,
                          InetSocketAddress egressProxy) {
        /** A current Safari on macOS, which is what this WebKit build actually is. */
        public static final String SAFARI = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.4 Safari/605.1.15";
        public static final Options DEFAULT = new Options(1280, 800, false, 15_000, 500, 20_000, 2, null, SAFARI, 0, null);

        public Options {
            if (width < 100 || height < 100) throw new IllegalArgumentException("viewport must be at least 100x100");
            if (imageScale < 1 || imageScale > 4) throw new IllegalArgumentException("image scale must be 1..4");
            if (serverPort < 0 || serverPort > 65535) throw new IllegalArgumentException("bad server port " + serverPort);
        }

        public Options withViewport(int w, int h) { return new Options(w, h, javascript, timeoutMillis, settleMillis, maxHeight, imageScale, root, userAgent, serverPort, egressProxy); }
        public Options withJavascript(boolean js) { return new Options(width, height, js, timeoutMillis, settleMillis, maxHeight, imageScale, root, userAgent, serverPort, egressProxy); }
        public Options withTimeout(long ms) { return new Options(width, height, javascript, ms, settleMillis, maxHeight, imageScale, root, userAgent, serverPort, egressProxy); }
        public Options withRoot(Path r) { return new Options(width, height, javascript, timeoutMillis, settleMillis, maxHeight, imageScale, r, userAgent, serverPort, egressProxy); }
        public Options withUserAgent(String ua) { return new Options(width, height, javascript, timeoutMillis, settleMillis, maxHeight, imageScale, root, ua, serverPort, egressProxy); }
        public Options withServerPort(int port) { return new Options(width, height, javascript, timeoutMillis, settleMillis, maxHeight, imageScale, root, userAgent, port, egressProxy); }
        public Options withEgressProxy(InetSocketAddress proxy) { return new Options(width, height, javascript, timeoutMillis, settleMillis, maxHeight, imageScale, root, userAgent, serverPort, proxy); }
    }

    /**
     * @param reference the page as WebKit painted it, at document size; useful for {@code validate}
     * @param blocked URLs the page tried to load and was not allowed to
     * @param settled false if the timeout hit before the page went quiet
     * @param truncated true if the page was taller than {@link Options#maxHeight()}
     * @param scriptsSkipped {@code <script>} elements that did not run because scripts were off
     */
    public record Result(VDocument document, BufferedImage reference, List<String> blocked, boolean settled,
                         boolean truncated, int scriptsSkipped) {}

    private static final String SHIM = LocalServer.resource("/vdoc/html/shim.js");
    private static final String EXTRACT = LocalServer.resource("/vdoc/html/extract.js");
    private static final String INJECT = "<style>::-webkit-scrollbar{width:0!important;height:0!important}</style><script>"
        + SHIM + "</script>";
    /** Mutation tracker alone (the full shim also freezes the clock, which only works before page scripts). */
    private static final String TRACKER = "if(!window.__vdoc){window.__vdoc={last:performance.now()};"
        + "new MutationObserver(()=>{window.__vdoc.last=performance.now();}).observe(document,"
        + "{subtree:true,childList:true,attributes:true,characterData:true});}";
    private static final String FREEZE_MOTION = "*,*::before,*::after{animation-duration:0s!important;"
        + "animation-delay:0s!important;animation-iteration-count:1!important;transition:none!important;"
        + "caret-color:transparent!important}";
    private static final String HIDE_TEXT = "*,*::before,*::after,::placeholder{color:transparent!important;"
        + "-webkit-text-fill-color:transparent!important;text-shadow:none!important;"
        + "text-decoration-color:transparent!important}";
    private static final String HIDE_FIXED = "[data-vdoc-fixed]{visibility:hidden!important}";

    private final Options opt;

    public HtmlConverter(Options options) {
        this.opt = options;
    }

    /** Converts a local page, offline. */
    public Result convert(Path html) throws IOException {
        Path entry = html.toAbsolutePath().normalize();
        if (!Files.isRegularFile(entry)) throw new java.nio.file.NoSuchFileException(html.toString());
        Path root = opt.root() != null ? opt.root().toAbsolutePath().normalize() : entry.getParent();
        String sha = sha256(Files.readAllBytes(entry));
        Log.debug("convert", "local page %s, site root %s (offline)", entry, root);
        FxRuntime.start();
        try (LocalServer server = new LocalServer(root, entry, opt.javascript() ? INJECT : INJECT.substring(0, INJECT.indexOf("<script>")), opt.serverPort());
             NetworkGuard guard = NetworkGuard.offline(server.entryUri())) {
            return run(server.entryUri().toString(), sha, false, page -> waitForLocalSettle(page, server), guard::blocked);
        }
    }

    /** Converts a page fetched from the web ({@code http} or {@code https}), with network access. */
    public Result convert(URI url) throws IOException {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) throw new IllegalArgumentException("not an http(s) URL: " + url);
        if (opt.root() != null) throw new IllegalArgumentException("--root applies to local files only");
        Log.debug("convert", "remote page %s (network enabled: its own origin and public addresses)", url);
        FxRuntime.start();
        try (NetworkGuard guard = NetworkGuard.publicOnly(url, opt.egressProxy())) {
            return run(url.toString(), null, true, this::waitForRemoteSettle, guard::blocked);
        }
    }

    @FunctionalInterface
    private interface Settle {
        boolean await(Page page) throws IOException;
    }

    private Result run(String url, String sha, boolean remote, Settle settle,
                       java.util.function.Supplier<List<String>> blocked) throws IOException {
        Log.debug("convert", "viewport %dx%d, javascript %s, timeout %d ms, settle %d ms, user agent %s",
            opt.width(), opt.height(), opt.javascript() ? "on" : "off", opt.timeoutMillis(), opt.settleMillis(),
            opt.userAgent() == null ? "(WebKit default)" : Log.clip(opt.userAgent(), 60));
        Page page = FxRuntime.call(() -> new Page(opt, remote));
        try {
            Log.debug("convert", "loading %s", url);
            FxRuntime.call(() -> { page.engine.load(url); return null; });
            long t0 = System.nanoTime();
            boolean settled = settle.await(page);
            Log.debug("convert", settled ? "page settled after %d ms" : "page did not settle; giving up after %d ms",
                (System.nanoTime() - t0) / 1_000_000);
            FxRuntime.call(() -> { page.addStyle(FREEZE_MOTION); page.engine.executeScript("window.scrollTo(0,0)"); return null; });
            int scriptsSkipped = opt.javascript() ? 0
                : num(FxRuntime.call(() -> page.engine.executeScript("document.scripts.length")));
            page.frames(3);

            String json;
            try (var t = Log.time("convert", "DOM extraction")) {
                json = FxRuntime.call(() -> (String) page.engine.executeScript(EXTRACT));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) MiniJson.parse(json);
            int w = num(data.get("w")), fullH = num(data.get("h"));
            boolean truncated = fullH > opt.maxHeight();
            int h = Math.min(fullH, opt.maxHeight());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
            if (Log.on()) {
                Map<String, Integer> kinds = new TreeMap<>();
                items.forEach(i -> kinds.merge((String) i.get("k"), 1, Integer::sum));
                Log.debug("convert", "page %dx%d (document height %d), background %s, items %s, %d bytes of JSON",
                    w, h, fullH, data.get("bg"), kinds, json.length());
                for (Map<String, Object> i : items) {
                    if ("text".equals(i.get("k"))) Log.debug("text", "%-40s at %s size %d%s color %s",
                        "\"" + Log.clip((String) i.get("t"), 38) + "\"", bounds(i.get("r"), true), num(i.get("size")),
                        Boolean.TRUE.equals(i.get("bold")) ? " bold" : "", i.get("color"));
                }
            }

            BufferedImage reference;
            try (var t = Log.time("convert", "reference snapshot")) {
                reference = page.capture(w, h, opt.imageScale(), null);
            }
            boolean needsBare = items.stream().anyMatch(i -> "raster".equals(i.get("k")) && "bare".equals(i.get("src")));
            BufferedImage bare = null;
            if (needsBare) {
                try (var t = Log.time("convert", "text-free snapshot")) {
                    bare = page.capture(w, h, opt.imageScale(), HIDE_TEXT);
                }
            }

            // links into a local site are kept as written; the loopback URL means nothing afterwards
            String localOrigin = remote ? null : URI.create(url).resolve("/").toString();
            VDocument doc = build(items, w, h, (String) data.get("bg"), sha, reference, bare, localOrigin);
            return new Result(doc, scaleDown(reference, w, h), blocked.get(), settled, truncated, scriptsSkipped);
        } finally {
            FxRuntime.call(() -> { page.close(); return null; });
        }
    }

    // ---------------------------------------------------------------- loading

    /**
     * Waits until the page is ours (not the initial blank document), parsed, has loaded its fonts, has
     * had no DOM mutations and no local requests for the settle window. WebKit's load worker is not
     * used as a signal: it can stay RUNNING indefinitely, e.g. for modules with top-level await.
     */
    private boolean waitForLocalSettle(Page page, LocalServer server) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(opt.timeoutMillis());
        long quiet = TimeUnit.MILLISECONDS.toNanos(opt.settleMillis());
        String origin = server.entryUri().resolve("/").toString();
        String probe = "(()=>{if(!location.href.startsWith(" + jsString(origin) + ")||document.readyState==='loading')return false;"
            + "if(document.fonts&&document.fonts.status!=='loaded')return false;"
            + (opt.javascript() ? "const v=window.__vdoc;return !!v&&performance.now()-v.last>=" + opt.settleMillis() + ";" : "return true;")
            + "})()";
        long lastLog = 0;
        while (System.nanoTime() < deadline) {
            sleep(100);
            Object[] st = FxRuntime.call(() -> {
                Worker.State s = page.engine.getLoadWorker().getState();
                Object ready = s == Worker.State.FAILED || s == Worker.State.CANCELLED ? Boolean.FALSE : page.engine.executeScript(probe);
                return new Object[]{s, ready};
            });
            Worker.State s = (Worker.State) st[0];
            if (s == Worker.State.FAILED || s == Worker.State.CANCELLED) {
                Throwable t = FxRuntime.call(() -> page.engine.getLoadWorker().getException());
                throw new IOException("page failed to load" + (t == null ? "" : ": " + t.getMessage()));
            }
            if (Boolean.TRUE.equals(st[1]) && server.idle(quiet)) return true;
            if (System.nanoTime() - lastLog > 1_000_000_000L) {
                lastLog = System.nanoTime();
                Log.debug("convert", "waiting: loader %s, page quiet %s, network idle %s", s, st[1], server.idle(quiet));
            }
        }
        return false;
    }

    /**
     * Remote pages: the requests can't be watched on a server of ours, so the network counts as quiet
     * once the number of loaded resources (Resource Timing) has not changed for the settle window.
     */
    private boolean waitForRemoteSettle(Page page) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(opt.timeoutMillis());
        long quiet = TimeUnit.MILLISECONDS.toNanos(opt.settleMillis());
        String probe = "(()=>{if(!/^https?:$/.test(location.protocol)||document.readyState==='loading')return null;"
            + TRACKER + "const fonts=!document.fonts||document.fonts.status==='loaded';"
            + "const n=performance.getEntriesByType?performance.getEntriesByType('resource').length:0;"
            + "return (fonts?1:0)+','+(performance.now()-window.__vdoc.last)+','+n;})()";
        long lastCount = -1, countChanged = System.nanoTime();
        while (System.nanoTime() < deadline) {
            sleep(100);
            Object[] st = FxRuntime.call(() -> {
                Worker.State s = page.engine.getLoadWorker().getState();
                Object r = s == Worker.State.FAILED || s == Worker.State.CANCELLED ? null : page.engine.executeScript(probe);
                return new Object[]{s, r};
            });
            Worker.State s = (Worker.State) st[0];
            if (s == Worker.State.FAILED || s == Worker.State.CANCELLED) {
                Throwable t = FxRuntime.call(() -> page.engine.getLoadWorker().getException());
                throw new IOException("page failed to load" + (t == null ? "" : ": " + t.getMessage()));
            }
            if (!(st[1] instanceof String r)) continue;
            String[] f = r.split(",");
            long count = Long.parseLong(f[2]);
            if (count != lastCount) { lastCount = count; countChanged = System.nanoTime(); }
            boolean fonts = f[0].equals("1");
            boolean domQuiet = Double.parseDouble(f[1]) >= opt.settleMillis();
            if (fonts && domQuiet && System.nanoTime() - countChanged >= quiet) return true;
            Log.debug("convert", "waiting: fonts %s, DOM quiet %s, %d resources loaded", fonts ? "loaded" : "loading",
                domQuiet, count);
        }
        return false;
    }

    /** Offscreen WebView sized to the viewport. All methods except {@link #frames}/{@link #capture} run on the FX thread. */
    private static final class Page {
        final Stage stage = new Stage();
        final WebView view = new WebView();
        final WebEngine engine = view.getEngine();
        final int vw, vh;

        Page(Options o, boolean remote) {
            vw = o.width();
            vh = o.height();
            engine.setJavaScriptEnabled(o.javascript());
            if (o.userAgent() != null) engine.setUserAgent(o.userAgent());
            if (remote) {
                // best effort: start watching DOM mutations as soon as each document exists
                engine.documentProperty().addListener((obs, old, doc) -> {
                    if (doc != null) {
                        try { engine.executeScript(TRACKER); } catch (RuntimeException ignored) { }
                    }
                });
            }
            view.setContextMenuEnabled(false);
            view.setPrefSize(vw, vh);
            // WebKit only lays out and paints inside a real window, so there must be one. macOS pulls
            // off-screen windows back onto the screen, so make it invisible instead: no decorations,
            // fully transparent. Snapshots render the scene graph and are unaffected by opacity.
            stage.initStyle(StageStyle.UNDECORATED);
            stage.setOpacity(0);
            stage.setScene(new Scene(view, vw, vh));
            stage.show();
        }

        void addStyle(String css) {
            engine.executeScript("(()=>{const s=document.createElement('style');s.setAttribute('data-vdoc','');"
                + "s.textContent=" + jsString(css) + ";(document.head||document.documentElement).appendChild(s);})()");
        }

        void removeStyles() {
            engine.executeScript("document.querySelectorAll('style[data-vdoc]').forEach(s=>s.remove())");
        }

        /** Blocks the calling (non-FX) thread until {@code n} frames have been rendered. */
        void frames(int n) {
            CompletableFuture<Void> f = new CompletableFuture<>();
            Platform.runLater(() -> new AnimationTimer() {
                int count;
                @Override public void handle(long now) {
                    if (++count >= n) { stop(); f.complete(null); }
                }
            }.start());
            f.join();
        }

        /**
         * Paints the whole document by scrolling through it one viewport at a time. Fixed and sticky
         * elements are kept only in the first tile so they are not repeated down the page.
         */
        BufferedImage capture(int w, int h, int scale, String extraCss) {
            Log.debug("convert", "painting %dx%d at %dx in %d viewport tiles", w, h, scale, (h + vh - 1) / vh);
            FxRuntime.call(() -> { if (extraCss != null) addStyle(extraCss); addStyle(FREEZE_MOTION); return null; });
            BufferedImage out = new BufferedImage(w * scale, h * scale, BufferedImage.TYPE_INT_RGB);
            var g = out.createGraphics();
            try {
                for (int y = 0; y < h; y += vh) {
                    final int target = y;
                    final boolean first = y == 0;
                    FxRuntime.call(() -> {
                        if (!first) addStyle(HIDE_FIXED);
                        engine.executeScript("window.scrollTo(0," + target + ")");
                        return null;
                    });
                    frames(3);
                    Object[] shot = FxRuntime.call(() -> {
                        int actual = ((Number) engine.executeScript("window.scrollY")).intValue();
                        SnapshotParameters p = new SnapshotParameters();
                        p.setTransform(new Scale(scale, scale));
                        WritableImage img = view.snapshot(p, null);
                        return new Object[]{actual, SwingFXUtils.fromFXImage(img, null)};
                    });
                    int actual = (Integer) shot[0];
                    g.drawImage((BufferedImage) shot[1], 0, actual * scale, null);
                }
            } finally {
                g.dispose();
                FxRuntime.call(() -> { removeStyles(); engine.executeScript("window.scrollTo(0,0)"); return null; });
            }
            return out;
        }

        void close() {
            engine.load(null);
            stage.close();
        }
    }

    // ---------------------------------------------------------------- building

    private static final class Item {
        final Map<String, Object> raw;
        final int index;
        final List<Item> children = new ArrayList<>();

        Item(Map<String, Object> raw, int index) { this.raw = raw; this.index = index; }

        String kind() { return (String) raw.get("k"); }
        int z() { return num(raw.get("z")); }
        /** Document position; list markers carry an explicit one so they sort before their item. */
        double order() { return raw.get("ord") instanceof Number n ? n.doubleValue() : index; }
    }

    private VDocument build(List<Map<String, Object>> raw, int w, int h, String bg, String sha,
                            BufferedImage reference, BufferedImage bare, String localOrigin) {
        Item root = new Item(Map.of("k", "box"), -1);
        List<Item> all = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) all.add(new Item(raw.get(i), i));
        for (Item it : all) {
            int p = num(it.raw.get("p"));
            (p < 0 ? root : all.get(p)).children.add(it);
        }
        Builder b = new Builder(new Bounds(0, 0, w, h), reference, bare, localOrigin);
        List<Node> kids = new ArrayList<>();
        for (Item c : paintOrder(root.children)) {
            Node n = b.toNode(c, null);
            if (n != null) kids.add(n);
        }
        Node.Box rootBox = new Node.Box("n0", b.page, null, false, bg, null, 0, 0, null, kids);
        if (!b.links.isEmpty()) Log.debug("convert", "%d links", b.links.size());
        VDocument doc = new VDocument(VDocument.FORMAT, new VDocument.Source(w, h, sha), bg, new TreeMap<>(),
            Anchors.infer(rootBox), b.links);
        return Palette.compact(doc);
    }

    /**
     * Reading (DOM) order, except that an element with a higher stacking level is moved after any later
     * sibling it overlaps that sits lower, so it still paints on top. Non-overlapping elements, such as a
     * sticky header above the content, keep their reading position.
     */
    private static List<Item> paintOrder(List<Item> items) {
        List<Item> out = new ArrayList<>(items);
        out.sort(Comparator.comparingDouble(Item::order));
        for (int i = 0; i < out.size(); i++) {
            Item a = out.get(i);
            int last = -1;
            for (int j = i + 1; j < out.size(); j++) {
                Item b = out.get(j);
                if (b.z() < a.z() && bounds(a).intersects(bounds(b))) last = j;
            }
            if (last > i) {
                out.remove(i);
                out.add(last, a);
                i--;
            }
        }
        return out;
    }

    /** Turns items into nodes, numbering them and collecting their links. */
    private final class Builder {
        final Bounds page;
        final BufferedImage reference, bare;
        final String localOrigin;
        final List<Interaction> links = new ArrayList<>();
        private int next = 1;

        Builder(Bounds page, BufferedImage reference, BufferedImage bare, String localOrigin) {
            this.page = page;
            this.reference = reference;
            this.bare = bare;
            this.localOrigin = localOrigin;
        }

        /**
         * @param parentLink the link of the enclosing node; a node only gets its own {@code open} when its
         *     link differs, since a click inside a linked node reaches it anyway
         */
        Node toNode(Item it, String parentLink) {
            Bounds b = clip(bounds(it), page);
            if (b == null) return null;
            String id = "n" + next++;
            String link = link(it);
            int at = links.size(); // a parent's link reads before its children's
            Node node = switch (it.kind()) {
                case "box" -> {
                    List<Node> kids = new ArrayList<>();
                    for (Item c : paintOrder(it.children)) {
                        Node n = toNode(c, link);
                        if (n != null) kids.add(n);
                    }
                    String stroke = (String) it.raw.get("stroke");
                    yield new Node.Box(id, b, null, false, (String) it.raw.get("fill"), stroke,
                        stroke == null ? 0 : num(it.raw.get("sw")), num(it.raw.get("rad")), null, kids);
                }
                case "para" -> {
                    List<Node> kids = new ArrayList<>();
                    for (Item c : paintOrder(it.children)) {
                        Node n = toNode(c, link);
                        if (n != null) kids.add(n);
                    }
                    yield kids.isEmpty() ? null : new Node.Para(id, b, null, false,
                        Node.Para.Align.parse((String) it.raw.get("al")), kids);
                }
                case "text" -> new Node.Text(id, b, null, false, (String) it.raw.get("t"), num(it.raw.get("size")),
                    Boolean.TRUE.equals(it.raw.get("bold")), (String) it.raw.get("color"), null);
                case "line" -> new Node.Line(id, b, null, false, (String) it.raw.get("color"));
                case "raster" -> {
                    BufferedImage src = "bare".equals(it.raw.get("src")) && bare != null ? bare : reference;
                    String data = crop(src, b, opt.imageScale());
                    Log.debug("convert", "raster crop %s from %s snapshot: %s, %d bytes of base64", b,
                        src == bare ? "text-free" : "reference", data == null ? "-" : ImageData.format(data), data == null ? 0 : data.length());
                    yield data == null ? null : new Node.Image(id, b, null, false, data);
                }
                default -> throw new IllegalStateException("unknown item kind " + it.kind());
            };
            // only nodes that made it onto the page can carry a link
            if (node != null && link != null && !link.equals(parentLink)) links.add(at, Interaction.link(id, link));
            return node;
        }

        /** The URL to store for an item's link, or null: placeholders and script links are dropped. */
        private String link(Item it) {
            if (!(it.raw.get("href") instanceof String href) || !(it.raw.get("raw") instanceof String raw)) return null;
            if (raw.isEmpty() || raw.equals("#") || raw.toLowerCase(java.util.Locale.ROOT).startsWith("javascript:")) return null;
            return localOrigin != null && href.startsWith(localOrigin) ? raw : href;
        }
    }

    /**
     * Fractional CSS rect to whole pixels. Shapes round each edge to the nearest pixel, as WebKit
     * snaps them when painting; text ink is floored/ceiled so no glyph is cut off.
     */
    private static Bounds bounds(Object r, boolean ink) {
        List<?> a = (List<?>) r;
        double x = ((Number) a.get(0)).doubleValue(), y = ((Number) a.get(1)).doubleValue();
        double w = ((Number) a.get(2)).doubleValue(), h = ((Number) a.get(3)).doubleValue();
        int x0, y0, x1, y1;
        if (ink) {
            x0 = (int) Math.floor(x + 1e-6); y0 = (int) Math.floor(y + 1e-6);
            x1 = (int) Math.ceil(x + w - 1e-6); y1 = (int) Math.ceil(y + h - 1e-6);
        } else {
            x0 = (int) Math.round(x); y0 = (int) Math.round(y);
            x1 = (int) Math.round(x + w); y1 = (int) Math.round(y + h);
        }
        return new Bounds(x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0));
    }

    private static Bounds bounds(Item it) { return bounds(it.raw.get("r"), "text".equals(it.kind())); }

    private static Bounds clip(Bounds b, Bounds page) {
        int x0 = Math.max(b.x(), page.x()), y0 = Math.max(b.y(), page.y());
        int x1 = Math.min(b.right(), page.right()), y1 = Math.min(b.bottom(), page.bottom());
        return x1 > x0 && y1 > y0 ? new Bounds(x0, y0, x1 - x0, y1 - y0) : null;
    }

    private static String crop(BufferedImage src, Bounds b, int scale) {
        int x = b.x() * scale, y = b.y() * scale;
        int w = Math.min(b.w() * scale, src.getWidth() - x), h = Math.min(b.h() * scale, src.getHeight() - y);
        if (w <= 0 || h <= 0) return null;
        BufferedImage sub = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        sub.setRGB(0, 0, w, h, src.getRGB(x, y, w, h, null, 0, w), 0, w);
        return ImageData.encode(sub);
    }

    private static BufferedImage scaleDown(BufferedImage img, int w, int h) {
        if (img.getWidth() == w && img.getHeight() == h) return img;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static int num(Object o) {
        return o == null ? 0 : (int) Math.round(((Number) o).doubleValue());
    }

    static String jsString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '<' -> b.append("\\u003C");
                default -> b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
