# VDOC

VDOC turns a **screenshot** or an **HTML page** (a local file or a URL) into a `.vdoc` file: a small,
human-readable text format that describes boxes, lines, text and images with exact pixel positions.
VDOC then renders that file natively in JavaFX. You can open it in a window, export it to PNG, or
score it against the original.

```
screenshot.png ──capture──▶ page.vdoc ──view────▶ interactive window (reflows on resize)
page.html / URL ─convert──▶          ├─render──▶ output.png
                                     └─validate▶ SSIM / MAE score against the original
```

No AI model is involved. Screenshots go through classic computer vision (OpenCV) and OCR (Tesseract).
HTML goes through JavaFX's embedded WebKit. A `.vdoc` never contains or runs HTML, CSS or JavaScript.

> [!IMPORTANT]
> **Status: early (version 0.1.0).**
> - The file format is `vdoc 1`, and it may still change incompatibly before 1.0.
> - VDOC is built and tested only on **macOS on Apple Silicon**. Linux and Windows may work but have
>   never been tested. See [Pitfalls](#pitfalls).
> - [Releases](https://github.com/NerdOfCode/vdoc/releases) have a CLI zip for **Apple Silicon Macs
>   only**. It still needs JDK 25 and Tesseract installed. On anything else, build from source. There are no Maven artifacts.

## Contents

- [What a `.vdoc` looks like](#what-a-vdoc-looks-like)
- [Quick start](#quick-start)
- [Is VDOC right for you?](#is-vdoc-right-for-you)
  - [Strengths](#strengths)
  - [Weaknesses](#weaknesses)
- [Pitfalls](#pitfalls)
  - [Setup and platform](#setup-and-platform)
  - [Capturing screenshots](#capturing-screenshots)
  - [Converting HTML](#converting-html)
  - [Security](#security)
  - [Content and privacy](#content-and-privacy)
  - [The format](#the-format)
- [Usage](#usage)
  - [Viewer](#viewer)
  - [Examples](#examples)
- [Documentation](#documentation)
- [License](#license)

## What a `.vdoc` looks like

This is an excerpt of [`examples/login.vdoc`](examples/login.vdoc), captured from
[`examples/login.png`](examples/login.png):

```
vdoc 1
source 640x420 sha256:ac82…
background #F1F3F4
color c0 #DADCE0

box n0 0,0 640x420 anchor=stretch,stretch fill=c6 {
  box n1 170,40 300x340 anchor=center fill=c1 radius=12 {
    text n2 196,69 82x24 size=26 bold color=c5 "Sign in"
    box n7 195,232 250x42 anchor=stretch fill=c3 radius=8 alt.fill=#0B57D0 {
      text n8 288,246 74x14 anchor=center size=19 bold color=c7 "Continue"
    }
  }
}

on click n7 toggleStyle
```

Each node is one line, braces show nesting, and every piece of text is a quoted string at the end of
its line. That makes `grep '"' page.vdoc` read like a transcript of the page. The full spec is in
[docs/FORMAT.md](docs/FORMAT.md).

## Quick start

You need **JDK 25** and **Tesseract 5**. On an Apple Silicon Mac you can skip the build: download the
zip from [Releases](https://github.com/NerdOfCode/vdoc/releases), unzip it and run `bin/vdoc`.
OpenCV ships inside a Maven dependency, so you don't install it separately.

```sh
brew install tesseract            # Debian/Ubuntu: apt install tesseract-ocr
./gradlew :cli:installDist        # builds cli/build/install/vdoc
alias vdoc="$PWD/cli/build/install/vdoc/bin/vdoc"

vdoc capture examples/login.png -o login.vdoc --view     # screenshot → .vdoc, then open it
vdoc validate login.vdoc examples/login.png              # prints ssim=0.9784 mae=0.0051  PASS
vdoc convert examples/html/index.html -o page.vdoc --js --view   # --js: the example renders with a script
```

`./gradlew build` compiles and runs all tests. See [CONTRIBUTING.md](CONTRIBUTING.md) for development
details.

## Is VDOC right for you?

### Strengths

| | |
|---|---|
| **Text you can read and diff** | Plain text with one node per line. It works with `git diff`, `grep` and code review. Every string is stored losslessly as Unicode. |
| **Deterministic** | The same input and the same JDK give a byte-identical file. That makes outputs safe to commit and compare in CI. |
| **Inert and self-contained** | A `.vdoc` file can't run code or fetch anything. Images are embedded, so a single file is the whole document. |
| **Offline** | `capture` and local `convert` never use the network, and `convert` blocks and reports any request outside its own local file server. Only converting a URL goes online. |
| **No AI** | Results come from explainable, reproducible heuristics. No API key or GPU is needed, and nothing is invented that wasn't in the source. |
| **Measurable** | `validate` scores every reconstruction with SSIM and MAE, so you can see how close it is instead of guessing. |
| **Reflows** | Nodes carry anchors, and paragraphs rewrap when the window is resized. That goes beyond a flat image. |
| **Selectable text and links** | The viewer supports text selection and copying, and hyperlinks from HTML stay clickable. |

### Weaknesses

| | |
|---|---|
| **Approximation, not a replica** | It captures layout, color and text, not fonts, shadows, gradients or transforms. Expect about 0.95 SSIM, not pixel-perfect output. |
| **Static** | Apart from show/hide, style toggles and links, there is no behavior. Forms don't submit and scripts don't survive. |
| **JavaFX-only viewer** | No browser, mobile or other viewer exists yet. To view a `.vdoc`, you need this project. |
| **No semantics** | There are no headings, lists, tables or alt text, just positioned text. It is not an accessibility format. |
| **Heavy toolchain** | It needs JDK 25, Tesseract, native OpenCV, JavaFX and WebKit. It is not a small library to drop in. |
| **Large files for image-heavy pages** | Raster crops are inlined as base64. A long blog page with photos is a few hundred KB, and a busy Retina screenshot can be more. |

**Good fit:** archiving or diffing what a UI looked like, turning screenshots into searchable and
editable text, regression snapshots of web pages that you can read in review, and a lightweight
document format with no scripting, for experiments.

**Poor fit:** faithful archiving of web pages (use WARC or SingleFile), extracting structured data,
accessibility, and anything that has to keep working on Linux or Windows today.

**Potential uses** that VDOC doesn't support yet, such as rendering pages for a web crawler or search
engine, are in [docs/USE-CASES.md](docs/USE-CASES.md).

## Pitfalls

Read this before you rely on VDOC for anything.

### Setup and platform

- **Only macOS on Apple Silicon is tested.** CI runs on `macos-15` and nothing else.
  - On Linux, the code looks for Debian/Ubuntu Tesseract paths, but nobody has tried it.
  - On Windows, the tessdata folder isn't found automatically. Pass `--tessdata DIR`.
- **The Tesseract library path is baked into the launcher** as `/opt/homebrew/lib:/usr/local/lib`. If
  Tesseract is installed somewhere else, `capture` fails to load it. Override the path with
  `JAVA_OPTS="-Djna.library.path=/your/lib" vdoc capture …`, or use `capture --no-ocr`, which keeps
  text as images.
- **Builds are tied to their platform.** The JavaFX native libraries are chosen for the machine that
  runs Gradle, so a build copied from a Mac won't run on Linux.
- **A display is required for `convert`, `view`, `render` and `validate`.** They start JavaFX, which
  has no headless mode here. Over SSH or in a container they fail, and on Linux you need something like
  `xvfb-run`. `capture` alone doesn't need a display (unless you pass `--view`).
- **Tests skip themselves silently** when Tesseract or a display is missing, so a green local run can
  hide that most tests never ran. Check the skipped count. CI fails on any skip.
- **Determinism is per JDK.** PNG/JPEG encoders and font metrics differ between JDK builds, which is
  why CI pins JDK 25. Rendering also depends on the fonts installed on the machine.

### Capturing screenshots

- **Small marks get misread.** A bird icon can come out as the letter "y", and a logo can become a
  filled square.
- **The OCR language is English by default.** Other scripts need their Tesseract language data and
  `--lang` (for example `--lang deu`).
- **Shadows and gradients are flattened** into neighboring fills. Gradient-shaded borders, such as
  native text fields, can lose their side edges.
- **No font family is detected.** Text renders in `--font` (default: the system UI font) and is scaled
  to fit the original width, so it may look condensed or stretched.
- **Paragraph detection is deliberately cautious.** A paragraph it misses keeps its exact lines and
  doesn't rewrap when the window is resized.
- **Reflow is limited.** A paragraph only rewraps when its container's width changes, so a centered,
  fixed-width column stays as it is. Rewrapping is greedy, with no hyphenation, and isn't done for
  right-to-left text.
- **Screenshots without a DPI tag are treated as 1×.** A Retina screenshot that was resaved without its
  PNG metadata opens at double size in `view`. Pass `--scale 2`.

### Converting HTML

- **JavaFX's WebKit is not your browser.** It lags behind current Safari and Chrome, so newer CSS or
  JavaScript features can lay out differently or fail. Save `--reference webkit.png` and look at it,
  or `validate` against it, to see what WebKit actually drew.
- **URL conversion is not deterministic.** The frozen clock and seeded random numbers can't be
  injected ahead of a remote page's scripts, and the live site changes anyway. VDOC warns about this on
  stderr.
- **Very tall pages are cut off** at 20,000 px, with a warning.
- **Local files are converted offline.** A page that loads data from a remote API renders without that
  data. Convert the deployed URL instead.
- **There are no cookies or logins.** You get whatever an anonymous visitor sees, including cookie
  banners and login walls.
- **Scripts don't run unless you pass `--js`.** Without it you get the HTML as served, so a React or
  Vue app converts as its empty shell. VDOC warns when a page had scripts that didn't run.
- **Slow pages are cut short.** A page that never settles is converted as it is when `--timeout` (15 s)
  expires, with a warning. The whole conversion, start to finish, is stopped at `--max-time` (60 s),
  and when it uses more than `--max-memory` (2 GB). Then no file is written.
- **Each conversion starts a fresh JVM.** That adds a second or two, mostly for JavaFX unpacking its
  native libraries into the worker's temporary folder.
- **Lost in conversion:** the page's own fonts, underlines and other text decorations, shadows,
  gradients and transforms (background images are kept as rasters), open shadow DOM and cross-origin
  iframes. Only blocks of plain text become rewrappable paragraphs.
- **RTL reference images look wrong.** JavaFX's WebKit shapes Arabic poorly, so a `--reference` PNG of
  a right-to-left page is garbled, even though the extracted text is correct.

### Security

- **WebKit is old and unhardened.** The page loads in JavaFX's embedded WebKit, which gets security
  fixes on JavaFX's release schedule, not your browser's. So `convert` runs it in a separate worker
  process that it stops at `--max-time` or `--max-memory`, with an empty environment (no tokens or keys
  from your shell).
- **The sandbox is macOS only.** On macOS the worker runs under `sandbox-exec`. It can't read files in
  your home folder, external volumes or temp folders except the JDK, VDOC itself, the page's folder and
  your fonts (file names and sizes stay visible). It can only write to its own temporary folder, can't
  start other programs, and can connect only to its own local file server or, for a URL, to VDOC's
  network filter. On Linux and Windows `convert` refuses to run unless you pass `--no-sandbox`. The
  profile starts from "allow everything" and takes away files, network and programs, because JavaFX
  needs many system services. A WebKit exploit could still talk to those services, so this is a strong
  extra layer, not a guarantee. Treat a hosted converter as handling hostile input anyway.
- **`--js` runs the page's JavaScript.** Scripts are off by default. Only pass `--js` for pages you'd
  trust in an older browser.
- **What a page can reach.** A local file reaches only VDOC's own file server, which serves just the
  page's folder (or `--root`). A URL reaches its own origin and the public internet, but not other
  loopback ports or private, link-local (cloud metadata) or other internal addresses, even after a
  redirect. For a URL, every request goes through a filtering proxy in the main VDOC process, which
  connects to the exact address it checked. With the sandbox, the worker can't get around it.
  With `--no-sandbox` only Java-level filters remain.
- **A `.vdoc` can't run code, but it is still untrusted input.** The format has no scripting. Parsing
  is strict and has fixed limits on file size, nesting, node count and image pixels (see
  [FORMAT.md](docs/FORMAT.md)), so a hostile file is rejected before it can exhaust memory. A
  link in the viewer opens in your system browser, and it can point at any absolute `http(s)`,
  `mailto:` or `file:` URL. Hover first: the viewer shows the URL.

### Content and privacy

- **A `.vdoc` contains everything it was made from.** Text is stored as plain, readable strings, and
  whatever isn't recognized as text or a shape (photos, avatars, text OCR missed) is embedded as image
  data. Sharing a `.vdoc` shares all of it, so crop or redact the screenshot or page before you capture
  or convert it.
- **Links are copied as they are**, including query strings, which can carry tracking IDs or tokens.
- **A capture is an approximation, not a record.** OCR can misread words and numbers, so check the text
  before relying on it anywhere exact wording matters.
- **You need the rights to what you convert.** `convert` and `capture` copy a page's text and images.
  Copyright and a site's terms still apply to that content. VDOC's license covers VDOC, not what you
  make with it.

### The format

- **It may change before 1.0.** Files from older versions can stop parsing, and the parser is strict
  on purpose: an unknown statement or attribute is an error.
- **Files have hard size limits.** A file over 64 MiB, with more than 100,000 nodes, nested deeper than
  256, or whose images add up to more than 134 million pixels is rejected. The same goes for a source
  over 65,536 px on a side. `capture` and `convert` fail rather than write such a file. The limits are
  fixed, not options, so a file that opens on one machine opens on every one.
- **Comments are dropped** when a tool rewrites a file, for example a hand-edited file that you
  capture again.

## Usage

```sh
vdoc capture screenshot.png -o page.vdoc      # [--no-ocr] [--no-images] [--tessdata DIR] [--lang eng] [--scale N]
vdoc convert page.html -o page.vdoc           # [--width 1280] [--height 800] [--js] [--root DIR] [--timeout MS] [--reference PNG]
                                              #   [--max-time 60] [--max-memory 2048] [--no-sandbox]
vdoc convert https://example.com -o page.vdoc # same options except --root; plus [--user-agent UA]
vdoc view page.vdoc                           # [--font FAMILY]
vdoc render page.vdoc -o output.png           # [--width W] [--height H] [--font FAMILY]; with only --width,
                                              #   the height fits the rewrapped content
vdoc validate page.vdoc screenshot.png        # [--min-ssim 0.85] [-o render.png]
```

`vdoc --help` lists every option. Exit codes: `0` ok, `1` validation below threshold, `2` usage error,
`3` I/O or runtime error.

- **`--view`** (`capture` and `convert`) opens the result in the viewer once the file is written.
- **`-v` / `--verbose`** works with every command and can go anywhere on the line. It prints
  timestamped debug lines and stack traces to stderr, and stdout stays the same.
  - `capture` reports OCR passes, rejected words, each recognized line, shape counts and raster
    fallbacks.
  - `convert` reports files served, requests blocked, settle progress and extracted items.

### Viewer

- **Resize** the window and the layout reflows through each node's anchor. Paragraphs rewrap, and
  what's below them moves with them. Tall documents scroll.
- **Select text** by dragging inside a line, or double-click to select the whole line. Shortcut+A
  selects all text, Shortcut+C copies, and Esc clears the selection.
- **Click** nodes with interactions. Links show a hand cursor and their URL on hover. Relative links
  have nothing to resolve against, so they aren't opened.
- **HiDPI:** a Retina capture (`source … @2x`) opens at its on-screen size. `render` and `validate`
  work in image pixels.

### Examples

`examples/` has three synthetic screenshots (`login`, `navbar`, `cards`) and their captures, a real
blog screenshot (`blogpost.png`), and `examples/html/`, a small page with a module script for
`convert`. `examples/login.vdoc` also has hand-written interactions.

## Documentation

- [docs/FORMAT.md](docs/FORMAT.md) is the `.vdoc` format: statements, nodes, paragraphs, anchors,
  interactions, and the rules for determinism and strict parsing.
- [docs/HOW-IT-WORKS.md](docs/HOW-IT-WORKS.md) explains what `convert` turns into what, the screenshot
  pipeline step by step, HiDPI handling, and fixture scores.
- [docs/USE-CASES.md](docs/USE-CASES.md) explores potential uses, starting with web crawling and
  search: what VDOC would add, what stands in the way, and what would need to be built.
- [CONTRIBUTING.md](CONTRIBUTING.md) covers building, testing, the module layout and the rules a
  change must keep.

## License

VDOC is licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).

You may use, modify and redistribute it. If you distribute a modified version, or run one as a network
service (for example a hosted "convert this URL" site), you must make your full source available to
its users under the same license and keep the copyright and license notices.

VDOC is provided as is, without warranty of any kind, to the extent permitted by law. See sections 15
and 16 of the license.

Dependencies: OpenCV and Tess4J are Apache-2.0, JavaFX is GPLv2 with the Classpath Exception, and
slf4j is MIT.
