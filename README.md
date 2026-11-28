# VDOC

VDOC turns a screenshot or an HTML page (a local file or a URL) into a `.vdoc` file, written in a small
text format of its own. It then renders that file on its own in JavaFX. No AI model is involved, and a
`.vdoc` never contains or runs HTML, CSS or JavaScript. The network is used only when you convert a URL.

```
screenshot.png ──capture──▶ page.vdoc ──view────▶ interactive window
page.html ──────convert───▶          ├─render──▶ output.png
                                     └─validate▶ SSIM / MAE against the original
```

## Requirements

- JDK 25
- Tesseract 5 for OCR: `brew install tesseract` on macOS, `apt install tesseract-ocr` on Debian or Ubuntu.
  Without it, run `capture --no-ocr`. Text is then kept as raster image nodes.
- OpenCV ships inside the `org.openpnp:opencv` jar, so you don't install it separately.

## Build

```sh
./gradlew build          # compile and run all tests
./gradlew :cli:installDist
alias vdoc="$PWD/cli/build/install/vdoc/bin/vdoc"
```

## Usage

```sh
vdoc capture screenshot.png -o page.vdoc      # [--no-ocr] [--no-images] [--tessdata DIR] [--lang eng] [--scale N]
vdoc convert page.html -o page.vdoc           # [--width 1280] [--height 800] [--no-js] [--root DIR] [--timeout MS] [--reference PNG]
vdoc convert https://example.com -o page.vdoc # same options except --root; plus [--user-agent UA]
vdoc view page.vdoc                           # [--font FAMILY]
vdoc render page.vdoc -o output.png           # [--width W] [--height H] [--font FAMILY]
vdoc validate page.vdoc screenshot.png        # [--min-ssim 0.85] [-o render.png]
```

Exit codes: `0` ok, `1` validation below threshold, `2` usage error, `3` I/O or runtime error.

**`--view`.** `capture` and `convert` take `--view`, which opens the result in the viewer once the file
is written.

**`-v` / `--verbose`.** This works with every command and can go anywhere on the line, as in
`vdoc -v convert …` or `vdoc convert … -v`. It prints timestamped debug lines to stderr; stdout stays
the same. The details depend on the command:
- **capture:** image resolution and scale, OCR passes and every word it rejected, each recognized line
  with its confidence, box, size and color, the region and shape counts, outline reassembly, and raster
  fallbacks.
- **convert:** the site root and server port, every file served, every request blocked, progress while
  waiting for the page to settle, the extracted items by kind, every text line, snapshot tiles and
  raster crops.
- **render / view / validate:** the document size, node count and screen size.

With `-v`, errors also print a stack trace. Without it, other commands stay quiet.

`examples/` contains three sample screenshots and their captures, plus `examples/html/`, a small page with a module script that `convert` handles. `examples/login.vdoc` also has
hand-written interactions (see below).

### Converting HTML

`convert` loads a page in JavaFX's embedded WebKit. It reads the laid-out DOM directly, so text, colors,
borders and radii are exact rather than guessed from pixels. The input can be a local file, which is
converted offline and deterministically, or an `http(s)://` URL, which is fetched live.

```sh
vdoc convert examples/html/index.html -o page.vdoc --reference webkit.png
vdoc validate page.vdoc webkit.png            # compare against WebKit's own rendering
```

- **Offline.** The page's folder is served from `127.0.0.1`, which makes ES modules, `fetch` of local
  files and `/absolute/paths` work. Any remote request is blocked and listed on stderr. For a built SPA,
  point at its `dist/index.html`, or pass `--root` when assets live above the page. Extensionless paths
  fall back to the page, so client-side routes resolve.
- **URLs** load straight from the site, with network access for that conversion only.
  - The clock freeze and random seeding below can't be injected ahead of a remote page's scripts, so a
    live page can convert differently each run. vdoc says so on stderr.
  - The page counts as settled once its DOM, fonts and number of loaded resources have stopped changing.
  - Requests go out as Safari on macOS, which is the engine this really is. Use `--user-agent` to
    change that.
  - `source` has no `sha256`, because there's no local file to hash.
