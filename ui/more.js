// 0.9.0: choosing many things at once, journeys, looking back, library health, notes, artist photos, the car's shelf and updates.
import { DB } from './db.js';
import { rng, apart, HEAT } from './smart.js';
import { fold } from './ge.js';
const J = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch (e) { return d; } }, W = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* full: keep it in memory */ } }, DAY = 864e5;
const num = t => { let h = 7; for (const c of t) h = (h * 31 + c.charCodeAt(0)) % 2147483647; return h.toString(16); };
export const SECS = ['songs', 'albums', 'artists', 'playlists', 'folders'];

/* from one circle to another in a given time: heat rises or falls a little with every song, and the last song is picked so the length comes out right */
let JC = null;
export const journey = (D, from, to, min, seed = 0) => {
  if (!JC || JC.L !== D.L || JC.r !== D.ranked) JC = { L: D.L, r: D.ranked, C: D.L.filter(s => s.circle && s.d < 15 * 6e4).sort((a, b) => a.h - b.h) }; const C = JC.C, n = C.length, T = min * 6e4, r = rng('trip' + from + to + min + seed); if (n < 4) return [];
  const avg = C.reduce((x, s) => x + s.d, 0) / n, used = new Set(), out = [], at = c => (c - .5) / 9; let t = 0;
  while (t < T - avg * .35 && used.size < n) {
    const k = Math.min(1, (t + avg / 2) / T), goal = (at(from) + (at(to) - at(from)) * k) * (n - 1), left = T - t; let w = Math.max(4, n * .05), P = []; while (P.length < Math.min(7, n - used.size) && w < n * 2) { P = C.slice(Math.max(0, Math.ceil(goal - w)), Math.floor(goal + w) + 1).filter(s => !used.has(s)); w *= 1.5; }
    const last = out.slice(-3).map(s => s.a), sc = s => { const p = D.plays[s.k] || [0, 0]; return (r() + .25) * (1 + Math.log2(1 + p[0]) * .4 + (D.likes.has(s.k) ? .8 : 0)) * (Date.now() - p[1] < DAY / 2 ? .3 : 1) * (s.a !== 'Unknown artist' && last.includes(s.a) ? .08 : 1) * (left < avg * 1.9 ? Math.exp(-Math.abs(left - s.d) / 25e3) + 1e-6 : 1); };
    const s = P.map(x => [sc(x), x]).sort((a, b) => b[0] - a[0])[0][1]; used.add(s); out.push(s); t += s.d;
  }
  const d = Math.sign(to - from); if (d) out.sort((a, b) => d * (a.h - b.h)); for (let i = 1; i < out.length - 1; i++) if (out[i].a === out[i - 1].a && out[i + 1].a !== out[i].a) [out[i], out[i + 1]] = [out[i + 1], out[i]]; return out.map(s => s.k);
};

