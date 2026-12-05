package vdoc.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class VDocCodecTest {

    private static final String SAMPLE = """
        vdoc 1
        source 400x300
        background #F1F3F4
        color c0 #1A73E8
        color c1 #DADCE0

        box n0 0,0 400x300 anchor=stretch,stretch fill=#F1F3F4 {
          box n1 0,0 400x60 anchor=stretch fill=#FFFFFF {
            text n3 20,18 80x16 size=14 bold color=#202124 "Hello"
            box n2 300,12 80x28 anchor=right fill=c0 radius=6 alt.fill=#000000
            line n4 0,59 400x1 anchor=stretch color=c1
          }
        }

        on click n2 toggle n3
        """;

    @Test
    void writesTheExpectedText() {
        assertEquals(SAMPLE, VDocCodec.format(Fixtures.sample()));
    }

    @Test
    void roundTripPreservesDocument() {
        VDocument doc = Fixtures.sample();
        assertEquals(doc, VDocCodec.parse(VDocCodec.format(doc)));
    }

    @Test
    void serializationIsByteStable() {
        String a = VDocCodec.format(Fixtures.sample());
        assertEquals(a, VDocCodec.format(VDocCodec.parse(a)));
        assertFalse(a.contains("\r"));
    }

    /** Recognized text is the most important content: every string must survive exactly. */
    @ParameterizedTest
    @ValueSource(strings = {
        "plain", "", "  leading and trailing  ", "quote \" and backslash \\ and \\n literal",
        "line\nbreak\ttab\rreturn", "control \u0001\u001F\u007F", "Ünïcødé — “curly” ✓ 日本語 😀",
        "{braces} // not a comment = sign #FFFFFF", "\\u0041 stays literal"})
    void textSurvivesExactly(String s) {
        var text = new Node.Text("t", new Bounds(1, 2, 3, 4), null, false, s, 12, false, "#000000", null);
        var root = new Node.Box("r", new Bounds(0, 0, 10, 10), null, false, null, null, 0, 0, null, List.of(text));
        var doc = new VDocument(VDocument.FORMAT, new VDocument.Source(10, 10, null), "#FFFFFF", new TreeMap<>(), root, List.of());
        String out = VDocCodec.format(doc);
        assertEquals(1, out.lines().filter(l -> l.contains("text t ")).count(), "one line per text node");
        assertEquals(s, ((Node.Text) VDocCodec.parse(out).root().children().getFirst()).text());
    }

    @Test
    void handWrittenDocumentsNeedOnlyTheEssentials() {
        VDocument doc = VDocCodec.parse("""
            vdoc 1
            // ids are optional; missing ones are numbered in document order
            source 200x100
            box 0,0 200x100 fill=#ffffff {
              box btn 10,10 80x30 fill=#1A73E8 stroke=#000000/2 radius=4 {
                text 18,18 60x14 color=#FFFFFF "Click me"
              }
              text n1 10,60 100x14 color=#333333 hidden "Thanks!"
            }
            on click btn show n1
            """);
        var root = doc.root();
        assertEquals("n0", root.id());
        assertEquals("#FFFFFF", root.fill(), "colors are normalized to upper case");
        var btn = (Node.Box) root.children().getFirst();
        assertEquals("btn", btn.id());
        assertEquals(2, btn.strokeWidth());
        assertEquals("n2", btn.children().getFirst().id(), "auto ids skip ids already used");
        assertTrue(root.children().get(1).hidden());
        assertEquals("#FFFFFF", doc.background(), "background defaults to white");
    }

    @Test
    void identicalImagesShareOneDataEntry() {
        String one = ImageData.encode(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB));
        String two = ImageData.encode(new java.awt.image.BufferedImage(2, 1, java.awt.image.BufferedImage.TYPE_INT_RGB));
        var a = new Node.Image("a", new Bounds(0, 0, 4, 4), null, false, one);
        var b = new Node.Image("b", new Bounds(5, 0, 4, 4), null, false, one);
        var c = new Node.Image("c", new Bounds(9, 0, 4, 4), null, false, two);
        var root = new Node.Box("r", new Bounds(0, 0, 20, 4), null, false, null, null, 0, 0, null, List.of(a, b, c));
        var doc = new VDocument(VDocument.FORMAT, new VDocument.Source(20, 4, null), "#FFFFFF", new TreeMap<>(), root, List.of());
        String out = VDocCodec.format(doc);
        assertTrue(out.endsWith("\ndata img0 " + one + "\ndata img1 " + two + "\n"), out);
        assertTrue(out.contains("image b 5,0 4x4 ref=img0"));
        assertEquals(doc, VDocCodec.parse(out));
    }

    @Test
    void scaleIsOmittedAtOneAndKeptOtherwise() {
        VDocument doc = Fixtures.sample();
        assertFalse(VDocCodec.format(doc.withScale(1)).contains("@"));
        String retina = VDocCodec.format(doc.withScale(2));
        assertTrue(retina.contains("source 400x300 @2x\n"), retina);
        assertEquals(2.0, VDocCodec.parse(retina).source().scaleOrOne());
        assertTrue(VDocCodec.format(doc.withScale(1.5)).contains("@1.5x"));
    }

    @Test
    void resolvesPaletteColors() {
        VDocument doc = Fixtures.sample();
        assertEquals(0x1A73E8, doc.color("c0").orElseThrow());
        assertEquals(0x202124, doc.color("#202124").orElseThrow());
        assertTrue(doc.color(null).isEmpty());
    }

    private static final String HEAD = "vdoc 1\nsource 10x10\n";

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "box 0,0 10x10 fil=#FFFFFF                     | 3 | 15 | unknown attribute 'fil' for box",
        "box 0,0 10x10 {\\n  text 1,1 5x5 \"oops\\n}      | 4 | 16 | unterminated string",
        "box 0,0 10x10 {\\n  text 1,1 5x5 size=9\\n}      | 4 | 3  | text node needs a \"string\"",
        "box 0,0 10x10 fill=#FFF                       | 3 | 15 | expected #RRGGBB",
        "box 0,0 10x10 {\\n  image 1,1 2x2 ref=x\\n}       | 4 | 17 | no 'data x' statement",
        "box a 0,0 10x10 {\\n  line a 0,0 1x1\\n}          | 4 | 3  | duplicate id 'a'",
        "box 0,0 10x10\\non click n0 toggle zz          | 5 | 1  | interaction targets unknown node: zz",
        "box 0,0 10x10 {\\n  line 0,0 1x1 {\\n  }\\n}         | 4 | 16 | only boxes and paras can have children",
        "box 0,0 10x10 {\\n  para 0,0 9x9 {\\n    line 0,0 1x1\\n  }\\n} | 5 | 5 | a para holds only text nodes",
        "box 0,0 10x10 {\\n  para 0,0 9x9 align=middle\\n}  | 4 | 16 | expected align=left",
        "box 0,0 10x10 anchor=sideways                 | 3 | 15 | bad anchor 'sideways'",
        "box 0,0 10x10\\non click n0 open https://x.y   | 4 | 18 | expected a quoted URL",
        "box 0,0 10x10\\non click n0 open               | 4 | 13 | expected: on TRIGGER ID open",
        "box 0,0 10x10\\non click n0 toggle \"n0\"        | 4 | 20 | unexpected string",
        "box 0,0 10x10\\nbox 0,0 10x10                  | 4 | 1  | only one top-level node",
        "box 0,0 10x10 {                               | 3 | 15 | unclosed '{'",
        "frame 0,0 10x10                               | 3 | 1  | unknown statement 'frame'",
        "box 0,0 10x10 {\\n  text 1,1 5x5 \"a\" \"b\"\\n}    | 4 | 20 | text node has two strings",
    })
    void reportsErrorsWithPosition(String body, int line, int column, String message) {
        String src = HEAD + body.strip().replace("\\n", "\n") + "\n";
        var e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.parse(src));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        assertEquals(line, e.line, e.getMessage());
        assertEquals(column, e.column, e.getMessage());
    }

    @Test
    void linksRoundTripWithAnyUrl() {
        String url = "https://example.com/a b?q=\"x\"&r={1}#frag";
        String src = HEAD + "box 0,0 10x10 {\n  text t 1,1 5x5 \"Docs\"\n}\n\non click t open " + VDocWriter.quote(url) + "\n";
        VDocument doc = VDocCodec.parse(src);
        Interaction in = doc.interactions().getFirst();
        assertTrue(in.isLink());
        assertEquals(url, in.target());
        String out = VDocCodec.format(doc);
        assertTrue(out.endsWith("\non click t open \"https://example.com/a b?q=\\\"x\\\"&r={1}#frag\"\n"), out);
        assertEquals(doc, VDocCodec.parse(out));
    }

    @Test
    void requiresHeader() {
        var e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.parse("source 1x1\nbox 0,0 1x1\n"));
        assertTrue(e.getMessage().contains("must start with 'vdoc 1'"));
        e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.parse("vdoc 2\n"));
        assertTrue(e.getMessage().contains("unsupported vdoc version 2"));
        e = assertThrows(VDocParser.ParseException.class, () -> VDocCodec.parse("vdoc 1\nbox 0,0 1x1\n"));
        assertTrue(e.getMessage().contains("missing 'source'"));
    }
}