- **JavaScript runs by default,** so React, Vue and other SPAs render. Before page scripts run, the clock
  is frozen at 2026-01-01T00:00Z and `Math.random` is seeded, which keeps conversion deterministic.
  Conversion starts once the DOM, fonts and local requests have been quiet for 500ms, or when
  `--timeout` expires. `--no-js` converts the static HTML only.
- **The whole page is captured** at the given viewport width. `--height` is the viewport height, which
  decides `vh` units.
- **What becomes what:**
  - Painted elements become `box` nodes. Unequal borders become `line` nodes.
  - Each laid-out line of text becomes a `text` node. This includes CSS `text-transform`, list markers
    and form values or placeholders.
  - `img`, `svg`, `canvas`, `video`, icon fonts, native controls and CSS background images become 2×
    `image` crops.
  - Modern color syntax, such as `oklch()` and `color()`, is converted.
- **Order.** Nodes stay in reading order. A positioned element moves later only when it overlaps
  something it must paint over.

### Retina / HiDPI screenshots

macOS screenshots are taken at 2 pixels per point, and their PNG header records 144 DPI. `capture` reads
that header and records it in `source`, as in `source 3396x1798 @2x`. Coordinates stay in image pixels, so OCR keeps full
precision.

- `view` draws the page at 1/scale, so it opens at the size it had on screen.
- `render` and `validate` work in image pixels.

If a PNG has no DPI recorded, the scale is 1. Use `--scale 2` to set it yourself.

### Viewer

- **Resize** the window and the layout reflows through each node's anchor. Documents taller than the
  window scroll.
- **Select text**: drag inside a line, or double-click to select the whole line. Shortcut+A selects all
  text and Shortcut+C copies it. Esc clears the selection.
- **Click** nodes that have `click` interactions.

## The `.vdoc` format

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

### Statements

| statement | meaning |
|-----------|---------|
| `vdoc 1` | must be the first line |
| `source WxH [@Sx] [sha256:HEX]` | image size in pixels, pixels per point, hash of the source image |
| `background #RRGGBB` | page color (default `#FFFFFF`) |
| `color NAME #RRGGBB` | a named palette color |
| `KIND [ID] X,Y WxH attrs… [{ … }]` | a node; exactly one top-level `box` holds everything |
| `on TRIGGER ID ACTION [TARGET]` | an interaction (see below) |
| `data NAME BASE64` | PNG bytes for an `image` node; written at the end of the file |
| `// …` | a whole-line comment |

### Nodes

| kind | attributes |
|------|------------|
| `box`   | `fill=C` `stroke=C[/WIDTH]` `radius=N` `alt.fill=C` `alt.stroke=C`, children in `{ }` |
| `text`  | `"string"` (required) `size=N` `bold` `color=C` `alt.color=C` |
| `line`  | `color=C`; orientation follows from the bounds |
| `image` | `ref=NAME`, pointing at a `data` statement. Identical images share one entry |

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
- Every text node is a single line, and the string comes last.
- Siblings are written in reading order, so `grep '"' page.vdoc` reads like a transcript of the page.
- Strings are lossless. Any Unicode is stored as-is, and only `"`, `\` and control characters are
  escaped, as `\"` `\\` `\n` `\t` `\uXXXX`.

**Strict parsing.** An unknown statement or attribute, a bad color, a missing string or an unclosed
brace stops the parse with its position, for example `line 4:16: unterminated string`. Nothing is
silently ignored.

**Determinism.** Statements and attributes come out in a fixed order, numbers are integers, lines end
in LF, and IDs and palette names follow stable rules. Capturing the same image twice gives
byte-identical files. Comments aren't kept when a tool rewrites a file.

### Interactions (authored by hand)

```
on click n7 toggleStyle
on click n7 toggle n10
```

| action | effect on `TARGET` (defaults to the clicked node) |
|--------|----------------------------------------|
| `toggle`, `show`, `hide` | changes visibility, including the node's subtree |
| `toggleStyle` | swaps between the base paint and the node's `alt.*` attributes |

