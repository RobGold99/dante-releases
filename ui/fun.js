// 0.10.0: party sets from songs whose beats fit, covers drawn here, tastes for games, the song battle and time capsules.
import { DB } from './db.js';
import { rng, HEAT } from './smart.js';
import { cover, LOOKS } from './maker.js';
const J = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch (e) { return d; } }, W = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* full: keep it in memory */ } }, DAY = 864e5;

/* how far two tempos are apart once 70 and 140 count as the same: 0 is equal, .06 is six in a hundred */
export const apart2 = (a, b) => { if (!a || !b) return 9; const r = Math.log2(b / a), d = r - Math.round(r); return Math.abs(Math.pow(2, d) - 1); };
export const WILD = ['Easy', 'Warm', 'Wild'];
/* a set: every song's beat fits the one before, the heat climbs, drops once for air and ends at the top */
export const party = (D, wild, min, seed = 0) => {
  const B = D.beats, P = D.L.filter(s => s.circle && s.d > 9e4 && s.d < 9 * 6e4 && B[s.k] && B[s.k][0] && B[s.k][1] >= .5 && B[s.k][3] >= .5); if (P.length < 4) return []; const r = rng('party' + wild + min + seed), T = min * 6e4, lo = [.12, .3, .5][wild], hi = [.6, .85, 1][wild], used = new Set(), out = []; let t = 0, cur = null;
  const heat = x => lo + (hi - lo) * (x < .55 ? x / .55 : x < .68 ? .55 : .6 + .4 * (x - .68) / .32), last = [];
  while (t < T - 6e4 && used.size < P.length) {
    const goal = heat(Math.min(1, t / T)); let best = null, bs = -1;
    for (const s of P) { if (used.has(s)) continue; const p = D.plays[s.k] || [0, 0], fit = cur ? apart2(B[cur.k][2], B[s.k][0]) : 0, v = Math.exp(-(((s.h - goal) / .16) ** 2)) * (.35 + r()) * (1 + Math.log2(1 + p[0]) * .25 + (D.likes.has(s.k) ? .6 : 0)) * (last.includes(s.a) && s.a !== 'Unknown artist' ? .1 : 1) * (fit < .02 ? 1 : fit < .08 ? .75 : .03 / (1 + fit * 8)); if (v > bs) { bs = v; best = s; } }
    if (!best) break; used.add(best); out.push(best); last.push(best.a); if (last.length > 4) last.shift(); t += best.d - 14e3; cur = best;
  } return out.map(s => s.k);
};

