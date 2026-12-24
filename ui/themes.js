// 0.11.0: themes with colours chosen by hand, and the shapes covers are cut to.
/* bg, card, raised, higher, text, quiet text, accent, on it, container, on it, second container, on it, third, on it */
const N = ['bg', 'sf', 's2', 's3', 'tx', 'mu', 'ac', 'on', 'pc', 'op', 'sc', 'os', 'tc', 'ot'];
const T = (L, seed, s) => ({ L, seed, ...Object.fromEntries(s.split(' ').map((c, i) => [N[i], '#' + c])) });
export const THEMES = {
  /* no tint at all, on any page: only the covers bring colour */
  plain: { ...T(true, '#808080', 'ffffff f2f2f4 e6e6e9 d6d6da 161618 54545b 1b1b1e ffffff dfdfe3 161618 e6e6e9 222226 dcfd35 202600'), plain: 1 },
  plaindark: { ...T(false, '#808080', '121214 1e1e21 2a2a2e 3b3b40 f5f5f7 b5b5bc f5f5f7 17171a 36363b ffffff 2f2f34 f0f0f3 dcfd35 202600'), plain: 1 },
  material: T(false, '#8fae3c', '12160a 1e2412 2b331a 3b4524 f1f5e2 bbc4a2 d3f06b 202a00 46550f eefbc0 353f23 e4edc9 ffc98a 3a1f00'),
  inferno: T(false, '#ff5a2a', '1f0b08 32130e 451c15 5a271e ffede8 e6b8ad ff9270 3b0a00 8a2a12 ffe9e2 5c241a ffdcd2 ffd45e 3a2600'),
  purgatorio: T(false, '#2fb4c8', '04201f 0b302e 12413e 1b5450 e3f8f5 a3cfca 6febdb 00312c 0b5f59 d2fff8 184b47 cdefeb ffb3c7 4a0a20'),
  paradiso: T(true, '#2f6df0', 'e3efff f8fbff d1e4fd b9d5fb 0d1b33 435472 1f5fe0 ffffff bfd8ff 0b2a66 d6e4fa 1b2f55 ffcb45 3a2800'),
  lilac: T(true, '#6750a4', 'e4e0f8 f7f4fe d9d2f5 c6bceb 1e1733 544b70 6750a4 ffffff d0c2fb 2b1264 dcd4f7 322a52 ffa899 4a120a'),
  slate: T(false, '#7f9bb0', '3b5060 2d3f4d 485f70 587184 ffffff d8e3ec f3c3be 4a1613 5e4b78 f8eeff 4c6475 f5f9fc f6dca8 3b2800'),
  cobalt: T(false, '#1b3bd1', '1a38c8 142ca4 2745dc 4562ee ffffff d9e0ff ffaea6 4a0500 3d59f0 ffffff 2341d4 eef1ff d9f56b 223000'),
  pop: T(true, '#4b3bf0', 'f1f0f6 ffffff e4e2f8 d1cef2 16123a 534f6c 4b3bf0 ffffff d3fa72 1f2a00 e0ddfd 241a86 ff7dbb 40001f')
};
/* five friendly colours for tiles and badges: butter, lilac, coral, lime, sky. Each leans a little towards the song's own colour */
export const CANDY = [[.875, .125, 92], [.835, .085, 300], [.775, .125, 27], [.88, .165, 124], [.85, .075, 236]];
export const lean = (h, seed, c) => { if (c < .035) return h; const d = ((seed - h + 540) % 360) - 180; return h + Math.sign(d) * Math.min(14, Math.abs(d) * .14); };

/* shapes as ninety points each, so any one can turn into any other */
const P = 90, cache = new Map();
const poly = (f, turn = 0) => { const L = []; let m = 0; for (let i = 0; i < P; i++) { const t = i / P * 2 * Math.PI, r = f(t - turn), x = Math.sin(t) * r, y = -Math.cos(t) * r; L.push([x, y]); m = Math.max(m, Math.abs(x), Math.abs(y)); } return 'polygon(' + L.map(p => p.map(v => (50 + v / m * 50).toFixed(1) + '%').join(' ')).join(',') + ')'; };
const wave = (n, a) => t => 1 + a * Math.cos(n * t), squircle = e => t => 1 / (Math.abs(Math.sin(t)) ** e + Math.abs(Math.cos(t)) ** e) ** (1 / e);
/* calm songs get few, soft bends; the hotter a song and the denser its beat, the more and the sharper */
const KIN = [[0, 4.6], [4, .07], [5, .06], [6, .065], [7, .065], [8, .07], [9, .065], [12, .055], [15, .05]];
export const shape = (circle, beat = .5) => { const c = Math.max(1, Math.min(9, circle || 1)) - 1, b = Math.round(beat * 4), id = circle ? c + ':' + b : 'x'; let s = cache.get(id); if (!s) { const [n, a] = KIN[c]; s = poly(!circle || !n ? squircle(4.6 - (circle ? b * .5 : 0)) : wave(n, a * (.8 + b * .14)), n === 4 ? Math.PI / 4 : 0); cache.set(id, s); } return s; };
/* a small overshoot and home again */
const pts = Array.from({ length: 33 }, (_, i) => { const t = i / 32 * 1.05, z = .62, w = 9.4; return i === 32 ? 1 : +(1 - Math.exp(-z * w * t) * (Math.cos(w * Math.sqrt(1 - z * z) * t) + z / Math.sqrt(1 - z * z) * Math.sin(w * Math.sqrt(1 - z * z) * t))).toFixed(4); });
export const SPRING = 'linear(' + pts.join(',') + ')';
export const spring = () => spring.v || (spring.v = typeof CSS !== 'undefined' && CSS.supports('transition-timing-function', 'linear(0,1)') ? SPRING : 'cubic-bezier(.2,.9,.3,1.06)');
