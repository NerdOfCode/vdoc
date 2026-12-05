# Contributing to VDOC

Thanks for your interest. VDOC is small and young, so issues that describe a bad capture or conversion
are just as useful as code. Attach the input image or HTML and the `.vdoc` it produced.

## Setup

- JDK 25. Gradle provisions it through its toolchain if it isn't installed.
- Tesseract 5: `brew install tesseract`. Tests look for it in `/opt/homebrew/lib`.
- A graphical session. JavaFX and WebKit tests need a display.

```sh
./gradlew build                                              # compile + all tests
./gradlew :core:test                                         # one module
./gradlew :core:test --tests 'vdoc.core.VDocCodecTest'       # one class
./gradlew :cli:installDist && cli/build/install/vdoc/bin/vdoc --help
./gradlew :interpreter:interpretFixtures                     # synthetic fixtures + captures → interpreter/build/fixtures/
```

## Things that will trip you up

- **Warnings fail the build.** Compilation uses `-Xlint:all -Werror`.
- **Tests skip instead of failing** when there is no JavaFX display or no Tesseract. A green local run
  may have tested much less than you think, so check the skipped count in the Gradle output. CI fails
  on any skipped test.
- **Tests must not use the internet.** `RemoteConvertTest` uses a local `HttpServer` as a stand-in for
  a remote site.
- **Don't remove `-Dcom.sun.webkit.useHTTP2Loader=false`** from the cli or html JVM arguments. The
  network guard that limits what a converted page can reach only works with WebKit's legacy loader.

## Module layout

Dependencies run `core` ← `interpreter`, `renderer` ← `html` ← `cli`.

| module | contents |
|--------|----------|
| `core` | model records, `.vdoc` parser and writer, `LayoutEngine` (anchor math and reflow), `Reflow`, `Paragraphs`, `ImageDiff` (SSIM/MAE) |
| `interpreter` | screenshot pipeline: OpenCV and Tess4J. Test fixtures: `FixtureGenerator` (synthetic UIs with ground truth) |
| `renderer` | JavaFX scene builder, PNG snapshot, viewer, text selection |
| `html` | HTML conversion: embedded WebKit, loopback file server, network guard, egress proxy, DOM extraction script |
| `cli` | the `vdoc` command; `ConvertWorker` (conversion in a separate, limited JVM) and `Sandbox` (macOS profile) |

[docs/HOW-IT-WORKS.md](docs/HOW-IT-WORKS.md) walks through both pipelines.

## Rules a change must keep

- **Deterministic output.** Converting the same input twice must give byte-identical files. That means
  a fixed statement and attribute order, integers only, LF line endings, and stable IDs and palette
  names. Default-valued attributes are not written.
- **Strict parsing.** Unknown statements or attributes are errors with a `line:col` position. They
  are never ignored. A `.vdoc` is untrusted: anything that allocates in proportion to a value in the
  file (pixels, nodes, depth) needs a bound in `Limits`, checked before the allocation.
- **Text stays text-first.** Every text node is a single line with its string last. Siblings are in
  reading order, and a text node comes after any sibling that overlaps it.
- **Docs move with behavior.** A new attribute touches `Node`, `VDocParser`, `VDocWriter`, `FxScene` and
  [docs/FORMAT.md](docs/FORMAT.md). A new CLI option or behavior change updates the
  [README](README.md), including its Pitfalls section if the change adds or removes one.

## Releasing

Releases are cut by tagging a commit on `main`. Merging alone doesn't release anything.

```sh
git switch main && git pull
git tag -a v0.2.0 -m "v0.2.0"
git push origin v0.2.0
```

[`.github/workflows/release.yml`](.github/workflows/release.yml) then:

1. Runs the full CI job on the tagged commit. Nothing is published unless it passes.
2. Checks that the tag is `vMAJOR.MINOR.PATCH` (optionally `-suffix`) and that it points at a commit on
   `main`.
3. Builds the CLI zip with the tag's version and publishes a GitHub Release. The release notes are
   generated from the pull requests merged since the previous tag. Any `0.x` or `-suffix` version is
   marked as a prerelease.

The zip contains JavaFX native libraries for the runner (Apple Silicon macOS), so it's named
`vdoc-X.Y.Z-macos-aarch64.zip` and runs only there. Local builds without a tag are versioned
`0.1.0-dev`.

## License

VDOC is licensed under [AGPL-3.0](LICENSE). By submitting a contribution, you agree that it is licensed
under the same terms.
