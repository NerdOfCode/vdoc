// Injected at the top of <head> before any page script runs. Makes scripted pages deterministic and
// lets the converter tell when the page has stopped changing.
(() => {
  const FIXED = Date.UTC(2026, 0, 1);
  const RealDate = Date;
  class FrozenDate extends RealDate {
    constructor(...args) { if (args.length) super(...args); else super(FIXED); }
    static now() { return FIXED; }
  }
  window.Date = FrozenDate;
  let seed = 0x9E3779B9 | 0;
  Math.random = () => { // mulberry32
    seed = (seed + 0x6D2B79F5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const state = window.__vdoc = { last: performance.now() };
  new MutationObserver(() => { state.last = performance.now(); })
    .observe(document, { subtree: true, childList: true, attributes: true, characterData: true });
})();