/* ---- the battle: two songs, one tap. The numbers move the way chess ratings do ---- */
const K0 = 1000;
Object.assign(DB, {
  beats: {}, heardAll: false,
  /* tempos are worked out once per song and kept; the songs of the hottest circles first */
  listen() { if (this.lsn) return; const o = this.call('beats') || {}; Object.assign(this.beats, o); const L = this.L.filter(s => !this.beats[s.k] && s.d > 9e4 && s.d < 9 * 6e4); if (!L.length) { this.heardAll = true; return; } this.lsn = 1; this.call('listen', [...L].sort((a, b) => (this.plays[b.k] || [0])[0] - (this.plays[a.k] || [0])[0] || (b.h || 0) - (a.h || 0)).map(s => +s.k)); },
  beaten(d) { const e = d.done; delete d.done; Object.assign(this.beats, d); if (e) { this.lsn = 0; this.heardAll = true; } this.btn = (this.btn || 0) + 1; },
  heardN() { if (this.hnk === this.btn && this.hnl === this.L) return this.hn; this.hnk = this.btn; this.hnl = this.L; const A = this.L.filter(s => s.d > 9e4 && s.d < 9 * 6e4); return this.hn = [A.filter(s => this.beats[s.k]).length, A.length]; },
  bpm(k) { const b = this.beats[k]; if (!b || !b[0] || b[1] < .5) return 0; let v = b[0]; while (v < 80) v *= 2; while (v >= 160) v /= 2; return Math.round(v); },
  playParty(ids) { ids = ids.filter(k => this.S.has(k)); if (!ids.length) return; this.putAway(); Object.assign(this.p, { q: ids, i: 0, id: ids[0], playing: true, moving: false, pos: 0, dur: this.S.get(ids[0]).d, at: performance.now(), shuf: false, party: true }); this.want(ids[0]); this.call('play', { q: this.pack(ids), i: 0, shuf: false, dj: true }); this.bump(); },

  /* ---- a few seconds of a song, while the queue waits ---- */
  taste(k, a, ms, soft = true, again = false) { this.tst = k; this.call('taste', { id: +k, a: Math.max(0, Math.round(a)), ms: Math.round(ms), soft, again }); },
  hush() { this.call('taste', { hush: true }); }, untaste(back = true) { if (this.tst === undefined) return; this.tst = undefined; this.call('taste', back); },

  /* ---- covers drawn in Dante ---- */
  LOOKS, coverOf(k, o) { const s = this.S.get(k), al = s.al && o.album !== 0; return { id: al ? 'al' + s.al.toLowerCase() + (s.aa || s.a) : s.t + s.a, circle: s.circle, wave: this.wave[k], title: al ? s.al : s.t, artist: s.a === 'Unknown artist' ? '' : al ? s.aa || s.a : s.a, F: '"Google Sans Flex"' + ', Roboto, "Noto Sans Ethiopic", sans-serif', ...o }; },
  async jpeg(o, S = 1200) { const c = document.createElement('canvas'); c.width = c.height = S; cover(c.getContext('2d'), S, o); const b = await new Promise(r => c.toBlob(r, 'image/jpeg', .92)); return new Promise(r => { const f = new FileReader(); f.onload = () => r(f.result.split(',')[1]); f.readAsDataURL(b); }); },
  drawn(id, b64) { return new Promise(r => { this.drCb = d => r(d.ok); this.call('drawn', { id, b64 }); }); },
  /* one cover per album, one per loose song; written a handful at a time so the phone stays quick. Answers how many songs got one */
  async makeAll(ids, look, name, step) {
    const G = new Map(); for (const k of ids) { const s = this.S.get(k); if (!s) continue; const g = s.al ? s.ak : k; if (!G.has(g)) G.set(g, []); G.get(g).push(k); } const all = [...G.values()]; let items = [], done = 0, n = 0;
    for (const L of all) { const w = look < 0 ? [...String(L[0])].reduce((a, c) => a * 7 + +c, 0) % 6 : look, tag = 'g' + n++; if (!await this.drawn(tag, await this.jpeg(this.coverOf(L[0], { look: w, n: 0, name, lch: this.lch }), 900))) continue; items.push(...L.map(k => ({ k, set: {}, pic: tag }))); step(n / all.length * .5); await new Promise(r => setTimeout(r, 0)); }
    if (!items.length) return 0; const r = await this.edit(items, 'each', !!this.opt('Write changes to the file', 1), d => step(.5 + d.n / d.of * .5)); return r && r.no ? 0 : items.length;
  },

  /* ---- song battle ---- */
  duel: J('duel', {}),
  rate(k) { return (this.duel[this.key(k)] || [K0, 0])[0]; },
  fought() { return Object.values(this.duel).reduce((n, x) => n + x[1], 0) / 2; },
  /* songs you know: played, liked, or already in the race; everything when that is too few */
  arena() { const id = [this.L.length, this.likes.size, Object.keys(this.plays).length].join(); if (this.ark === id) return this.ar1; this.ark = id; const L = this.L.filter(s => (this.plays[s.k] || [0])[0] > 0 || this.likes.has(s.k) || this.duel[s.p + '|' + s.n]).sort((a, b) => (this.plays[b.k] || [0])[0] + (this.likes.has(b.k) ? 5 : 0) - (this.plays[a.k] || [0])[0] - (this.likes.has(a.k) ? 5 : 0)).slice(0, 200).map(s => s.k); return this.ar1 = L.length >= 12 ? L : this.L.slice(0, 200).map(s => s.k); },
  /* the least tried song against one near its rating */
  pair(not = []) {
    const A = this.arena().filter(k => !not.includes(k)), n = k => (this.duel[this.key(k)] || [0, 0])[1]; if (A.length < 2) return null; const few = Math.min(...A.map(n)), F = A.filter(k => n(k) <= few + 1), a = F[Math.floor(Math.random() * F.length)], t = this.S.get(a), near = A.filter(k => k !== a && this.S.get(k).t !== t.t).map(k => [Math.abs(this.rate(k) - this.rate(a)) + Math.random() * 90 + n(k) * 6, k]).sort((x, y) => x[0] - y[0]); if (!near.length) return null; const b = near[Math.floor(Math.random() * Math.min(4, near.length))][1]; return Math.random() < .5 ? [a, b] : [b, a];
  },
  win(a, b) { const x = this.key(a), y = this.key(b), P = this.duel[x] || [K0, 0], Q = this.duel[y] || [K0, 0], e = 1 / (1 + 10 ** ((Q[0] - P[0]) / 400)), q = n => n < 6 ? 72 : 36, old = [x, this.duel[x], y, this.duel[y]]; this.duel = { ...this.duel, [x]: [Math.round(P[0] + q(P[1]) * (1 - e)), P[1] + 1], [y]: [Math.round(Q[0] - q(Q[1]) * (1 - e)), Q[1] + 1] }; W('duel', this.duel); return () => { const d = { ...this.duel }; for (const [k, v] of [[old[0], old[1]], [old[2], old[3]]]) if (v) d[k] = v; else delete d[k]; this.duel = d; W('duel', d); }; },
  best(n = 50) { const M = new Map(this.L.map(s => [s.p + '|' + s.n, s.k])); return Object.entries(this.duel).filter(x => x[1][1] && M.has(x[0])).sort((a, b) => b[1][0] - a[1][0]).slice(0, n).map(x => M.get(x[0])); },

  /* ---- time capsules: a playlist put away until a day. While it is sealed its songs are not shown anywhere ---- */
  caps: J('caps', []),
  saveCaps() { W('caps', this.caps); this.call('capsules', this.caps.filter(c => !c.open).map(c => ({ id: c.id, n: c.n, at: c.at }))); this.bump(); },
  seal(l, at, note) { this.caps = [{ id: l.id, n: l.n, ids: l.ids.map(k => this.key(k)).filter(Boolean), at, note, made: Date.now() }, ...this.caps]; this.lists = this.lists.filter(x => x.id !== l.id); this.saveLists(); this.saveCaps(); },
  unseal(c) { const M = new Map(this.L.map(s => [s.p + '|' + s.n, s.k])), ids = c.ids.map(x => M.get(x)).filter(Boolean); c.open = Date.now(); if (!this.lists.some(l => l.id === c.id)) this.lists.unshift({ id: c.id, n: c.n, ids, note: c.note }); this.saveLists(); this.saveCaps(); return ids; },
  until(t) { const d = Math.ceil((new Date(t).setHours(0, 0, 0, 0) - new Date().setHours(0, 0, 0, 0)) / DAY); return t <= Date.now() || d <= 0 ? 'Ready to open' : d === 1 ? 'Opens tomorrow' : d < 60 ? 'Opens in ' + d + ' days' : 'Opens in ' + Math.round(d / 30.44) + ' months'; },
  day(t) { const d = new Date(t); return d.getDate() + ' ' + ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'][d.getMonth()] + ' ' + d.getFullYear(); }
});
export { cover, HEAT, DAY };
