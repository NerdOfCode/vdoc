# The `.vdoc` format

This is the complete specification of `.vdoc` version 1. For what VDOC is and how to run it, see the [README](../README.md).

The format is plain text with one statement per line. Each node fits on one line, and braces show
nesting. This is `examples/login.vdoc`:

```
vdoc 1
source 640x420 sha256:ac82…
background #F1F3F4
color c0 #DADCE0
color c1 #FFFFFF

box n0 0,0 640x420 anchor=stretch,stretch fill=c6 {
  box n1 170,40 300x340 anchor=center fill=c1 radius=12 {
    text n2 196,69 82x24 size=26 bold color=c5 "Sign in"
    box n3 195,112 250x40 anchor=stretch fill=c1 stroke=c0 radius=6 {
      text n4 210,125 99x12 size=16 color=c2 "Email address"
    }
    box n7 195,232 250x42 anchor=stretch fill=c3 radius=8 alt.fill=#0B57D0 {
      text n8 288,246 74x14 anchor=center size=19 bold color=c7 "Continue"
    }
    line n9 195,298 250x1 anchor=stretch color=c0
    text n10 196,323 127x15 size=16 color=c4 "Forgot password?"
  }
}

on click n7 toggleStyle
on click n7 toggle n10
```

## Statements

| statement | meaning |
|-----------|---------|
| `vdoc 1` | must be the first line |
| `source WxH [@Sx] [sha256:HEX]` | image size in pixels, pixels per point, hash of the source image |
| `background #RRGGBB` | page color (default `#FFFFFF`) |
| `color NAME #RRGGBB` | a named palette color |
| `KIND [ID] X,Y WxH attrs… [{ … }]` | a node; exactly one top-level `box` holds everything |
| `on TRIGGER ID ACTION [TARGET]` | an interaction (see below) |
| `data NAME BASE64` | PNG or JPEG bytes for an `image` node; written at the end of the file |
| `// …` | a whole-line comment |

## Nodes

| kind | attributes |
|------|------------|
| `box`   | `fill=C` `stroke=C[/WIDTH]` `radius=N` `alt.fill=C` `alt.stroke=C`, children in `{ }` |
| `para`  | `align=left\|center\|right\|justify` (default `left`), text nodes in `{ }` |
| `text`  | `"string"` (required) `size=N` `bold` `color=C` `alt.color=C` |
| `line`  | `color=C`; orientation follows from the bounds |
| `image` | `ref=NAME`, pointing at a `data` statement. Identical images share one entry |

**Paragraphs.** A `para` groups the lines of one paragraph, as they were laid out at the source width,
in reading order. A line with mixed styles, such as a link, is several text nodes:

```
para n6 32,168 936x63 anchor=stretch {
  text n7 32,168 918x16 size=16 color=c0 "Every line of a paragraph used to be its own text node, so a"
  text n8 32,192 600x16 size=16 color=c0 "narrower window simply cut the text off. See the"
  text n9 636,192 120x16 size=16 color=c1 "documentation"
  text n10 756,195 4x13 size=16 color=c0 "."
}
```

At its source width a paragraph draws exactly these lines. At any other width the renderer rewraps the
words in the lines' own fonts and colors. Text nodes that touch on a line, like `documentation` and
`.`, stay together. Line spacing comes from the source lines. A paragraph that gets taller or shorter
moves everything below it that it overlaps horizontally, and its parent box grows or shrinks with it.
The page grows only once content reaches past the source height.

**Images.** Crops are PNG unless they are opaque and JPEG (quality 0.85) is at most half the size, which
in practice means photos. Icons and flat UI pieces stay lossless. Both encoders are deterministic.

Attributes that every node can take:

- **`anchor=H[,V]`**: H is `left|right|center|stretch` and V is `top|bottom|center|stretch`. The default
  is `left,top`, and V can be left out when it's `top`.
- **`hidden`**: the node starts out invisible.

**Values.** Colors are `#RRGGBB` or a palette name. Coordinates are integers in source pixels; for text,
they're the ink bounds. Attributes left at their default value are not written.

**IDs.** IDs are optional when you write a file by hand. Missing ones get `n0, n1, …` in document order,
skipping IDs already in use.

**Text first.** Recognized text is the most important thing a capture produces, so the format is built
around it:
- Every text node is a single line, and the string comes last. Paragraphs keep their lines as text
  nodes, so this holds for them too.
- Siblings are written in reading order, so `grep '"' page.vdoc` reads like a transcript of the page.
- Strings are lossless. Any Unicode is stored as-is, and only `"`, `\` and control characters are
  escaped, as `\"` `\\` `\n` `\t` `\uXXXX`.

**Strict parsing.** An unknown statement or attribute, a bad color, a missing string or an unclosed
brace stops the parse with its position, for example `line 4:16: unterminated string`. Nothing is
silently ignored.

**Limits.** A `.vdoc` is untrusted input, so these limits are part of the format. Readers check each one
before allocating what it guards, and a file over any of them fails like any other parse error, with
its position. Writers check them too, so a file that doesn't meet them is never written.

| limit | value |
|-------|-------|
| file size | 64 MiB (UTF-8) |
| words, strings and braces in the file | 2,000,000 |
| words and strings in one statement | 64 |
| node nesting depth (the top-level box is 1) | 256 |
| nodes | 100,000 |
| any coordinate, size or integer attribute | at most 16,777,216 in magnitude |
| `source`, in pixels and in points | at most 65,536 on a side and 134,217,728 pixels |
| one `data` image, from its header | 33,554,432 pixels |
| all `image` nodes together, each reference counted | 134,217,728 pixels |

`data` must be valid base64 of a PNG or JPEG. Image sizes are read from the header, without decoding
the pixels. `render` applies the `source` limit to the size it renders at, including a page that grows
when it rewraps at a narrower width.

**Determinism.** Statements and attributes come out in a fixed order, numbers are integers, lines end
in LF, and IDs and palette names follow stable rules. Capturing the same image twice gives
byte-identical files. Comments aren't kept when a tool rewrites a file.

## Interactions

```
on click n7 toggleStyle
on click n7 toggle n10
on click n9 open "https://example.com/docs"
```

| action | effect on `TARGET` (defaults to the clicked node) |
|--------|----------------------------------------|
| `toggle`, `show`, `hide` | changes visibility, including the node's subtree |
| `toggleStyle` | swaps between the base paint and the node's `alt.*` attributes |
| `open` | follows a link; `TARGET` is the URL as a quoted string, escaped like text |

`convert` writes `open` for hyperlinks; the other actions are written by hand. A click inside a node
also reaches its ancestors' interactions, so a link on a box covers everything in it.
`grep ' open ' page.vdoc` lists a page's links.

