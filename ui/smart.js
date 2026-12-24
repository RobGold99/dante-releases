// Works out things nobody typed in: artists hidden in titles, mixes from the nine circles, and what you have been listening to. All on the phone.
const hash = s => { let h = 2166136261; for (const c of String(s)) h = Math.imul(h ^ c.charCodeAt(0), 16777619); return h >>> 0; };
export const rng = s => { let a = hash(s); return () => { a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; };
const key = s => s.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[’'`.]/g, '').replace(/\s+/g, ' ').trim();

/* ---------- names ---------- */
const JUNK = /^(?:the\s+)?(?:new\s+)?(?:official|lyrics?|lyric|audio|video|hd|hq|4k|8k|1080p|720p|visuali[sz]er|music video|clip officiel|full (?:song|audio|video|hd)|with lyrics|free download|(?:new\s+)?ethiopian\s+(?:music|oldies|song)|new music|high quality|320\s*kbps|128\s*kbps|m\/?v)\b/i;
export const clean = t => {
  let s = t.trim(); if (!/\s/.test(s)) s = s.replace(/_+/g, ' '); s = s.replace(/_-_/g, ' - ').replace(/\s*_\s*/g, ' ').replace(/\.(mp3|m4a|flac|wav|ogg|opus|aac|wma)$/i, '');
  s = s.replace(/^(?:\d{1,3}\s*[.)]\s+|0\d\s+(?:[-–—]\s*)?|\d{1,3}\s+[-–—]\s+)(?=\S)/, '');
  s = s.replace(/\s*[([{]([^()[\]{}]*)[)\]}]/g, (m, x) => JUNK.test(x.trim()) || /\b(official|lyrics?)\b/i.test(x) ? '' : m);
  s = s.split(/\s*(?:\||\/\/)\s*/).filter((x, i) => x && (!i || !JUNK.test(x))).join(' | ');
  s = s.replace(/[\s-–—]+(?:official\s+(?:music\s+)?(?:video|audio)|official\s+lyrics?\s+video|lyrics?\s+video|music\s+video)\s*$/i, '');
  return s.replace(/\s{2,}/g, ' ').trim() || t.trim();
};
const cut = t => { const p = t.split(/\s+[-–—]+\s+/).map(x => x.trim()).filter(Boolean); if (p.length > 1) return p; const q = t.split(/\s*[–—]\s*/).map(x => x.trim()).filter(Boolean); if (q.length === 2) return q; const r = t.split(/\s+[|]\s+/).filter(Boolean); return r.length === 2 ? r : null; };
/* songs without an artist, named "one thing - another thing". Which side is the artist? Names you already have, and names that come back, decide; the rest follow the way most of your files are written */
export const readNames = (rows, unknown, split, order) => {
  const known = new Map(), seen = new Map(), P = []; const form = (m, n) => { const k = key(n), o = m.get(k) || { n: 0, f: {} }; o.n++; o.f[n] = (o.f[n] || 0) + 1; m.set(k, o); };
  for (const r of rows) {
    if (!unknown(r.a)) { split(r.a).forEach(x => form(known, x)); continue; }
    const p = cut(clean(r.t)); if (!p) continue; const L = p[0], R = p.length === 2 ? p[1] : null; const o = { r, p, L, R: R ?? p[p.length - 1] }; if (/^\d+$/.test(o.L) || /^\d+$/.test(o.R) || o.R.length < 2 || o.L.length < 2) continue; P.push(o);
    new Set([key(o.L), key(o.R)]).forEach(k => seen.set(k, (seen.get(k) || 0) + 1));
  }
  const w = x => (known.has(key(x)) ? 6 : split(x).some(y => known.has(key(y))) ? 5 : 0) + Math.min(4, 2 * ((seen.get(key(x)) || 1) - 1)) + (/\b(?:feat|ft)\b\.?|\s[&x]\s/i.test(x) ? .5 : 0); let left = 0, right = 0;
  for (const o of P) { o.s = w(o.L) - w(o.R); if (o.s > 0) left++; if (o.s < 0) right++; }
  const most = left > right && left > 1 ? 1 : -1, out = new Map(), nice = x => { const k = known.get(key(x)); return k ? Object.entries(k.f).sort((a, b) => b[1] - a[1])[0][0] : x; };
  for (const o of P) { const s = order === 'Artist – Song' ? 1 : order === 'Song – Artist' ? -1 : o.s || most, a = s > 0 ? o.L : o.R, t = s > 0 ? o.p.slice(1).join(' - ') : o.p.slice(0, -1).join(' - '); out.set(o.r.id, { t, a: nice(a), sure: !!o.s }); }
  return out;
};

/* ---------- mixes ---------- */
export const HEAT = ['Still', 'Drift', 'Ease', 'Sway', 'Pulse', 'Drive', 'Blaze', 'Fury', 'Inferno'];
const DAY = 864e5, ymd = t => { const d = new Date(t); return d.getFullYear() * 1e4 + (d.getMonth() + 1) * 100 + d.getDate(); };
export const part = h => h < 5 ? 0 : h < 11 ? 1 : h < 17 ? 2 : h < 22 ? 3 : 0;
/* weighted picks without repeats, then the same artist kept apart */
const pick = (L, w, n, r) => L.map(s => [Math.pow(r() || 1e-9, 1 / Math.max(1e-6, w(s))), s]).sort((a, b) => b[0] - a[0]).slice(0, n).map(x => x[1]);
export const apart = L => { const o = L.slice(); for (let i = 1; i < o.length; i++) if (o[i].a === o[i - 1].a) { const j = o.findIndex((s, q) => q > i && s.a !== o[i - 1].a); if (j > 0) { const [x] = o.splice(j, 1); o.splice(i, 0, x); } } return o; };
export const near = (a, b) => (a.v && b.v ? .42 * Math.abs(a.v[0] - b.v[0]) + .4 * Math.abs(a.v[1] - b.v[1]) + .18 * Math.abs(a.v[2] - b.v[2]) : .5) - (a.a === b.a && a.a !== 'Unknown artist' ? .1 : 0) - (a.g && a.g === b.g ? .08 : 0);

export const buildMixes = (D, now, bump = {}) => {
  const L = D.L, h = new Date(now).getHours(), pt = part(h), day = ymd(now - 4 * 36e5), R = k => rng(day + k + (bump[k] || 0)), N = Math.min(25, Math.max(8, Math.round(L.length / 3))), out = [];
  if (L.length < 12) return out;
  const cnt = s => (D.plays[s.k] || [0])[0], last = s => (D.plays[s.k] || [0, 0])[1] || 0, love = s => 1 + Math.log2(1 + cnt(s)) + (D.likes.has(s.k) ? 1.6 : 0), rest = s => { const d = (now - last(s)) / DAY; return !last(s) ? 1 : d < .5 ? .15 : d < 2 ? .5 : 1; }, C = L.filter(s => s.circle), hot = C.length >= Math.max(12, L.length * .5), add = (k, t, s, ids, sub) => { if (ids.length >= 6) out.push({ k, t, s, ids: ids.map(x => x.k || x), sub }); };
  const plays = L.filter(s => cnt(s)).length;
  if (hot) {
    const W = Array(10).fill(0); let n = 0; for (const e of D.log) { const x = new Date(e.t); if (part(x.getHours()) !== pt || now - e.t > 60 * DAY) continue; const s = D.S.get(e.k); if (s && s.circle) { W[s.circle] += e.s; n++; } }
    const own = n >= 10, base = [[0, 5, 5, 4, 2, 1, .4, .1, 0, 0], [0, 1, 2, 4, 5, 4, 2, 1, .4, .1], [0, .3, 1, 2, 3, 4, 5, 4, 2, 1], [0, 1, 2, 3, 4, 4, 3, 3, 1, 1]][pt], sum = W.reduce((a, b) => a + b, 0) || 1, wt = i => own ? W[i] / sum + .5 * ((W[i - 1] || 0) + (W[i + 1] || 0)) / sum + .02 : base[i] / 20 + .005, r = R('now' + pt);
    add('now' + pt, ['Late night', 'Morning', 'Afternoon', 'Evening'][pt], own ? 'The heat you like at this hour' : ['Low heat for quiet hours', 'An easy start', 'Keeps you moving', 'Warm and steady'][pt], apart(pick(C, s => wt(s.circle) * love(s) * rest(s), N, r)));
  }
  { const r = R('daily'), fav = pick(L.filter(s => cnt(s) || D.likes.has(s.k)), s => love(s) * rest(s), Math.round(N * .6), r), F = new Set(fav), arts = new Set(fav.map(s => s.a)), more = pick(L.filter(s => !F.has(s)), s => (arts.has(s.a) && s.a !== 'Unknown artist' ? 4 : 1) * (cnt(s) ? 1 : 1.4), N - fav.length, r); add('daily', 'Daily mix', plays > 5 ? 'Favourites and close neighbours' : 'A new handful every day', apart([...fav, ...more].map(s => [r(), s]).sort((a, b) => a[0] - b[0]).map(x => x[1]))); }
  if (hot) for (const [k, t, s, up] of [['burn', 'Slow burn', 'Starts still, ends blazing', 1], ['cool', 'Cool down', 'From high heat to a hush', 0]]) {
    const r = R(k), S = [...C].sort((a, b) => a.h - b.h), n = Math.min(N, 22), got = []; for (let i = 0; i < n; i++) { const a = Math.floor(i * S.length / n), b = Math.max(a + 1, Math.floor((i + 1) * S.length / n)), W = S.slice(a, b), p = got[got.length - 1]; const o = pick(W, s => love(s) * rest(s) * (p && p.a === s.a ? .05 : 1), 1, r)[0]; if (o) got.push(o); } add(k, t, s, up ? got : got.reverse());
  }
  { const r = R('back'), O = L.filter(s => (cnt(s) > 1 || D.likes.has(s.k)) && last(s) && now - last(s) > 30 * DAY); add('back', 'Been a while', 'You loved these, then stopped', apart(pick(O, love, N, r))); }
  { const r = R('new'), O = L.filter(s => !cnt(s)); if (plays >= 10) add('new', 'Never played', 'Waiting on your phone', apart(pick(O, s => 1 + (now - s.c < 60 * DAY ? 2 : 0), N, r))); }
  { const T = new Map(); for (const e of D.log) { if (now - e.t > 45 * DAY) continue; const s = D.S.get(e.k); if (s && s.a !== 'Unknown artist') T.set(s.a, (T.get(s.a) || 0) + e.s); } const top = [...T].sort((a, b) => b[1] - a[1]).slice(0, 3), r = R('deep'); if (top.length) { const a = top[Math.floor(r() * top.length)][0], own = L.filter(s => s.a === a), seed = [...own].sort((x, y) => cnt(y) - cnt(x))[0], F = new Set(own); if (seed) add('deep', a, 'And songs that sit next to them', apart([...pick(own, love, Math.round(N * .5), r), ...L.filter(s => !F.has(s)).map(s => [near(seed, s) + r() * .06, s]).sort((x, y) => x[0] - y[0]).slice(0, Math.round(N * .5)).map(x => x[1])])); } }
  return out;
};
/* a mix that grows out of one song */
export const fromSong = (D, k, n = 25) => { const s = D.S.get(k); if (!s) return []; const r = rng(k + ymd(Date.now())); return [s, ...apart(D.L.filter(x => x !== s).map(x => [near(s, x) + r() * .05, x]).sort((a, b) => a[0] - b[0]).slice(0, n - 1).map(x => x[1]))].map(x => x.k); };

/* ---------- listening ---------- */
export const readLog = t => (t || '').split('\n').map(l => { const [k, e, s, c] = l.split(','); return { k, t: +e * 1000, s: +s, c: +c || 0 }; }).filter(e => e.k && e.t > 0 && e.s > 0);
/* span: week, month, year, all, or {from, to} for a stretch of days */
export const stats = (D, span, now = Date.now()) => {
  const own = span && span.from ? span : null; if (own) now = own.to;
  const d0 = new Date(now); d0.setHours(0, 0, 0, 0); const back = n => { const d = new Date(d0); d.setDate(d.getDate() - n); return d.getTime(); }, mon = n => new Date(d0.getFullYear(), d0.getMonth() - n, 1).getTime(), edge = own ? Array.from({ length: Math.max(1, Math.round((own.to - own.from) / 864e5)) }, (_, i) => { const d = new Date(own.from); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() + i); return d.getTime(); }) : span === 'week' ? Array.from({ length: 7 }, (_, i) => back(6 - i)) : span === 'month' ? Array.from({ length: 30 }, (_, i) => back(29 - i)) : Array.from({ length: 12 }, (_, i) => mon(11 - i));
  const from = span === 'all' ? 0 : edge[0], bars = edge.map(t => ({ t, s: 0 })), Sg = new Map(), Ar = new Map(), heat = Array(9).fill(0), hour = Array(24).fill(0), days = new Set(); let sec = 0, n = 0, before = 0; const prev = from - (now - from);
  for (const e of D.log) {
    if (own && e.t >= own.to) continue; days.add(ymd(e.t)); if (span !== 'all' && e.t >= prev && e.t < from) before += e.s; if (e.t < from) continue; sec += e.s; n += e.c; let i = bars.length - 1; while (i > 0 && bars[i].t > e.t) i--; if (e.t >= bars[0].t) bars[i].s += e.s; hour[new Date(e.t).getHours()] += e.s;
    const s = D.S.get(e.k); if (!s) continue; const o = Sg.get(e.k) || { k: e.k, s: 0, n: 0 }; o.s += e.s; o.n += e.c; Sg.set(e.k, o); if (s.a !== 'Unknown artist') D.splitA(s.a).forEach(a => { const q = Ar.get(a) || { n: a, s: 0, k: e.k, b: 0 }; q.s += e.s; if (o.s > q.b) { q.b = o.s; q.k = e.k; } Ar.set(a, q); }); if (s.circle) heat[s.circle - 1] += e.s;
  }
  let run = 0; for (let i = days.has(ymd(now)) ? 0 : 1; days.has(ymd(back(i) + 432e5)); i++) run++;
  const by = m => [...m.values()].sort((a, b) => b.s - a.s), hs = heat.reduce((a, b) => a + b, 0), hi = heat.indexOf(Math.max(...heat)), hr = hour.indexOf(Math.max(...hour));
  return { sec, n, before, bars, songs: by(Sg), artists: by(Ar), heat: heat.map(x => hs ? x / hs : 0), top: hs ? hi : -1, hour: sec ? hr : -1, run };
};
export const dur = s => { const m = Math.round(s / 60); return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + m % 60 + ' min' : ''); };
