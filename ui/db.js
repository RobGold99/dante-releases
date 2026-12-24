// Everything the screens know about the music: library, queue, playlists, colours. Talks to Android through window.Native.
import { due } from './wrapped.js';
import { readNames, buildMixes, fromSong, readLog, part, HEAT } from './smart.js';
const J = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch (e) { return d; } };
const W = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* storage full: keep running from memory */ } };
const uniq = a => [...new Set(a)];
const NOTAG = /^(<unknown>|unknown|unknown artist|unknown album|)$/i;
export const DB = {
  L: [], S: new Map(), albums: [], artists: [], folders: [], genres: [], heat: {}, plays: {}, wave: {}, lyr: {},
  col: J('col5', {}), likes: new Set(J('likes', [])), lists: J('lists', []), store: J('store', {}), ui: J('ui', {}), searches: J('searches', []),
  p: { id: '', i: -1, playing: false, pos: 0, dur: 0, at: 0, shuf: false, rep: 1, q: [], route: 'speaker', routeName: 'Phone speaker', timer: 0 }, dev: {}, perm: false, scanning: false, scanned: J('scanned', 0),
  fix: J('fix', {}), rev: J('rev', {}), log: [], subs: new Set(), on(f) { this.subs.add(f); return () => this.subs.delete(f); },
  /* nothing redraws while a screen is moving */
  rest() { this.busy = 0; if (this.late) { this.late = 0; this.bump(); } },
  bump() { if (this.busy) { this.late = 1; clearTimeout(this.sf); this.sf = setTimeout(() => this.rest(), 1500); return; } if (this.bt) return; this.bt = requestAnimationFrame(() => { this.bt = 0; if (this.cid !== this.p.id) { this.cid = this.p.id; this.cxt = performance.now(); this.ahead(); } this.tint(); this.subs.forEach(f => f()); }); },
  call(m, a) { const r = window.Native.call(m, JSON.stringify(a ?? null)); return r ? JSON.parse(r) : null; },
  opt(n, d) { const v = this.store[n]; return v === undefined ? d : v; },
  async boot() {
    window.dn = (e, d) => this.event(e, d); const oops = t => { if (this.oops === t || !t) return; this.oops = t; this.call('trouble', 'screen: ' + String(t).slice(0, 300)); }; window.addEventListener('error', e => oops((e.message || '') + ' ' + (e.lineno || '') + ':' + (e.colno || ''))); window.addEventListener('unhandledrejection', e => oops(e.reason && (e.reason.stack || e.reason.message || e.reason))); document.addEventListener('visibilitychange', () => { if (document.hidden && this.fl) W('cs', this.cs); }); ['pointerdown', 'pointermove', 'scroll'].forEach(n => window.addEventListener(n, () => { this.hand1 = performance.now(); }, { capture: true, passive: true }));
    if (this.ui.look !== 6) { this.ui = { ...this.ui, look: 6, ...(this.ui.look === 5 ? {} : { gstyle: undefined }) }; if (this.store['Player style'] === 'Card') delete this.store['Player style']; W('ui', this.ui); W('store', this.store); }
    const o = this.call('init') || {}; this.dev = o.dev || {}; this.perm = !!o.perm; this.heat = o.heat || {}; this.plays = o.plays || {}; if (o.state) this.state(o.state);
    if (this.dev.lite) document.documentElement.classList.add('lite'); if (this.dev.noblur) document.documentElement.classList.add('noblur');
    this.fit(); window.addEventListener('resize', () => this.fit()); this.cfg();
    (this.call('faces') || []).forEach(n => this.who.add(n.replace('.jpg', ''))); if (o.lib) this.load(o.lib); if (this.perm) setTimeout(() => this.scan(), 600);
    await Promise.race([document.fonts ? Promise.all(['500', '600', '700'].map(w => document.fonts.load(w + ' 40px ' + '"Google Sans Flex"'))) : 0, new Promise(r => setTimeout(r, 700))]).catch(() => {});
  },
  fit() {
    const r = document.documentElement.style, H = this.H = Math.max(600, innerHeight), k = innerWidth / ((this.dev.w || innerWidth) || 1);
    r.setProperty('--H', H + 'px'); this.st = Math.max(0, Math.round((this.dev.top || 0) * k - 40)); r.setProperty('--st', this.st + 'px'); r.setProperty('--ime', Math.round((this.dev.ime || 0) * k) + 'px'); this.corners();
  },
  corners() { document.documentElement.style.setProperty('--cr', { Square: 0, Soft: 1, Round: 1.9 }[this.opt('Cover corners', 'Soft')]); },
  event(e, d) {
    if (e === 'state') this.state(d);
    if (e === 'lib') { setTimeout(() => this.fillStart(), 3000); this.scanning = false; this.scanned = Date.now(); W('scanned', this.scanned); this.settle(d); const n = this.L.length, had = new Set(this.L.map(s => s.k)); this.load(d); this.fresh = this.L.filter(s => !had.has(s.k)).length; (this.waiting || []).splice(0).forEach(f => f(this.L.length - n)); }
    if (e === 'heat') { Object.assign(this.heat, d); if (!this.ht) this.ht = setTimeout(() => { this.ht = 0; this.rank(); this.bump(); }, 4000); return; }
    if (e === 'plays') this.plays = d;
    if (e === 'log') this.log.push(...readLog(d.l));
    if (e === 'tags' && this.tagCb) this.tagCb(d);
    if (e === 'editing' && this.stepCb) this.stepCb(d);
    if (e === 'edited' && this.editCb) { const f = this.editCb; this.editCb = null; f(d); return; }
    if (e === 'perm') { if (d.quiet && this.perm) return; this.perm = !!d.ok; if (this.permCb) { const f = this.permCb; this.permCb = null; f(this.perm); } if (this.perm) this.scan(); }
    if (e === 'dev') { Object.assign(this.dev, d); this.fit(); if (this.lyw.size) this.lyflush(); }
    if (e === 'changed' && this.opt('Scan for new music', 1)) this.scan();
    if (e === 'wave') this.wave[d.id] = d.w;
    if (e === 'fine') this.finew = d;
    if (e === 'mixdown') this.mixedDown(d);
    if (e === 'lyrics') { this.lyr[d.id] = { ...this.lrc(d.text || '', d.src), by: d.by || '' }; }
    if (e === 'placed') this.placed(d);
    if (e === 'looked') this.looked(d);
    if (e === 'completed') this.completed(d);
    if (e === 'found') this.met(d);
    if (e === 'index') this.indexed(d);
    if (e === 'face') this.faced(d);
    if (e === 'beats') this.beaten(d);
    if (e === 'tasted' && this.tasteCb) this.tasteCb(d);
    if (e === 'scratch' && this.scrCb) this.scrCb(d);
    if (e === 'drawn' && this.drCb) { const f = this.drCb; this.drCb = null; f(d); return; }
    if (e === 'rung' && this.ringCb) this.ringCb(d);
    if (e === 'date' && this.dateCb) { const f = this.dateCb; this.dateCb = null; f(d.t); }
    if (e === 'pen' && d.w === 'like' && this.p.id) this.flash(this.like(this.p.id) ? 'Added to Liked' : 'Removed from Liked');
    if (e === 'getting' && this.upCb) this.upCb(d);
    if (e === 'got' && this.gotCb) { const f = this.gotCb; this.gotCb = null; f(d); }
    if (e === 'proof' && this.proofCb) { const f = this.proofCb; this.proofCb = null; f(d); }
    if (e === 'paired' && this.pairCb) this.pairCb(d);
    if (e === 'deleted' && this.delCb) { const f = this.delCb; this.delCb = null; f(d.ids); }
    if (e === 'shared' && d.t) this.flash(d.t);
    if (e === 'lyfiled') { const f = this.lyCb; this.lyCb = null; if (f) f(d.why); }
    if (e === 'file' && this.fileCb) { const f = this.fileCb; this.fileCb = null; f(d); }
    if (e === 'say' && this.sayer) this.sayer(d.t);
    this.bump();
  },
  /* player state arrives from Android; position is carried forward between updates */
  state(d) { Object.assign(this.p, d, { at: performance.now() }); this.p.id = String(this.p.id || ''); if (d.q) this.p.q = d.q.map(String); if (this.p.id && this.p.id !== this.wid) { this.wid = this.p.id; this.want(this.p.id); if (!this.wave[this.p.id]) this.call('wave', this.p.id); if (this.lyw.size) this.lyflush(); } },
  /* widgets and the notification icon bar follow the song's colours */
  tint() { const k = this.p.id, c = this.col[this.ck(k)]; const th = (this.ui || {}).theme || '', g = th.startsWith('plain'); if ((c || g) && this.pal && this.tk !== k + g) { this.tk = k + g; const z = this.pal(g ? 'plaindark' : 'dark', c ? c[2] : '#808080', 'player'); this.call('tint', [z.bg, z.bg, g]); } },
  pos() { const p = this.p; return Math.max(0, Math.min(p.dur || 1e9, p.pos + (p.moving ? (performance.now() - p.at) * (p.speed || 1) : 0))); },
  scan() { if (!this.perm) return; this.scanning = true; this.call('scan'); this.bump(); },
  rescan() { return new Promise(r => { if (!this.perm) return r(null); (this.waiting = this.waiting || []).push(r); this.scan(); }); },
  async ask() { if (this.perm) return true; return new Promise(r => { this.permCb = r; this.call('perm'); }); },
  load(raw) {
    this.raw = raw; const F = this.fix, ord = this.opt('Names in titles', 'Auto'), away = new Set(this.opt('hiddenSongs', [])), num = t => { let h = 7; for (const c of t) h = (h * 31 + c.charCodeAt(0)) % 2147483647; return h; };
    const rows = raw.map(r => { const f = F[r.p + '|' + r.n]; if (!f) return r; const o = { ...r, ...f }; if (f.al !== undefined && f.al !== r.al) o.ai = num(f.al.toLowerCase()); if (f.tr !== undefined) o.tr = +f.tr || 0; return o; }), N = this.opt('Read the artist from the title', 1) ? readNames(rows, a => NOTAG.test(a || ''), a => this.splitA(a), ord) : new Map(); const min = this.opt('Ignore clips shorter than', 30) * 1000, hide = new Set(this.opt('hidden', []));
    this.allFolders = {}; raw.forEach(r => { const f = r.p || 'Music'; this.allFolders[f] = (this.allFolders[f] || 0) + 1; });
    this.L = rows.filter(r => r.d >= min && !hide.has(r.p || 'Music') && !away.has(r.p + '|' + r.n)).map(r => { const g = N.get(r.id); return g ? { ...r, t: g.t, a: g.a, guess: 1, sure: g.sure } : r; }).map(r => ({ ...r, k: String(r.id), a: NOTAG.test(r.a || '') ? 'Unknown artist' : r.a, al: NOTAG.test(r.al || '') ? '' : r.al, loss: /flac|wav|aiff|alac|ape|wv/i.test(r.f) || (r.f === 'M4A' && r.br > 5e5), dur: this.mmss(r.d) }));
    this.S = new Map(this.L.map(s => [s.k, s])); this.group(); this.rank(); this.shelve();
    if (!this.p.id && this.L.length) this.want(this.newest()[0].k); this.rename();
  },
  /* the notification, lock screen and widgets use the same names as the screens */
  rename() { const q = this.p.q.filter(k => this.S.has(k)); if (!q.length) return; const t = q.map(k => { const s = this.S.get(k); return s.t + s.a + s.al + (this.rev[k] || 0) + (this.changed1(k) ? [this.trims[this.key(k)], this.vols[this.key(k)]] : ''); }).join(); if (t !== this.qn) { this.qn = t; this.call('names', this.pack([...new Set(q)])); } },
  sortKey(t) { return (this.opt('Ignore “The” when sorting', 1) ? t.replace(/^(the|a|an)\s+/i, '') : t).toLowerCase(); },
  splitA(a) { const m = this.opt('Split several artists at', 'Semicolon, slash, “feat.”'); if (m === 'Do not split') return [a]; return a.split(m === 'Semicolon' ? /\s*;\s*/ : /\s*;\s*|\s+\/\s+|\s+(?:feat\.?|ft\.?|featuring)\s+/i).filter(Boolean); },
  group() {
    const by = this.opt('Group albums by', 'Album artist'), A = new Map(), P = new Map(), F = new Map(), G = new Map(), add = (m, k, s, n) => { let g = m.get(k); if (!g) m.set(k, g = { k, n, ids: [] }); g.ids.push(s.k); return g; };
    for (const s of this.L) {
      const who = by === 'Album artist' ? s.aa || s.a : s.a, key = by === 'Folder' ? 'f' + s.p : s.al ? s.al.toLowerCase() + '|' + (by === 'Album artist' && !s.aa ? s.ai : who.toLowerCase()) : 'x' + s.p; s.ak = key;
      add(A, key, s, by === 'Folder' || !s.al ? (s.p || 'Music').split('/').filter(Boolean).pop() : s.al).a = who;
      this.splitA(s.a).forEach(n => add(P, n.toLowerCase(), s, n)); add(F, s.p || 'Music', s, (s.p || 'Music').split('/').filter(Boolean).pop()); if (s.g && !NOTAG.test(s.g)) add(G, s.g.toLowerCase(), s, s.g);
    }
    const T = id => this.S.get(id), z = f => (x, y) => this.sortKey(f(x)).localeCompare(this.sortKey(f(y)));
    this.albums = [...A.values()]; this.albums.forEach(g => { g.ids.sort((x, y) => (T(x).tr || 0) - (T(y).tr || 0) || T(x).t.localeCompare(T(y).t)); g.c = Math.max(...g.ids.map(x => T(x).c)); if (uniq(g.ids.map(x => T(x).a)).length > 1 && !T(g.ids[0]).aa) g.a = 'Various artists'; });
    this.AK = new Map(this.albums.map(g => [g.k, g])); this.albums.sort(z(g => g.n));
    this.artists = [...P.values()].filter(g => g.n !== 'Unknown artist'); this.artists.forEach(g => { g.al = uniq(g.ids.map(x => T(x).ak)).length; });
    this.artists.sort((x, y) => y.ids.length - x.ids.length); this.folders = [...F.values()].sort(z(g => g.n)); this.genres = [...G.values()].sort((x, y) => y.ids.length - x.ids.length);
  },
  guestFree() { return this.opt('Show guest artists', 0) ? this.artists : this.artists.filter(g => g.ids.length > 1 || this.artists.length < 12); },
  /* nine circles: songs ranked by loudness, beat density and brightness, then split into nine equal steps */
  rank() {
    const M = this.L.filter(s => this.heat[s.k] && this.heat[s.k][0] !== undefined), n = M.length, w = [.42, .4, .18]; M.forEach(s => { s.h = 0; s.v = [0, 0, 0]; });
    w.forEach((x, j) => { [...M].sort((a, b) => this.heat[a.k][j] - this.heat[b.k][j]).forEach((s, i) => { const y = i / Math.max(1, n - 1); s.h += x * y; s.v[j] = y; }); });
    M.sort((a, b) => a.h - b.h).forEach((s, i) => { s.circle = Math.min(9, 1 + Math.floor(i * 9 / n)); }); this.ranked = n;
    this.L.forEach(s => { const x = this.heat[s.k]; if (x) { s.sr = x[3]; s.bits = x[4]; s.hi = s.loss && (x[3] > 48000 || x[4] > 16); } });
  },
  quality(q) { return q === 'Lossless' ? s => s.loss : q === 'Hi-Res' ? s => s.hi : () => true; },
  circle(n, q) { const f = this.quality(q); return this.L.filter(s => s.circle === n && f(s)).map(s => s.k); },
  newest() { return this.nw && this.nwl === this.L ? this.nw : (this.nwl = this.L, this.nw = [...this.L].sort((a, b) => b.c - a.c)); },
  /* a collection is an album, artist, folder, genre, playlist or a built-in list, named like "al:key" */
  coll(ref) {
    const [ty, ...r] = String(ref || '').split(':'), k = r.join(':'), sub = ids => this.many(ids), G = { al: [...(this.AK ? this.AK.values() : [])], ar: this.artists, fo: this.folders, ge: this.genres }[ty];
    if (G) { const g = G.find(x => x.k === k); if (g) return { ref, ty, t: g.n, a: ty === 'al' ? g.a : ty === 'ar' ? 'Artist' : ty === 'fo' ? k : 'Genre', ids: g.ids, info: sub(g.ids), num: ty === 'al' }; }
    if (ty === 'mx') { const ids = (k.startsWith('s:') ? this.grown(k.slice(2)) : (this.mixes().find(m => m.k === k) || { ids: [] }).ids).filter(x => this.S.has(x)), m = this.mixes().find(m => m.k === k), s = this.S.get(k.slice(2)); return { ref, ty, t: m ? m.t : s ? s.t + ' mix' : 'Mix', a: 'Mix', ids, info: sub(ids), mix: k }; }
    const list = (t, a, ids) => ({ ref, ty, t, a, ids, info: sub(ids) });
    if (ty === 'he') { const h = this.health().find(x => x.k === k); if (h) return list('Songs ' + h.say, 'Library health', h.ids); }
    if (ty === 'dy') { const d = this.today1(); if (d) return list(d.when, 'On this day', d.ids.filter(x => this.S.has(x))); }
    if (ty === 'mo') { const m = this.months().find(x => x.id === k); if (m) return list((window.T || String)(m.n + ' ' + m.y), 'What you played then', m.ids); }
    if (ty === 'lk') return list(k === 'loved' ? 'Songs you loved' : 'Never played', 'List', k === 'loved' ? this.loved() : this.unheard());
    if (ty === 'pl') { const l = this.lists.find(x => x.id === k); if (l) { const ids = l.ids.filter(x => this.S.has(x)); return { ref, ty, t: l.n, a: 'Playlist', ids, info: sub(ids), pl: l }; } }
    const s = this.S.get(ref); if (s && this.AK.get(s.ak)) return this.coll('al:' + s.ak);
    return { ref, ty: '', t: 'Nothing here', a: '', ids: [], info: '0 songs' };
  },
  many(ids) { const m = Math.round(ids.reduce((x, k) => x + ((this.S.get(k) || {}).d || 0), 0) / 6e4); return ids.length + (ids.length === 1 ? ' song' : ' songs') + ', ' + (m >= 60 ? Math.floor(m / 60) + ' h ' + m % 60 + ' min' : m + ' min'); },
  mmss(ms) { const s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60; return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(s % 60).padStart(2, '0'); },
  src(k, s) { return k && this.S.has(k) ? '/art/' + k + '?s=' + Math.round((s || 192) * Math.min(1, Math.max(.5, (window.devicePixelRatio || 2) / 2.6)) / 16) * 16 + '&c=' + this.plain(k) + (this.rev[k] ? '&v=' + this.rev[k] : '') : '/cover' + (+k || 0) % 3 + '.svg'; },
  /* which logo cover a song without artwork gets: the same one for a whole album, so cover and colours always match */
  plain(k) { const s = this.S.get(k), t = String(s && s.al ? s.ai : k); let n = 0; for (const c of t) n = (n * 31 + c.charCodeAt(0)) % 9973; return n % 3; },
  /* what a screen needs to draw one song */
  a(k) { const s = this.S.get(k); return { k: k || '', src: this.src(k), t: s ? s.al || (s.p || '').split('/').filter(Boolean).pop() || 'Single' : '', a: s ? s.a : '', song: s ? s.t : 'Nothing playing', dur: s ? s.dur : '0:00', fmt: s ? s.f : '' }; },
  av(k) { const x = this.a(k), c = this.colour(k); return [k, x.t, x.a, x.song, c[0], c[1], c[2], c[3], c[4]]; },
  ck(k) { const s = this.S.get(k); return s ? (s.al ? 'a' + s.ai : 's' + k) : ''; },
  BRAND: ['#dcfd35', '#06329e', '#06329e', '#2c5fd8', '#0a1c56'],
  colour(k) { const c = this.col[this.ck(k)]; if (c) { if (k === this.p.id) this.lastc = c; return c; } if (k && this.S.has(k)) this.want(k); return this.lastc || this.BRAND; },
  /* the songs on either side get their colours early, so a swipe never waits for them */
  ahead() { [this.peek(2), this.peek(-1), this.peek(1), this.p.id].forEach(k => k && this.S.has(k) && this.want(k)); },
  want(k) { const c = this.ck(k); if (!c || this.col[c]) return; this.wq = this.wq || new Map(); if (this.wq.has(c)) return; this.wq.set(c, k); if (!this.wb) this.pull(); },
  async pull() { this.wb = 1; while (this.wq.size) { const [c, k] = [...this.wq][this.wq.size - 1]; let v = this.BRAND; try { v = await this.sample(this.src(k)); } catch (e) { /* unreadable cover: brand colours */ } this.col[c] = v; this.wq.delete(c); if (c === this.ck(this.p.id)) this.cn = 1; clearTimeout(this.cw); this.cw = setTimeout(() => W('col5', this.col), 1500); if (!this.cb) this.cb = setTimeout(() => { this.cb = 0; if (this.cn) { this.cn = 0; this.cxt = performance.now(); } this.bump(); }, 120); } this.wb = 0; },
  async sample(src) {
    const im = new Image(); im.src = src.replace(/s=\d+/, 's=96'); await im.decode(); const N = 36, cv = document.createElement('canvas'); cv.width = cv.height = N; const x = cv.getContext('2d', { willReadFrequently: true }); x.drawImage(im, 0, 0, N, N); const D = x.getImageData(0, 0, N, N).data, B = {}; let grey = [0, 0, 0, 0];
    for (let i = 0; i < D.length; i += 4) { const r = D[i], g = D[i + 1], b = D[i + 2], M = Math.max(r, g, b), m = Math.min(r, g, b), d = M - m, l = (M + m) / 510, s = M ? d / M : 0; grey[0] += r; grey[1] += g; grey[2] += b; grey[3]++; if (s < .25 || M < 45) continue; let h = M === r ? ((g - b) / d + 6) % 6 : M === g ? (b - r) / d + 2 : (r - g) / d + 4; const q = Math.floor(h * 3) + (l < .3 ? 'd' : 'l'), o = B[q] = B[q] || [0, 0, 0, 0, Math.floor(h * 3)], w = s * s * (.3 + M / 255); o[0] += r * w; o[1] += g * w; o[2] += b * w; o[3] += w; }
    const hex = o => '#' + [0, 1, 2].map(i => Math.max(0, Math.min(255, Math.round(o[i] / o[3]))).toString(16).padStart(2, '0')).join(''), T = Object.values(B).sort((p, q) => q[3] - p[3]);
    if (!T.length || T[0][3] < 40) { const c = hex(grey), v = [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16)), mul = f => '#' + v.map(y => Math.max(0, Math.min(255, Math.round(y * f + 14))).toString(16).padStart(2, '0')).join(''); return ['#dedad2', '#4d4a44', mul(.95), mul(1.35), mul(.42)]; }
    const c1 = T[0], c2 = T.slice(1).find(o => { const d = Math.abs(o[4] - c1[4]); return Math.min(d, 18 - d) >= 2 && o[3] > c1[3] * .08; }) || T[1] || c1, dk = T.find(o => (o[0] + o[1] + o[2]) / o[3] < 230) || c1;
    const rgb = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16)), H = v => '#' + v.map(y => Math.max(0, Math.min(255, Math.round(y))).toString(16).padStart(2, '0')).join(''), viv = v => { const M = Math.max(...v), m = Math.min(...v); return v.map(y => (y - m * .55) * 255 / Math.max(1, M - m * .55)); }, lum = v => { const l = v.map(y => { y /= 255; return y <= .03928 ? y / 12.92 : ((y + .055) / 1.055) ** 2.4; }); return .2126 * l[0] + .7152 * l[1] + .0722 * l[2]; };
    let acD = viv(rgb(hex(c1))), acL = acD.slice(), n = 0; while (lum(acD) < .34 && n++ < 30) acD = acD.map(y => y + (255 - y) * .1); n = 0; while (lum(acL) > .12 && n++ < 30) acL = acL.map(y => y * .92);
    const deep = rgb(hex(dk)).map(y => y * .55); return [H(acD), H(acL), hex(c1), hex(c2), H(deep)];
  },
  /* playback */
  play(ids, i = 0, shuf) {
    const mode = this.opt('When you tap a song', 'Play it and queue the rest of the list'); ids = ids.filter(k => this.S.has(k)); if (!ids.length) return;
    if (shuf) ids = this.mix(ids), i = 0; else if (mode === 'Play only that song') ids = [ids[i]], i = 0; else if (mode === 'Play it next' && this.p.q.length) return this.next([ids[i]]);
    this.putAway(); Object.assign(this.p, { q: ids, i, id: ids[i], playing: true, moving: false, pos: this.t0(ids[i]), dur: this.S.get(ids[i]).d, at: performance.now(), shuf: !!shuf, party: false }); this.want(ids[i]); this.call('play', { q: this.pack(ids), i, shuf: !!shuf }); this.bump();
  },
  /* party ends as soon as something else is played */
  pack(ids) { return ids.map(k => { const s = this.S.get(k); return [s.id, s.t, s.a, s.al, s.ai, s.d, this.rev[k] || 0, ...(this.changed1(k) ? [...(this.trims[s.p + '|' + s.n] || [0, 0]), this.vols[s.p + '|' + s.n] || 0] : [])]; }); },
  /* smart shuffle keeps the same artist apart and pushes back what was heard lately */
  mix(ids) {
    const a = ids.slice(); for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } if (!this.opt('Smart shuffle', 1)) return a;
    const day = Date.now() - 864e5, late = a.filter(k => (this.plays[k] || [])[1] > day), o = [...a.filter(k => !late.includes(k)), ...late];
    for (let i = 1; i < o.length; i++) if (this.S.get(o[i]).a === this.S.get(o[i - 1]).a) { const j = o.findIndex((k, q) => q > i && q < i + 40 && this.S.get(k).a !== this.S.get(o[i]).a); if (j > 0) [o[i], o[j]] = [o[j], o[i]]; } return o;
  },
  shuffle() { const p = this.p, on = !p.shuf, cur = p.id, rest = p.q.filter((k, i) => i !== p.i); if (!p.q.length) return; if (on) { this.before = p.q.slice(); this.order([cur, ...this.mix(rest)], 0, true); } else { const b = (this.before || []).filter(k => p.q.includes(k)), all = b.length === p.q.length ? b : p.q; this.order(all, all.indexOf(cur), false); } },
  order(q, i, shuf = this.p.shuf) { Object.assign(this.p, { q, i, shuf }); this.call('order', { q: this.pack(q), i, shuf }); this.bump(); },
  toggle() { if (!this.p.id) return this.L.length && this.play(this.L.map(s => s.k), 0, true); this.p.pos = this.pos(); this.p.at = performance.now(); this.p.playing = this.p.moving = !this.p.playing; this.call('toggle', this.p.playing); this.bump(); },
  peek(d) { const p = this.p, n = p.q.length, i = p.i + d; return !n ? '' : i >= 0 && i < n ? p.q[i] : p.rep ? p.q[(i + n) % n] : ''; },
  step(d) { const p = this.p, k = this.peek(d), n = p.q.length; if (!k) return false; Object.assign(p, { i: (p.i + d + n) % n, id: k, pos: this.t0(k), moving: false, at: performance.now(), dur: (this.S.get(k) || {}).d || 0 }); this.want(k); this.call('jump', p.i); this.bump(); return true; },
  restart() { const m = this.opt('Previous button', 'Restarts the song after 3 seconds'); if (m !== 'Always goes to the previous song' && this.pos() - (this.p.from || 0) > 3000) { this.seek(this.p.from || 0); return true; } return false; },
  seek(ms) { const p1 = this.p; ms = Math.max(p1.from || 0, p1.till ? Math.min(ms, p1.till - 400) : ms); this.p.pos = ms; this.p.at = performance.now(); this.call('seek', Math.round(ms)); this.bump(); },
  repeat() { this.p.rep = (this.p.rep + 1) % 3; this.call('repeat', this.p.rep); this.bump(); },
  next(ids) { ids = ids.filter(k => this.S.has(k)); const p = this.p; if (!p.q.length) return this.play(ids); const q = p.q.slice(); q.splice(p.i + 1, 0, ...ids); this.order(q, p.i); },
  add(ids) { ids = ids.filter(k => this.S.has(k)); if (!this.p.q.length) return this.play(ids); this.order([...this.p.q, ...ids], this.p.i); },
  timer(min) { this.p.timer = min ? Date.now() + min * 6e4 : 0; this.call('timer', min); this.bump(); },
  /* mixes stay the same all day, whatever you play, unless you ask for a new one */
  history1() { if (this.logged) return; const r = this.call('log'); this.log = readLog(r && r.l); this.logged = 1; },
  /* the last full month, or what there is so far */
  span1() { const w = due(this); return w && w.n ? w : { from: w ? w.from : Date.now() - 30 * 864e5, to: Date.now() }; },
  mixes() {
    if (!this.logged || !this.L.length) return []; const now = Date.now(), id = new Date(now - 4 * 36e5).toDateString() + part(new Date(now).getHours()), hot = this.ranked >= Math.max(12, this.L.length * .5); let m = this.mx = this.mx || J('mx', null);
    if (!m || m.id !== id || (hot && !m.hot) || (m.all.filter(k => this.S.has(k)).length < m.all.length * .9)) { const same = m && m.id === id ? m.bump : {}, list = buildMixes(this, now, same); m = this.mx = { id, hot, bump: same, list, all: list.flatMap(x => x.ids) }; W('mx', m); }
    return m.list;
  },
  remix(k) { const m = this.mx; if (!m) return; if (k.startsWith('s:')) { this.gr.delete(k.slice(2)); return this.bump(); } m.bump[k] = (m.bump[k] || 0) + 1; const n = buildMixes(this, Date.now(), m.bump).find(x => x.k === k); if (n) m.list = m.list.map(x => x.k === k ? n : x); W('mx', m); this.bump(); },
  grown(k) { this.gr = this.gr || new Map(); if (!this.gr.has(k)) this.gr.set(k, fromSong(this, k)); return this.gr.get(k); },
  /* changing names and covers. Shown at once; the note in "fix" stays only when the file itself could not say it */
  async edit(items, cover, file, step) {
    this.stepCb = step; const r = await new Promise(f => { this.editCb = f; this.call('edit', { items: items.map(x => ({ id: this.S.get(x.k).id, set: x.set, pic: x.pic })), cover: cover || '', file: !!file }); }); this.stepCb = null; if (r.no) return r;
    for (const x of items) { const s = this.S.get(x.k), k = s.p + '|' + s.n; if (Object.keys(x.set).length) this.fix[k] = { ...this.fix[k], ...x.set }; if (cover) { delete this.col[this.ck(x.k)]; this.rev[x.k] = (this.rev[x.k] || 0) + 1; delete this.wave[x.k + 'c']; } }
    this.pend = new Set([...(this.pend || []), ...r.ok]); W('fix', this.fix); W('rev', this.rev); W('col5', this.col); this.load(this.raw); if (cover) { items.forEach(x => { delete this.col[this.ck(x.k)]; this.want(x.k); }); this.tk = null; } this.cxt = performance.now(); this.bump(); return r;
  },
  settle(raw) { if (!this.pend || !this.pend.size) return; for (const r of raw) { if (!this.pend.has(String(r.id))) continue; const k = r.p + '|' + r.n, f = this.fix[k]; if (!f) continue; const eq = (a, b) => String(a || '').trim() === String(b || '').trim(); for (const n of Object.keys(f)) if (n === 'tr' ? (+r.tr || 0) % 1000 === (+f.tr || 0) % 1000 : n === 'y' ? eq(+r.y || '', +f.y || '') : eq(r[n], f[n])) delete f[n]; if (!Object.keys(f).length) delete this.fix[k]; } this.pend = null; W('fix', this.fix); },
  /* Complete my songs: goes through the library once, newest first, and fills in only what is missing. Songs that are playing wait their turn */
  cs: J('cs', {}), fl: null, found: [], hand1: -1e4,
  net() { return this.opt('Use the internet', 'Off') !== 'Off'; },
  fillOn() { return this.net() && !!this.opt('Complete my songs', 0) && ['Missing covers', 'Missing details', 'Missing lyrics'].some(n => this.opt(n, 1)); },
  /* Android 10 and older let Dante write songs without asking each time, once storage access is given */
  mayWrite() { if (this.dev.sdk && this.dev.sdk < 30 && !this.dev.quiet && !this.askedW) { this.askedW = 1; this.call('askwrite'); } },
  fillStart() { const some = this.fq && this.fq.length; if (!(some ? this.net() : this.fillOn()) || this.fl || !this.L.length) return; if (this.opt('Write changes to the file', 1)) this.mayWrite(); this.fl = { why: '', n: 0 }; this.fillNext(); this.bump(); },
  fillStop() { this.fq = null; if (!this.fl) return; W('cs', this.cs); this.fl = null; this.call('unlook'); this.merge(); this.bump(); },
  fillLeft() { const old = Date.now() - 60 * 864e5; return this.newest().filter(s => { const c = this.cs[s.p + '|' + s.n]; return !c || (c.s === 2 && c.at < old); }); },
  fillNext() {
    const f = this.fl; if (!f) return; while (this.fq && this.fq.length) { const q = this.S.get(this.fq.shift()); if (q) { f.hand = 1; return this.lookAt(q); } } if (f.hand) { f.hand = 0; if (this.fq) { const n = f.got || 0, m = this.fqn; this.fq = null; this.flash(n ? n + ' of ' + m + ' songs completed' : 'Nothing new found'); } if (!this.fillOn()) { this.fl = null; return this.merge(1); } } const near = new Set([this.p.id, this.peek(1)]), Q = this.newest(); if (f.src !== Q) { f.src = Q; f.at = 0; } let s = null; const old = Date.now() - 60 * 864e5; while (f.at < Q.length) { const x = Q[f.at], c = this.cs[x.p + '|' + x.n]; if ((!c || (c.s === 2 && c.at < old) || (c.r && c.at < Date.now() - 864e5)) && !near.has(x.k)) { s = x; f.at++; break; } f.at++; } if (!s) { const L = this.fillLeft(); this.fl = null; this.merge(1); clearTimeout(this.ft); if (L.length) this.ft = setTimeout(() => this.fillStart(), 12e4); return this.bump(); }
    this.lookAt(s);
  },
  lookAt(s) {
    const f = this.fl, x = a => a || '', key = this.opt('AcoustID key', ''); f.k = s.k; this.call('look', { id: s.id, t: x(s.t), a: s.a === 'Unknown artist' ? '' : s.a, al: x(s.al), mine: (this.fix[s.p + '|' + s.n] || {}).al !== undefined, d: s.d, y: +s.y ? String(s.y) : '', g: NOTAG.test(x(s.g)) ? '' : s.g, tr: s.tr % 1000 ? String(s.tr % 1000) : '', k: this.key(s.k), covers: !!this.opt('Missing covers', 1), details: !!this.opt('Missing details', 1), lyrics: !!this.opt('Missing lyrics', 1), key, hand: !!f.hand });
  },
  note(k, c) { this.cs[this.key(k)] = { ...c, at: Date.now() }; clearTimeout(this.cst); this.cst = setTimeout(() => W('cs', this.cs), 4000); },
  looked(d) {
    const f = this.fl; if (!f || f.k !== d.id) return; const s = this.S.get(d.id); if (!s) return this.fillNext();
    if (d.full) { this.note(d.id, { s: 1 }); return this.fillNext(); }
    /* no connection, or the service is busy: stop quietly and try again later */
    if (d.why && d.why !== 'none') { this.fl = null; this.halt = d.why; this.merge(1); clearTimeout(this.ft); this.ft = setTimeout(() => this.fillStart(), d.why === 'busy' ? 6e4 : 3e5); return; }
    this.halt = ''; const r = d.again ? { r: 1 } : {}; if (d.why) { this.note(d.id, { s: 2, ...r }); return this.fillNext(); }
    const w = this.fits(d, true), pic = (d.pics || []).find(x => x.safe), ly = d.ly && (d.ly.timed ? d.ly.text : this.lrcText(this.lrc(d.ly.text, 'web'))); if (!pic && !ly && !Object.keys(w.set).length) { this.note(d.id, { s: 1, ...r }); return this.fillNext(); }
    f.set = w.set; f.was = w.was; f.cover = !!pic; f.ly = !!ly; f.how = d.how;
    this.call('complete', { id: +d.id, k: this.key(d.id), set: { ...w.set, ...(ly ? { ly } : {}) }, pic: pic ? pic.n : '', file: !!this.opt('Write changes to the file', 1) && !!this.dev.quiet && d.id !== this.p.id && d.id !== this.peek(1) });
  },
  /* which of the found details this song really lacks, and what stood there before */
  fits(d) {
    const s = this.S.get(d.id), h = d.hit || {}, now = d.now || {}, set = {}, fx = this.fix[this.key(d.id)] || {}, loose = s.a === 'Unknown artist', stem = s.n.replace(/\.\w+$/, ''), dir = s.al && now.al === '' && fx.al === undefined, empty = (v, n) => (!v || NOTAG.test(String(v)) || +v === 0) && (!now[n] || +now[n] === 0);
    if (this.opt('Missing details', 1) || d.kind) { if (loose || s.guess) { set.a = h.a; set.t = h.t; } else if (s.t === stem && h.t) set.t = h.t; if (h.al && (dir || empty(s.al, 'al'))) { set.al = h.al; if (h.aa && empty(s.aa, 'aa')) set.aa = h.aa; } if (h.y && empty(s.y, 'y')) set.y = h.y; if (h.tr && empty(s.tr % 1000, 'tr')) set.tr = h.tr; if (h.g && empty(s.g, 'g')) set.g = h.g; }
    for (const n in set) if (!set[n]) delete set[n]; const all = { t: s.guess ? (this.raw.find(r => r.id === s.id) || s).t : s.t, a: loose || s.guess ? '' : s.a, al: dir ? '' : s.al || '', aa: s.aa || '', y: +s.y ? String(s.y) : '', g: s.g || '', tr: s.tr % 1000 ? String(s.tr % 1000) : '' }, was = {}; for (const n in set) was[n] = all[n]; return { set, was };
  },
  completed(d) {
    const f = this.fl, k = d.id; if (!f || f.k !== k || !f.set) return; this.note(k, { s: 1, was: f.was, set: f.set, c: f.cover ? 1 : 0, l: f.ly ? 1 : 0, how: f.how }); if (f.ly) delete this.lyr[k]; this.found.push({ k, set: f.set, cover: f.cover, ok: d.ok }); f.n++; f.got = (f.got || 0) + 1; f.set = null;
    if (this.found.length >= 8 || performance.now() - (this.mt || 0) > 15000) this.merge(); this.fillNext();
  },
  /* new names appear a few songs at a time, never in the middle of a move */
  merge(end) {
    if (!this.found.length) { if (end && this.pend && this.pend.size) this.scan(); return; } if (this.busy || performance.now() - this.hand1 < 1200) { clearTimeout(this.mgt); this.mgt = setTimeout(() => this.merge(end), 500); return; } this.mt = performance.now(); const F = this.found.splice(0);
    for (const x of F) { const k = this.key(x.k); if (!k) continue; if (Object.keys(x.set).length) this.fix[k] = { ...this.fix[k], ...x.set }; if (x.cover) this.rev[x.k] = (this.rev[x.k] || 0) + 1; if (x.ok) (this.pend = this.pend || new Set()).add(x.k); }
    const C = F.filter(x => x.cover); C.forEach(x => delete this.col[this.ck(x.k)]); W('fix', this.fix); W('rev', this.rev); this.load(this.raw); C.forEach(x => { delete this.col[this.ck(x.k)]; }); W('col5', this.col); if (C.length) this.tk = null; if (end) this.scan(); this.bump();
  },
  unfill(k) { const n = this.key(k), c = this.cs[n]; if (!c || !c.was) return Promise.resolve({}); this.cs[n] = { s: 1, at: Date.now() }; W('cs', this.cs); if (c.l) this.setWords(k, { L: [] }, ''); return this.edit([{ k, set: c.was }], c.c ? 'none' : '', !!this.opt('Write changes to the file', 1)); },
  /* looking something up for one song. It carries on when the page is left; what is found then goes straight into the song */
  hunts: new Map(), picks: {}, take: {},
  seek1(k, kind, words) { const id = kind + k, s = this.S.get(k); if (!s || this.hunts.has(id)) return; this.hunts.set(id, performance.now()); delete this.picks[id]; this.call('find1', { id: s.id, kind, t: words ? words.t : s.t, a: words ? words.a : s.a === 'Unknown artist' ? '' : s.a, al: s.al || '', mine: (this.fix[this.key(k)] || {}).al !== undefined, d: s.d, y: +s.y ? String(s.y) : '', g: s.g || '', tr: s.tr % 1000 ? String(s.tr % 1000) : '', details: true, key: this.opt('AcoustID key', '') }); this.bump(); },
  met(d) {
    const id = d.kind + d.id, s = this.S.get(d.id); if (!this.hunts.has(id)) return; this.hunts.delete(id); if (!s) return; const here = this.take[id], why = { offline: 'No connection. Try again later', wifi: 'Waiting for Wi-Fi. Mobile data is off in Settings', busy: 'The service is busy. Try again in a minute', off: 'The internet is off in Settings', key: 'The AcoustID key was not accepted' }[d.why];
    if (why) return this.flash(why); if (here) return here(d); const T = ' for ' + s.t;
    if (d.kind === 'lyrics') { if (d.best && !(this.lyr[d.id] && this.lyr[d.id].L.length)) { this.useWords(d.id, d.best); return this.flash('Lyrics added' + T); } this.picks[id] = d.list || []; return this.flash(d.list && d.list.length ? 'Lyrics to choose from' + T : 'No lyrics found' + T); }
    const w = d.hit ? this.fits(d) : { set: {}, was: {} }, c = this.S.get(d.id), pic = !(d.now || {}).cover && (d.pics || []).find(x => x.safe); if (!pic && !Object.keys(w.set).length) return this.flash((d.pics || []).length ? 'Covers to choose from' + T + '. Open Edit details' : 'Nothing new found' + T);
    this.edit([{ k: d.id, set: w.set }], pic ? 'web:' + pic.n : '', !!this.opt('Write changes to the file', 1)).then(() => { this.note(d.id, { s: 1, was: w.was, set: w.set, c: pic ? 1 : 0, how: d.how }); this.flash((pic ? 'Cover' : 'Details') + ' added' + T); });
  },
  useWords(k, x) { const w = this.lrc(x.text, 'web'); if (!x.timed) { w.sync = false; w.L = w.L.map(({ at, ...l }) => l); } this.nosy.delete(k); this.setWords(k, w, 'web'); },
  hide(ks, y) { const h = new Set(this.opt('hiddenSongs', [])); ks.forEach(x => y ? h.add(x) : h.delete(x)); this.put('hiddenSongs', [...h]); },
  /* saved things */
  like(k) { if (!k) return; const y = !this.likes.has(k); y ? this.likes.add(k) : this.likes.delete(k); W('likes', [...this.likes]); this.shelve(); this.bump(); return y; },
  saveLists() { W('lists', this.lists); this.shelve(); this.bump(); },
  mkList(n, ids) { const l = { id: Date.now().toString(36), n, ids: ids.slice() }; this.lists.unshift(l); this.saveLists(); return l; },
  put(n, x) {
    this.store = { ...this.store, [n]: x }; W('store', this.store); if (n === 'Cover corners') this.corners();
    if (['Ignore clips shorter than', 'hidden', 'hiddenSongs', 'Read the artist from the title', 'Names in titles'].includes(n) && this.raw) this.load(this.raw); if (['Group albums by', 'Split several artists at', 'Ignore “The” when sorting'].includes(n)) this.group();
    if (n === 'Stop playing after') this.timer(x); this.cfg(); if (n === 'Artist photos' || n === 'Use the internet') { this.whoQ = []; this.whoOn = 0; } if (n === 'Stand mode') setTimeout(() => this.call('lean'), 200); if (['Complete my songs', 'Missing covers', 'Missing details', 'Missing lyrics', 'Use the internet', 'AcoustID key'].includes(n)) { this.fillStop(); this.halt = ''; if (n.startsWith('Missing')) for (const c in this.cs) if (!this.cs[c].was) delete this.cs[c]; clearTimeout(this.ft); this.ft = setTimeout(() => this.fillStart(), 700); } this.bump();
  },
  setUi(n, x) { this.ui = { ...this.ui, [n]: x }; W('ui', this.ui); this.cfg(); this.bump(); },
  cfg() { clearTimeout(this.ct); this.ct = setTimeout(() => this.call('cfg', { ...this.store, eq: this.eq(), ui: this.ui }), 60); },
  /* each kind of output (phone, wired, Bluetooth, USB) keeps its own sound */
  eq() { return (this.store.eqs || {})[this.p.route] || { on: false, pre: 'Flat', b: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0], fx: [0, 0, 0, 0] }; },
  setEq(x) { this.put('eqs', { ...(this.store.eqs || {}), [this.p.route]: { ...this.eq(), ...x } }); },
  history() { return Object.entries(this.plays).filter(x => this.S.has(x[0]) && x[1][1]).sort((x, y) => y[1][1] - x[1][1]).map(x => x[0]); },
  recall(t) { t = t.trim(); if (!t) return; this.searches = uniq([t, ...this.searches]).slice(0, 6); W('searches', this.searches); },
  lrc(t, src) {
    const L = [], P = []; let off = 0, g = 0; for (const l of t.replace(/\r/g, '').split('\n')) {
      const o = /^\[offset:\s*([+-]?\d+)/i.exec(l); if (o) off = +o[1]; const T = [...l.matchAll(/\[(\d+):(\d+)(?:[.:](\d+))?\]/g)], x = l.replace(/\[\d+:\d+[^\]]*\]|<\d+:\d+[^>]*>/g, '').trim(); if (!x) { g = 1; continue; } if (/^\[\w+:.*\]$/.test(x)) continue;
      const n = { t: x }; if (g && (L.length || P.length)) n.g = 1; g = 0; if (T.length) T.forEach(m => L.push({ ...n, at: (+m[1] * 60 + +m[2]) * 1000 + (m[3] ? +('0.' + m[3]) * 1000 : 0) - off })); else P.push(n);
    }
    return L.length ? { sync: true, src, L: L.sort((a, b) => a.at - b.at) } : { sync: false, src, L: P };
  },
  /* lyrics: read once per song, then kept. "key" is folder|file name, the same name backups use */
  key(k) { const s = this.S.get(k); return s ? s.p + '|' + s.n : ''; },
  words(k) { if (!k) return null; if (this.lyr[k] === undefined) { this.lyr[k] = null; this.call('lyrics', { id: +k, k: this.key(k) }); } return this.lyr[k]; },
  /* headings like [Chorus] are shown but never timed */
  head(t) { return /^[\[({].*[\])}]$/.test(t) || !/[\p{L}]/u.test(t); },
  stamp(ms) { ms = Math.max(0, Math.round(ms / 10)); const p = n => String(n).padStart(2, '0'); return '[' + p(Math.floor(ms / 6000)) + ':' + p(Math.floor(ms / 100) % 60) + '.' + p(ms % 100) + ']'; },
  lrcText(w) { return (w.sync ? '[re:Dante]\n' : '') + w.L.map((l, i) => (l.g && i ? '\n' : '') + (w.sync ? this.stamp(l.at) : '') + l.t).join('\n'); },
  /* shown at once, kept in Dante at once; the song file follows when it is not the one playing, so the music never stops for it */
  setWords(k, w, by) { this.lyr[k] = { sync: !!w.sync, src: 'dante', by, L: w.L }; this.call('setlyrics', { k: this.key(k), text: w.L.length ? this.lrcText(w) : '', by }); if (this.opt('Write changes to the file', 1)) { this.mayWrite(); this.lyw.add(k); W('lyw', [...this.lyw]); } if (this.job && this.job.k === k) this.unsync(); this.bump(); this.lyflush(); },
  lyw: new Set(J('lyw', [])),
  lyflush() { if (!this.dev.quiet || this.lyCb || !this.lyw.size) return; const k = [...this.lyw].find(x => x !== this.p.id && this.p.q[this.p.i + 1] !== x); if (!k) return; clearTimeout(this.lyt); this.lyt = setTimeout(() => { if (this.lyCb || k === this.p.id) return; this.tofile(k).then(() => this.lyflush()); }, 1500); },
  tofile(k) { this.lyw.delete(k); W('lyw', [...this.lyw]); if (!this.S.has(k)) return Promise.resolve('gone'); return new Promise(r => { this.lyCb = r; this.call('lyfile', { id: +k, k: this.key(k) }); }); },
  /* one song at a time: the phone listens to it and finds where each line is sung */
  unsync() { if (!this.job) return; this.nosy.add(this.job.k); this.job = null; this.bump(); },
  nosy: new Set(),
  placed(d) {
    const j = this.job; if (!j || j.k !== d.id) return; if (d.p !== undefined) { j.p = Math.max(j.p, d.p); return; } this.job = null; this.nosy.add(d.id); const w = this.lyr[d.id]; if (d.no || !w) return this.flash(d.no || 'Could not sync this song');
    const at = d.at.filter(x => x[0] >= 0); if (!at.length) return this.flash('Could not sync this song'); let i = 0; const L = w.L.map(l => this.head(l.t) ? { ...l, at: -1 } : { ...l, at: d.at[i][0] >= 0 ? d.at[i][0] : -1, q: d.at[i++][2] });
    this.fill(L, at[at.length - 1][1]);
    const weak = at.reduce((n, x) => n + x[2], 0) / at.length < this.WEAK; this.setWords(d.id, { sync: true, L }, 'auto'); this.flash(weak ? 'Synced, but the voice was hard to hear. Check it' : 'Lyrics synced');
  },
  /* headings and lines without a place sit right before the next line; times only ever go up */
  fill(L, end) { for (let n = L.length - 1, x = end; n >= 0; n--) { if (L[n].at === undefined || L[n].at < 0) L[n].at = Math.max(0, x - 10); x = L[n].at; } for (let n = 1; n < L.length; n++) if (L[n].at <= L[n - 1].at) L[n].at = L[n - 1].at + 10; return L; },
  WEAK: -2.4,
  file(kind) { return new Promise(r => { this.fileCb = r; this.call('file', kind); }); },
  backup() { this.history1(); const lk = [], li = new Map(), RN = new Map((this.raw || []).map(r => [String(r.id), r.p + '|' + r.n])), log = this.log.filter(e => RN.has(e.k)).map(e => { const n = RN.get(e.k); if (!li.has(n)) { li.set(n, lk.length); lk.push(n); } return li.get(n) + ',' + Math.round(e.t / 1000) + ',' + e.s + ',' + e.c; }).join('\n'); return { app: 'dante', v: 1, notes: this.notes, caps: this.caps, duel: this.duel, trims: this.trims, vols: this.vols, ly: this.call('alllyrics') || {}, fix: this.fix, lk, log, likes: [...this.likes].map(k => this.S.get(k)).filter(Boolean).map(s => s.p + '|' + s.n), lists: this.lists.map(l => ({ n: l.n, ids: l.ids.map(k => this.S.get(k)).filter(Boolean).map(s => s.p + '|' + s.n) })), store: { ...this.store, 'AcoustID key': undefined }, ui: this.ui, plays: Object.fromEntries(Object.entries(this.plays).filter(x => this.S.has(x[0])).map(x => { const s = this.S.get(x[0]); return [s.p + '|' + s.n, x[1]]; })) }; },
  restore(o) {
    if (!o || o.app !== 'dante') return false; const M = new Map(this.L.map(s => [s.p + '|' + s.n, s.k])), N = new Map(this.L.map(s => [s.n, s.k])), f = x => M.get(x) || N.get(x.split('|').pop()), ids = l => l.map(f).filter(Boolean);
    this.likes = new Set(ids(o.likes || [])); W('likes', [...this.likes]); this.lists = (o.lists || []).map((l, i) => ({ id: 'r' + i + Date.now().toString(36), n: l.n, ids: ids(l.ids) })); W('lists', this.lists); this.store = o.store || {}; W('store', this.store); this.ui = { ...o.ui, seen: 1 }; W('ui', this.ui); this.fix = o.fix || this.fix; W('fix', this.fix); if (o.notes) { this.notes = {}; for (const [x, v] of Object.entries(o.notes)) { const k = f(x); if (k) this.notes[this.key(k)] = v; } W('notes', this.notes); } if (o.caps) { this.caps = o.caps; this.saveCaps(); } for (const n of ['trims', 'vols']) if (o[n]) { const t = {}; for (const [x, v] of Object.entries(o[n])) { const k = f(x); if (k) t[this.key(k)] = v; } this[n] = t; W(n, t); } if (o.duel) { this.duel = o.duel; W('duel', this.duel); } if (o.ly) { const t = {}; for (const [x, v] of Object.entries(o.ly)) { const k = f(x); if (k) t[this.key(k)] = v; } this.call('putlyrics', t); this.lyr = {}; } if (o.lk && o.log) { const t = o.log.split('\n').map(l => { const [i, ...x] = l.split(','), k = f(o.lk[+i] || ''); return k ? [k, ...x].join(',') : ''; }).filter(Boolean).join('\n') + '\n'; this.call('setlog', { l: t }); this.log = readLog(t); this.logged = 1; this.mx = null; }
    const P = {}; Object.entries(o.plays || {}).forEach(([k, v]) => { const i = f(k); if (i) P[i] = v; }); this.plays = P; this.call('plays', P); if (this.raw) this.load(this.raw); this.corners(); this.cfg(); this.bump(); return true;
  },
  importList(name, text) { const N = new Map(this.L.map(s => [s.n.toLowerCase(), s.k])), ids = text.split(/\r?\n/).map(l => l.replace(/^File\d+=/i, '').trim()).filter(l => l && !/^[#[]|^(Title|Length|Number|Version)/i.test(l)).map(l => N.get(l.split(/[\\/]/).pop().toLowerCase())).filter(Boolean); if (ids.length) this.mkList(name.replace(/\.\w+$/, ''), ids); return ids.length; }
};
DB.HEAT = HEAT; window.DB = DB;
