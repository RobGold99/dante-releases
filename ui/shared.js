  shouldComponentUpdate(p, st) { return p.live !== false || st !== this.state; }
  /* Material tones: one seed colour becomes a full set of surfaces and accents. Worked out in OKLCH, so equal steps look equal in every hue */
  okl(c) { const [r, g, b] = this.rgb(c).map(x => { x /= 255; return x <= .04045 ? x / 12.92 : ((x + .055) / 1.055) ** 2.4; }), l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b), m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b), s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b), A = 1.9779984951 * l - 2.428592205 * m + .4505937099 * s, B = .0259040371 * l + .7827717662 * m - .808675766 * s; return [.2104542553 * l + .793617785 * m - .0040720468 * s, Math.hypot(A, B), Math.atan2(B, A) * 180 / Math.PI]; }
  lch(L, C, H) {
    for (let i = 0; i < 40; i++) { const A = C * Math.cos(H * Math.PI / 180), B = C * Math.sin(H * Math.PI / 180), l = (L + .3963377774 * A + .2158037573 * B) ** 3, m = (L - .1055613458 * A - .0638541728 * B) ** 3, s = (L - .0894841775 * A - 1.291485548 * B) ** 3, v = [4.0767416621 * l - 3.3077115913 * m + .2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - .3413193965 * s, -.0041960863 * l - .7034186147 * m + 1.707614701 * s]; if (v.every(x => x > -.002 && x < 1.002) || i === 39) return '#' + v.map(x => { x = Math.max(0, Math.min(1, x)); return Math.round(255 * (x <= .0031308 ? 12.92 * x : 1.055 * x ** (1 / 2.4) - .055)).toString(16).padStart(2, '0'); }).join(''); C *= .92; }
  }
  SEED = SEEDS;
  LIGHT = LIGHTS;
  pal(theme, seed, deep, flat) {
    const own = this.SEED[theme], key = theme + (own && !deep ? own : seed) + (deep || '') + (flat ? 'f' : ''), M = DB.pm = DB.pm || new Map(); let o = M.get(key); if (o) return o;
    const [, c0, h] = this.okl(own && !deep ? own : seed), L = !!this.LIGHT[theme], own2 = THEMES[theme] && (!deep || THEMES[theme].plain) && THEMES[theme], k = c0 < .035 ? .12 : Math.min(1, .45 + c0 / .22), n = flat ? k * .3 : k, q = (l, c, d) => this.lch(l, c, h + (d || 0)), am = theme === 'amoled';
    const D = deep === 'player' ? (L ? [.86, .85, .8, .74, .085] : am ? [.17, .22, .28, .35, .07] : [.31, .255, .39, .46, .085]) : deep === 'album' ? (L ? [.955, .925, .89, .84, .03] : [am ? 0 : .16, .22, .275, .34, .035]) : L ? [.972, .94, .905, .86, .024] : am ? [0, .165, .215, .28, .02] : [.16, .218, .272, .34, .026];
    o = { L, bg: q(D[0], D[4] * n * (L ? .7 : 1)), sf: q(D[1], D[4] * n), s2: q(D[2], D[4] * n * 1.15), s3: q(D[3], D[4] * n * 1.25), tx: q(L ? .21 : .945, .018 * n), mu: q(L ? .41 : deep === 'player' ? .84 : .775, .035 * n),
      l1: q(L ? .7 : .74, .11 * k, 65), l2: q(L ? .4 : .5, .13 * k), l3: q(L ? .62 : .89, .13 * k),
      ac: q(L ? deep === 'player' ? .42 : .47 : .85, .15 * k), on: L ? '#ffffff' : q(.24, .06 * k), pc: q(L ? .87 : .37, .09 * k), op: q(L ? .27 : .93, .06 * k), sc: q(L ? .88 : deep === 'player' ? .47 : .35, .05 * k), os: q(L ? .27 : .93, .035 * k), tc: q(L ? .5 : .85, .1 * k, 65), ot: L ? '#ffffff' : q(.25, .05 * k, 65) };
    if (own2) Object.assign(o, own2);
    const [, sc0, sh0] = own2 ? this.okl(own2.seed) : [0, c0, h]; CANDY.forEach(([l, c, d], i) => { const hh = lean(d, sh0, sc0); o['k' + (i + 1)] = this.lch(l, c, hh); o['j' + (i + 1)] = this.lch(.25, Math.min(.07, c * .6), hh); });
    /* the third colour is whichever of the five sits best beside this one */
    if (!own2 && L && deep === 'player') o.tc = q(.44, .11 * k, -45);
    else if (!own2 && c0 > .035) { const best = CANDY.map(([, , d], i) => [Math.abs(Math.abs(((d - h + 540) % 360) - 180) - 80), i + 1]).sort((a, b) => a[0] - b[0])[0][1]; o.tc = o['k' + best]; o.ot = o['j' + best]; }
    if (M.size > 200) M.clear(); M.set(key, o); return o;
  }
  /* theme tiles and older code read colours as a list */
  get TH() { return DB.th = DB.th || Object.fromEntries(['light', 'dark', 'amoled', ...Object.keys(THEMES)].map(t => { const p = this.pal(t, '#dcfd35', '', !this.SEED[t]); return [t, [p.bg, p.sf, p.s2, p.tx, p.mu, p.L ? 1 : 0, p.ac]]; })); }
  a(k) { return DB.a(k); }
  songs() { return DB.L; }
  rgb(c) { return [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16)); }
  hx(c, o) { return 'rgba(' + this.rgb(c).join(',') + ',' + o + ')'; }
  mixc(a, b, m) { const A = this.rgb(a), B = this.rgb(b); return '#' + A.map((x, i) => Math.round(x * (1 - m) + B[i] * m).toString(16).padStart(2, '0')).join(''); }
  lum(c) { const l = this.rgb(c).map(x => { x /= 255; return x <= .03928 ? x / 12.92 : Math.pow((x + .055) / 1.055, 2.4); }); return .2126 * l[0] + .7152 * l[1] + .0722 * l[2]; }
  /* keeps text readable on any cover: darkens or lightens a sampled colour until it passes */
  fit(c, max) { let n = 0; while (this.lum(c) > max && n++ < 30) c = this.mixc(c, '#000000', .08); return c; }
  lift(c, min) { let n = 0; while (this.lum(c) < min && n++ < 30) c = this.mixc(c, '#ffffff', .1); return c; }
  tok(surface, of) {
    const p = this.props, s = this.state || {};
    let theme = s.theme ?? p.theme ?? 'dark'; if (theme === 'system') theme = DB.dev.night === false ? 'light' : 'dark'; if (this.TH[theme][5] && this.opt('Dark theme at night', 0) && (new Date().getHours() >= 20 || new Date().getHours() < 6)) theme = theme === 'plain' ? 'plaindark' : 'dark'; if (!this.TH[theme][5] && DB.dev.save && this.opt('Pure black in battery saver', 1)) theme = 'amoled';
    const master = s.gradient ?? p.gradient ?? true, gx = s.gx ?? p.gx ?? {}, place = surface === 'player' ? 'player' : 'home';
    const own = master && gx[place] !== false, miniGrad = master && gx.mini !== false;
    const art = of ?? s.art ?? p.art ?? '', cap = this.opt('Protect readability', 1) ? .13 : .2, depth = s.depth ?? p.depth ?? 70, style = s.gstyle ?? p.gstyle ?? 'Tonal', grad = own && style !== 'Tonal', accent = s.accent ?? p.accent;
    const v = DB.av(art), L = !!this.LIGHT[theme], Z = this.pal(theme, own ? v[6] : accent || '#dcfd35', own ? (surface === 'home' ? '' : surface) : surface === 'album' ? 'album' : '', !own), t = [Z.bg, Z.sf, Z.s2, Z.tx, Z.mu, L ? 1 : 0, Z.ac], ac = !own && accent && !L ? accent : Z.ac, mp = this.pal(theme, v[6], 'player');
    const raw = [v[6], v[7], v[8]], [c1, c2, c3] = raw.map(c => L ? this.lift(c, .4) : this.fit(c, cap));
    const k = .35 + depth / 100 * .65, h = (c, o) => this.hx(c, Math.min(1, o)), r = (w, hh, x, y, c, o) => 'radial-gradient(' + w + 'px ' + hh + 'px at ' + x + 'px ' + y + 'px,' + h(c, o) + ',transparent 100%)';
    const G = {
      Glow: [r(420, 400, 40, -40, c1, k), r(340, 320, 430, 50, c2, k * .8), r(420, 280, 250, 310, c3, k * .55)],
      Mesh: [r(300, 300, 20, 60, c1, k), r(300, 320, 420, 200, c2, k), r(340, 320, 40, 520, c3, k), r(320, 300, 420, 760, c1, k * .9), r(300, 260, 220, 0, c3, k * .8)],
      Full: ['linear-gradient(175deg,' + h(c1, k) + ' 0px,' + h(c2, k * .75) + ' 380px,' + h(c3, k * .8) + ' 900px)']
    };
    return {
      cx: !this.calm() && performance.now() - (DB.cxt ?? -1e4) < 700 ? '--bg .36s,--sf .36s,--s2 .36s,--s3 .36s,--tx .36s,--mu .36s,--ac .36s,--on .36s,--pc .36s,--op .36s,--sc .36s,--os .36s,--tc .36s,--ot .36s,--l1 .36s,--l2 .36s,--l3 .36s,--dk .36s,--gl .36s' : 'none', ta: 'pan-y', toast: s.toast || '', canUndo: !!this.undo, undoIt: () => { const u = this.undo; this.undo = null; this.setState({ toast: '' }); if (u) u(); }, thumbBg: 'var(--sc)', rootRef: this.rootRef, tap: this.tap, drift: grad && this.opt('Slow drift', 1) && !(DB.dev.save && this.opt('Still gradients in battery saver', 1)) && !DB.dev.lite && !this.opt('Reduce motion', 0) ? 'dr 15s ease-in-out infinite alternate ' + ((p.playing ?? s.playing ?? true) ? 'running' : 'paused') : 'none', theme, grad, own, mp, Z, master, miniGrad, art, L, ac, depth, style, gx, accent: accent ?? '#dcfd35', c: raw, cf: [c1, c2, c3], t, now: this.a(art),
      vars: '--bg:' + Z.bg + ';--sf:' + (grad ? this.hx(Z.sf, .74) : Z.sf) + ';--s2:' + Z.s2 + ';--s3:' + Z.s3 + ';--tx:' + Z.tx + ';--mu:' + (grad ? this.mixc(Z.mu, Z.tx, .5) : Z.mu) + ';--ac:' + ac + ';--on:' + (ac === Z.ac ? Z.on : '#17180c') + ';--pc:' + Z.pc + ';--op:' + Z.op + ';--sc:' + Z.sc + ';--os:' + Z.os + ';--tc:' + Z.tc + ';--ot:' + Z.ot + ';--hr:' + (L ? '#d00f2b' : '#ff5463') + ';--l1:' + Z.l1 + ';--l2:' + Z.l2 + ';--l3:' + Z.l3 + ';--ln:' + this.hx(Z.tx, .14) + ';--gl:' + (grad ? this.hx(Z.tx, .12) : Z.s2) + ';--dk:' + Z.sf + [1, 2, 3, 4, 5].map(i => ';--k' + i + ':' + Z['k' + i] + ';--j' + i + ':' + Z['j' + i]).join('') + ';--ff:' + "'Google Sans Flex'",
      ambient: grad ? (G[style] || G.Glow).join(',') : 'none', ambientOn: grad ? 1 : 0
    };
  }
  calm() { return typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches || !!this.opt('Reduce motion', 0); }
  opt(n, d) { return DB.opt(n, d); }
  tap = e => { this.gd(e); };
  /* gestures: an element marked data-g follows the finger once the drag picks a direction its handler accepts */
  /* scrolling: eased wheel steps, and a thrown list that keeps gliding */
  scroller(n) { for (; n && n.nodeType === 1; n = n.parentElement) if (n.scrollHeight > n.clientHeight + 2 && /auto|scroll/.test(getComputedStyle(n).overflowY)) return n; return null; }
  rootRef = el => {
    if (!el) return; this.rt = el; if (el.__wh) return; el.__wh = 1;
    el.addEventListener('wheel', e => {
      if (this.calm() || e.ctrlKey || (e.deltaMode === 0 && Math.abs(e.deltaY) < 40) || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
      const n = this.scroller(e.target); if (!n) return; const max = n.scrollHeight - n.clientHeight, d = e.deltaMode ? e.deltaY * 32 : e.deltaY; if (d < 0 ? n.scrollTop <= 0 : n.scrollTop >= max - 1) return;
      e.preventDefault(); n.__f = 0; const to = Math.max(0, Math.min(max, (n.__t ?? n.scrollTop) + d)), run = n.__t === undefined; n.__t = to; if (!run) return;
      let p = n.scrollTop, l = performance.now(); const f = t => { if (n.__t === undefined) return; p += (n.__t - p) * (1 - Math.pow(.86, (t - l) / 16.7)); l = t; if (Math.abs(n.__t - p) < .5) { n.scrollTop = n.__t; n.__t = undefined; } else { n.scrollTop = p; requestAnimationFrame(f); } }; requestAnimationFrame(f);
    }, { passive: false });
  };
  fling(n, ax, v) { if (this.calm() || Math.abs(v) < .08) return; const k = n.__f = {}, P = ax === 'y' ? 'scrollTop' : 'scrollLeft'; let p = n[P], l = performance.now(); v = Math.max(-4, Math.min(4, v)); const f = t => { if (n.__f !== k) return; const d = Math.min(40, t - l); l = t; p += v * d; v *= Math.pow(.955, d / 16.7); n[P] = p; if (Math.abs(v) > .02 && Math.abs(n[P] - p) < 2) requestAnimationFrame(f); }; requestAnimationFrame(f); }
  drag = { move: (x, y, n) => { if (n.__s === undefined) n.__s = n.scrollTop; n.scrollTop = n.__s - y; }, end: (x, y, v, n) => { n.__s = undefined; this.fling(n, 'y', -v); } };
  poke(b) { this.moved = false; b.click(); this.moved = true; }
  gd(e) {
    const root = e.currentTarget, H = { ...this.baseG(), ...(this.gest ? this.gest() : {}) }, R = root.getBoundingClientRect(), z = R.width / root.offsetWidth || 1, id = e.pointerId;
    if (!root.__nc) { root.__nc = 1; root.addEventListener('click', ev => { if (this.moved) { ev.stopPropagation(); ev.preventDefault(); this.moved = false; } }, true); root.addEventListener('dragstart', ev => ev.preventDefault()); root.addEventListener('contextmenu', ev => { if (ev.target.closest('[data-g]')) ev.preventDefault(); }); }
    this.ptr = e.pointerType; if (e.button || e.target.closest('input')) return;
    if (this.g && this.g.stop && e.pointerType === 'touch' && this.pinch) { this.g.stop(); return this.two(e, this.g.last, z); }
    this.moved = false; const ch = []; for (let n = e.target; n && n !== root.parentElement; n = n.parentElement) if (n.dataset && H[n.dataset.g]) ch.push([n, H[n.dataset.g]]);
    const sc = this.scroller(e.target); if (sc) { sc.__f = 0; sc.__t = undefined; } ch.forEach(c => { c[0].__f = 0; }); if (!ch.length && !(sc && this.ptr === 'mouse')) return;
    const X = e.clientX, Y = e.clientY, g = this.g = { last: [X, Y] }, lx = (X - R.left) / z; let on = null, dx = 0, dy = 0, S = [[0, 0, e.timeStamp]];
    const mv = ev => {
      if (ev.pointerId !== id) return; g.last = [ev.clientX, ev.clientY]; this.gx = ev.clientX; dx = (ev.clientX - X) / z; dy = (ev.clientY - Y) / z; this.lx = dx; S.push([dx, dy, ev.timeStamp]); while (S.length > 2 && ev.timeStamp - S[0][2] > 90) S.shift();
      if (!on) {
        if (Math.hypot(dx, dy) < 8) return; clearTimeout(g.h); const a = Math.abs(dx) > Math.abs(dy) ? 'x' : 'y', d = Math.sign(a === 'x' ? dx : dy);
        if (a === 'x' && lx < 24 && this.props.go) return stop(); on = ch.find(c => c[1].can && c[1].can(a, d, c[0])); if (!on && a === 'y' && sc && this.ptr === 'mouse') on = [sc, this.drag]; if (!on) return stop(); on.a = a; this.moved = true;
      }
      on[1].move(dx, dy, on[0], on.a);
    }, stop = g.stop = () => { clearTimeout(g.h); ['pointermove', 'pointerup', 'pointercancel'].forEach((t, i) => window.removeEventListener(t, i ? up : mv)); if (this.g === g) this.g = null; },
    up = ev => { if (ev.pointerId !== id) return; stop(); const f = S[0], l = S[S.length - 1], t = Math.max(l[2] - f[2], 1), idle = ev.timeStamp - l[2] > 110; if (on) on[1].end(ev.type === 'pointercancel' ? 0 : dx, ev.type === 'pointercancel' ? 0 : dy, idle || ev.type === 'pointercancel' ? 0 : (on.a === 'x' ? l[0] - f[0] : l[1] - f[1]) / t, on[0], on.a); else if (ev.type === 'pointerup' && ch[0] && ch[0][1].tap) ch[0][1].tap(lx, ch[0][0]); };
    window.addEventListener('pointermove', mv); window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
    const hd = ch.find(c => c[1].hold); if (hd) g.h = setTimeout(() => { stop(); this.moved = true; this.buzz(18); hd[1].hold(hd[0]); if (hd[1].drag) this.sweep(hd[1].drag, id, sc); }, 480);
  }
  /* after a long press the finger may keep going: everything it passes is taken too, and the list moves along at the edges */
  sweep(f, id, sc) {
    let X = 0, Y = -1, go = 1; this.swp = 1; const mv = ev => { if (ev.pointerId !== id) return; X = ev.clientX; Y = ev.clientY; f(X, Y); }, end = ev => { if (ev && ev.pointerId !== id) return; go = 0; this.swp = 0; DB.swept(); ['pointermove', 'pointerup', 'pointercancel'].forEach((t, i) => window.removeEventListener(t, i ? end : mv)); setTimeout(() => { this.moved = false; }, 60); };
    window.addEventListener('pointermove', mv); window.addEventListener('pointerup', end); window.addEventListener('pointercancel', end);
    const run = () => { if (!go) return; const h = innerHeight; if (sc && Y >= 0) { const v = Y < h * .2 ? -(h * .2 - Y) / (h * .2) : Y > h * .78 ? (Y - h * .78) / (h * .2) : 0; if (v) { sc.scrollTop += Math.max(-1, Math.min(1, v)) * 15; f(X, Y); } } requestAnimationFrame(run); }; requestAnimationFrame(run);
  }
  /* covers are where a finger may slide over many songs, so only there the page waits with scrolling */
  hm = e => { if (this.swp && e.cancelable) e.preventDefault(); };
  /* rows that can be chosen: hold one to begin, then tap or slide along the covers. In the middle of choosing, a slide that starts on a cover chooses too */
  selG(kind, all) {
    const at = (x, y) => { const n = document.elementFromPoint(Math.max(4, Math.min(innerWidth - 4, x)), Math.max(4, Math.min(innerHeight - 4, y))), g = n && n.closest('[data-g][data-k]'); if (g && g.dataset.k !== DB.sel?.last) { if (DB.sel) DB.sel.last = g.dataset.k; DB.sweep(g.dataset.k); } };
    return { hold: n => { const k = n.dataset.k; if (DB.sel && DB.sel.kind === kind) DB.mark(k); else DB.choose(kind, k, all, this); }, drag: at };
  }
  pickOr(kind, k, go) { return e => { if (!DB.sel) return go(e); if (DB.sel.kind === kind) { this.buzz(5); DB.mark(k); } }; }
  picked(kind, k) { return !!DB.sel && DB.sel.kind === kind && DB.sel.ids.has(k); }
  /* one part of a page slides out while the next slides in; the rest of the page stays put */
  slide(n, d, set, y = 0) {
    if (!n || this.calm() || !d) return set(); const c = this.ghost(n), par = n.parentElement; c.style.cssText += ';position:absolute;left:0;top:' + (n.offsetTop - y) + 'px;width:412px;z-index:1;will-change:transform'; par.appendChild(c); c.__place(); DB.busy = 1; const X = v => ({ transform: 'translate3d(' + v + 'px,0,0)' }), o = { duration: 340, easing: 'cubic-bezier(.2,0,0,1)', fill: 'both' };
    set(() => { const a = n.animate([X(d * 412), X(0)], o), b = c.animate([X(0), X(-d * 412)], o); a.pause(); b.pause(); requestAnimationFrame(() => requestAnimationFrame(() => { a.play(); b.play(); setTimeout(() => { c.remove(); a.cancel(); DB.rest(); }, 350); })); });
  }
  two(e, p, z) { const q = [e.clientX, e.clientY], d0 = Math.hypot(q[0] - p[0], q[1] - p[1]) || 1, P = { [e.pointerId]: q }; let o = null; const mv = ev => { if (ev.pointerId === e.pointerId) P[e.pointerId] = [ev.clientX, ev.clientY]; else o = [ev.clientX, ev.clientY]; const a = P[e.pointerId], b = o || p, k = Math.hypot(a[0] - b[0], a[1] - b[1]) / d0; if (k > 1.25 || k < .8) { end(); this.moved = true; this.pinch(k); } }, end = () => { window.removeEventListener('pointermove', mv); window.removeEventListener('pointerup', end); }; window.addEventListener('pointermove', mv); window.addEventListener('pointerup', end); }
  /* a still copy of something on screen, pictures and scroll position included, so the old view can slide out while the new one slides in */
  ghost(n) { const c = n.cloneNode(true), A = [...n.querySelectorAll('canvas')], S = [n, ...n.querySelectorAll('*')], K = [c, ...c.querySelectorAll('*')]; c.setAttribute('aria-hidden', 'true'); c.removeAttribute('data-g'); c.style.pointerEvents = 'none'; [...c.querySelectorAll('canvas')].forEach((x, i) => { if (A[i].width) x.getContext('2d').drawImage(A[i], 0, 0); }); const at = S.map((x, i) => [x.scrollTop, x.scrollLeft, K[i]]).filter(x => x[0] || x[1]); c.__place = () => at.forEach(x => { x[2].scrollTop = x[0]; x[2].scrollLeft = x[1]; }); return c; }
  x(n) { return new DOMMatrix(getComputedStyle(n).transform).m41; }
  /* a swipe counts when the finger went a short way and was not coming back, or was quick. Time comes from the touch itself, so a busy phone never misjudges it */
  sure(x, v, far) { const d = Math.sign(x); return Math.abs(x) > (far || 42) ? v * d > -.12 : Math.abs(x) > 14 && v * d > .25; }
  buzz(n) { if (this.opt('Vibrate on touch', 1) && 1) DB.call('buzz', n || 8); }
  glide(el, to, ms, op) {
    if (!el) return Promise.resolve(); const set = () => { el.style.transform = to === 'none' ? '' : to; if (op !== undefined) el.style.opacity = op === 1 ? '' : op; }; if (this.calm()) { set(); return Promise.resolve(); }
    const cs = getComputedStyle(el), A = el.animate([{ transform: el.style.transform || 'none', opacity: cs.opacity }, { transform: to, opacity: op ?? cs.opacity }], { duration: ms || 240, easing: 'cubic-bezier(.2,.8,.25,1)', fill: 'forwards' }); return A.finished.catch(() => {}).then(() => { set(); A.cancel(); });
  }
  baseG() {
    return {
      mini: { can: a => a === 'x' && this.opt('Swipe the mini player', 1), move: (x, y, n) => { const m = n.querySelector('[data-mi]'); m.style.transform = 'translateX(' + x * .8 + 'px)'; m.style.opacity = Math.max(.1, 1 - Math.abs(x) / 210); }, end: (x, y, v, n) => { const m = n.querySelector('[data-mi]'); if (!this.sure(x, v)) return this.glide(m, 'none', 220, 1); const d = x < 0 ? 1 : -1; if (!DB.peek(d)) return this.glide(m, 'none', 220, 1); this.buzz(); this.turn(m, d); } },
      sw: { can: a => a === 'x', move: (x, y, n) => { const k = n.querySelector('.kb'), lo = k.offsetTop, hi = k.parentElement.clientWidth - k.offsetWidth - lo, on = n.getAttribute('aria-checked') === 'true'; k.style.transition = 'none'; n.__l = Math.max(lo, Math.min(hi, (on ? hi : lo) + x)); k.style.left = n.__l + 'px'; }, end: (x, y, v, n) => { const k = n.querySelector('.kb'), lo = k.offsetTop, hi = k.parentElement.clientWidth - k.offsetWidth - lo, on = n.getAttribute('aria-checked') === 'true', to = Math.abs(v) > .4 ? v > 0 : n.__l > (lo + hi) / 2; k.style.transition = ''; k.style.left = ''; if (to !== on) { this.buzz(); this.poke(n); } } },
      seg: { can: a => a === 'x', move: (x, y, n) => { const L = [...n.querySelectorAll('button')], R = n.getBoundingClientRect(), i = Math.max(0, Math.min(L.length - 1, Math.floor((this.gx - R.left) / R.width * L.length))); if (L[i].getAttribute('aria-pressed') !== 'true') { this.buzz(5); this.poke(L[i]); } }, end: () => {} },
      car: { can: a => a === 'x' && this.ptr !== 'touch', move: (x, y, n) => { if (n.__s === undefined) n.__s = n.scrollLeft; n.scrollLeft = n.__s - x; }, end: (x, y, v, n) => { n.__s = undefined; this.fling(n, 'x', -v); } },
      sheet: { can: (a, d) => a === 'y' && d > 0, move: (x, y, n) => { n.closest('section').style.transform = 'translateY(' + Math.max(0, y) + 'px)'; }, end: async (x, y, v, n) => { n = n.closest('section'); if (y < 90 && v < .5) return this.glide(n, 'none'); await this.glide(n, 'translateY(105%)', 180); this.shut(); } }
    };
  }
  /* the title leaves one way and the next one arrives from the other side */
  async turn(m, d) { DB.turning = 1; setTimeout(() => { DB.turning = 0; }, 600); await this.glide(m, 'translateX(' + -d * 150 + 'px)', 110, 0); this.step({ art: this.tok().art }, d); await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))); m.style.transform = 'translateX(' + d * 90 + 'px)'; this.glide(m, 'none', 240, 1); }
  flip(e, d, k) { if (d < 0 && DB.restart()) return; if (!DB.peek(d)) return; const n = e && e.currentTarget && e.currentTarget.closest && e.currentTarget.closest('[data-mini]'); if (n && !this.calm()) this.turn(n.querySelector('[data-mi]'), d); else this.step(k, d); }
  say(t, undo) { if (DB.flash) return DB.flash(t, undo); clearTimeout(this.ty); this.undo = undo || null; this.setState({ toast: t }); this.ty = setTimeout(() => this.setState({ toast: '' }), undo ? 4200 : 2200); }
  /* what you can do with one song */
  songSheet(id, extra) {
    const h = this.a(id), r = DB.S.get(id); if (!r) return; const liked = DB.likes.has(id);
    this.props.sheet({ src: h.src, title: h.song, sub: h.a + (h.t ? ' · ' + h.t : ''), info: [h.fmt + (r.bits ? ' ' + r.bits + '-bit' : '') + (r.sr ? ' / ' + r.sr / 1000 + ' kHz' : ''), h.dur, r.p].join(', '), rows: [
      { l: 'Play next', d: this.P.after, go: () => { const u = DB.wasQ(); DB.next([id]); this.say('Plays after this song', u); } }, { l: 'Add to queue', d: this.P.list, go: () => { const u = DB.wasQ(); DB.add([id]); this.say('Added to queue', u); } },
      { l: liked ? 'Remove from Liked' : 'Like', d: liked ? this.P.heartF : this.P.heart, c: liked ? 'var(--hr)' : '', go: () => this.say(DB.like(id) ? 'Added to Liked' : 'Removed from Liked', () => DB.like(id)) }, { l: 'Add to playlist', d: this.P.save, stay: true, go: () => this.listSheet([id]) },
      { l: 'Go to album', d: this.P.disc, go: this.nav('album', id) }, ...(extra || []), { l: 'Mix from this song', d: this.P.mix, go: this.nav('album', 'mx:s:' + id) }, { l: 'Edit details', d: this.P.edit, go: () => this.editor([id]) }, { l: 'Add or edit lyrics', d: this.P.lyrics, go: () => this.wordsOf(id) },
      { l: DB.noteOf(id) ? 'Edit the note' : 'Add a note', d: this.P.note, s: DB.noteOf(id), stay: true, go: () => this.noteSheet(id) }, ...(id === DB.p.id ? [{ l: 'Practise a part', d: this.P.loop, s: 'Repeat it, slower if you like', go: this.nav('loop', id) }, { l: 'Scratch the cover', d: this.P.disc2, s: 'Turn it like a record', go: this.nav('scratch') }] : []),
      { l: 'Start, end and volume', d: this.P.tune2, s: DB.changed1(id) ? 'Changed for this song' : 'Skip an intro, fix a quiet song', go: this.nav('fit', id) }, { l: 'Cut a ringtone', d: this.P.cut, go: this.nav('ring', id) }, { l: 'Draw a cover', d: this.P.brush, go: this.nav('maker', id) },
      { l: 'Hide this song', d: this.P.hide, go: () => { const n = r.p + '|' + r.n; DB.hide([n], 1); this.say('Hidden from Dante', () => DB.hide([n], 0)); } }, { l: 'Delete from the phone', d: this.P.trash, c: 'var(--hr)', stay: true, go: () => this.eraseSheet([id]) }] });
  }
  /* the files themselves go, so this always asks */
  eraseSheet(ids, then) {
    const n = ids.length, cnt = c => c + (c === 1 ? ' song' : ' songs'), s = n === 1 && DB.S.get(ids[0]); this.props.sheet({ src: s ? DB.src(ids[0]) : '', title: s ? 'Delete this song?' : 'Delete ' + cnt(n) + '?', sub: s ? s.t : 'The files leave the phone for good', text: ['This cannot be undone. To only take them out of Dante, hide them instead.'], rows: [{ l: 'Delete', d: this.P.trash, c: 'var(--hr)', go: async () => { DB.unsel(); const g = await DB.erase(ids); DB.flash(g.length ? cnt(g.length) + ' deleted' : 'Nothing was deleted'); if (g.length && then) then(); } }, { l: 'Cancel', d: this.P.x, go: () => {} }] });
  }
  /* the first time something needs the internet, ask how */
  online(then) { if (DB.net()) return then(); const set = v => () => { DB.put('Use the internet', v); setTimeout(then, 150); }; this.props.sheet({ title: 'Use the internet?', sub: 'Dante is offline until you choose', text: ['Dante sends the song’s name to find lyrics, covers and details. Your music files never leave the phone.'], rows: [{ l: 'On Wi-Fi only', d: this.P.web, go: set('Wi-Fi') }, { l: 'On Wi-Fi and mobile data', d: this.P.web, go: set('Wi-Fi + data') }, { l: 'Stay offline', d: this.P.x, go: () => {} }] }); }
  noteSheet(id) { const o = DB.noteOf(id), s = DB.S.get(id); this.props.sheet({ src: DB.src(id), title: 'Note', sub: s ? s.t : '', input: { ph: 'One line about this song', ok: 'Save', v: o, go: t => { DB.setNote(id, t); this.say('Note saved'); } }, rows: o ? [{ l: 'Remove the note', d: this.P.trash, go: () => { DB.setNote(id, ''); this.say('Note removed', () => DB.setNote(id, o)); } }] : [] }); }
  wordsOf(id, paste) { DB.wk = { k: id, paste }; this.nav('words', id)(); }
  editor(ids, album) { DB.ed = { ids, album }; this.nav('edit', ids.length + ':' + ids[0])(); }
  listSheet(ids) { const n = ids.length + (ids.length === 1 ? ' song' : ' songs'), un = DB.wasL(), done = l => this.say('Added to ' + l.n, un); this.props.sheet({ title: 'Add to playlist', sub: n, input: { ph: 'New playlist name', ok: 'Create', go: t => done(DB.mkList(t, ids)) }, rows: DB.lists.map(l => ({ l: l.n, d: this.P.list, s: DB.many(l.ids.filter(k => DB.S.has(k))), go: () => { l.ids.push(...ids.filter(k => !l.ids.includes(k))); DB.saveLists(); done(l); } })) }); }
  /* the biggest size at which the longest word still fits */
  fitW(words, w, max, weight) { const g = DB.mg = DB.mg || document.createElement('canvas').getContext('2d'); g.font = (weight || 600) + ' 100px ' + '"Google Sans Flex"' + ', Roboto, sans-serif'; return Math.min(max, Math.floor(Math.min(...words.map((x, i) => 100 * (w - (i % 2 ? 44 : 0)) / Math.max(1, g.measureText(x).width))))); }
  /* a name set large, one or two words to a line, every second line pushed in */
  stag(t, w, max) { const W = t.trim().split(/\s+/), n = Math.min(3, W.length), L = []; const per = W.length <= 3 ? 1 : Math.ceil(t.length / 3); let c = ''; for (const x of W) { if (c && (per === 1 || (c + ' ' + x).length > per + 3) && L.length < 2) { L.push(c); c = x; } else c = c ? c + ' ' + x : x; } L.push(c); const s = this.fitW(L, w, max); if (s < 30) return { size: 30, lines: [{ t, x: '0px' }], wrap: 1 }; return { size: s, lines: L.map((x, i) => ({ t: x, x: i % 2 && n > 1 ? '44px' : '0px' })) }; }
  rise(els, d) { if (this.calm()) return; els.forEach((el, i) => el.animate([{ opacity: 0, transform: 'translateY(20px)' }, { opacity: 1, transform: 'none' }], { duration: 620, delay: (d || 0) + i * 80, easing: 'cubic-bezier(.2,.8,.2,1)', fill: 'backwards' })); }
  nav(x, y) { return () => { if (this.props.go) this.props.go(x, y); }; }
  P = IC;
  /* the shape a song's cover is cut to: from its heat and how dense its beat is */
  shapeOf(id) { const s = DB.S.get(id); return this.opt('Player style', 'Shapes') === 'Shapes' ? shape(s && s.circle, s && s.v ? s.v[1] : .5) : shape(0); }
  /* a picture echoed behind itself, line after line */
  echo(k, n = 6) { const p = shape([3, 9, 5, 7, 1, 8, 4][k % 7], .6).slice(8, -1).split(',').map(q => q.trim().split(' ').map(parseFloat)); const d = 'M' + p.map(q => q.map(v => v.toFixed(1)).join(' ')).join('L') + 'Z'; return Array.from({ length: n }, (_, i) => ({ d, t: 'translate(' + (-(i + 1) * 9) + ' ' + (i + 1) * 4 + ')' })); }
  dock(active, k) {
    const s = this.state || {}, on = this.props.playing ?? s.playing ?? true;
    return {
...(k.miniGrad && !THEMES[k.theme] ? { miniBg: k.mp.bg, miniFg: k.mp.tx, miniAc: k.mp.ac, miniOn: k.mp.on, miniS2: k.mp.s2 } : THEMES[k.theme] ? { miniBg: 'var(--pc)', miniFg: 'var(--op)', miniAc: 'var(--ac)', miniOn: 'var(--on)', miniS2: 'var(--sf)' } : { miniBg: 'var(--s2)', miniFg: 'var(--tx)', miniAc: 'var(--ac)', miniOn: 'var(--on)', miniS2: 'var(--s3)' }), miniNx: THEMES[k.theme] ? 'var(--tx)' : 'inherit', playR: on ? '18px' : '26px', miniSh: this.shapeOf(k.art),
      playIcon: on ? this.P.pause : this.P.play, playLabel: on ? 'Pause' : 'Play',
      togglePlay: this.props.togglePlay ?? (() => this.setState({ playing: !on })),
      next: e => this.flip(e, 1, k), prev: e => this.flip(e, -1, k), showDock: !this.props.nodock, tabX: 'translate3d(' + (8 + 364 * (Math.max(0, ['Home', 'Library', 'Search', 'Sound'].indexOf(active)) + .5) / 4 - 32) + 'px,0,0)',
      goPlayer: this.nav('player'), goSearch: this.nav('search'), goSettings: this.nav('settings'), goBack: this.nav('back'),
      tabs: [['Home', 'home', 'home'], ['Library', 'lib', 'library'], ['Search', 'search', 'search'], ['Sound', 'eq', 'eq']].map(x => { const y = x[0] === active; return { label: x[0], d: y && this.P[x[1] + 'F'] || this.P[x[1]], go: this.nav(x[2]), cur: y ? 'page' : 'false', fg: y ? 'var(--os)' : 'var(--mu)', tc: y ? 'var(--tx)' : 'var(--mu)', w: y ? 700 : 500 }; })
    };
  }
  adj(k, d) { return this.a(DB.peek(d) || DB.p.id); }
  step(k, d) { return DB.step(d); }
  segL(list, cur) { return 'calc(3px + (100% - 6px) * ' + Math.max(0, list.indexOf(cur)) / list.length + ')'; }
  segW(list) { return 'calc((100% - 6px) / ' + list.length + ')'; }
  seg(list, cur, pick, k) { return list.map(l => { const y = l === cur; return { label: l, on: y, pick: () => pick(l), fg: y ? 'var(--os)' : 'var(--mu)' }; }); }