Object.assign(DB, {
  /* ---- choosing ---- kind is songs, albums, artists, playlists or folders; all is what "Select all" means on this page */
  sel: null,
  choose(kind, k, all, from) { this.sel = { kind, ids: new Set([k]), all, from, a: k }; this.bump(); },
  mark(k) { const s = this.sel; if (!s) return; s.ids.has(k) ? s.ids.delete(k) : s.ids.add(k); s.a = k; if (!s.ids.size) this.sel = null; this.bump(); },
  /* dragging along the covers takes everything between the first and the last one touched */
  sweep(k) { const s = this.sel; if (!s) return; const L = s.all(), a = L.indexOf(s.a), b = L.indexOf(k); if (a < 0 || b < 0 || s.b === b) return; s.b = b; s.base = s.base || new Set(s.ids); s.ids = new Set(s.base); for (let i = Math.min(a, b); i <= Math.max(a, b); i++) s.ids.add(L[i]); this.bump(); },
  swept() { const s = this.sel; if (s) { s.base = null; s.b = undefined; } },
  selAll() { const s = this.sel, L = s.all(); s.ids = s.ids.size >= L.length ? new Set() : new Set(L); if (!s.ids.size) this.sel = null; this.bump(); },
  unsel() { if (this.sel) { this.sel = null; this.bump(); } },
  /* the songs behind whatever was chosen, in the order they stand on the page */
  selSongs() { const s = this.sel; if (!s) return []; const L = s.all().filter(k => s.ids.has(k)); if (s.kind === 'songs') return L; const T = { albums: 'al:', artists: 'ar:', playlists: 'pl:', folders: 'fo:' }[s.kind]; return [...new Set(L.flatMap(k => k === 'liked' ? [...this.likes].filter(x => this.S.has(x)) : this.coll(T + k).ids))]; },
  /* covers and details for just these songs, whether or not the whole library is being completed */
  fetchFor(ids) { for (const k of ids) { const c = this.cs[this.key(k)]; if (!c || !c.was) delete this.cs[this.key(k)]; } this.fq = [...new Set([...(this.fq || []), ...ids])]; this.fqn = this.fq.length; this.halt = ''; this.fillStart(); },
  erase(ids) { return new Promise(r => { this.delCb = r; this.call('delete', ids.map(Number)); }); },

  /* ---- library sections: order, hidden ones and the one that opens first ---- */
  secs() { const o = this.opt('Library tabs', {}), all = [...(o.o || []).filter(x => SECS.includes(x)), ...SECS.filter(x => !(o.o || []).includes(x))], shown = all.filter(x => !(o.h || []).includes(x)); return { all, shown: shown.length ? shown : ['songs'], hid: o.h || [], first: shown.includes(o.f) ? o.f : shown[0] || 'songs' }; },

  /* ---- looking back ---- */
  loved() { const id = this.L.length + '|' + this.likes.size + '|' + Object.keys(this.plays).length + new Date().getDate(); if (this.lvk === id && this.lvl === this.L) return this.lv; this.lvk = id; this.lvl = this.L; const now = Date.now(); return this.lv = this.L.map(s => ({ s, p: this.plays[s.k] || [0, 0] })).filter(x => (x.p[0] > 1 || this.likes.has(x.s.k)) && now - x.p[1] > 30 * DAY).sort((a, b) => (b.p[0] + (this.likes.has(b.s.k) ? 4 : 0)) - (a.p[0] + (this.likes.has(a.s.k) ? 4 : 0)) || a.p[1] - b.p[1]).map(x => x.s.k); },
  unheard() { const id = this.L.length + '|' + Object.keys(this.plays).length; if (this.uhk === id && this.uhl === this.L) return this.uh; this.uhk = id; this.uhl = this.L; return this.uh = this.newest().filter(s => !(this.plays[s.k] || [0])[0]).map(s => s.k); },
  sleeping() { const id = this.L.length + '|' + new Date().toDateString(); if (this.slk === id && this.sll === this.L) return this.sl; this.slk = id; this.sll = this.L; const now = Date.now(); return this.sl = this.albums.filter(g => g.ids.length > 2 && now - g.c > 60 * DAY).map(g => { let n = 0, l = 0; g.ids.forEach(k => { const p = this.plays[k]; if (p) { n += p[0]; l = Math.max(l, p[1]); } }); return { g, n, l }; }).filter(x => x.n && now - x.l > 45 * DAY).sort((a, b) => b.n - a.n).slice(0, 14).map(x => x.g); },
  /* the same date in an earlier year, or else in an earlier month */
  today1() {
    const id = this.log.length + new Date().toDateString(); if (this.tdk === id) return this.td; this.tdk = id; this.td = null; if (!this.log.length) return null; const n = new Date(), first = Math.min(...this.log.slice(0, 50).map(e => e.t));
    const spots = [...[1, 2, 3, 4, 5].map(y => [new Date(n.getFullYear() - y, n.getMonth(), n.getDate()), y, 'year']), ...[6, 3, 2, 1].map(m => [new Date(n.getFullYear(), n.getMonth() - m, n.getDate()), m, 'month'])].filter(x => x[0].getDate() === n.getDate());
    for (const [d, c, u] of spots) { const a = d.getTime(), b = a + DAY; if (b < first) continue; const m = new Map(); for (const e of this.log) if (e.t >= a && e.t < b && this.S.has(e.k)) m.set(e.k, (m.get(e.k) || 0) + e.s); const L = [...m].filter(x => x[1] > 30).sort((x, y) => y[1] - x[1]); if (L.length < 3) continue; return this.td = { ids: L.map(x => x[0]), sec: L.reduce((x, y) => x + y[1], 0), when: c === 1 ? 'One ' + u + ' ago today' : c + ' ' + u + 's ago today' }; } return null;
  },

  /* ---- a line about a song ---- */
  notes: J('notes', {}),
  noteOf(k) { return this.notes[this.key(k)] || ''; },
  setNote(k, t) { const n = this.key(k); if (!n) return; t = (t || '').trim().slice(0, 300); if (t) this.notes[n] = t; else delete this.notes[n]; W('notes', this.notes); this.bump(); },

  /* ---- covers and words of every song, looked up once ---- */
  idx: new Map(), idxDone: false,
  index(force) { if (!this.L.length || (this.idxOn && !force) || (this.idxDone === this.L.length && !force)) return; this.idxOn = 1; this.idxGen = this.L; this.call('index', { l: this.L.map(s => [s.id, s.m || 0, s.p + '|' + s.n]) }); },
  indexed(d) { for (const k in d) if (k !== 'done') this.idx.set(k, { c: d[k][0], w: d[k][1], f: null }); if (d.done) { this.idxOn = 0; this.idxDone = this.L.length; if (this.idxGen !== this.L) this.index(1); this.hk = null; } this.idxN = this.idx.size; },
  /* songs with these words in their lyrics, and the line they are in */
  inWords(ask, from, n, out, most = 30) { for (const s of this.L.slice(from, from + n)) { const x = this.idx.get(s.k); if (!x || !x.w) continue; if (x.f === null) x.f = fold(x.w); if (!ask.quick(x.f)) continue; const l = x.w.split('\n'), i = l.findIndex(y => ask.quick(fold(y))); out.push({ k: s.k, l: l[i < 0 ? l.findIndex(y => ask.any(fold(y))) : i] || l[0] }); if (out.length >= most) break; } return out; },
  /* what is missing where. Each: key, words for one and many, the songs, and whether the internet can help */
  health() {
    const id = [this.L.length, this.idx.size, this.idxDone, Object.keys(this.fix).length, this.found.length, Object.keys(this.rev).length].join(); if (this.hk === id && this.hl === this.L) return this.hv; this.hk = id; this.hl = this.L; const f = t => this.L.filter(t).map(s => s.k), I = k => this.idx.get(k), M = {}; this.L.forEach(s => { const k = (s.t + '|' + s.a).toLowerCase() + Math.round(s.d / 3000); (M[k] = M[k] || []).push(s.k); });
    return this.hv = [['cover', 'without a cover', 'image', f(s => I(s.k) && !I(s.k).c && !this.rev[s.k]), 1], ['artist', 'without an artist', 'mic', f(s => s.a === 'Unknown artist'), 1], ['album', 'without an album', 'disc', f(s => !s.al), 1], ['year', 'without a year', 'cal', f(s => !+s.y), 1], ['genre', 'without a genre', 'tag', f(s => !s.g || /^(<?unknown>?)$/i.test(s.g)), 1], ['words', 'without lyrics', 'lyrics', f(s => I(s.k) && !I(s.k).w && !(this.lyr[s.k] && this.lyr[s.k].L.length)), 1], ['twice', 'found more than once', 'copy', Object.values(M).filter(g => g.length > 1).flat(), 0], ['low', 'in low quality', 'wave', f(s => !s.loss && s.br > 0 && s.br < 112e3), 0]].map(x => ({ k: x[0], say: x[1], d: x[2], ids: x[3], net: x[4] }));
  },

  /* ---- artist photos ---- */
  who: new Set(), whoNo: J('whono', {}), whoQ: [],
  whoId(n) { return num(n.toLowerCase().normalize('NFC')); },
  photo(n) { const id = this.whoId(n); if (this.who.has(id)) return '/who/' + id + '.jpg'; if (this.net() && this.opt('Artist photos', 1) && n !== 'Unknown artist' && !(this.whoNo[id] > Date.now() - 45 * DAY) && !this.whoQ.includes(n) && this.whoQ.length < 60) { this.whoQ.push(n); if (!this.whoOn) this.whoNext(); } return ''; },
  whoNext() { clearTimeout(this.whoT); const n = this.whoQ[0]; if (!n || !this.net()) { this.whoOn = 0; return; } this.whoOn = 1; this.call('face', { id: this.whoId(n), n }); },
  faced(d) { this.whoQ = this.whoQ.filter(n => this.whoId(n) !== d.id); if (d.ok) this.who.add(d.id); else if (d.why === 'none') { this.whoNo[d.id] = Date.now(); W('whono', this.whoNo); } else { this.whoQ = []; this.whoOn = 0; return; } this.whoT = setTimeout(() => this.whoNext(), 250); },
  face(g, s) { return (this.opt('Artist photos', 1) && this.photo(g.n)) || this.src(g.ids[0], s); },

  /* ---- what the car shows ---- */
  shelve() {
    clearTimeout(this.sht); this.sht = setTimeout(() => {
      if (!this.L.length || this.busy) return this.shelve(); const at = new Map(this.L.map((s, i) => [s.k, i])), I = ids => ids.map(k => at.get(k)).filter(i => i !== undefined), g = (k, n, ids, s) => ({ k, n, s: s ?? this.many(ids), i: I(ids) }), T = window.T || (x => x);
      const t = [{ n: T('For you'), g: [g('likes', T('Liked songs'), [...this.likes].reverse()), ...this.mixes().map(m => g('mx' + m.k, T(m.t), m.ids, T(m.s))), g('new', T('Recently added'), this.newest().slice(0, 100).map(s => s.k)), g('all', T('Songs'), this.L.map(s => s.k))] }, { n: T('Playlists'), g: this.lists.map(l => g('pl' + l.id, l.n, l.ids)) }, { n: T('Albums'), g: this.albums.map(a => g('al' + a.k, a.n, a.ids, a.a)) }, { n: T('Artists'), g: this.guestFree().map(a => g('ar' + a.k, a.n, a.ids)) }].map(x => ({ ...x, g: x.g.filter(y => y.i.length).map(y => ({ ...y, k: y.k.replace(/\|/g, '/') })) })).filter(x => x.g.length);
      const j = JSON.stringify({ x: T('Shuffle'), s: this.pack(this.L.map(s => s.k)), t }), n = j.length + num(j.slice(0, 4000) + j.slice(-4000)); if (n === this.shn) return; this.shn = n; this.call('shelf', j);
    }, 6000);
  },

  /* ---- a newer Dante ---- */
  up: null,
  newer(a, b) { const x = String(a).split('.').map(Number), y = String(b).split('.').map(Number); for (let i = 0; i < 3; i++) if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); return false; },

  /* ---- practise ---- */
  practise(a, b, s) { this.call('loop', { a: Math.round(a), b: Math.round(b), s }); if (a < 0) this.p.loop = null; else this.p.loop = [a, b, s]; this.bump(); },
  HEAT9: HEAT
});
export { apart };
