package vdoc.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Rewraps a {@link Node.Para} to a new width. Text widths come from the renderer through a
 * {@link Metrics}, so the breaking itself stays toolkit independent and testable.
 */
public final class Reflow {
    private Reflow() {}

    /** Widths of text as the renderer draws it for a given run (child index of the para). */
    public interface Metrics {
        double width(int run, String text);

        default double space(int run) { return width(run, " "); }
    }

    /** Part of a word drawn in one run's style. */
    public record Piece(int run, String text, double width) {}

    /**
     * A unit that is never broken: one word, possibly made of pieces from adjacent runs, such as a link
     * followed by a period. {@code space} is the width of the space before it on a line.
     */
    public record Word(List<Piece> pieces, double space) {
        public Word {
            pieces = List.copyOf(pieces);
        }

        public double width() {
            double w = 0;
            for (Piece p : pieces) w += p.width();
            return w;
        }
    }

    /** One rewrapped line. {@code width} includes the spaces between its words. */
    public record Line(List<Word> words, double width) {}

    /**
     * Splits the para's runs into words. Runs on the same source line that touch (a gap well under a
     * space) are glued, so no line break or space comes between them; everything else is separated by
     * one space.
     */
    public static List<Word> words(Node.Para para, Metrics m) {
        List<Node.Text> runs = para.runs();
        List<Word> out = new ArrayList<>();
        List<Piece> open = null;   // the word being built, still open to gluing with the next run
        double openSpace = 0;
        for (int r = 0; r < runs.size(); r++) {
            Node.Text t = runs.get(r);
            String[] tokens = t.text().strip().split("\\s+");
            if (tokens.length == 1 && tokens[0].isEmpty()) continue;
            boolean glue = open != null && r > 0 && touches(runs.get(r - 1), t)
                && !Character.isWhitespace(t.text().charAt(0))
                && !Character.isWhitespace(runs.get(r - 1).text().charAt(runs.get(r - 1).text().length() - 1));
            for (int k = 0; k < tokens.length; k++) {
                Piece piece = new Piece(r, tokens[k], m.width(r, tokens[k]));
                if (k == 0 && glue) {
                    open.add(piece);
                    continue;
                }
                if (open != null) out.add(new Word(open, openSpace));
                open = new ArrayList<>(List.of(piece));
                openSpace = m.space(r);
            }
        }
        if (open != null) out.add(new Word(open, openSpace));
        return out;
    }

    /** Same line and closer than a fraction of the font size: no space was between them. */
    static boolean touches(Node.Text a, Node.Text b) {
        Bounds x = a.bounds(), y = b.bounds();
        int overlap = Math.min(x.bottom(), y.bottom()) - Math.max(x.y(), y.y());
        if (overlap < 0.5 * Math.min(x.h(), y.h())) return false;
        int size = Math.max(Math.max(a.size(), b.size()), Math.max(x.h(), y.h()));
        int gap = y.x() - x.right();
        return gap >= -1 && gap < 0.12 * size;
    }

    /**
     * Greedy line breaking: each word goes on the current line if it fits in {@code width}, otherwise it
     * starts the next one. A word wider than the whole line gets a line to itself.
     */
    public static List<Line> lines(List<Word> words, double width) {
        List<Line> out = new ArrayList<>();
        List<Word> cur = new ArrayList<>();
        double w = 0;
        for (Word word : words) {
            double add = cur.isEmpty() ? word.width() : word.space() + word.width();
            if (!cur.isEmpty() && w + add > width + 0.01) {
                out.add(new Line(cur, w));
                cur = new ArrayList<>();
                w = 0;
                add = word.width();
            }
            cur.add(word);
            w += add;
        }
        if (!cur.isEmpty()) out.add(new Line(cur, w));
        return out;
    }
}
