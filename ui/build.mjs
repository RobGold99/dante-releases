// Turns the screen templates in ui/screens into one Preact bundle for the Android app.
import fs from 'node:fs'; import path from 'node:path'; import * as esbuild from 'esbuild'; import { parseDocument } from 'htmlparser2';
const U = path.dirname(new URL(import.meta.url).pathname), R = f => fs.readFileSync(path.join(U, f), 'utf8'), dev = process.argv.includes('--dev');
const OUT = dev ? path.join(U, '../dist-dev') : path.join(U, '../app/src/main/assets/www');
const { SPRING } = await import('./themes.js'); const sh = R('shared.js'), I = JSON.parse(R('icons.json'));
const L = JSON.parse(R('logo.json'));
const logo = (_, k, w) => `<svg aria-hidden="true" width="${w}" height="${Math.round(w * .786)}" viewBox="0 0 548.33 430.93" style="flex: none; display: block">` + L.map(([, d], i) => `<path ${k === 'pulse' ? `class="ly${i}" ` : ''}d="${d}" fill="${k === 'mono' ? 'currentColor' : `var(--l${i + 1})`}"${k === 'mono' ? ` opacity="${[.45, .7, 1][i]}"` : ''}></path>`).join('') + '</svg>';
// Material Symbols, filled with the text colour; "f" picks the solid version when there is one
const ico = (_, f, n, s = '24') => `<svg aria-hidden="true" width="${s}" height="${s}" viewBox="0 -960 960 960" fill="currentColor" style="flex: none; display: block"><path d="${(f === 'f' && I[n + 'F']) || I[n] || `{{ ${n} }}`}"></path></svg>`;
const IB = 'width: 48px; height: 48px; border: 0; padding: 0; background: none; color: inherit; display: grid; place-items: center; cursor: pointer; flex: none';
const root = R('root.html'), css = root.slice(root.indexOf('<style>'), root.indexOf('<div class="amb"'));
function markup(H, mk) {
  const rt = root.replace('{{ROOTH}}', 'tall' in H ? 'box-sizing: border-box; min-height: 915px' : 'height: 915px');
  let b = 'noroot' in H ? mk : rt + mk + ('dock' in H ? '<sc-if value="{{showDock}}">' + R('dock.html') + '</sc-if>' : '') + R('toast.html') + '</div>';
  b = b.replaceAll('[[ROWS]]', R('rows.html')).replaceAll('[[CSS]]', css).replaceAll('[[DOCK]]', R('dock.html')).replaceAll(' role="switch"', ' data-g="sw" role="switch"').replaceAll('[[IB]]', IB);
  b = b.replace(/\[\[(logo|mono|pulse):(\d+)\]\]/g, logo).replace(/\[\[(i|f):([\w.]+):?(\d+)?\]\]/g, ico);
  // phone fit: real height instead of 915, and room for tall status bars; covers follow the corner setting
  b = b.replaceAll('915px', 'var(--H,915px)').replace(/top: 44px/g, 'top: calc(44px + var(--st,0px))').replace(/padding: (44|52)px/g, 'padding: calc($1px + var(--st,0px))');
  return b.replace(/<img [^>]*>/g, t => t.replace(/border-radius: (\d+)px/, 'border-radius: calc($1px*var(--cr,1))').replace('<img ', '<img decoding="async" '));
}
const camel = s => s.replace(/-(\w)/g, (_, c) => c.toUpperCase());
/* names of songs, artists and lines of lyrics are never translated */
const RAW = /^(\w+\.)?(song|a|by1|ly)$|^now\.|^l\.t$|^sh\.info$/, WORDS = new Set();
function gen(nodes, scope) {
  const ex = s => { s = s.trim(); return scope.includes(s.split('.')[0]) ? s : '$.' + s; };
  const str = s => { const w = /^\{\{([^}]+)\}\}$/.exec(s); if (w) return ex(w[1]); return s.includes('{{') ? '`' + s.replace(/[`\\]/g, '\\$&').replace(/\$\{/g, '\\${').replace(/\{\{([^}]+)\}\}/g, (_, x) => '${' + ex(x) + '}') + '`' : JSON.stringify(s); };
  const kids = n => gen(n.children, scope), out = [];
  for (const n of nodes) {
    if (n.type === 'comment') continue;
    if (n.type === 'text') { if (!n.data.trim() && (n.data.includes('\n') || !n.data)) continue; for (const p of n.data.replace(/^\n+|\n+$/g, '').split(/(\{\{[^}]+\}\})/)) if (p) out.push(p.startsWith('{{') ? (RAW.test(p.slice(2, -2).trim()) ? ex(p.slice(2, -2)) : `T(${ex(p.slice(2, -2))})`) : /[A-Za-z]{2}/.test(p) ? (WORDS.add(p.trim()), `T(${JSON.stringify(p)})`) : JSON.stringify(p)); continue; }
    const A = n.attribs;
    if (n.type === 'style') { out.push(`h("style",null,${JSON.stringify(n.children.map(c => c.data).join(''))})`); continue; }
    if (n.name === 'sc-if') { out.push(`(${str(A.value)}?h(F,null,${kids(n)}):null)`); continue; }
    if (n.name === 'sc-for') { out.push(`(${str(A.list)}||[]).map((${A.as},$i)=>h(F,{key:${A.key || '$i'}},${gen(n.children, [...scope, A.as])}))`); continue; }
    if (A.class === 'amb') { const st = A.style, m = /;?\s*background: (\{\{[^}]+\}\})/.exec(st); out.push(`h(Amb,{bg:${str(m[1])},style:S(${str(st.replace(m[0], '') + '; width: 100%; height: 100%; display: block')})})`); continue; }
    if (A.class === 'duo') { out.push(`h(Duo,{src:${str(A.src)},duo:${str(A.duo)},bg:${str(A.bg)},ac:${str(A.ac)},H:${str(A.h)},tt:${str(A.tt)},style:S(${str(A.style)})})`); continue; }
    const imp = n.name === 'dc-import', P = [];
    for (const [k, v] of Object.entries(A)) {
      if (k.startsWith('hint-') || (imp && k === 'name')) continue;
      if (imp) { P.push(`${camel(k)}:${str(v)}`); continue; }
      const key = k === 'onChange' ? 'onInput' : k;
      P.push(`${JSON.stringify(key)}:${k === 'style' ? `S(${str(v)})` : k === 'hidden' ? 'true' : k === 'aria-label' || k === 'placeholder' ? (v.includes('{{') || WORDS.add(v), `T(${str(v)})`) : str(v)}`);
    }
    out.push(`h(${imp ? 'C.' + A.name : JSON.stringify(n.name)},{${P.join(',')}}${n.children.length ? ',' + kids(n) : ''})`);
  }
  return out.join(',') || 'null';
}
const names = fs.readdirSync(path.join(U, 'screens')).filter(f => f.endsWith('.html')).map(f => f.slice(0, -5));
let js = `import{h,Fragment as F,Component as K,render}from'preact';import{DB}from'../db.js';import{journey,SECS}from'../more.js';import{party,WILD,apart2,cover,DAY}from'../fun.js';import{asker,loose,wordAsker}from'../ge.js';import{T,setLang,LANGS}from'../lang.js';import{card}from'../card.js';import{MON}from'../next.js';import{THEMES,CANDY,lean,shape,spring}from'../themes.js';const SEEDS=Object.fromEntries(Object.entries(THEMES).map(x=>[x[0],x[1].seed])),LIGHTS=Object.fromEntries([['light',1],...Object.entries(THEMES).filter(x=>x[1].L).map(x=>[x[0],1])]);import{stats,dur,HEAT}from'../smart.js';import{draw,month,pages,due}from'../wrapped.js';import{ACT,WAIT,reportSheet,backupNow,restoreFrom,phoneSheet,SHORT}from'../actions.js';
const M=new Map(),S=s=>{let o=M.get(s);if(o)return o;if(M.size>3000)M.clear();o={};for(const p of s.split(/;(?![^(]*\\))/)){const i=p.indexOf(':');if(i>0){const v=p.slice(i+1).trim();if(v)o[p.slice(0,i).trim()]=v}}M.set(s,o);return o};
const C={};window.C=C;import{Amb as mkAmb,Duo as mkDuo}from'../ambient.js';const Amb=mkAmb(K,h,DB),Duo=mkDuo(K,h,()=>DB.busy);const LOGO=${JSON.stringify(L.map(x => x[1]))};const IC=${JSON.stringify(I)};\n`;
for (const n of names) {
  const s = R(`screens/${n}.html`), a = s.indexOf('\n---\n'), b = s.indexOf('\n===\n'), H = Object.fromEntries(s.slice(0, a).split('\n').map(l => l.split(': ')));
  const doc = parseDocument(markup(H, s.slice(a + 5, b)), { lowerCaseAttributeNames: false, lowerCaseTags: false, recognizeSelfClosing: true, decodeEntities: true });
  js += `C.${n}=class extends K{\n${'noshared' in H ? '' : sh}${s.slice(b + 5)}\nrender(){const $=this.renderVals();return h(F,null,${gen(doc.children, [])})}\n};\n`;
}
if (process.argv.includes('--words')) fs.writeFileSync('/tmp/words.json', JSON.stringify([...WORDS]));
js += `window.setLang=setLang;setLang(DB.opt('Language','English'));DB.boot().then(()=>render(h(C.Prototype),document.getElementById('app')));`;
fs.writeFileSync(path.join(U, 'am.js'), R('am.head.js').replace('const n1 = (w, a) => w;\n', '') + 'export const AM = ' + JSON.stringify(Object.fromEntries(R('am.txt').split('\n').filter(l => l.includes('|')).map(l => l.split('|')))) + ';\n');
fs.mkdirSync(path.join(U, 'gen'), { recursive: true }); fs.writeFileSync(path.join(U, 'gen/app.js'), js);
fs.mkdirSync(OUT, { recursive: true });
await esbuild.build({ entryPoints: [path.join(U, 'gen/app.js')], bundle: true, minify: !dev, target: 'chrome100', outfile: path.join(OUT, 'app.js'), legalComments: 'none', charset: 'utf8' });
// test builds only: the same code for the 2019 web view inside the Android 10 test phone
if (!dev) { const O = path.join(U, '../app/src/debug/assets/www'); fs.mkdirSync(O, { recursive: true }); await esbuild.build({ entryPoints: [path.join(U, 'gen/app.js')], bundle: true, minify: true, target: 'chrome74', outfile: path.join(O, 'app-old.js'), legalComments: 'none', charset: 'utf8', logLevel: 'error', banner: { js: `(function(){var A=Object.getPrototypeOf(document.documentElement.animate([{opacity:1},{opacity:1}],1));if(!('finished' in A))Object.defineProperty(A,'finished',{get:function(){var t=this;return t.__f=t.__f||new Promise(function(r){t.addEventListener('finish',r);t.addEventListener('cancel',r)})}});if(!Element.prototype.getAnimations)Element.prototype.getAnimations=function(){return[]};if(![].at)Array.prototype.at=function(i){return this[i<0?this.length+i:i]};if(!''.replaceAll)String.prototype.replaceAll=function(a,b){return this.split(a).join(b)};var C=CanvasRenderingContext2D.prototype;if(!C.roundRect)C.roundRect=C.rect})();` } }); }
fs.copyFileSync(path.join(U, 'phones.txt'), path.join(OUT, 'phones.txt')); fs.cpSync(path.join(U, 'fonts'), OUT, { recursive: true });
// covers for songs without artwork: the logo in Material tones, three colour sets
[['#3b4600', '#7c8f1c', '#a9c24a', '#e3f0ad'], ['#0f4b46', '#1f8279', '#46c1b3', '#c3f5ec'], ['#473668', '#7a62ad', '#a98fe0', '#ecdcff']].forEach(([bg, ...T], i) => fs.writeFileSync(path.join(OUT, `cover${i}.svg`), `<svg xmlns="http://www.w3.org/2000/svg" width="600" height="600" viewBox="0 0 600 600"><rect width="600" height="600" fill="${bg}"/><g transform="translate(125 163) scale(.638)">${L.map(([, d], j) => `<path d="${d}" fill="${T[j]}"/>`).join('')}</g></svg>`));
// Material cover shapes: cookie, clover, soft burst and a leaning pill, as outlines inside a 1 by 1 box
const polar = f => { const P = Array.from({ length: 144 }, (_, i) => { const t = i / 144 * 2 * Math.PI, r = f(t); return [r * Math.cos(t), r * Math.sin(t)]; }), m = Math.max(...P.flat().map(Math.abs)); return 'M' + P.map(p => p.map(v => (.5 + v / m / 2).toFixed(4)).join(' ')).join('L') + 'Z'; };
const pill = () => { const P = []; for (let i = 0; i < 144; i++) { const t = i / 144 * 2 * Math.PI, d = Math.cos(t) >= 0 ? .52 : -.52; const x = Math.cos(t) + d, y = Math.sin(t), a = -Math.PI / 4; P.push([x * Math.cos(a) - y * Math.sin(a), x * Math.sin(a) + y * Math.cos(a)]); } const m = Math.max(...P.flat().map(Math.abs)); return 'M' + P.map(p => p.map(v => (.5 + v / m / 2).toFixed(4)).join(' ')).join('L') + 'Z'; };
const shapes = [polar(t => 1 + .06 * Math.cos(9 * t)), polar(t => 1 + .19 * Math.cos(4 * t)), polar(t => 1 + .1 * Math.cos(6 * t + Math.PI / 2)), pill()].map((d, i) => `<clipPath id="s${i + 1}" clipPathUnits="objectBoundingBox"><path d="${d}"/></clipPath>`).join('');
fs.writeFileSync(path.join(OUT, 'index.html'), `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=412, user-scalable=no"><title>Dante</title><style>
@font-face{font-family:'Google Sans Flex';src:url(google-sans-flex.woff2) format("woff2");font-weight:1 1000;font-stretch:25% 151%}
${['bg','sf','s2','s3','tx','mu','ac','on','pc','op','sc','os','tc','ot','l1','l2','l3','dk','gl'].map(v => `@property --${v}{syntax:'<color>';inherits:true;initial-value:#111114}`).join('')}
@supports (transition-timing-function:linear(0,1)){:root{--sp:${SPRING}}}
html,body{margin:0;height:100%;background:#000;overflow:hidden;-webkit-tap-highlight-color:transparent}button{-webkit-tap-highlight-color:transparent}button:focus:not(:focus-visible){outline:0}
#reach{position:fixed;left:0;top:0;width:100%;place-items:center;opacity:.8}
html.lite .gb,html.noblur .gb{-webkit-backdrop-filter:none!important;backdrop-filter:none!important}
</style></head><body><svg width="0" height="0" aria-hidden="true" style="position:absolute"><defs>${shapes}</defs></svg><div id="reach" style="display:none"><svg width="36" height="36" viewBox="0 -960 960 960" fill="currentColor"><path d="${I.down}" transform="rotate(180 480 -480)"/></svg></div><div id="app"></div>${dev ? '<script src="mock.js"></script>' : ''}<script src="app.js"></script><script>if(!window.DB)(function(){var s=document.createElement('script');s.src='app-old.js';s.onerror=function(){document.getElementById('app').innerHTML='<p style="margin:0;padding:120px 32px;color:#f1f2e6;font:20px/1.5 Roboto,sans-serif">Dante needs a newer <b>Android System WebView</b>.<br><br>Open Google Play, search for it, tap Update, then open Dante again.</p>'};document.body.appendChild(s)})()</script></body></html>`);
if (dev) { fs.copyFileSync(path.join(U, 'mock.js'), path.join(OUT, 'mock.js')); fs.cpSync(path.join(U, 'art'), path.join(OUT, 'art'), { recursive: true }); }
console.log('built', names.length, 'screens to', path.relative(process.cwd(), OUT));