## How capture works

The code is in `interpreter/`, and `Interpreter.java` drives it.

1. **OCR** (Tess4J, sparse-text mode on a 2× grayscale image) reads words in two passes, one normal and
   one inverted. The words are then grouped into lines. For dark filled boxes, OCR runs again on the box
   alone, binarized against the box's own fill. This pass catches light-on-dark button labels.
2. **Styling.** Text color comes from the pixels with the most contrast. Font size comes from ink height
   using typical sans-serif proportions. Bold is detected from average stroke width relative to size.
3. **Text removal.** Text is painted over with its local background so that glyphs don't break up shapes.
4. **Segmentation.** An 8-connected flood fill groups pixels within ±4 per channel of the seed color.
   Anti-aliased ramps therefore can't chain two different colors together.
5. **Classification** (OpenCV contours) sorts regions into rounded rectangles, outlines and rules. A
   rounded rectangle's radius comes from its missing-corner area, `(w·h − A)/(4 − π)`. The fit is checked
   by IoU and by a boundary error of about 1px. Four rules that frame a rectangle are reassembled into one outline.
6. **Raster fallback.** Pixels that nothing above explains go through three steps. First, long, thin,
   straight strokes are pulled out as `line` nodes; these are typically borders that the image edge
   cuts off. Next, morphology, with kernels sized to the scale, drops anti-aliasing seams and joins the
   parts of icons. Finally, the remaining blobs become `image` nodes. A sparse, page-sized blob is
   dropped instead of being copied as a raster.
7. **Tree.** Nodes nest by containment. Redundant boxes are removed, an outline merges with its fill, and
   anchors are inferred. Siblings in the same row share an anchor. Children are ordered for reading; a
   text node moves after a sibling that overlaps it, so the text is never painted over.

The renderer (`renderer/`) fits each text line's font size to its recorded ink height. It then scales
the line horizontally to the recorded width, because fonts differ between the capture machine and the
render machine.

## Results on the bundled fixtures

| fixture | SSIM | MAE |
|---------|------|-----|
| login   | 0.978 | 0.005 |
| navbar  | 0.953 | 0.011 |
| cards   | 0.958 | 0.011 |

A JavaFX Modena form, with gradients and focus rings, reconstructs at SSIM 0.982.

## Known limitations

- Gradient-shaded borders, such as native text fields, can lose their side edges.
- Text is single-line. Paragraphs become one text node per line and don't reflow.
- There is no font-family detection. Text renders in `--font` (default: the system UI font).
- Shadows and gradients are flattened into neighboring fills.
- HTML: text doesn't reflow when the viewer is resized. The page's fonts aren't kept, since text renders
  in `--font`. Shadows, gradients and transforms aren't vectorized, though background images are kept as
  rasters. Open shadow DOM and cross-origin iframes aren't read.
- HTML: a local page that fetches data from a remote API renders without that data, because local
  conversion is offline. Convert the deployed URL instead.
- HTML: text decorations such as underlines aren't kept. JavaFX's WebKit shapes Arabic poorly in its own
  rendering, so `--reference` images of RTL pages look wrong, though the extracted text is correct.
- Small logos can be misread. For example, OCR may read a bird icon as the letter "y", or a logo can
  become a filled square.

## Modules

| module | contents |
|--------|----------|
| `core` | model records, `.vdoc` parser and writer, `LayoutEngine` (anchor math), `ImageDiff` (SSIM/MAE) |
| `interpreter` | OpenCV and Tess4J pipeline. Test fixtures: `FixtureGenerator` (synthetic UIs with ground truth) |
| `renderer` | JavaFX scene builder, PNG snapshot, viewer, text selection |
| `html` | HTML conversion: embedded WebKit, loopback file server, network guard, DOM extraction script |
| `cli` | `vdoc` command |

`./gradlew :interpreter:interpretFixtures` writes the fixtures and their captures to
`interpreter/build/fixtures/` so you can inspect them.
