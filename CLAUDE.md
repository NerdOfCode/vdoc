# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

VDOC converts a screenshot (`capture`, via OpenCV + Tesseract) or an HTML page/URL (`convert`, via JavaFX's
embedded WebKit) into a `.vdoc` file, a small line-based text format, and renders it natively in JavaFX
(`view`, `render`, `validate`). No AI model is involved. Docs: `README.md` (overview, usage, pros/cons, Pitfalls), `docs/FORMAT.md`
(format spec), `docs/HOW-IT-WORKS.md` (pipelines), `CONTRIBUTING.md`. Keep them in sync when changing behavior,
CLI options, or the format; a new limitation or footgun goes in the README's Pitfalls.

## Build & test

Requires JDK 25 (Gradle toolchain) and Tesseract 5 (`brew install tesseract`) for OCR tests.

```sh
./gradlew build                                   # compile + all tests
./gradlew :core:test                              # one module
./gradlew :core:test --tests 'vdoc.core.VDocCodecTest'          # one class
./gradlew :core:test --tests 'vdoc.core.VDocCodecTest.someMethod' # one method
./gradlew :cli:installDist && cli/build/install/vdoc/bin/vdoc --help
./gradlew :interpreter:interpretFixtures          # writes synthetic fixtures + captures to interpreter/build/fixtures/
```

- Compilation uses `-Xlint:all -Werror`: any new warning fails the build.
- Tests skip themselves (JUnit `assumeTrue`) when there's no JavaFX display (`FxRuntime.available()`) or
  Tesseract isn't installed, so a "passing" run may have skipped OCR/rendering tests. Check skipped counts.
  CI (`.github/workflows/ci.yml`, macOS runner) fails the build if any test is skipped.
- Tests set `jna.library.path=/opt/homebrew/lib` (Homebrew Tesseract). Tests must not depend on the
  internet: `RemoteConvertTest` uses a local `HttpServer` as a stand-in remote site.
- Untracked `page.vdoc`, `ref.png`, `blogpost.vdoc` in the root are scratch outputs, not fixtures.

## Architecture

Gradle multi-module (`settings.gradle.kts`); dependency direction is `core` ← `interpreter`, `renderer` ←
`html` (needs `renderer` for `FxRuntime`) ← `cli`. JavaFX native artifacts are chosen per host OS/arch in
the root `build.gradle.kts` (`fxPlatform`).

- **core** — the model and format, no heavy deps. `VDocument` (root record) holds `Source`, background,
  a named palette and exactly one root `Node.Box`. `Node` is a sealed interface of records (`Box`, `Para`,
  `Text`, `Line`, `Image`); bounds are absolute, in source-image pixels. `Para` holds only `Text` children. `VDocParser`/`VDocWriter` (facade:
  `VDocCodec`) implement the format. Both producers finish with the same shared post-processing:
  `Anchors.infer(root)` then `Palette.compact(doc)`. `LayoutEngine` does anchor math for reflow on resize,
  plus block-style flow: a para's height at a new width comes from a `Measure` callback (the renderer),
  and siblings below follow the lowest edge above them. `Reflow` (word splitting, greedy line breaks)
  and `Paragraphs` (screenshot paragraph heuristics) are toolkit-free so they can be unit tested.
  `ImageData.encode` is the single encoder for raster crops (PNG, or JPEG for photos); `ImageDiff`
  computes SSIM/MAE for `validate`. `Limits` holds the format's fixed resource limits (file bytes,
  tokens, depth, nodes, coordinates, source and image pixels). The parser enforces them as it reads,
  before allocating, and `VDocument.validate` repeats them, so `VDocCodec.write` never writes a file
  that won't read back. `Log` is the global `--verbose` sink (`Log.debug(area, fmt, …)`).
- **interpreter** — screenshot → `VDocument`. `Interpreter` drives the pipeline: OCR (`TesseractTextDetector`)
  → `TextStyler` → paint text out → `Segmenter` flood fill → `ShapeClassifier` (OpenCV contours) →
  `OutlineAssembler` → raster fallback → containment tree. `docs/HOW-IT-WORKS.md` "How capture works" describes each step.
  `testFixtures/FixtureGenerator` draws synthetic UIs with ground truth, used by interpreter and cli tests.
- **renderer** — `FxScene` builds a JavaFX scene from a document (text font size fit to ink height and
  horizontally scaled to recorded width). A para shows its source lines at source width and its own
  rewrapped `Text` segments at any other width; `PngRenderer`, `Viewer`, `TextSelection`. `FxRuntime` starts the
  toolkit exactly once, in background mode (no Dock icon) unless `startInteractive()` was called first.
- **html** — `HtmlConverter` loads the page in WebView, injects `resources/vdoc/html/shim.js` before page
  scripts (frozen clock, seeded `Math.random` for determinism), waits for settle, then runs `extract.js`,
  which walks the laid-out DOM and returns JSON parsed by the minimal `MiniJson`. `extract.js` also tracks a
  paragraph context per block element; any non-text inline content "spoils" it, so only plain-text
  blocks of 2+ lines become `para` items. Items inside `<a href>` carry the link; `HtmlConverter.Builder` turns it into an
  `Interaction.link` (`on click ID open "URL"`) on the outermost node only. Local pages are served by
  `LocalServer` on 127.0.0.1. Page scripts are off unless `--js`. `NetworkGuard` (a default `ProxySelector`)
  allows only that server's origin for local pages, and the entry origin plus public addresses for URLs; it only
  works because WebKit's legacy loader is forced (`com.sun.webkit.useHTTP2Loader=false`, set in cli and
  html test JVM args — don't remove it). `EgressProxy` is the filtering HTTP proxy a URL worker must use.
- **cli** (convert) — `convert` runs the conversion in a `ConvertWorker`: a child JVM (`vdoc __convert-worker`,
  hidden command) with `--max-time`/`--max-memory` limits, an emptied environment, and on macOS a
  `sandbox-exec` profile from `Sandbox` (network only to one loopback port, no reads in home/temp except
  an allow-list, writes only to its temp folder, exec only `java`). The worker needs
  `-Djava.net.preferIPv4Stack=true` (the profile's `localhost` doesn't match IPv4-mapped IPv6) and its
  working directory inside its own folder. Other OSes need `--no-sandbox`. `SandboxTest` checks the OS
  really enforces the profile.
- **cli** — `Main.run(args, out, err)` dispatches subcommands with the small `Args` parser; returns exit
  codes `0` ok, `1` validation below threshold, `2` usage, `3` I/O/runtime. `MainTest` calls `run` directly.

## Format invariants (see `docs/FORMAT.md`)

- Output must be deterministic: fixed statement/attribute order, integers only, LF, stable IDs and palette
  names; capturing the same input twice is byte-identical. Default-valued attributes are not written.
- Parsing is strict: unknown statements/attributes are errors with `line:col` positions, never ignored.
- Text nodes are single-line with the string last; siblings in reading order (so `grep '"'` reads as a
  transcript). A text node must come after any sibling that overlaps it, so it isn't painted over.
- Adding an attribute means updating `Node`, `VDocParser`, `VDocWriter`, `FxScene`, and the tables in `docs/FORMAT.md`.
  Adding a node kind also touches `Nodes`, `VDocument.validate`, `Main.summary` and the interpreter/html
  emitters (the sealed-interface switches flag most of these at compile time).
