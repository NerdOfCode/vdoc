package vdoc.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the {@code .vdoc} text format (see {@link VDocWriter} for an example).
 *
 * <p>Grammar, one statement per line; {@code //} starts a whole-line comment:
 * <pre>
 * file      = "vdoc 1" { header } node { "on" … | "data" … }
 * header    = "source" W"x"H ["@"S"x"] ["sha256:"HEX]
 *           | "background" COLOR
 *           | "color" NAME COLOR
 * node      = KIND [ID] X","Y W"x"H { attr | flag | STRING } [ "{" { node } "}" ]
 * KIND      = box | para | text | line | image     (para holds text nodes only)
 * on        = "on" TRIGGER ID ACTION [TARGET]     (for "open", TARGET is a quoted URL)
 * data      = "data" NAME BASE64
 * </pre>
 * Node ids are optional when writing by hand; missing ones are assigned {@code n0, n1, …} in document
 * order, skipping ids already in use. Unknown statements and attributes are errors, never ignored.
 */
public final class VDocParser {

    /** A syntax or semantic error, with its 1-based position. */
    public static final class ParseException extends RuntimeException {
        public final int line, column;

        ParseException(int line, int column, String message) {
            super("line " + line + ":" + column + ": " + message);
            this.line = line;
            this.column = column;
        }
    }

    private enum T { WORD, STRING, OPEN, CLOSE, EOL, EOF }

    private record Tok(T type, String text, int line, int col) {}

    private static final Pattern ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");
    private static final Pattern POS = Pattern.compile("(-?\\d+),(-?\\d+)");
    private static final Pattern SIZE = Pattern.compile("(\\d+)x(\\d+)");
    private static final Pattern SCALE = Pattern.compile("@(\\d+(?:\\.\\d+)?)x");
    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9A-Fa-f]{6}");
    private static final Pattern STROKE = Pattern.compile("([^/]+)(?:/(\\d+))?");

    private final String src;
    private final int n;
    /** Lexer position; tokens are made one at a time, so the parser keeps only what nodes hold on to. */
    private int i, line = 1, col = 1, tokens;
    private boolean lineStart = true, ended;
    private Tok cur;
    private int nodes;
    /** Decoded pixels per data name, and in all image nodes so far. */
    private final Map<String, Long> dataPixels = new HashMap<>();
    private long imagePixels;

    private VDocParser(String src) {
        if (src.length() > Limits.MAX_FILE_BYTES)
            throw new ParseException(1, 1, "file is larger than " + (Limits.MAX_FILE_BYTES >> 20) + " MiB");
        this.src = src;
        this.n = src.length();
        this.cur = lex();
    }

    public static VDocument parse(String src) {
        return new VDocParser(src).document();
    }

    // ---------------------------------------------------------------- lexer

    /** The next token; after the last one, an end of line and then EOF forever. */
    private Tok lex() {
        Tok t = lexOne();
        if (t.type() != T.EOL && t.type() != T.EOF && ++tokens > Limits.MAX_TOKENS)
            throw new ParseException(t.line(), t.col(), "more than " + Limits.MAX_TOKENS + " words in the file");
        return t;
    }

    private Tok lexOne() {
        String s = src;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\n') {
                Tok t = new Tok(T.EOL, "\n", line, col);
                i++; line++; col = 1; lineStart = true;
                return t;
            }
            if (c == ' ' || c == '\t' || c == '\r') { i++; col++; continue; }
            if (lineStart && c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n') i++;
                continue;
            }
            lineStart = false;
            if (c == '{' || c == '}') {
                Tok t = new Tok(c == '{' ? T.OPEN : T.CLOSE, c == '{' ? "{" : "}", line, col);
                i++; col++;
                return t;
            } else if (c == '"') {
                int startCol = col;
                StringBuilder sb = new StringBuilder();
                i++; col++;
                while (true) {
                    if (i >= n || s.charAt(i) == '\n') throw new ParseException(line, startCol, "unterminated string");
                    char d = s.charAt(i);
                    if (d == '"') { i++; col++; break; }
                    if (d == '\\') {
                        if (i + 1 >= n) throw new ParseException(line, col, "unterminated escape");
                        char e = s.charAt(i + 1);
                        switch (e) {
                            case '"' -> sb.append('"');
                            case '\\' -> sb.append('\\');
                            case 'n' -> sb.append('\n');
                            case 'r' -> sb.append('\r');
                            case 't' -> sb.append('\t');
                            case 'u' -> {
                                if (i + 6 > n) throw new ParseException(line, col, "short \\u escape");
                                String hex = s.substring(i + 2, i + 6);
                                try {
                                    sb.append((char) Integer.parseInt(hex, 16));
                                } catch (NumberFormatException ex) {
                                    throw new ParseException(line, col, "bad \\u escape: " + hex);
                                }
                                i += 4; col += 4;
                            }
                            default -> throw new ParseException(line, col, "unknown escape \\" + e);
                        }
                        i += 2; col += 2;
                    } else {
                        sb.append(d);
                        i++; col++;
                    }
                }
                return new Tok(T.STRING, sb.toString(), line, startCol);
            } else {
                int start = i, startCol = col;
                while (i < n) {
                    char d = s.charAt(i);
                    if (d == ' ' || d == '\t' || d == '\r' || d == '\n' || d == '{' || d == '}' || d == '"') break;
                    i++; col++;
                }
                return new Tok(T.WORD, s.substring(start, i), line, startCol);
            }
        }
        if (!ended) {
            ended = true;
            return new Tok(T.EOL, "\n", line, col);
        }
        return new Tok(T.EOF, "", line, col);
    }

    // ---------------------------------------------------------------- statements

    /** Node as written, before ids and image data are resolved. */
    private static final class Raw {
        String kind, id, string;
        Bounds bounds;
        final Map<String, Tok> attrs = new LinkedHashMap<>();
        final List<Raw> children = new ArrayList<>();
        Tok at;
    }

    private Tok peek() { return cur; }

    private Tok next() {
        Tok t = cur;
        cur = lex();
        return t;
    }

    private void skipBlank() {
        while (peek().type() == T.EOL) next();
    }

    /** Words and strings up to the end of the line or an opening/closing brace. */
    private List<Tok> statement() {
        List<Tok> out = new ArrayList<>();
        while (peek().type() == T.WORD || peek().type() == T.STRING) {
            if (out.size() == Limits.MAX_STATEMENT_TOKENS)
                throw err(peek(), "more than " + Limits.MAX_STATEMENT_TOKENS + " words in one statement");
            out.add(next());
        }
        return out;
    }

    private void endLine() {
        Tok t = peek();
        if (t.type() != T.EOL) throw err(t, "expected end of line, found '" + t.text() + "'");
        next();
    }

    private VDocument document() {
        skipBlank();
        List<Tok> head = statement();
        if (head.size() != 2 || !head.get(0).text().equals("vdoc"))
            throw err(head.isEmpty() ? peek() : head.get(0), "file must start with 'vdoc 1'");
        if (!head.get(1).text().equals("1"))
            throw err(head.get(1), "unsupported vdoc version " + head.get(1).text());
        endLine();

        VDocument.Source source = null;
        String background = null;
        Map<String, String> palette = new TreeMap<>();
        Raw root = null;
        List<Interaction> interactions = new ArrayList<>();
        Map<String, String> data = new HashMap<>();

        while (true) {
            skipBlank();
            if (peek().type() == T.EOF) break;
            if (peek().type() != T.WORD) throw err(peek(), "expected a statement");
            Tok kw = peek();
            switch (kw.text()) {
                case "source" -> {
                    if (source != null) throw err(kw, "duplicate 'source'");
                    source = source(statement());
                    endLine();
                }
                case "background" -> {
                    List<Tok> st = statement();
                    if (st.size() != 2) throw err(kw, "expected: background #RRGGBB");
                    background = hexColor(st.get(1));
                    endLine();
                }
                case "color" -> {
                    List<Tok> st = statement();
                    if (st.size() != 3) throw err(kw, "expected: color NAME #RRGGBB");
                    String name = identifier(st.get(1), "color name");
                    if (palette.put(name, hexColor(st.get(2))) != null) throw err(st.get(1), "duplicate color " + name);
                    endLine();
                }
                case "on" -> {
                    List<Tok> st = statement();
                    if (st.size() < 4 || st.size() > 5) throw err(kw, "expected: on TRIGGER ID ACTION [TARGET]");
                    boolean open = st.get(3).text().equals(Interaction.OPEN);
                    for (int k = 0; k < st.size(); k++) {
                        Tok t = st.get(k);
                        boolean url = open && k == 4;
                        if (url != (t.type() == T.STRING)) throw err(t, url ? "expected a quoted URL" : "unexpected string");
                    }
                    if (open && st.size() != 5) throw err(st.get(3), "expected: on TRIGGER ID open \"URL\"");
                    interactions.add(new Interaction(st.get(1).text(), st.get(2).text(), st.get(3).text(),
                        st.size() == 5 ? st.get(4).text() : null));
                    endLine();
                }
                case "data" -> {
                    List<Tok> st = statement();
                    if (st.size() != 3) throw err(kw, "expected: data NAME BASE64");
                    String name = identifier(st.get(1), "data name");
                    if (data.put(name, st.get(2).text()) != null) throw err(st.get(1), "duplicate data " + name);
                    try {
                        dataPixels.put(name, Limits.imagePixels(st.get(2).text(), true));
                    } catch (IllegalArgumentException e) {
                        throw err(st.get(2), "data " + name + ": " + e.getMessage());
                    }
                    endLine();
                }
                case "box", "para", "text", "line", "image" -> {
                    if (root != null) throw err(kw, "only one top-level node is allowed; nest it inside the root box");
                    root = node(1);
                    if (!root.kind.equals("box")) throw err(kw, "the top-level node must be a box");
                }
                default -> throw err(kw, "unknown statement '" + kw.text() + "'");
            }
        }
        Tok end = peek();
        if (source == null) throw err(end, "missing 'source'");
        if (root == null) throw err(end, "missing top-level box");
        if (background == null) background = "#FFFFFF";

        assignIds(root);
        Node.Box rootNode = (Node.Box) build(root, data);
        VDocument doc = new VDocument(VDocument.FORMAT, source, background, new TreeMap<>(palette), rootNode, interactions);
        try {
            return doc.validate();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ParseException(end.line(), 1, e.getMessage());
        }
    }

    private VDocument.Source source(List<Tok> st) {
        if (st.size() < 2) throw err(st.getFirst(), "expected: source WxH [@Sx] [sha256:HEX]");
        Matcher m = SIZE.matcher(st.get(1).text());
        if (!m.matches()) throw err(st.get(1), "expected size WxH");
        Double scale = null;
        String sha = null;
        for (Tok t : st.subList(2, st.size())) {
            Matcher sm = SCALE.matcher(t.text());
            if (sm.matches()) scale = Double.parseDouble(sm.group(1));
            else if (t.text().startsWith("sha256:")) sha = t.text().substring(7);
            else throw err(t, "unexpected '" + t.text() + "' in source");
        }
        if (scale != null && scale <= 0) throw err(st.getFirst(), "scale must be positive");
        VDocument.Source src = new VDocument.Source(number(st.get(1), m.group(1)), number(st.get(1), m.group(2)), scale, sha);
        try {
            Limits.checkCanvas("source", src.width(), src.height());
            Limits.checkCanvas("source in points", Math.round(src.width() / src.scaleOrOne()),
                Math.round(src.height() / src.scaleOrOne()));
        } catch (IllegalArgumentException e) {
            throw err(st.getFirst(), e.getMessage());
        }
        return src;
    }

    private Raw node(int depth) {
        Tok first = peek();
        if (depth > Limits.MAX_DEPTH) throw err(first, "nodes are nested deeper than " + Limits.MAX_DEPTH);
        if (++nodes > Limits.MAX_NODES) throw err(first, "more than " + Limits.MAX_NODES + " nodes");
        List<Tok> st = statement();
        Raw r = new Raw();
        r.at = st.getFirst();
        r.kind = r.at.text();
        int i = 1;
        if (i < st.size() && st.get(i).type() == T.WORD && ID.matcher(st.get(i).text()).matches()
            && !st.get(i).text().contains("=")) {
            r.id = st.get(i++).text();
        }
        if (i + 1 >= st.size()) throw err(r.at, "expected position X,Y and size WxH");
        Matcher pm = POS.matcher(st.get(i).text()), sm = SIZE.matcher(st.get(i + 1).text());
        if (!pm.matches()) throw err(st.get(i), "expected position X,Y");
        if (!sm.matches()) throw err(st.get(i + 1), "expected size WxH");
        Tok pt = st.get(i), stk = st.get(i + 1);
        r.bounds = new Bounds(number(pt, pm.group(1)), number(pt, pm.group(2)),
            number(stk, sm.group(1)), number(stk, sm.group(2)));
        for (Tok t : st.subList(i + 2, st.size())) {
            if (t.type() == T.STRING) {
                if (!r.kind.equals("text")) throw err(t, "only text nodes take a string");
                if (r.string != null) throw err(t, "text node has two strings");
                r.string = t.text();
                continue;
            }
            int eq = t.text().indexOf('=');
            String key = eq < 0 ? t.text() : t.text().substring(0, eq);
            if (r.attrs.containsKey(key)) throw err(t, "duplicate attribute '" + key + "'");
            r.attrs.put(key, t);
        }
        if (r.kind.equals("text") && r.string == null) throw err(r.at, "text node needs a \"string\"");

        if (peek().type() == T.OPEN) {
            Tok open = next();
            boolean para = r.kind.equals("para");
            if (!r.kind.equals("box") && !para) throw err(open, "only boxes and paras can have children");
            while (true) {
                skipBlank();
                Tok t = peek();
                if (t.type() == T.CLOSE) { next(); break; }
                if (t.type() == T.EOF) throw err(open, "unclosed '{'");
                if (para && !(t.type() == T.WORD && t.text().equals("text")))
                    throw err(t, "a para holds only text nodes; expected 'text' or '}'");
                if (t.type() != T.WORD || !Set.of("box", "para", "text", "line", "image").contains(t.text()))
                    throw err(t, "expected a node (box, para, text, line, image) or '}'");
                r.children.add(node(depth + 1));
            }
        }
        endLine();
        return r;
    }

    // ---------------------------------------------------------------- building

    private void assignIds(Raw root) {
        Set<String> used = new HashSet<>();
        collectIds(root, used);
        int[] next = {0};
        fillIds(root, used, next);
    }

    private void collectIds(Raw r, Set<String> used) {
        if (r.id != null && !used.add(r.id)) throw err(r.at, "duplicate id '" + r.id + "'");
        for (Raw c : r.children) collectIds(c, used);
    }

    private static void fillIds(Raw r, Set<String> used, int[] next) {
        if (r.id == null) {
            String id;
            do id = "n" + next[0]++; while (used.contains(id));
            used.add(id);
            r.id = id;
        }
        for (Raw c : r.children) fillIds(c, used, next);
    }

    private Node build(Raw r, Map<String, String> data) {
        Attrs a = new Attrs(r);
        Anchor anchor = a.anchor();
        boolean hidden = a.flag("hidden");
        Node n = switch (r.kind) {
            case "box" -> {
                String fill = a.color("fill");
                String stroke = null;
                int strokeWidth = 0;
                Tok st = a.take("stroke");
                if (st != null) {
                    Matcher m = STROKE.matcher(value(st));
                    if (!m.matches()) throw err(st, "expected stroke=COLOR or stroke=COLOR/WIDTH");
                    stroke = colorRef(st, m.group(1));
                    strokeWidth = m.group(2) == null ? 1 : number(st, m.group(2));
                    if (strokeWidth < 1) throw err(st, "stroke width must be at least 1");
                }
                int radius = a.integer("radius");
                Style alt = a.alt(Set.of("alt.fill", "alt.stroke"));
                List<Node> kids = new ArrayList<>();
                for (Raw c : r.children) kids.add(build(c, data));
                yield new Node.Box(r.id, r.bounds, anchor, hidden, fill, stroke, strokeWidth, radius, alt, kids);
            }
            case "para" -> {
                Node.Para.Align align = null;
                Tok al = a.take("align");
                if (al != null) {
                    try {
                        align = Node.Para.Align.parse(value(al));
                    } catch (IllegalArgumentException e) {
                        throw err(al, "expected align=left|center|right|justify");
                    }
                }
                List<Node> kids = new ArrayList<>();
                for (Raw c : r.children) kids.add(build(c, data));
                yield new Node.Para(r.id, r.bounds, anchor, hidden, align, kids);
            }
            case "text" -> new Node.Text(r.id, r.bounds, anchor, hidden, r.string,
                a.integer("size"), a.flag("bold"), a.color("color"), a.alt(Set.of("alt.color")));
            case "line" -> new Node.Line(r.id, r.bounds, anchor, hidden, a.color("color"));
            case "image" -> {
                Tok ref = a.take("ref");
                if (ref == null) throw err(r.at, "image node needs ref=NAME");
                String d = data.get(value(ref));
                if (d == null) throw err(ref, "no 'data " + value(ref) + "' statement");
                imagePixels += dataPixels.get(value(ref));
                if (imagePixels > Limits.MAX_TOTAL_IMAGE_PIXELS)
                    throw err(ref, "images have more than " + Limits.MAX_TOTAL_IMAGE_PIXELS + " pixels in all");
                yield new Node.Image(r.id, r.bounds, anchor, hidden, d);
            }
            default -> throw err(r.at, "unknown node kind " + r.kind);
        };
        a.done();
        return n;
    }

    /** Typed, consume-once access to a node's attributes; leftovers are reported as unknown. */
    private final class Attrs {
        private final Raw r;

        Attrs(Raw r) { this.r = r; }

        Tok take(String key) { return r.attrs.remove(key); }

        boolean flag(String key) {
            Tok t = take(key);
            if (t != null && t.text().contains("=")) throw err(t, "'" + key + "' takes no value");
            return t != null;
        }

        int integer(String key) {
            Tok t = take(key);
            if (t == null) return 0;
            String v = value(t);
            if (!v.matches("\\d+")) throw err(t, key + " expects a non-negative integer");
            return number(t, v);
        }

        String color(String key) {
            Tok t = take(key);
            return t == null ? null : colorRef(t, value(t));
        }

        Anchor anchor() {
            Tok t = take("anchor");
            if (t == null) return null;
            if (value(t).contains(" ")) throw err(t, "write anchors as h,v");
            try {
                Anchor a = Anchor.parse(value(t));
                return a.equals(Anchor.DEFAULT) ? null : a;
            } catch (IllegalArgumentException e) {
                throw err(t, "bad anchor '" + value(t) + "' (horizontal: left|right|center|stretch, "
                    + "vertical: top|bottom|center|stretch)");
            }
        }

        Style alt(Set<String> allowed) {
            String fill = null, stroke = null, color = null;
            for (String k : List.of("alt.fill", "alt.stroke", "alt.color")) {
                Tok t = r.attrs.get(k);
                if (t == null) continue;
                if (!allowed.contains(k)) throw err(t, "'" + k + "' does not apply to " + r.kind);
                take(k);
                String v = colorRef(t, value(t));
                switch (k) {
                    case "alt.fill" -> fill = v;
                    case "alt.stroke" -> stroke = v;
                    default -> color = v;
                }
            }
            return fill == null && stroke == null && color == null ? null : new Style(fill, stroke, color);
        }

        void done() {
            if (!r.attrs.isEmpty()) {
                Tok t = r.attrs.values().iterator().next();
                throw err(t, "unknown attribute '" + t.text().split("=", 2)[0] + "' for " + r.kind);
            }
        }
    }

    /** A decimal integer of at most {@link Limits#MAX_COORD} in magnitude; {@code digits} already matched {@code -?\d+}. */
    private static int number(Tok t, String digits) {
        String abs = digits.startsWith("-") ? digits.substring(1) : digits;
        if (abs.length() > 9 || Integer.parseInt(abs) > Limits.MAX_COORD)
            throw err(t, digits + " is out of range (at most " + Limits.MAX_COORD + ")");
        return Integer.parseInt(digits);
    }

    private String value(Tok t) {
        int eq = t.text().indexOf('=');
        if (eq < 0 || eq == t.text().length() - 1) throw err(t, "'" + t.text() + "' needs a value");
        return t.text().substring(eq + 1);
    }

    private String colorRef(Tok at, String v) {
        if (v.startsWith("#")) {
            if (!HEX_COLOR.matcher(v).matches()) throw err(at, "expected #RRGGBB, got " + v);
            return v.toUpperCase(java.util.Locale.ROOT);
        }
        if (!ID.matcher(v).matches()) throw err(at, "expected a color name or #RRGGBB, got " + v);
        return v;
    }

    private String hexColor(Tok t) {
        if (!HEX_COLOR.matcher(t.text()).matches()) throw err(t, "expected #RRGGBB");
        return t.text().toUpperCase(java.util.Locale.ROOT);
    }

    private String identifier(Tok t, String what) {
        if (t.type() != T.WORD || !ID.matcher(t.text()).matches()) throw err(t, "bad " + what + " '" + t.text() + "'");
        return t.text();
    }

    private static ParseException err(Tok t, String msg) {
        return new ParseException(t.line(), t.col(), msg);
    }
}
