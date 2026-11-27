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
import vdoc.core.Node;
import vdoc.core.VDocCodec;
import vdoc.core.VDocument;
import vdoc.interpreter.Interpreter;
import vdoc.interpreter.TesseractTextDetector;
import vdoc.interpreter.TextDetector;
import vdoc.renderer.FxScene;
import vdoc.renderer.PngRenderer;
import vdoc.renderer.Viewer;

/** Command-line entry point. */
public final class Main {

    static final String USAGE = """
        usage: vdoc <command> [options]

          capture <screenshot.png> -o <page.vdoc>   interpret a screenshot
              --no-ocr            skip text recognition (text becomes raster fallback)
              --no-images         never emit raster fallback nodes
              --tessdata <dir>    tesseract language data directory
              --lang <code>       OCR language (default: eng)
              --scale <n>         pixels per display point (default: from the PNG's DPI,
                                  e.g. 2 for a Retina screenshot; 1 if unrecorded)
          view <page.vdoc>                          open the interactive viewer at on-screen size
              --font <family>     font family (default: System)
          render <page.vdoc> -o <output.png>        render to an image, in image pixels
              --width <px> --height <px>   viewport size (default: source size)
              --font <family>
          validate <page.vdoc> <original.png>       compare a reconstruction to its source
              --min-ssim <0..1>   fail below this score (default: 0.85)
              -o <render.png>     also save the reconstruction
        """;

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] argv, PrintStream out, PrintStream err) {
        if (argv.length == 0 || Set.of("-h", "--help", "help").contains(argv[0])) {
            out.print(USAGE);
            return argv.length == 0 ? 2 : 0;
        }
        List<String> rest = Arrays.asList(argv).subList(1, argv.length);
        try {
            return switch (argv[0]) {
                case "capture" -> capture(new Args(rest, Set.of("--no-ocr", "--no-images"), Set.of("--output", "--tessdata", "--lang", "--scale")), out);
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
            return 3;
        } catch (IOException | RuntimeException e) {
            err.println("vdoc: " + e.getMessage());
            return 3;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 3;
        }
    }

    private static int capture(Args a, PrintStream out) throws IOException {
        Path in = Path.of(a.positional(0, "screenshot path"));
        Path dest = Path.of(a.require("--output"));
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
        VDocCodec.write(doc, dest);
        out.println(summary(doc) + " -> " + dest);
        return 0;
    }

    static String summary(VDocument doc) {
        int boxes = 0, texts = 0, lines = 0, images = 0;
        for (Node n : doc.index().values()) {
            switch (n) {
                case Node.Box b -> boxes++;
                case Node.Text t -> texts++;
                case Node.Line l -> lines++;
                case Node.Image i -> images++;
            }
        }
        double scale = doc.source().scaleOrOne();
        String size = scale == 1 ? doc.source().width() + "x" + doc.source().height()
            : String.format(Locale.ROOT, "%dx%d @%sx", doc.source().width(), doc.source().height(),
                scale == Math.rint(scale) ? String.valueOf((int) scale) : String.valueOf(scale));
        return String.format(Locale.ROOT, "%s: %d boxes, %d text, %d lines, %d images", size, boxes, texts, lines, images);
    }

    private static int view(Args a) throws IOException, InterruptedException {
        Path file = Path.of(a.positional(0, ".vdoc path"));
        VDocument doc = VDocCodec.read(file);
        Viewer.show(doc, file.getFileName().toString(), font(a));
        return 0;
    }

    private static int render(Args a, PrintStream out) throws IOException {
        Path src = Path.of(a.positional(0, ".vdoc path"));
        Path dest = Path.of(a.require("--output"));
        int reqW = a.intOr("--width", -1), reqH = a.intOr("--height", -1); // validate before any I/O
        VDocument doc = VDocCodec.read(src);
        int w = reqW > 0 ? reqW : doc.source().width(), h = reqH > 0 ? reqH : doc.source().height();
        PngRenderer.write(PngRenderer.render(doc, w, h, font(a)), dest);
        out.printf(Locale.ROOT, "rendered %dx%d -> %s%n", w, h, dest);
        return 0;
    }

    private static int validate(Args a, PrintStream out) throws IOException {
        VDocument doc = VDocCodec.read(Path.of(a.positional(0, ".vdoc path")));
        Path origPath = Path.of(a.positional(1, "original screenshot"));
        if (!Files.exists(origPath)) throw new NoSuchFileException(origPath.toString());
        BufferedImage original = ImageIO.read(origPath.toFile());
        if (original == null) throw new IOException("not a readable image: " + origPath);
        double min = a.doubleOr("--min-ssim", 0.85);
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
