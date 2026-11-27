# VDOC

VDOC turns a screenshot into a `.vdoc` file, which is structured JSON. It then renders that file on its
own in JavaFX. No HTML, CSS, JavaScript, browser, network access or AI model is involved.

```
screenshot.png ──capture──▶ page.vdoc ──view────▶ interactive window
                                     ├─render──▶ output.png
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
vdoc view page.vdoc                           # [--font FAMILY]
vdoc render page.vdoc -o output.png           # [--width W] [--height H] [--font FAMILY]
vdoc validate page.vdoc screenshot.png        # [--min-ssim 0.85] [-o render.png]
```

Exit codes: `0` ok, `1` validation below threshold, `2` usage error, `3` I/O or runtime error.

`examples/` contains three sample screenshots and their captures. `examples/login.vdoc` also has
hand-written interactions (see below).

### Retina / HiDPI screenshots

macOS screenshots are taken at 2 pixels per point, and their PNG header records 144 DPI. `capture` reads
that header and stores `"scale" : 2.0` in `source`. Coordinates stay in image pixels, so OCR keeps full
precision.

- `view` draws the page at 1/scale, so it opens at the size it had on screen.
- `render` and `validate` work in image pixels.

If a PNG has no DPI recorded, the scale is 1. Use `--scale 2` to set it yourself.

### Viewer

- **Resize** the window and the layout reflows through each node's anchor.
- **Select text**: drag inside a line, or double-click to select the whole line. Shortcut+A selects all
  text and Shortcut+C copies it. Esc clears the selection.
- **Click** nodes that have `click` interactions.

## The `.vdoc` format (`vdoc/1`)

```json
{
  "format" : "vdoc/1",
  "source" : { "width" : 640, "height" : 420, "scale" : 2.0, "sha256" : "…" },
  "background" : "#F1F3F4",
  "palette" : { "c0" : "#FFFFFF", "c1" : "#DADCE0" },
  "root" : { "id" : "n0", "type" : "box", "bounds" : {…}, "children" : [ … ] },
  "interactions" : [ … ]
}
```

| node type | fields |
|-----------|--------|
| `box`   | `fill`, `stroke`, `strokeWidth`, `radius`, `alt`, `children` |
| `text`  | `text`, `size` (px), `bold`, `color`, `alt` |
| `line`  | `color` (orientation follows from the bounds) |
| `image` | `data` (base64 PNG): a raster fallback for regions that can't be vectorized |

Fields that every node has:

- **`id`**: assigned in depth-first order, so it is stable.
- **`bounds`**: `{x, y, w, h}` in source pixels. For text, these are the ink bounds.
- **`anchor`**: `"<left|right|center|stretch> <top|bottom|center|stretch>"`. It defaults to `left top`.
- **`hidden`**

A color is either a literal `#RRGGBB` or a key into `palette`. Fields left at their default value are
omitted.

**Determinism.** Keys always come out in a fixed order, numbers are integers, line endings are LF, and
IDs and palette keys are assigned by stable rules. Capturing the same image twice gives byte-identical
files.

### Interactions (authored by hand)

```json
"interactions" : [
  { "trigger" : "click", "on" : "n6", "action" : "toggleStyle" },
  { "trigger" : "click", "on" : "n6", "action" : "toggle", "target" : "n10" }
]
```

| action | effect on `target` (defaults to `on`) |
|--------|----------------------------------------|
| `toggle`, `show`, `hide` | changes visibility, including the node's subtree |
| `toggleStyle` | swaps between the base paint and the node's `alt` style, e.g. `"alt" : { "fill" : "#0B57D0" }` |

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
   anchors are inferred. Siblings in the same row share an anchor.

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
- Small logos can be misread. For example, OCR may read a bird icon as the letter "y", or a logo can
  become a filled square.

## Modules

| module | contents |
|--------|----------|
| `core` | model records, JSON codec, `LayoutEngine` (anchor math), `ImageDiff` (SSIM/MAE) |
| `interpreter` | OpenCV and Tess4J pipeline. Test fixtures: `FixtureGenerator` (synthetic UIs with ground truth) |
| `renderer` | JavaFX scene builder, PNG snapshot, viewer, text selection |
| `cli` | `vdoc` command |

`./gradlew :interpreter:interpretFixtures` writes the fixtures and their captures to
`interpreter/build/fixtures/` so you can inspect them.
