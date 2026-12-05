package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ParagraphsTest {

    /** 16px text at 8px per character, 24px line pitch. */
    private static Node.Text line(int x, int row, String s) {
        return line(x, 100 + 24 * row, s, 16, false);
    }

    private static Node.Text line(int x, int y, String s, int size, boolean bold) {
        return new Node.Text(null, new Bounds(x, y, 8 * s.length(), 12), null, false, s, size, bold, "#000000", null);
    }

    private static Node.Text centered(int row, String s) {
        return line(300 - 4 * s.length(), row, s);
    }

    @Test
    void groupsLeftAlignedProse() {
        var lines = List.of(
            line(20, 0, "Grouping text lines into paragraphs lets them"),
            line(20, 1, "rewrap when the window changes width, which is"),
            line(20, 2, "what people expect."));
        assertEquals(List.of(new Paragraphs.Group(0, 3, Node.Para.Align.LEFT)), Paragraphs.find(lines));
    }

    @Test
    void groupsCenteredHeadlines() {
        var lines = List.of(centered(0, "Join the most real place on"), centered(1, "the internet today"));
        assertEquals(List.of(new Paragraphs.Group(0, 2, Node.Para.Align.CENTER)), Paragraphs.find(lines));
    }

    @Test
    void leavesStackedLabelsAlone() {
        assertEquals(List.of(), Paragraphs.find(List.of(line(20, 0, "Name"), line(20, 1, "Email"), line(20, 2, "Phone"))));
    }

    @Test
    void leavesListsOfShortLinesAlone() {
        // a menu: ragged lines, each with room for the next one's first word, so not wrapped text
        var lines = List.of(
            line(20, 0, "Settings and privacy"),
            line(20, 1, "Help center and community forums"),
            line(20, 2, "Display and accessibility"));
        assertEquals(List.of(), Paragraphs.find(lines));
    }

    @Test
    void headingAboveAParagraphIsNotPartOfIt() {
        var lines = List.of(
            line(20, 60, "A heading", 24, true),
            line(20, 0, "Grouping text lines into paragraphs lets them"),
            line(20, 1, "rewrap when the window changes width, which is"),
            line(20, 2, "what people expect."));
        assertEquals(List.of(new Paragraphs.Group(1, 4, Node.Para.Align.LEFT)), Paragraphs.find(lines));
    }

    @Test
    void separateParagraphsAreSplitByTheGap() {
        var lines = List.of(
            line(20, 0, "Grouping text lines into paragraphs lets them"),
            line(20, 1, "rewrap."),
            line(20, 4, "A second paragraph starts after a blank line"),
            line(20, 5, "and is grouped on its own."));
        assertEquals(List.of(new Paragraphs.Group(0, 2, Node.Para.Align.LEFT), new Paragraphs.Group(2, 4, Node.Para.Align.LEFT)),
            Paragraphs.find(lines));
    }

    @Test
    void followsAColumnPastInterleavedSidebarLines() {
        var lines = List.of(
            line(20, 100, "Contents", 16, false),
            line(400, 100, "Grouping text lines into paragraphs lets them", 16, false),
            line(20, 118, "Timeline", 16, false),
            line(400, 124, "rewrap when the window changes width, which is", 16, false),
            line(20, 140, "Causes", 16, false),
            line(400, 148, "what people expect.", 16, false));
        assertEquals(List.of(new Paragraphs.Found(List.of(1, 3, 5), Node.Para.Align.LEFT)), Paragraphs.findInColumns(lines));
    }

    @Test
    void justifiedNeedsFlushRightEdges() {
        java.util.function.BiFunction<Integer, Integer, List<Node.Text>> para = (w1, w2) -> List.of(
            new Node.Text(null, new Bounds(20, 100, w1, 12), null, false, "Grouping text lines into paragraphs lets them", 16, false, "#000000", null),
            new Node.Text(null, new Bounds(20, 124, w2, 12), null, false, "rewrap when the window changes width, which is", 16, false, "#000000", null),
            new Node.Text(null, new Bounds(20, 148, 150, 12), null, false, "what people expect.", 16, false, "#000000", null));
        assertEquals(Node.Para.Align.JUSTIFY, Paragraphs.find(para.apply(380, 381)).getFirst().align());
        assertEquals(Node.Para.Align.LEFT, Paragraphs.find(para.apply(373, 380)).getFirst().align(), "7px apart is ragged");
    }
}
