// Walks the laid-out DOM and returns JSON describing what is painted, in page (CSS px) coordinates:
// { w, h, bg, items: [ {k:'box'|'para'|'text'|'line'|'raster', p: parentIndex, r: [x,y,w,h], z, ...} ] }.
// Text rectangles are ink bounds (baseline-relative glyph extents), matching screenshot captures.
// A block whose inline content is only text, laid out on two or more lines, becomes a 'para' holding
// those text items, so the lines can rewrap when the document is shown at another width.
// Items painted inside <a href> carry href (resolved) and raw (as written).
(() => {
  const W = document.documentElement.clientWidth || window.innerWidth;
  const H = Math.max(document.documentElement.scrollHeight, document.body ? document.body.scrollHeight : 0, window.innerHeight);
  const sx = window.scrollX, sy = window.scrollY;
  const items = [];
  const ctx = document.createElement('canvas').getContext('2d');
  const SKIP = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'HEAD', 'META', 'LINK', 'TITLE', 'BASE']);
  const REPLACED = new Set(['IMG', 'SVG', 'CANVAS', 'VIDEO', 'IFRAME', 'OBJECT', 'EMBED', 'PROGRESS', 'METER', 'SELECT', 'AUDIO', 'MATH']);
  const TEXT_INPUTS = new Set(['', 'text', 'email', 'password', 'search', 'tel', 'url', 'number', 'date', 'time',
    'datetime-local', 'month', 'week']);
  const BUTTON_INPUTS = new Set(['button', 'submit', 'reset']);
  const ICON_FONT = /icon|awesome|material|symbol|glyph|feather|lucide|remix|bootstrap-icons|ionicons|octicon/i;
  const PUA = /[-]/;

  // ---------------------------------------------------------------- colors

  const lin = v => v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
  function oklab(L, a, b, alpha) {
    const l = Math.pow(L + 0.3963377774 * a + 0.2158037573 * b, 3);
    const m = Math.pow(L - 0.1055613458 * a - 0.0638541728 * b, 3);
    const s = Math.pow(L - 0.0894841775 * a - 1.2914855480 * b, 3);
    const to = v => Math.round(Math.min(1, Math.max(0, lin(v))) * 255);
    return { r: to(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
             g: to(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
             b: to(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s), a: alpha };
  }
  const num = (s, pctScale) => s.endsWith('%') ? parseFloat(s) / 100 * pctScale : parseFloat(s);
  function color(str) {
    if (!str || str === 'transparent' || str === 'none') return null;
    ctx.fillStyle = '#000';
    ctx.fillStyle = str;
    const v = String(ctx.fillStyle);
    let m;
    if (v[0] === '#' && v.length === 7) return { r: parseInt(v.slice(1, 3), 16), g: parseInt(v.slice(3, 5), 16), b: parseInt(v.slice(5, 7), 16), a: 1 };
    const parts = s => s.split(/[\s,\/]+/).filter(Boolean);
    if ((m = /^rgba?\(([^)]*)\)/.exec(v))) {
      const p = parts(m[1]);
      return { r: num(p[0], 255), g: num(p[1], 255), b: num(p[2], 255), a: p.length > 3 ? num(p[3], 1) : 1 };
    }
    for (const src of [v, str]) {
      if ((m = /^color\((?:srgb|display-p3|srgb-linear)\s+([^)]*)\)/.exec(src))) {
        const p = parts(m[1]);
        return { r: num(p[0], 1) * 255, g: num(p[1], 1) * 255, b: num(p[2], 1) * 255, a: p.length > 3 ? num(p[3], 1) : 1 };
      }
      if ((m = /^oklch\(([^)]*)\)/.exec(src))) {
        const p = parts(m[1]);
        const L = num(p[0], 1), C = num(p[1], 0.4), h = parseFloat(p[2]) * Math.PI / 180 || 0;
        return oklab(L, C * Math.cos(h), C * Math.sin(h), p.length > 3 ? num(p[3], 1) : 1);
      }
      if ((m = /^oklab\(([^)]*)\)/.exec(src))) {
        const p = parts(m[1]);
        return oklab(num(p[0], 1), num(p[1], 0.4), num(p[2], 0.4), p.length > 3 ? num(p[3], 1) : 1);
      }
    }
    return null;
  }
  const hex = c => '#' + [c.r, c.g, c.b].map(v => Math.round(Math.min(255, Math.max(0, v))).toString(16).padStart(2, '0')).join('').toUpperCase();
  // composite a translucent color over what is beneath it
  function over(c, opacity, under) {
    const a = Math.max(0, Math.min(1, c.a * opacity));
    return { r: c.r * a + under.r * (1 - a), g: c.g * a + under.g * (1 - a), b: c.b * a + under.b * (1 - a), a: 1 };
  }
  const luma = c => 0.299 * c.r + 0.587 * c.g + 0.114 * c.b;

  // ---------------------------------------------------------------- geometry

  const pageRect = r => [r.left + sx, r.top + sy, r.width, r.height];
  function clipTo(r, c) {
    const x0 = Math.max(r[0], c[0]), y0 = Math.max(r[1], c[1]);
    const x1 = Math.min(r[0] + r[2], c[0] + c[2]), y1 = Math.min(r[1] + r[3], c[1] + c[3]);
    return x1 - x0 >= 0.5 && y1 - y0 >= 0.5 ? [x0, y0, x1 - x0, y1 - y0] : null;
  }
  function zkey(cs, inherited) {
    if (cs.position === 'static') return inherited;
    const z = parseInt(cs.zIndex, 10);
    return isNaN(z) ? Math.max(inherited, 1) : (z < 0 ? -1 : 1 + z);
  }

  // ---------------------------------------------------------------- text

  function font(cs) { return `${cs.fontStyle} ${cs.fontWeight} ${cs.fontSize} ${cs.fontFamily}`; }

  function transform(s, cs) {
    switch (cs.textTransform) {
      case 'uppercase': return s.toUpperCase();
      case 'lowercase': return s.toLowerCase();
      case 'capitalize': return s.replace(/(^|\s)(\S)/g, (m, a, b) => a + b.toUpperCase());
      default: return s;
    }
  }

  function textColor(cs, op, under) {
    const c = color(cs.webkitTextFillColor) || color(cs.color);
    if (!c || c.a === 0) return luma(under) > 128 ? '#000000' : '#FFFFFF'; // e.g. gradient-clipped text
    return hex(over(c, op, under));
  }

  /**
   * Emits one item per painted line, given line fragments {text, rect:[x,y,w,h] content box}. With a
   * paragraph context, the items are recorded as that segment's lines.
   */
  function emitLines(lines, cs, parent, clip, op, under, z, pc) {
    ctx.font = font(cs);
    const size = Math.round(parseFloat(cs.fontSize));
    const bold = (parseInt(cs.fontWeight, 10) || 400) >= 600;
    const col = textColor(cs, op, under);
    for (const line of lines) {
      const text = line.text;
      if (!/\S/.test(text)) continue;
      const r = line.rect;
      const m = ctx.measureText(text);
      let top = r[1], bottom = r[1] + r[3];
      if (m.fontBoundingBoxAscent !== undefined && m.actualBoundingBoxAscent !== undefined) {
        const contentH = m.fontBoundingBoxAscent + m.fontBoundingBoxDescent;
        const baseline = r[1] + (r[3] - contentH) / 2 + m.fontBoundingBoxAscent;
        top = baseline - m.actualBoundingBoxAscent;
        bottom = baseline + m.actualBoundingBoxDescent;
      }
      const ink = clipTo([r[0], top, r[2], Math.max(1, bottom - top)], clip);
      if (!ink) continue;
      items.push({ k: 'text', p: parent, r: ink, z, t: text, size, bold, color: col, cr: r });
      if (pc) segment(pc).lines.push(items.length - 1);
    }
  }

  /** Splits a DOM text node into the lines it was laid out on. */
  function textNodeLines(node, cs) {
    const raw = node.data;
    const ws = cs.whiteSpace;
    const keepSpaces = /^(pre|pre-wrap|break-spaces)$/.test(ws);
    const range = document.createRange();
    const frags = [];
    const word = /\S+/g;
    let m;
    while ((m = word.exec(raw))) {
      range.setStart(node, m.index);
      range.setEnd(node, m.index + m[0].length);
      const rects = Array.from(range.getClientRects()).filter(r => r.width > 0 || r.height > 0);
      if (rects.length === 1) {
        frags.push({ s: m.index, e: m.index + m[0].length, r: pageRect(rects[0]) });
      } else if (rects.length > 1) { // word broken across lines: fall back to characters
        for (let i = m.index; i < m.index + m[0].length; i++) {
          range.setStart(node, i);
          range.setEnd(node, i + 1);
          const cr = range.getClientRects()[0];
          if (cr) frags.push({ s: i, e: i + 1, r: pageRect(cr) });
        }
      }
    }
    const lines = [];
    let cur = null;
    for (const f of frags) {
      // same line = same vertical band; words may run either way (right-to-left scripts, mixed bidi)
      const sameLine = cur && Math.abs(f.r[1] - cur.r[1]) < Math.max(2, cur.r[3] * 0.5);
      if (sameLine) {
        const x0 = Math.min(cur.r[0], f.r[0]), x1 = Math.max(cur.r[0] + cur.r[2], f.r[0] + f.r[2]);
        const y0 = Math.min(cur.r[1], f.r[1]), y1 = Math.max(cur.r[1] + cur.r[3], f.r[1] + f.r[3]);
        cur.r = [x0, y0, x1 - x0, y1 - y0];
        cur.e = f.e;
      } else {
        if (cur) lines.push(cur);
        cur = { s: f.s, e: f.e, r: f.r };
      }
    }
    if (cur) lines.push(cur);
    return lines.map(l => {
      let t = raw.slice(l.s, l.e);
      t = keepSpaces ? t.replace(/\n/g, ' ') : t.replace(/\s+/g, ' ');
      return { text: transform(t, cs), rect: l.r };
    });
  }

  /** Value or placeholder of a form field, placed in its content box. */
  function fieldText(el, cs) {
    const isPlaceholder = !el.value;
    const text = el.value || el.placeholder || '';
    if (!text) return null;
    const r = pageRect(el.getBoundingClientRect());
    const bl = parseFloat(cs.borderLeftWidth) + parseFloat(cs.paddingLeft);
    const br = parseFloat(cs.borderRightWidth) + parseFloat(cs.paddingRight);
    const bt = parseFloat(cs.borderTopWidth) + parseFloat(cs.paddingTop);
    const bb = parseFloat(cs.borderBottomWidth) + parseFloat(cs.paddingBottom);
    const content = [r[0] + bl, r[1] + bt, Math.max(1, r[2] - bl - br), Math.max(1, r[3] - bt - bb)];
    ctx.font = font(cs);
    const lines = (el.tagName === 'TEXTAREA' ? text.split('\n') : [el.type === 'password' && !isPlaceholder ? '•'.repeat(text.length) : text]);
    const m = ctx.measureText('Hg');
    const lineH = (m.fontBoundingBoxAscent + m.fontBoundingBoxDescent) || parseFloat(cs.fontSize) * 1.2;
    const centered = BUTTON_INPUTS.has(el.type) || cs.textAlign === 'center';
    const out = [];
    lines.forEach((t, i) => {
      const w = Math.min(content[2], ctx.measureText(t).width);
      const x = centered ? content[0] + (content[2] - w) / 2 : content[0];
      const y = el.tagName === 'TEXTAREA' ? content[1] + i * lineH : content[1] + (content[3] - lineH) / 2;
      if (y + lineH <= content[1] + content[3] + 1) out.push({ text: t, rect: [x, y, w, lineH] });
    });
    let pcs = cs;
    if (isPlaceholder) {
      const pc = getComputedStyle(el, '::placeholder');
      pcs = { ...Object.fromEntries(['fontStyle', 'fontWeight', 'fontSize', 'fontFamily', 'textTransform'].map(k => [k, cs[k]])),
              color: pc && pc.color && pc.color !== cs.color ? pc.color : 'rgba(117,117,117,1)', webkitTextFillColor: '' };
    }
    return { lines: out, cs: pcs };
  }

  // ---------------------------------------------------------------- paragraphs

  // Each block element is a paragraph context; a block child splits it into segments, since the text
  // before and after it are separate paragraphs. A segment can only rewrap if its inline content is
  // nothing but text: an inline box, image, icon or form field "spoils" it.
  const paras = new Map(); // key -> { ok, pc, lines: [item indexes] }
  let ctxSeq = 0;
  const newCtx = (el, cs) => ({ id: ctxSeq++, seg: 0, el, cs });
  function segment(pc) {
    const key = pc.id + ':' + pc.seg;
    let p = paras.get(key);
    if (!p) {
      const rtl = pc.cs.direction === 'rtl' || !/^horizontal/.test(pc.cs.writingMode || 'horizontal-tb');
      const wraps = !/^(pre|nowrap)$/.test(pc.cs.whiteSpace);
      p = { ok: !rtl && wraps, pc, lines: [] };
      paras.set(key, p);
    }
    return p;
  }
  const spoil = pc => { if (pc) segment(pc).ok = false; };

  function alignOf(cs) {
    switch (cs.textAlign) {
      case 'center': case '-webkit-center': return 'center';
      case 'right': case 'end': case '-webkit-right': return 'right';
      case 'justify': return 'justify';
      default: return 'left';
    }
  }

  /** Wraps each qualifying segment's text items in a para item. */
  function makeParas() {
    for (const p of paras.values()) {
      if (!p.ok || p.lines.length < 2) continue;
      const lines = p.lines.map(i => items[i]);
      const parent = lines[0].p;
      if (lines.some(l => l.p !== parent)) continue;
      // at least two rows of text; compare line boxes, since ink tops vary ("." sits at the baseline)
      let rows = 1;
      for (let i = 1; i < lines.length; i++) {
        const a = lines[i - 1].cr, b = lines[i].cr;
        if (b[1] >= a[1] + a[3] * 0.5) rows++;
      }
      if (rows < 2) continue;
      const el = p.pc.el, cs = p.pc.cs, r = el.getBoundingClientRect();
      const left = r.left + sx + parseFloat(cs.borderLeftWidth) + parseFloat(cs.paddingLeft);
      const right = r.right + sx - parseFloat(cs.borderRightWidth) - parseFloat(cs.paddingRight);
      let x0 = left, x1 = right, y0 = Infinity, y1 = -Infinity;
      for (const l of lines) {
        x0 = Math.min(x0, l.r[0]); x1 = Math.max(x1, l.r[0] + l.r[2]);
        y0 = Math.min(y0, l.r[1]); y1 = Math.max(y1, l.r[1] + l.r[3]);
      }
      const index = items.length;
      const para = { k: 'para', p: parent, r: [x0, y0, x1 - x0, y1 - y0], z: lines[0].z, al: alignOf(cs), ord: p.lines[0] - 0.25 };
      // a paragraph that is all one link (inside a linked card, say) carries the link itself
      if (lines[0].href !== undefined && lines.every(l => l.href === lines[0].href)) { para.href = lines[0].href; para.raw = lines[0].raw; }
      items.push(para);
      for (const l of lines) l.p = index;
    }
  }

  // ---------------------------------------------------------------- walk

  function isIcon(el, cs) {
    const own = (el.textContent || '').trim();
    if (own && own.length <= 3 && (PUA.test(own) || ICON_FONT.test(cs.fontFamily))) return true;
    if (own && ICON_FONT.test(cs.fontFamily) && /^[a-z_]+$/.test(own) && /material|symbol/i.test(cs.fontFamily)) return true; // ligature icons
    if (!own && el.children.length === 0) {
      for (const pseudo of ['::before', '::after']) {
        const ps = getComputedStyle(el, pseudo);
        if (ps && ps.content && ps.content !== 'none' && ps.content !== 'normal' && ps.content !== '""'
            && (ICON_FONT.test(ps.fontFamily) || PUA.test(ps.content))) return true;
      }
    }
    return false;
  }

  function radius(cs, w, h) {
    let rmax = 0;
    for (const k of ['borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomRightRadius', 'borderBottomLeftRadius']) {
      const v = String(cs[k] || '0').split(' ')[0];
      rmax = Math.max(rmax, v.endsWith('%') ? parseFloat(v) / 100 * Math.min(w, h) : parseFloat(v) || 0);
    }
    return Math.min(rmax, Math.min(w, h) / 2);
  }

  /**
   * Walks an element; everything painted inside a link is tagged with it: href is the resolved URL
   * and raw the attribute as written (an inner link wins over an outer one).
   */
  function walk(el, parent, clip, op, under, zin, pctx) {
    const from = items.length;
    walkElement(el, parent, clip, op, under, zin, pctx);
    if ((el.tagName === 'A' || el.tagName === 'a') && el.hasAttribute('href')) {
      const raw = el.getAttribute('href').trim();
      for (let i = from; i < items.length; i++) {
        if (items[i].href === undefined) { items[i].href = el.href; items[i].raw = raw; }
      }
    }
  }

  function walkElement(el, parent, clip, op, under, zin, pctx) {
    const tag = el.tagName.toUpperCase();
    if (SKIP.has(tag)) return;
    const cs = getComputedStyle(el);
    if (cs.display === 'none') return;
    // inline content stays in the surrounding paragraph; anything else starts its own
    const inline = cs.display === 'inline' || cs.display === 'contents';
    const pc = inline ? pctx : newCtx(el, cs);
    // a block child ends the paragraph before it; out-of-flow children don't affect it, and text that
    // wraps around a float or an inline-block can't be rewrapped as plain lines
    const outOfFlow = cs.position === 'absolute' || cs.position === 'fixed';
    const splits = !inline && pctx && !outOfFlow && !cs.display.startsWith('inline') && cs.float === 'none';
    if (!inline && pctx && !outOfFlow && !splits) spoil(pctx);
    if (splits) pctx.seg++;
    const o = op * (parseFloat(cs.opacity) || (cs.opacity === '0' ? 0 : 1));
    if (o < 0.02) return;
    const visible = cs.visibility === 'visible';
    const z = zkey(cs, zin);
    if (cs.position === 'fixed' || cs.position === 'sticky') el.setAttribute('data-vdoc-fixed', '');
    const r = pageRect(el.getBoundingClientRect());
    const c = clipTo(r, clip);
    let me = parent, below = under;

    if (visible && c) {
      const bg = color(cs.backgroundColor);
      const fill = bg && bg.a > 0 ? over(bg, o, under) : null;
      const sides = ['Top', 'Right', 'Bottom', 'Left'].map(s => {
        const w = parseFloat(cs['border' + s + 'Width']) || 0;
        const st = cs['border' + s + 'Style'];
        const col = color(cs['border' + s + 'Color']);
        return w > 0 && st !== 'none' && st !== 'hidden' && col && col.a > 0 ? { w, c: hex(over(col, o, fill || under)) } : null;
      });
      const anyBorder = sides.some(Boolean);
      const uniform = sides.every(s => s && s.w === sides[0].w && s.c === sides[0].c);
      const hasImage = cs.backgroundImage && cs.backgroundImage !== 'none';
      const fillHex = fill ? hex(fill) : null;
      if (anyBorder || hasImage || (fillHex && fillHex !== hex(under))) {
        const box = { k: 'box', p: parent, r: c, z, rad: Math.round(radius(cs, r[2], r[3])) };
        if (fillHex) box.fill = fillHex;
        if (uniform) { box.stroke = sides[0].c; box.sw = Math.max(1, Math.round(sides[0].w)); }
        items.push(box);
        me = items.length - 1;
        if (inline) spoil(pctx);
        if (fill) below = fill;
        if (anyBorder && !uniform) {
          const [t, rt, b, l] = sides;
          const edges = [t && [r[0], r[1], r[2], t.w, t.c], rt && [r[0] + r[2] - rt.w, r[1], rt.w, r[3], rt.c],
                         b && [r[0], r[1] + r[3] - b.w, r[2], b.w, b.c], l && [r[0], r[1], l.w, r[3], l.c]];
          for (const e of edges) {
            if (!e) continue;
            const ec = clipTo(e.slice(0, 4), clip);
            if (ec) items.push({ k: 'line', p: me, r: ec, z, color: e[4] });
          }
        }
        if (hasImage) items.push({ k: 'raster', p: me, r: c, z, src: 'bare' });
      }
    }

    const checkLike = tag === 'INPUT' && !TEXT_INPUTS.has(el.type) && !BUTTON_INPUTS.has(el.type) && el.type !== 'hidden';
    if (REPLACED.has(tag) || checkLike) {
      // a broken or blocked image paints nothing (or a placeholder); don't keep it as a raster
      if (tag === 'IMG' && el.complete && el.naturalWidth === 0) return;
      // a select's label is emitted as text below, so crop it from the text-free snapshot
      if (visible && c) items.push({ k: 'raster', p: me, r: c, z, src: tag === 'SELECT' ? 'bare' : 'ref' });
      spoil(pctx);
      if (tag === 'SELECT' && visible && el.selectedOptions && el.selectedOptions[0]) {
        // keep the chosen option as real text too; it is the content that matters
        const f = { lines: [], cs };
        const t = el.selectedOptions[0].textContent.trim();
        if (t) {
          const bl = parseFloat(cs.borderLeftWidth) + parseFloat(cs.paddingLeft);
          ctx.font = font(cs);
          const mm = ctx.measureText(t);
          const lh = mm.fontBoundingBoxAscent + mm.fontBoundingBoxDescent;
          f.lines.push({ text: t, rect: [r[0] + bl, r[1] + (r[3] - lh) / 2, Math.min(mm.width, r[2] - bl), lh] });
          emitLines(f.lines, cs, me, clip, o, below, z);
        }
      }
      return;
    }
    if (visible && c && isIcon(el, cs)) {
      items.push({ k: 'raster', p: me, r: c, z, src: 'ref' });
      spoil(pctx);
      return;
    }
    if ((tag === 'INPUT' && (TEXT_INPUTS.has(el.type) || BUTTON_INPUTS.has(el.type))) || tag === 'TEXTAREA') {
      spoil(pctx);
      if (visible && c) {
        const f = fieldText(el, cs);
        if (f) emitLines(f.lines, f.cs, me, c, o, below, z);
      }
      return;
    }

    const childClip = /(hidden|clip|scroll|auto)/.test(cs.overflowX + cs.overflowY) ? (c || [r[0], r[1], 0, 0]) : clip;
    const firstChild = items.length;
    for (const n of el.childNodes) {
      if (n.nodeType === Node.TEXT_NODE) {
        if (visible) emitLines(textNodeLines(n, cs), cs, me, childClip, o, below, z, pc);
      } else if (n.nodeType === Node.ELEMENT_NODE) {
        walk(n, me, childClip, o, below, z, pc);
      }
    }
    if (splits) pctx.seg++;
    if (visible && cs.display === 'list-item') listMarker(el, cs, firstChild, me, clip, o, below, z);
  }

  /** ::marker is not in the DOM; recreate it as text left of the item's first line. */
  function listMarker(li, cs, from, parent, clip, op, under, z) {
    const type = cs.listStyleType;
    if (!type || type === 'none' || cs.listStyleImage !== 'none') return;
    const first = items.slice(from).find(i => i.k === 'text');
    if (!first) return;
    let ordinal = 1;
    const list = li.parentElement;
    if (list && list.tagName === 'OL' && list.hasAttribute('start')) ordinal = parseInt(list.getAttribute('start'), 10) || 1;
    for (let s = li.previousElementSibling; s; s = s.previousElementSibling) {
      if (getComputedStyle(s).display === 'list-item') ordinal++;
    }
    if (li.hasAttribute('value')) ordinal = parseInt(li.getAttribute('value'), 10) || ordinal;
    const alpha = n => { let t = ''; while (n > 0) { n--; t = String.fromCharCode(97 + (n % 26)) + t; n = Math.floor(n / 26); } return t; };
    const roman = n => [[1000,'m'],[900,'cm'],[500,'d'],[400,'cd'],[100,'c'],[90,'xc'],[50,'l'],[40,'xl'],[10,'x'],[9,'ix'],[5,'v'],[4,'iv'],[1,'i']]
      .reduce((acc, [v, sym]) => { while (n >= v) { acc += sym; n -= v; } return acc; }, '');
    const marker = {
      disc: '•', circle: '◦', square: '▪', decimal: ordinal + '.', 'decimal-leading-zero': String(ordinal).padStart(2, '0') + '.',
      'lower-alpha': alpha(ordinal) + '.', 'lower-latin': alpha(ordinal) + '.', 'upper-alpha': alpha(ordinal).toUpperCase() + '.',
      'upper-latin': alpha(ordinal).toUpperCase() + '.', 'lower-roman': roman(ordinal) + '.', 'upper-roman': roman(ordinal).toUpperCase() + '.',
    }[type] || '•';
    ctx.font = font(cs);
    const w = ctx.measureText(marker).width, gap = ctx.measureText(' ').width;
    const inside = cs.listStylePosition === 'inside';
    const x = inside ? first.cr[0] : first.cr[0] - w - gap;
    const at = items.length;
    emitLines([{ text: marker, rect: [x, first.cr[1], w, first.cr[3]] }], cs, parent, clip, op, under, z);
    // reading order: the marker comes before the item's content
    for (let i = at; i < items.length; i++) items[i].ord = from - 0.5;
  }

  const rootCs = getComputedStyle(document.documentElement);
  const bodyCs = document.body ? getComputedStyle(document.body) : null;
  const htmlBg = color(rootCs.backgroundColor), bodyBg = bodyCs && color(bodyCs.backgroundColor);
  const white = { r: 255, g: 255, b: 255, a: 1 };
  const page = htmlBg && htmlBg.a > 0 ? over(htmlBg, 1, white) : bodyBg && bodyBg.a > 0 ? over(bodyBg, 1, white) : white;
  walk(document.documentElement, -1, [0, 0, W, H], 1, page, 0, null);
  makeParas();
  for (const i of items) delete i.cr;
  return JSON.stringify({ w: W, h: H, bg: hex(page), items });
})()
