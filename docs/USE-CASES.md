# Potential use cases

This page explores what VDOC could be used for. It doesn't describe current features. Anything under
"What would need to be built" doesn't exist yet.

## Web crawling and search

A crawler that renders every page through `vdoc convert` sees the web as a person does: the visible
text, how big and bold it is, and where it sits on the page. That is something a plain HTML fetch
can't give.

The idea assumes throughput doesn't matter. Today each conversion starts a fresh JVM and WebKit and
takes a few seconds and a few hundred MB, so a fast fetcher would do the bulk of a crawl. vdoc would
handle the pages that need rendering or matter most.

### What it would give a search engine

- **One format for every source.** HTML pages, JavaScript-only apps (with `--js`), screenshots and
  scanned images all become the same `.vdoc` text, so the indexer reads one format.
- **Ranking based on what's visible.** Every text node carries its size, weight, color and position.
  - Words can be weighted by how prominent they are on screen.
  - Hidden or near-invisible text, such as white-on-white or 1 px keyword stuffing, can be ignored.
  - Pages whose main content sits below ads or banners can be ranked lower.
  - How much of the first screen is real content becomes a measurable signal.
- **Removing boilerplate.** Boxes and positions show where navigation bars, sidebars, footers and fixed
  banners are, so only the main content gets indexed.
- **Links with context.** Each link keeps its anchor text and position. A link inside the article body
  is a stronger signal than the same link in a menu or footer.
- **Spam and cloaking checks.** Compare what the raw HTML contains with what actually renders. Text that
  is in the HTML but never visible, or content that only appears after scripts run, is a strong signal.
- **Searchable page history.** Snapshots are small, plain text and diffable. They can answer "what did
  this page say on date X" or "what changed", based on the visible content rather than the markup.
- **Search by position on the page.** Queries like "pages with *X* as a large heading" or "*X* in the
  main content, not the footer" don't depend on HTML tags that sites often misuse.
- **Result previews.** A preview can be rendered at any width, with the match highlighted where it sits
  on the page, for a fraction of the storage screenshots take.
- **Rendering pages you don't trust.** A crawler loads hostile pages by design. See
  [Security](../README.md#security) in the README for how far `convert` isolates a page and what it
  doesn't do.

### What stands in the way

- **No page metadata.** `<title>`, canonical URLs, robots directives, structured data (schema.org) and
  language tags are lost. A search engine needs all of them.
- **An old rendering engine.** JavaFX's WebKit lags behind current browsers, so some modern sites render
  wrongly, and layout-based ranking is only as good as the render. This can't be fixed in vdoc.
- **Lines, not paragraphs.** Text is stored one rendered line per node, and only plain-text blocks
  become paragraphs. An indexer wants whole sentences and blocks.
- **No page structure.** vdoc has boxes and nesting, but doesn't know whether a box is an article, a
  navigation bar or a comment thread.
- **Live pages vary.** The same URL can convert differently each time, so snapshots have to be compared
  by text content, not byte for byte.
- **No cookies.** Cookie banners and login walls are captured as if they were content.
- **Crawling itself is out of scope.** vdoc doesn't handle robots.txt, rate limiting, deduplication or
  URL scheduling. The crawler around it would.
- **License.** VDOC is AGPL-3.0. If you modify it and run it as part of a network service, check what
  that requires.

### What would need to be built

In order of value:

1. **Page metadata in the format.** Title, canonical URL, language, robots directives and structured
   data, taken from the DOM during `convert`.
2. **Block-level text.** Join lines into blocks and estimate a heading level from the rendered size, so
   an indexer gets sentences with a prominence score.
3. **Region roles.** Mark regions as main content, navigation, footer or ad, guessed from positions and
   boxes that extraction already has.
4. **An index export.** For example, `vdoc index page.vdoc` would print one JSON line per block:
   `{text, box, size, weight, role}`.
5. **A hidden-text report.** List text that is in the DOM but never rendered visibly, as a spam signal.

Items 1 and 2 close the biggest gaps. Item 5 is the most distinctive, because few crawlers can do it
cheaply.
