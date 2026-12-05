# How VDOC works

This page covers what `convert` and `capture` do internally, how HiDPI screenshots are handled and how the bundled fixtures score. For the file format see [FORMAT.md](FORMAT.md).

## Converting HTML

`convert` loads a page in JavaFX's embedded WebKit. It reads the laid-out DOM directly, so text, colors,
borders and radii are exact rather than guessed from pixels. The input can be a local file, which is
converted offline and deterministically, or an `http(s)://` URL, which is fetched live.

```sh
vdoc convert examples/html/index.html -o page.vdoc --js --reference webkit.png
vdoc validate page.vdoc webkit.png            # compare against WebKit's own rendering
```

- **Offline.** The page's folder is served from `127.0.0.1`, which makes ES modules, `fetch` of local
  files and `/absolute/paths` work. Any other request, remote or to another port on the machine, is
  blocked and listed on stderr. For a built SPA,
  point at its `dist/index.html`, or pass `--root` when assets live above the page. Extensionless paths
  fall back to the page, so client-side routes resolve.
- **URLs** load straight from the site, with network access for that conversion only. The page can
  reach its own origin (even if that's a local dev server) and public addresses. Requests to other
  loopback ports and to private, link-local, carrier-grade NAT and unique-local addresses are blocked,
  including after a redirect.
  - The clock freeze and random seeding below can't be injected ahead of a remote page's scripts, so a
    live page can convert differently each run. vdoc says so on stderr.
  - The page counts as settled once its DOM, fonts and number of loaded resources have stopped changing.
  - Requests go out as Safari on macOS, which is the engine this really is. Use `--user-agent` to
    change that.
  - `source` has no `sha256`, because there's no local file to hash.
- **In a worker.** The conversion runs in a separate JVM (`vdoc __convert-worker`) with an empty
  environment and its own temporary folder as home. The main process stops it at `--max-time` or
  `--max-memory` (resident memory, checked with `ps`). It then parses the worker's `.vdoc` strictly,
  within the format's limits, and writes it out itself, so a compromised worker can't exhaust the
  main process's memory with a hostile file.
  - On macOS the worker runs under `sandbox-exec`. The profile denies network access except for one
    loopback port, file contents in home, temp and external volumes except an allow-list, writes outside
    its folder, and starting any program but `java`. Elsewhere `--no-sandbox` is required.
  - A local page's server listens on a port the main process picked, the only one the sandbox lets
    the worker use.
  - A URL's requests all go to an egress proxy in the main process (the worker's only allowed port). It
    tunnels HTTPS (`CONNECT`) and forwards plain HTTP. It allows the entry origin and public addresses
    and connects to the address it checked, so DNS can't change in between.
- **JavaScript is off by default,** so you get the HTML as served and a warning if it had scripts.
  `--js` runs them, which React, Vue and other SPAs need. Before page scripts run, the clock is frozen
  at 2026-01-01T00:00Z and `Math.random` is seeded, which keeps conversion deterministic. Conversion
  starts once the DOM, fonts and local requests have been quiet for 500ms, or when `--timeout` expires.
  `--timeout` bounds only that wait.
- **The whole page is captured** at the given viewport width. `--height` is the viewport height, which
  decides `vh` units.
- **What becomes what:**
  - Painted elements become `box` nodes. Unequal borders become `line` nodes.
  - Each laid-out line of text becomes a `text` node. This includes CSS `text-transform`, list markers
    and form values or placeholders.
  - A block whose text wraps onto two or more lines becomes a `para` holding those lines, with its
    `text-align`. Only plain text qualifies: an inline box, image, icon or form field in the flow, a float,
    right-to-left text or `white-space: pre`/`nowrap` keeps the lines as separate text nodes.
  - `img`, `svg`, `canvas`, `video`, icon fonts, native controls and CSS background images become 2×
    `image` crops. Photos are stored as JPEG and everything else as PNG (see [Images](FORMAT.md#nodes)).
  - Modern color syntax, such as `oklch()` and `color()`, is converted.
  - Hyperlinks become `on click ID open "URL"` interactions (see [Interactions](FORMAT.md#interactions)):
    - A link is attached to the outermost node it covers. A linked card gets one link on its box, and
      a link inside a paragraph gets one on each of its text runs, so it still works after rewrapping.
    - Links within a local page's site keep their `href` as written, such as `docs/intro.html`. Links
      from a URL, and links to other sites, are stored absolute.
    - `#` and `javascript:` links are dropped.
- **Order.** Nodes stay in reading order. A positioned element moves later only when it overlaps
  something it must paint over.

## Retina / HiDPI screenshots

macOS screenshots are taken at 2 pixels per point, and their PNG header records 144 DPI. `capture` reads
that header and records it in `source`, as in `source 3396x1798 @2x`. Coordinates stay in image pixels, so OCR keeps full
precision.

- `view` draws the page at 1/scale, so it opens at the size it had on screen.
- `render` and `validate` work in image pixels.

If a PNG has no DPI recorded, the scale is 1. Use `--scale 2` to set it yourself.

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
8. **Paragraphs** (`core/Paragraphs.java`). Lines are followed down each column, so a sidebar does not
   interrupt an article. Stacked lines become a `para` when all of the following hold:
   - They share a size and weight, sit at a steady pitch and share a left, right or center edge.
   - They are at least about 20 characters wide.
   - Every line but the last is full: the next line's first word would not have fit on it.
   - Most lines continue a sentence: they start in lower case, or the line before ended in punctuation.

   Stacked labels and menus fail these tests, so they keep their exact lines.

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

