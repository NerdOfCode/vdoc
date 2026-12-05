package vdoc.cli;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vdoc.fixtures.FixtureGenerator;
import vdoc.interpreter.TesseractTextDetector;
import vdoc.renderer.FxRuntime;

class MainTest {

    @TempDir Path dir;
    final ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();

    private int run(String... args) {
        return Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void usageErrorsExitWith2() {
        assertEquals(2, run());
        assertEquals(2, run("frobnicate"));
        assertEquals(2, run("capture", "x.png"));
        assertTrue(err.toString().contains("missing required option --output"));
        assertEquals(2, run("render", "a.vdoc", "-o", "b.png", "--width", "-5"));
        assertEquals(2, run("convert", "https://example.com/", "-o", "x.vdoc", "--root", "."));
        assertTrue(err.toString().contains("--root applies to local files only"));
    }

    @Test
    void verboseIsGlobalAndGoesToStderr() throws Exception {
        var f = FixtureGenerator.cards();
        f.save(dir);
        String png = dir.resolve("cards.png").toString(), vdoc = dir.resolve("c.vdoc").toString();
        assertEquals(0, run("-v", "capture", png, "-o", vdoc, "--no-ocr"));
        String log = err.toString();
        assertTrue(log.contains("cli       vdoc capture"), log);
        assertTrue(log.contains("capture   ") && log.contains("color regions"), log);
        assertTrue(log.contains("segmentation:") && log.contains(" ms"), "step timings: " + log);
        assertFalse(out.toString().contains("["), "debug output never goes to stdout");

        err.reset();
        assertEquals(0, run("capture", png, "-o", vdoc, "--no-ocr", "--verbose"));
        assertTrue(err.toString().contains("color regions"), "accepted after the command too");

        err.reset();
        assertEquals(0, run("capture", png, "-o", vdoc, "--no-ocr"));
        assertEquals("", err.toString(), "quiet without the flag");
    }

    @Test
    void hostileFilesFailWithAPositionNotACrash() throws Exception {
        Path deep = dir.resolve("deep.vdoc");
        Files.writeString(deep, "vdoc 1\nsource 10x10\n" + "box 0,0 1x1 {\n".repeat(100_000) + "}\n".repeat(100_000));
        assertEquals(3, run("render", deep.toString(), "-o", dir.resolve("x.png").toString()));
        assertTrue(err.toString().contains("line 259:1: nodes are nested deeper than 256"), err.toString());
        assertFalse(Files.exists(dir.resolve("x.png")));
    }

    @Test
    void verboseErrorsIncludeAStackTrace() {
        assertEquals(3, run("render", dir.resolve("missing.vdoc").toString(), "-o", "x.png"));
        assertFalse(err.toString().contains("\tat "));
        err.reset();
        assertEquals(3, run("-v", "render", dir.resolve("missing.vdoc").toString(), "-o", "x.png"));
        assertTrue(err.toString().contains("\tat "), err.toString());
    }

    @Test
    void viewFlagIsAccepted() {
        // the viewer itself needs a person to close it; just check the flag parses
        assertEquals(3, run("convert", dir.resolve("nope.html").toString(), "-o", "x.vdoc", "--view"));
        assertEquals(3, run("capture", dir.resolve("nope.png").toString(), "-o", "x.vdoc", "--view", "--no-ocr"));
        assertFalse(err.toString().contains("unknown option"), err.toString());
    }

    @Test
    void missingFileExitsWith3() {
        assertEquals(3, run("capture", dir.resolve("nope.png").toString(), "-o", dir.resolve("x.vdoc").toString(), "--no-ocr"));
        assertTrue(err.toString().contains("no such file"), err.toString());
    }

    @Test
    void captureIsDeterministic() throws Exception {
        var f = FixtureGenerator.login();
        f.save(dir);
        Path png = dir.resolve("login.png");
        String ocr = TesseractTextDetector.available() ? "--lang" : "--no-ocr";
        String[] extra = ocr.equals("--lang") ? new String[]{"--lang", "eng"} : new String[]{"--no-ocr"};
        assertEquals(0, run(concat(new String[]{"capture", png.toString(), "-o", dir.resolve("a.vdoc").toString()}, extra)));
        assertEquals(0, run(concat(new String[]{"capture", png.toString(), "-o", dir.resolve("b.vdoc").toString()}, extra)));
        assertEquals(-1, Files.mismatch(dir.resolve("a.vdoc"), dir.resolve("b.vdoc")));
    }

    @Test
    void captureRenderValidateRoundTrip() throws Exception {
        assumeTrue(FxRuntime.available(), "no JavaFX display");
        for (var f : FixtureGenerator.all()) {
            f.save(dir);
            Path png = dir.resolve(f.name() + ".png"), vdoc = dir.resolve(f.name() + ".vdoc");
            Path render = dir.resolve(f.name() + ".render.png");
            String[] ocr = TesseractTextDetector.available() ? new String[0] : new String[]{"--no-ocr"};
            assertEquals(0, run(concat(new String[]{"capture", png.toString(), "-o", vdoc.toString()}, ocr)), err::toString);
            assertEquals(0, run("validate", vdoc.toString(), png.toString(), "--min-ssim", "0.9", "-o", render.toString()),
                () -> f.name() + ": " + out);
            assertTrue(Files.size(render) > 0);
            assertEquals(0, run("render", vdoc.toString(), "-o", dir.resolve("wide.png").toString(), "--width", "1200"));
        }
    }

    @Test
    void convertRunsInAWorkerProcess() throws Exception {
        assumeTrue(FxRuntime.available(), "no JavaFX display");
        assumeTrue(Sandbox.unavailableReason() == null, "no sandbox on this OS");
        Path page = dir.resolve("page.html");
        Files.writeString(page, "<!doctype html><html><body style=\"font-family:Helvetica\"><p id=o>static</p>"
            + "<script>document.getElementById('o').textContent = 'scripted'</script></body></html>");
        Path vdoc = dir.resolve("page.vdoc"), ref = dir.resolve("ref.png");
        assertEquals(0, run("convert", page.toString(), "-o", vdoc.toString(), "--reference", ref.toString()), err::toString);
        assertTrue(Files.readString(vdoc).contains("\"static\""));
        assertTrue(err.toString().contains("1 script(s) that did not run"), err.toString());
        assertTrue(Files.size(ref) > 0);
        err.reset();
        assertEquals(0, run("convert", page.toString(), "-o", vdoc.toString(), "--js"), err::toString);
        assertTrue(Files.readString(vdoc).contains("\"scripted\""));
    }

    @Test
    void maxTimeStopsAHungPage() throws Exception {
        assumeTrue(FxRuntime.available(), "no JavaFX display");
        assumeTrue(Sandbox.unavailableReason() == null, "no sandbox on this OS");
        Path page = dir.resolve("hang.html");
        Files.writeString(page, "<!doctype html><p>x</p><script>setTimeout(() => { for (;;) {} }, 50)</script>");
        long t0 = System.nanoTime();
        assertEquals(3, run("convert", page.toString(), "-o", dir.resolve("h.vdoc").toString(), "--js",
            "--timeout", "1000", "--max-time", "4"));
        assertTrue(System.nanoTime() - t0 < 20_000_000_000L, "stopped promptly");
        assertTrue(err.toString().contains("--max-time"), err.toString());
        assertFalse(Files.exists(dir.resolve("h.vdoc")));
    }

    @Test
    void convertLimitOptionsAreChecked() {
        assertEquals(2, run("convert", "x.html", "-o", "x.vdoc", "--timeout", "5000", "--max-time", "5"));
        assertTrue(err.toString().contains("--timeout must be shorter than --max-time"), err.toString());
        assertEquals(2, run("convert", "x.html", "-o", "x.vdoc", "--max-memory", "0"));
    }

    private static String[] concat(String[] a, String[] b) {
        String[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
