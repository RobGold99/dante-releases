// The moving colour behind each screen. Painted once on a small canvas and stretched, so it costs almost no graphics memory.
const Q = 4, split = (s, by) => { const o = []; let d = 0, c = ''; for (const x of s) { if (x === '(') d++; if (x === ')') d--; if (x === by && !d) { o.push(c.trim()); c = ''; } else c += x; } o.push(c.trim()); return o; };
const clear = (c, all) => c === 'transparent' ? (all.find(x => x.startsWith('rgba')) || 'rgba(0,0,0,0)').replace(/,[^,]*\)$/, ',0)') : c;
export function paint(cv, bg, H) {
  const w = cv.width = 412 / Q, h = cv.height = Math.round(H / Q), g = cv.getContext('2d'); g.clearRect(0, 0, w, h);
  for (const l of split(bg, ',').reverse()) {
    const i = l.indexOf('('), kind = l.slice(0, i), a = split(l.slice(i + 1, -1), ','); let sh = '', G; if (i < 0) { if (/^#|^rgb/.test(l)) { g.fillStyle = l; g.fillRect(0, 0, w, h); } continue; }
    if (!/^(rgba?\(|#|transparent)/.test(a[0])) sh = a.shift(); g.save();
    const S = a.map(x => { const m = /^(rgba?\([^)]*\)|#\w+|transparent)\s*([\d.]+(?:px|%))?$/.exec(x); return [m[1], m[2]]; }), cols = S.map(x => x[0]); let len;
    if (kind === 'radial-gradient') { const m = /([\d.]+)px ([\d.]+)px at (-?[\d.]+)px (-?[\d.]+)px/.exec(sh); g.translate(m[3] / Q, m[4] / Q); g.scale(m[1] / Q, m[2] / Q); G = g.createRadialGradient(0, 0, 0, 0, 0, 1); len = +m[1]; }
    else { const t = (sh ? parseFloat(sh) : 180) * Math.PI / 180, x = Math.sin(t), y = -Math.cos(t); len = Math.abs(412 * x) + Math.abs(H * y); const k = len / Q / 2; G = g.createLinearGradient(w / 2 - x * k, h / 2 - y * k, w / 2 + x * k, h / 2 + y * k); }
    let P = S.map(x => x[1] ? (x[1].endsWith('%') ? parseFloat(x[1]) / 100 : parseFloat(x[1]) / len) : null); if (P[0] === null) P[0] = 0; if (P[P.length - 1] === null) P[P.length - 1] = 1; for (let j = 1; j < P.length; j++) if (P[j] === null) { let k = j; while (P[k] === null) k++; for (let q = j; q < k; q++) P[q] = P[j - 1] + (P[k] - P[j - 1]) * (q - j + 1) / (k - j + 1); }
    let last = 0; S.forEach((x, j) => { last = Math.max(last, Math.min(1, Math.max(0, P[j]))); G.addColorStop(last, clear(x[0], cols)); });
    g.fillStyle = G; if (kind === 'radial-gradient') g.fillRect(-1, -1, 2, 2); else g.fillRect(0, 0, w, h); g.restore();
  }
}
export const Amb = (K, h, DB) => class extends K {
  draw() { const k = this.props.bg + DB.H; if (this.k !== k && this.cv) { this.k = k; if (this.props.bg.startsWith('var(')) this.cv.style.background = this.props.bg, this.cv.width = 1; else this.cv.style.background = '', paint(this.cv, this.props.bg, DB.H); } }
  componentDidMount() { this.draw(); } componentDidUpdate() { this.draw(); }
  shouldComponentUpdate(p) { return p.bg !== this.props.bg || p.style !== this.props.style || this.k !== p.bg + DB.H; }
  render(p) { return h('canvas', { class: 'amb', 'aria-hidden': 'true', ref: e => { this.cv = e; }, style: p.style }); }
};

/* A cover that melts into the page. Artists are printed in one colour: grey first, then light and dark tones of the accent. Painted once, never per frame. */
export const Duo = (K, h, busy) => class extends K {
  key(p) { return [p.src, p.duo, p.bg, p.ac, p.H, p.tt].join(); }
  /* a small, soft version first so the page never slides in empty, the sharp one when nothing moves any more */
  async draw() {
    const p = this.props, k = this.key(p); if (!this.cv || this.k === k) return; this.k = k; const get = async u => { const im = new Image(); im.src = u; try { await im.decode(); } catch (e) { return null; } return this.k === k && this.cv ? im : null; };
    const small = await get(p.src.replace(/s=\d+/, 's=96')); if (small) this.put(small, p, 206); const big = await get(p.src); while (busy()) await new Promise(r => setTimeout(r, 40)); if (big && this.k === k && this.cv) this.put(big, p, Math.min(824, Math.round(412 * Math.min(2, window.devicePixelRatio || 1))));
  }
  put(im, p, W) {
    const cv = this.cv, w = cv.width = W, H = cv.height = Math.round(w * p.H / 412), g = cv.getContext('2d'), s = Math.max(w / im.width, H / im.height), fill = (o, c) => { g.globalCompositeOperation = o; g.fillStyle = c; g.fillRect(0, 0, w, H); }; g.imageSmoothingQuality = 'high';
    g.drawImage(im, (w - im.width * s) / 2, (H - im.height * s) * .4, im.width * s, im.height * s);
    if (p.duo) { fill('saturation', '#777777'); fill('multiply', p.ac); fill('lighten', p.bg); }
    const f = (y0, y1, a, b) => { const q = g.createLinearGradient(0, y0 * H, 0, y1 * H); q.addColorStop(0, p.bg + a); q.addColorStop(1, p.bg + b); return q; }; fill('source-over', f(.42, .98, '00', 'ff')); if (p.tt > .2) { fill('source-over', f(Math.max(.1, p.tt - .2), p.tt + .1, '00', '9c')); } fill('source-over', f(0, .26, '99', '00')); cv.style.opacity = 1;
  }
  componentDidMount() { this.draw(); } componentDidUpdate() { this.draw(); } shouldComponentUpdate(p) { return this.key(p) !== this.key(this.props) || p.style !== this.props.style; }
  render(p) { return h('canvas', { 'aria-hidden': 'true', ref: e => { this.cv = e; }, style: p.style }); }
};
