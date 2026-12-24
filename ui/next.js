// 0.11.0: undo for everything, earlier queues, songs that start later or play louder, the mood map, memory lane and parties saved as one file.
import { DB } from './db.js';
const J = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch (e) { return d; } }, W = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* full: keep it in memory */ } }, DAY = 864e5;
const MON = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

Object.assign(DB, {
  /* ---- undo: a picture of how things were, taken just before they change ---- */
  wasQ() { const q = this.p.q.slice(), sh = this.p.shuf; return () => { const j = q.indexOf(this.p.id); if (!q.length) return; if (j < 0) this.order([this.p.id, ...q], 0, sh); else this.order(q, j, sh); }; },
  wasL() { const s = JSON.stringify(this.lists); return () => { this.lists = JSON.parse(s); this.saveLists(); }; },

  /* ---- earlier queues: what was playing before something else was started, and where it stopped ---- */
  qs: J('qs', []),
  putAway() { const p = this.p, q = p.q; if (q.length < 2 || !p.id) return; const id = q.length + ':' + q.slice(0, 40).join(), e = { id, at: Date.now(), q: q.slice(0, 2000), i: Math.min(p.i, 1999), pos: Math.round(this.pos()), party: !!p.party }; this.qs = [e, ...this.qs.filter(x => x.id !== id)].slice(0, 10); clearTimeout(this.qst); this.qst = setTimeout(() => W('qs', this.qs), 300); },
  earlier() { const now = this.p.q.length + ':' + this.p.q.slice(0, 40).join(); return this.qs.filter(x => x.id !== now && x.q.some(k => this.S.has(k))); },
  qName(e) { const L = e.q.map(k => this.S.get(k)).filter(Boolean), a = L[0]; if (!a) return ''; if (e.party) return 'Party'; if (L.length > 1 && a.al && L.every(s => s.ak === a.ak)) return a.al; return a.t; },
  when(t) { const d = Math.floor((new Date().setHours(0, 0, 0, 0) - new Date(t).setHours(0, 0, 0, 0)) / DAY), x = new Date(t), h = String(x.getHours()).padStart(2, '0') + ':' + String(x.getMinutes()).padStart(2, '0'); return d <= 0 ? 'Today, ' + h : d === 1 ? 'Yesterday, ' + h : d < 7 ? d + ' days ago' : x.getDate() + ' ' + MON[x.getMonth()]; },
  back1(e) { const cur = e.q[e.i], L = e.q.filter(k => this.S.has(k)); let i = L.indexOf(cur); const pos = i < 0 ? 0 : e.pos; if (i < 0) i = 0; this.qs = this.qs.filter(x => x !== e); this.start1(L, i, { pos, party: e.party && L.length > 2 }); },
  /* a queue as it was: no mixing again, no "play only this song" */
  start1(ids, i, o = {}) { this.putAway(); const s = this.S.get(ids[i]); Object.assign(this.p, { q: ids, i, id: ids[i], playing: true, moving: false, pos: o.pos || this.t0(ids[i]), dur: s.d, at: performance.now(), shuf: false, party: !!o.party }); this.want(ids[i]); this.call('play', { q: this.pack(ids), i, shuf: false, dj: !!o.party, pos: o.pos || -1 }); this.bump(); },

  /* ---- where a song starts and ends, and how loud it is. The file never changes ---- */
  trims: J('trims', {}), vols: J('vols', {}),
  t0(k) { const t = this.trims[this.key(k)]; return t ? t[0] : 0; },
  setTrim(k, a, b) { const n = this.key(k), s = this.S.get(k); if (!s) return; a = Math.round(a); b = b >= s.d - 200 ? 0 : Math.round(b); const o = { ...this.trims }; if (a < 200 && !b) delete o[n]; else o[n] = [a < 200 ? 0 : a, b]; this.trims = o; W('trims', o); this.tell(); },
  setVol(k, v) { const n = this.key(k), o = { ...this.vols }; if (!n) return; if (!v) delete o[n]; else o[n] = v; this.vols = o; W('vols', o); this.tell(); },
  tell() { clearTimeout(this.tlt); this.tlt = setTimeout(() => { this.qn = ''; this.rename(); }, 90); this.bump(); },
  changed1(k) { const n = this.key(k); return !!(this.trims[n] || this.vols[n]); },

  /* ---- the mood map: calm to wild from left to right, old to new from bottom to top ---- */
  mapped() {
    const L = this.L.filter(s => s.circle), id = this.ranked + '|' + L.length; if (this.mpk === id && this.mpl === this.L) return this.mp; this.mpk = id; this.mpl = this.L; const n = Math.max(1, L.length - 1), dated = L.filter(s => +s.y > 1900).length > L.length * .6, age = s => dated ? (+s.y || 0) * 1e13 + s.c : s.c;
    const X = new Map([...L].sort((a, b) => a.h - b.h).map((s, i) => [s, i / n])), Y = new Map([...L].sort((a, b) => age(a) - age(b)).map((s, i) => [s, i / n]));
    return this.mp = L.map(s => ({ k: s.k, s, x: X.get(s), y: 1 - Y.get(s) }));
  },
  /* the songs along a line drawn on the map, in the order the line passes them. w and h: the size of the map */
  along(line, w, h, most = 40) {
    const M = this.mapped(), P = []; let len = 0; for (let i = 1; i < line.length; i++) len += Math.hypot(line[i][0] - line[i - 1][0], line[i][1] - line[i - 1][1]); if (len < 24 || !M.length) return []; const want = Math.max(5, Math.min(most, Math.round(len / 18))), used = new Set(), step = len / want; let acc = 0, next = step / 2, last = [];
    for (let i = 1; i < line.length; i++) { const a = line[i - 1], b = line[i], d = Math.hypot(b[0] - a[0], b[1] - a[1]); while (d && acc + d >= next) { const t = (next - acc) / d, x = a[0] + (b[0] - a[0]) * t, y = a[1] + (b[1] - a[1]) * t; let g = null, bd = 1e9; for (const m of M) { if (used.has(m.k)) continue; const q = Math.hypot(m.x * w - x, m.y * h - y) + (last.includes(m.s.a) && m.s.a !== 'Unknown artist' ? 26 : 0); if (q < bd) { bd = q; g = m; } } if (g && bd < 70) { used.add(g.k); P.push(g.k); last = [g.s.a, ...last].slice(0, 2); } next += step; } acc += d; }
    return P;
  },

  /* ---- memory lane: the months you have listened through ---- */
  months() {
    if (this.mok === this.log.length && this.mol === this.L) return this.mos; this.mok = this.log.length; this.mol = this.L; const G = new Map();
    for (const e of this.log) { if (!this.S.has(e.k)) continue; const d = new Date(e.t), id = d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0'); let g = G.get(id); if (!g) G.set(id, g = { id, n: MON[d.getMonth()], y: d.getFullYear(), sec: 0, M: new Map() }); g.sec += e.s; g.M.set(e.k, (g.M.get(e.k) || 0) + e.s); }
    return this.mos = [...G.values()].filter(g => g.sec > 60).sort((a, b) => a.id < b.id ? 1 : -1).map(g => ({ id: g.id, n: g.n, y: g.y, sec: g.sec, ids: [...g.M.keys()], top: [...g.M].sort((a, b) => b[1] - a[1]).map(x => x[0]) }));
  },

  /* ---- a party as one file ---- */
  mixd: null,
  mixdown(ids, name) { if (this.mixd && this.mixd.p !== undefined) return; const L = ids.filter(k => this.S.has(k)); if (L.length < 2) return; this.mixd = { p: 0, name, n: L.length }; this.call('mixdown', { name, bars: { Short: 4, Long: 16 }[this.opt('Blend length', 'Normal')] || 8, items: L.map(k => { const t = this.trims[this.key(k)] || [0, 0]; return [+k, t[0], t[1]]; }) }); this.bump(); },
  mixedDown(d) { const m = this.mixd; if (!m) return; if (d.p !== undefined) { m.p = d.p; return; } if (d.why) { this.mixd = null; return d.why === 'stopped' ? 0 : this.flash(d.why === 'space' ? 'Not enough free space for the mix' : 'The mix could not be saved'); } this.mixd = { name: m.name, n: m.n, uri: d.uri, ms: d.ms }; this.flash('Your mix is saved in Music/Dante'); }
});
export { MON };
