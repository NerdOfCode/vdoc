package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReflowTest {

    /** Every character, and the space, is 10px wide. */
    private static final Reflow.Metrics TEN = (run, s) -> 10.0 * s.length();

    private static Node.Text run(int x, int y, int w, String s) {
        return new Node.Text(null, new Bounds(x, y, w, 12), null, false, s, 14, false, "#000000", null);
    }

    private static List<String> words(List<Reflow.Word> ws) {
        return ws.stream().map(w -> String.join("", w.pieces().stream().map(Reflow.Piece::text).toList())).toList();
    }

    @Test
    void splitsRunsIntoWordsAndGluesTouchingRuns() {
        var para = new Node.Para("p", new Bounds(0, 0, 400, 40), null, false, null, List.of(
            run(0, 0, 300, "By continuing, you agree to our"),
            run(305, 0, 90, "User Agreement"),   // a space apart: separate words
            run(0, 20, 50, "Privacy Policy"),
            run(50, 20, 4, ".")));               // touching: glued to "Policy"
        List<Reflow.Word> ws = Reflow.words(para, TEN);
        assertEquals(List.of("By", "continuing,", "you", "agree", "to", "our", "User", "Agreement", "Privacy", "Policy."), words(ws));
        Reflow.Word policy = ws.getLast();
        assertEquals(2, policy.pieces().size());
        assertEquals(3, policy.pieces().get(1).run());
        assertEquals(70, policy.width(), 1e-9);
    }

    @Test
    void breaksGreedily() {
        var para = new Node.Para("p", new Bounds(0, 0, 400, 12), null, false, null, List.of(run(0, 0, 400, "aa bb cc dd")));
        List<Reflow.Word> ws = Reflow.words(para, TEN);
        assertEquals(List.of(List.of("aa", "bb", "cc", "dd")), lines(ws, 110));
        assertEquals(List.of(List.of("aa", "bb", "cc"), List.of("dd")), lines(ws, 80));
        assertEquals(List.of(List.of("aa", "bb"), List.of("cc", "dd")), lines(ws, 50));
        assertEquals(50, Reflow.lines(ws, 50).getFirst().width(), 1e-9);
        assertEquals(List.of(List.of("aa"), List.of("bb"), List.of("cc"), List.of("dd")), lines(ws, 5), "overlong words get a line each");
    }

    private static List<List<String>> lines(List<Reflow.Word> ws, double width) {
        return Reflow.lines(ws, width).stream().map(l -> words(l.words())).toList();
    }
}
