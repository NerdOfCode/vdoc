package vdoc.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds paragraphs among text lines recognized in a screenshot, where there is no markup to say which
 * lines belong together. It is deliberately conservative: grouping two stacked labels would make them
 * run together when the window widens, which is worse than leaving a real paragraph unwrapped.
 *
 * <p>Lines form a paragraph when they are consecutive in reading order, share a style, sit at a steady
 * line pitch, share an edge (left, right or center), are long enough to be prose, each line except the
 * last is full (the next line's first word would not have fit on it), and most lines read as the
 * continuation of a sentence rather than the start of a new item.
 */
public final class Paragraphs {
    private Paragraphs() {}

    /** Lines {@code [from, to)} of the input form one paragraph. */
    public record Group(int from, int to, Node.Para.Align align) {}

    /** A paragraph found by {@link #findInColumns}: indexes into its input, top to bottom. */
    public record Found(List<Integer> lines, Node.Para.Align align) {}

    /**
     * Finds paragraphs among text siblings in reading order, where columns interleave: a sidebar's
     * lines sort between an article's. Each line is chained to the nearest line below it that overlaps
     * it horizontally, which follows one column, and each chain is searched with {@link #find}.
     */
    public static List<Found> findInColumns(List<Node.Text> texts) {
        List<Found> out = new ArrayList<>();
        boolean[] used = new boolean[texts.size()];
        for (int i = 0; i < texts.size(); i++) {
            if (used[i]) continue;
            List<Integer> chain = new ArrayList<>(List.of(i));
            used[i] = true;
            int cur = i;
            while (true) {
                Bounds c = texts.get(cur).bounds();
                int next = -1;
                for (int j = 0; j < texts.size(); j++) {
                    if (used[j]) continue;
                    Bounds b = texts.get(j).bounds();
                    boolean below = b.y() > c.y() && b.y() >= c.bottom() - 0.2 * size(texts.get(cur));
                    boolean overlaps = b.x() < c.right() && c.x() < b.right();
                    if (below && overlaps && (next < 0 || b.y() < texts.get(next).bounds().y())) next = j;
                }
                if (next < 0) break;
                chain.add(next);
                used[next] = true;
                cur = next;
            }
            List<Node.Text> column = chain.stream().map(texts::get).toList();
            for (Group g : find(column)) out.add(new Found(List.copyOf(chain.subList(g.from(), g.to())), g.align()));
        }
        return out;
    }

    /** Prose lines are at least this many times the font size wide (about 20 characters). */
    static final double MIN_PROSE_WIDTH = 10;

    /** @param lines consecutive text siblings, in reading order */
    public static List<Group> find(List<Node.Text> lines) {
        List<Group> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size() - 1) {
            int j = i + 1;
            while (j < lines.size() && continues(lines.get(j - 1), lines.get(j),
                j > i + 1 ? lines.get(i + 1).bounds().y() - lines.get(i).bounds().y() : -1)) j++;
            // try the longest run first, then shorter ones, so a trailing caption doesn't spoil a paragraph
            Group g = null;
            for (int end = j; end >= i + 2 && g == null; end--) g = check(lines.subList(i, end), i);
            if (g != null) {
                out.add(g);
                i = g.to();
            } else {
                i++;
            }
        }
        return out;
    }

    private static int size(Node.Text t) { return t.size() > 0 ? t.size() : t.bounds().h(); }

    /**
     * Whether {@code b} can follow {@code a} in a paragraph whose first two lines are {@code pitch}
     * apart (-1 while there is only one line so far).
     */
    private static boolean continues(Node.Text a, Node.Text b, int pitch) {
        int sa = size(a), sb = size(b), s = Math.max(sa, sb);
        if (Math.abs(sa - sb) > Math.max(1, 0.25 * s)) return false;
        if (a.bold() != b.bold()) return false;
        Bounds x = a.bounds(), y = b.bounds();
        int gap = y.y() - x.bottom();
        if (y.y() <= x.y() || gap > 1.0 * s || gap < -0.2 * s) return false;
        if (x.right() <= y.x() || y.right() <= x.x()) return false;
        // steady pitch; ink tops wobble by a fraction of the size with capitals and ascenders
        return pitch < 0 || Math.abs((y.y() - x.y()) - pitch) <= 0.35 * s;
    }

    private static Group check(List<Node.Text> ls, int offset) {
        int n = ls.size(), s = 0, maxW = 0;
        for (Node.Text t : ls) {
            s = Math.max(s, size(t));
            maxW = Math.max(maxW, t.bounds().w());
        }
        if (maxW < MIN_PROSE_WIDTH * s) return null;
        double tol = Math.max(2, 0.4 * s);
        boolean lefts = true, rights = true, centers = true, innerRights = true;
        Bounds b0 = ls.getFirst().bounds();
        for (int k = 1; k < n; k++) {
            Bounds b = ls.get(k).bounds();
            lefts &= Math.abs(b.x() - b0.x()) <= tol;
            rights &= Math.abs(b.right() - b0.right()) <= tol;
            centers &= Math.abs((b.x() + b.right()) - (b0.x() + b0.right())) <= 2 * tol;
            // justified lines end within a pixel or two of each other; ragged ones only roughly
            if (k < n - 1) innerRights &= Math.abs(b.right() - b0.right()) <= Math.max(2, 0.08 * s);
        }
        Node.Para.Align align;
        if (lefts) align = n >= 3 && innerRights && !rights ? Node.Para.Align.JUSTIFY : Node.Para.Align.LEFT;
        else if (centers) align = Node.Para.Align.CENTER;
        else if (rights) align = Node.Para.Align.RIGHT;
        else return null;

        double minFull = align == Node.Para.Align.CENTER ? 0.5 : 0.7;
        for (int k = 0; k < n - 1; k++) {
            Node.Text line = ls.get(k), next = ls.get(k + 1);
            if (line.bounds().w() < minFull * maxW) return null;
            // the next line's first word must not have fit at the end of this one
            String nt = next.text().strip();
            if (nt.isEmpty() || line.text().isBlank()) return null;
            double charW = (double) next.bounds().w() / nt.length();
            int firstWord = nt.split("\\s+", 2)[0].length();
            if (line.bounds().w() + (firstWord + 1) * charW < 0.97 * maxW) return null;
        }
        int continuing = 0;
        for (int k = 1; k < n; k++) if (continuesSentence(ls.get(k - 1).text(), ls.get(k).text())) continuing++;
        if (2 * continuing < n) return null; // at least half of the continuations; with two lines, the one
        return new Group(offset, offset + n, align);
    }

    /**
     * A wrapped line usually continues a sentence: it starts in lower case, or the line before it ended
     * in punctuation. Labels and menu items start with a capital after a bare word.
     */
    static boolean continuesSentence(String before, String line) {
        String b = before.strip(), l = line.strip();
        if (b.isEmpty() || l.isEmpty()) return false;
        if (!Character.isUpperCase(l.codePointAt(0))) return true;
        return ".!?:;,\u2014\u2013-)\"\u201D'".indexOf(b.charAt(b.length() - 1)) >= 0;
    }
}
