package vdoc.interpreter;

import java.nio.file.Path;
import vdoc.core.VDocCodec;
import vdoc.fixtures.FixtureGenerator;

/** Manual inspection helper: writes fixtures and their interpretations. */
public final class InterpretFixtures {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        var ocr = new TesseractTextDetector(TesseractTextDetector.locateTessdata().orElseThrow(), "eng", 50);
        var interp = new Interpreter(ocr, Interpreter.Options.DEFAULT);
        for (var f : FixtureGenerator.all()) {
            f.save(dir);
            long t0 = System.nanoTime();
            var doc = interp.interpret(dir.resolve(f.name() + ".png"));
            System.out.printf("%s: %d ms%n", f.name(), (System.nanoTime() - t0) / 1_000_000);
            VDocCodec.write(doc, dir.resolve(f.name() + ".vdoc"));
        }
    }
}
