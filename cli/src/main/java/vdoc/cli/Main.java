package vdoc.cli;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.imageio.ImageIO;
import vdoc.core.ImageDiff;
import vdoc.core.Log;
import vdoc.core.Node;
import vdoc.core.VDocCodec;
import vdoc.core.VDocument;
import vdoc.interpreter.Interpreter;
import vdoc.interpreter.TesseractTextDetector;
import vdoc.interpreter.TextDetector;
import vdoc.renderer.FxRuntime;
import vdoc.renderer.FxScene;
import vdoc.renderer.PngRenderer;
import vdoc.renderer.Viewer;

/** Command-line entry point. */
public final class Main {

    static final String USAGE = """
        usage: vdoc [-v] <command> [options]

          -v, --verbose           print debug information to stderr (any command, any position)

          capture <screenshot.png> -o <page.vdoc>   interpret a screenshot
              --no-ocr            skip text recognition (text becomes raster fallback)
              --no-images         never emit raster fallback nodes
              --tessdata <dir>    tesseract language data directory
              --lang <code>       OCR language (default: eng)
              --scale <n>         pixels per display point (default: from the PNG's DPI,
                                  e.g. 2 for a Retina screenshot; 1 if unrecorded)
              --view              open the result in the viewer afterwards
          convert <page.html|URL> -o <page.vdoc>    convert an HTML page: a local file (offline)
                                                    or an http(s) URL (fetched over the network)
              --width <px> --height <px>   viewport (default: 1280x800); the whole page is captured
              --js                run the page's scripts (default: off; SPAs need it; trusted pages only)
              --root <dir>        directory served as the site root (local files; default: the page's folder)
              --user-agent <ua>   User-Agent to send (default: Safari on macOS)
              --timeout <ms>      stop waiting for the page to settle (default: 15000)
              --reference <png>   also save WebKit's own rendering, for `validate`
              --view              open the result in the viewer afterwards
          view <page.vdoc>                          open the interactive viewer at on-screen size
              --font <family>     font family (default: System)
          render <page.vdoc> -o <output.png>        render to an image, in image pixels
              --width <px> --height <px>   viewport size (default: source size; with only
                                  --width, the height fits the rewrapped content)
              --font <family>
          validate <page.vdoc> <original.png>       compare a reconstruction to its source
              --min-ssim <0..1>   fail below this score (default: 0.85)
              -o <render.png>     also save the reconstruction
        """;

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] rawArgs, PrintStream out, PrintStream err) {
        // the verbose flag is global: accepted before or after the command
        List<String> all = new java.util.ArrayList<>(Arrays.asList(rawArgs));
        boolean verbose = all.removeIf(x -> x.equals("-v") || x.equals("--verbose"));
        String[] argv = all.toArray(String[]::new);
        if (argv.length == 0 || Set.of("-h", "--help", "help").contains(argv[0])) {
            out.print(USAGE);
            return argv.length == 0 ? 2 : 0;
        }
        if (verbose) {
            Log.enable(err);
            Log.debug("cli", "vdoc %s, java %s (%s), %s %s/%s", argv[0], System.getProperty("java.version"),
                System.getProperty("java.vendor"), System.getProperty("os.name"), System.getProperty("os.version"),
                System.getProperty("os.arch"));
            Log.debug("cli", "arguments %s", Arrays.asList(argv).subList(1, argv.length));
        }
        List<String> rest = Arrays.asList(argv).subList(1, argv.length);
        try {
            return switch (argv[0]) {
                case "capture" -> capture(new Args(rest, Set.of("--no-ocr", "--no-images", "--view"),
                    Set.of("--output", "--tessdata", "--lang", "--scale")), out);
                case "convert" -> convert(new Args(rest, Set.of("--js", "--view"),
                    Set.of("--output", "--width", "--height", "--root", "--timeout", "--reference", "--user-agent")), out, err);
                case "view" -> view(new Args(rest, Set.of(), Set.of("--font")));
                case "render" -> render(new Args(rest, Set.of(), Set.of("--output", "--width", "--height", "--font")), out);
                case "validate" -> validate(new Args(rest, Set.of(), Set.of("--output", "--min-ssim", "--font")), out);
                default -> throw new Args.UsageException("unknown command: " + argv[0]);
            };
        } catch (Args.UsageException e) {
            err.println("vdoc: " + e.getMessage());
            err.print(USAGE);
            return 2;
        } catch (NoSuchFileException e) {
            err.println("vdoc: no such file: " + e.getFile());
            if (verbose) e.printStackTrace(err);
            return 3;
        } catch (IOException | RuntimeException | LinkageError e) {
            err.println("vdoc: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            if (verbose) e.printStackTrace(err);
            else err.println("vdoc: run with -v for details");
            return 3;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 3;
        } finally {
            if (verbose) Log.disable();
        }
    }

    /** Writes the document, then opens it in the viewer when {@code --view} was given. */
    private static void writeAndMaybeView(Args a, VDocument doc, Path dest, PrintStream out) throws IOException {
        VDocCodec.write(doc, dest);
        Log.debug("cli", "wrote %s (%d bytes)", dest, Files.size(dest));
        out.println(summary(doc) + " -> " + dest);
        if (a.flag("--view")) {
            out.flush();
            try {
                Viewer.show(doc, dest.getFileName().toString(), FxScene.DEFAULT_FONT);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static int capture(Args a, PrintStream out) throws IOException {
        Path in = Path.of(a.positional(0, "screenshot path"));
        Path dest = Path.of(a.require("--output"));
        // macOS fixes Dock/no-Dock at toolkit start, so the viewer must be decided up front
        if (a.flag("--view")) FxRuntime.startInteractive();
        TextDetector text = TextDetector.NONE;
        if (!a.flag("--no-ocr")) {
            Path tessdata = a.get("--tessdata") != null ? Path.of(a.get("--tessdata"))
                : TesseractTextDetector.locateTessdata().orElseThrow(() -> new IllegalStateException(
                    "tesseract language data not found; install tesseract (brew install tesseract), "
                        + "pass --tessdata <dir>, or use --no-ocr"));
            text = new TesseractTextDetector(tessdata, a.get("--lang") == null ? "eng" : a.get("--lang"), 50);
        }
        var opts = Interpreter.Options.DEFAULT;
        if (a.flag("--no-images")) opts = new Interpreter.Options(opts.colorTolerance(), opts.minSide(), false, opts.minImagePixels());
        VDocument doc;
        try {
            doc = new Interpreter(text, opts).interpret(in);
        } catch (UnsatisfiedLinkError e) {
            throw new IllegalStateException("could not load the tesseract library (" + e.getMessage()
                + "); install tesseract or use --no-ocr");
        }
        if (a.get("--scale") != null) {
            double s = a.doubleOr("--scale", 1);
            if (!(s > 0)) throw new Args.UsageException("--scale expects a positive number, got " + a.get("--scale"));
            doc = doc.withScale(s);
        }
        writeAndMaybeView(a, doc, dest, out);
        return 0;
    }

    private static int convert(Args a, PrintStream out, PrintStream err) throws IOException {
        String input = a.positional(0, "HTML page path or URL");
        boolean remote = input.regionMatches(true, 0, "http://", 0, 7) || input.regionMatches(true, 0, "https://", 0, 8);
        Path dest = Path.of(a.require("--output"));
        if (remote && a.get("--root") != null) throw new Args.UsageException("--root applies to local files only");
        // macOS fixes Dock/no-Dock at toolkit start, so the viewer must be decided up front
        if (a.flag("--view")) FxRuntime.startInteractive();
        var opts = vdoc.html.HtmlConverter.Options.DEFAULT;
        opts = opts.withViewport(a.intOr("--width", opts.width()), a.intOr("--height", opts.height()))
            .withJavascript(a.flag("--js"))
            .withTimeout(a.intOr("--timeout", (int) opts.timeoutMillis()));
        if (a.get("--root") != null) opts = opts.withRoot(Path.of(a.get("--root")));
        if (a.get("--user-agent") != null) opts = opts.withUserAgent(a.get("--user-agent"));
        var converter = new vdoc.html.HtmlConverter(opts);
        vdoc.html.HtmlConverter.Result result;
        if (remote) {
            java.net.URI uri;
            try {
                uri = java.net.URI.create(input);
            } catch (IllegalArgumentException e) {
                throw new Args.UsageException("not a valid URL: " + input);
            }
            result = converter.convert(uri);
        } else {
            result = converter.convert(Path.of(input));
        }
        if (a.get("--reference") != null) {
            PngRenderer.write(result.reference(), Path.of(a.get("--reference")));
            Log.debug("cli", "wrote WebKit reference %s", a.get("--reference"));
        }
        if (!result.blocked().isEmpty()) {
            err.printf(Locale.ROOT, remote
                ? "vdoc: blocked %d request(s) to loopback or private network addresses:%n"
                : "vdoc: blocked %d request(s) (local conversion reaches only its own files):%n", result.blocked().size());
            result.blocked().stream().limit(5).forEach(u -> err.println("  " + u));
            if (result.blocked().size() > 5) err.println("  ...");
        }
        if (result.scriptsSkipped() > 0) err.printf(Locale.ROOT,
            "vdoc: page has %d script(s) that did not run; pass --js if it renders with JavaScript (trusted pages only)%n",
            result.scriptsSkipped());
        if (!result.settled()) err.println("vdoc: page did not settle before the timeout; captured it as it was");
        if (result.truncated()) err.println("vdoc: page is very tall; captured only the top part");
        if (remote) err.println("vdoc: fetched over the network; a live page can convert differently each time");
        writeAndMaybeView(a, result.document(), dest, out);
        return 0;
    }

    static String summary(VDocument doc) {
        int boxes = 0, paras = 0, texts = 0, lines = 0, images = 0;
        for (Node n : doc.index().values()) {
            switch (n) {
                case Node.Box b -> boxes++;
                case Node.Para p -> paras++;
                case Node.Text t -> texts++;
                case Node.Line l -> lines++;
                case Node.Image i -> images++;
            }
        }
        double scale = doc.source().scaleOrOne();
        String size = scale == 1 ? doc.source().width() + "x" + doc.source().height()
            : String.format(Locale.ROOT, "%dx%d @%sx", doc.source().width(), doc.source().height(),
                scale == Math.rint(scale) ? String.valueOf((int) scale) : String.valueOf(scale));
        return String.format(Locale.ROOT, "%s: %d boxes, %d paragraphs, %d text, %d lines, %d images", size, boxes, paras, texts, lines, images);
    }

    private static int view(Args a) throws IOException, InterruptedException {
        Path file = Path.of(a.positional(0, ".vdoc path"));
        VDocument doc = VDocCodec.read(file);
        Log.debug("cli", "read %s: %s", file, summary(doc));
        Viewer.show(doc, file.getFileName().toString(), font(a));
        return 0;
    }

    private static int render(Args a, PrintStream out) throws IOException {
        Path src = Path.of(a.positional(0, ".vdoc path"));
        Path dest = Path.of(a.require("--output"));
        int reqW = a.intOr("--width", -1), reqH = a.intOr("--height", -1); // validate before any I/O
        VDocument doc = VDocCodec.read(src);
        int w = reqW > 0 ? reqW : doc.source().width();
        // at another width paragraphs rewrap, so the height follows the content unless it was given
        int h = reqH > 0 ? reqH : reqW > 0 ? 0 : doc.source().height();
        BufferedImage img = PngRenderer.render(doc, w, h, font(a));
        PngRenderer.write(img, dest);
        out.printf(Locale.ROOT, "rendered %dx%d -> %s%n", img.getWidth(), img.getHeight(), dest);
        return 0;
    }

    private static int validate(Args a, PrintStream out) throws IOException {
        VDocument doc = VDocCodec.read(Path.of(a.positional(0, ".vdoc path")));
        Path origPath = Path.of(a.positional(1, "original screenshot"));
        if (!Files.exists(origPath)) throw new NoSuchFileException(origPath.toString());
        BufferedImage original = ImageIO.read(origPath.toFile());
        if (original == null) throw new IOException("not a readable image: " + origPath);
        double min = a.doubleOr("--min-ssim", 0.85);
        if (original.getWidth() != doc.source().width() || original.getHeight() != doc.source().height())
            Log.debug("validate", "original is %dx%d but the document records %dx%d", original.getWidth(), original.getHeight(),
                doc.source().width(), doc.source().height());
        BufferedImage rendered = PngRenderer.render(doc, original.getWidth(), original.getHeight(), font(a));
        if (a.get("--output") != null) PngRenderer.write(rendered, Path.of(a.get("--output")));
        ImageDiff.Result r = ImageDiff.compare(original, rendered);
        boolean pass = r.ssim() >= min;
        out.printf(Locale.ROOT, "ssim=%.4f mae=%.4f  %s (threshold %.2f)%n", r.ssim(), r.mae(), pass ? "PASS" : "FAIL", min);
        return pass ? 0 : 1;
    }

    private static String font(Args a) {
        return a.get("--font") == null ? FxScene.DEFAULT_FONT : a.get("--font");
    }
}
