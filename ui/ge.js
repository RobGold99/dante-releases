// Ethiopic letters and the many ways people spell them with English letters: "tizita", "tizeta" and ትዝታ are the same word here.
const ROW = ['h', 'l', 'h', 'm', 's', 'r', 's', 'x', 'k', 'kw', 'k', 'kw', 'b', 'v', 't', 'c', 'h', 'hw', 'n', 'n', '', 'k', 'kw', 'h', 'hw', 'w', '', 'z', 'j', 'y', 'd', 'd', 'j', 'g', 'gw', 'g', 't', 'c', 'p', 's', 's', 'f', 'p'];
/* which English vowels stand for each of the seven orders; a space means it may be left out */
const VOW = ['eau', 'uo', 'iey', 'ae', 'eiy', ' ieuo', 'ou', 'a'];
export const eth = s => /[\u1200-\u135a]/.test(s);
const flat = s => s.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
/* one word as [consonant, vowels it may take] */
const fidel = w => { const o = []; for (const ch of w) { const n = ch.charCodeAt(0) - 0x1200; if (n < 0 || n > 0x15a) continue; const r = ROW[n >> 3], v = n & 7; if (r === undefined) continue; if (r.length === 2) o.push([r[0], ' '], ['w', v === 0 ? 'eau' : VOW[v]]); else if (v === 7 && r) o.push([r, ' u'], ['w', 'a']); else o.push([r, (r === 'h' || !r) && !v ? 'ae' : VOW[v]]); } return o; };
/* the same for a word typed in English letters, as [consonant, the vowel that was typed] */
const latin = w => {
  w = w.replace(/[^a-z]/g, '').replace(/ph/g, 'f').replace(/tch|ch/g, 'C').replace(/sh/g, 'X').replace(/zh/g, 'j').replace(/t[sz]/g, 's').replace(/th/g, 't').replace(/kh/g, 'h').replace(/gn|ny/g, 'n').replace(/[qc]/g, 'k').replace(/x/g, 'ks').replace(/C/g, 'c').replace(/X/g, 'x')
    .replace(/([b-df-hj-np-tvwxz])\1+/g, '$1').replace(/([aeou])i(?=[b-df-hj-np-tv-z]|$)/g, '$1y').replace(/i([aeou])/g, 'iy$1').replace(/u([aei])/g, 'w$1').replace(/([^aeiouy])y(?![aeiou])/g, '$1i');
  const o = []; for (let i = 0; i < w.length;) { let c = ''; if (!'aeiou'.includes(w[i])) c = w[i++]; let v = ''; while (i < w.length && 'aeiou'.includes(w[i])) v += w[i++]; o.push([c, v]); } return o;
};
/* does an English spelling stand for the start of this Ethiopic word? */
const start = (L, E, whole) => { if (!L.length || L.length > E.length || (whole && L.length !== E.length)) return false; return L.every(([c, v], i) => { const [C, V] = E[i], end = i === L.length - 1; if (c !== C && !(end && !v && ((c === 's' && C === 'x') || (c === 'k' && C === 'c')))) return false; return v ? V.includes(v[0]) : V.includes(' ') || end; }); };
const same = s => s.replace(/[\u1210-\u1216\u1280-\u1286]/g, c => String.fromCharCode(0x1200 + (c.charCodeAt(0) & 7))).replace(/[\u1220-\u1227]/g, c => String.fromCharCode(0x1230 + (c.charCodeAt(0) & 7))).replace(/[\u12d0-\u12d6]/g, c => String.fromCharCode(0x12a0 + (c.charCodeAt(0) & 7))).replace(/[\u1340-\u1346]/g, c => String.fromCharCode(0x1338 + (c.charCodeAt(0) & 7))).replace(/ሃ/g, 'ሀ').replace(/ኣ/g, 'አ');
export const fold = s => same(flat(s || ''));
/* English words that would otherwise match half the library */
const EN = new Set('the an and of to in on is it me my be so no we he she you do go at us up'.split(' '));
const parts = s => s.split(/[^\p{L}\p{N}']+/u).filter(Boolean);
/* a question asked many times: every word must be found, as typed or by how it sounds */
export const asker = q => {
  const W = parts(fold(q)).map(w => ({ w, e: eth(w), t: eth(w) ? fidel(w) : latin(w) })), cache = asker.c = asker.c || new Map(); if (cache.size > 60000) cache.clear();
  const toks = w => { let t = cache.get(w); if (!t) cache.set(w, t = eth(w) ? fidel(w) : latin(w)); return t; };
  return text => { const f = fold(text); let P; return W.length > 0 && W.every(({ w, e, t }) => f.includes(w) || (eth(f) !== e || (e && /[a-z]/.test(f)) ? (P = P || parts(f)).some(x => eth(x) !== e && (e ? start(toks(x), t, false) && toks(x).length >= Math.min(t.length, 2) && toks(x).length === t.length : !EN.has(w) && w.length > 1 ? start(t, toks(x)) : false)) : false)); };
};
/* spelling slips between two English spellings: used only when nothing else matched */
export const loose = q => { const W = parts(fold(q)).filter(w => !eth(w)).map(latin), near = (a, b) => !a || !b || 'eiy'.includes(a[0]) && 'eiy'.includes(b[0]) || 'ou'.includes(a[0]) && 'ou'.includes(b[0]) || 'ae'.includes(a[0]) && 'ae'.includes(b[0]) || a[0] === b[0]; return text => W.length > 0 && W.every(t => t.length > 1 && parts(fold(text)).some(x => { if (eth(x)) return false; const y = latin(x); return y.length === t.length && t.every(([c, v], i) => c === y[i][0] && near(v, y[i][1])); })); };
/* the same question for long texts: plain words first, and for Ethiopic lyrics by sound, word by word */
export const wordAsker = q => {
  const W = parts(fold(q)), F = fold(q).trim(), many = W.length > 1; const L = W.filter(w => !eth(w)).map(latin), snd = f => { const P = parts(f); if (!eth(f) || L.length !== W.length) return false; for (let i = 0; i + L.length <= P.length; i++) if (L.every((t, j) => t.length > 1 && start(t, asker.fd(P[i + j]), j < L.length - 1))) return true; return false; };
  return { quick: f => F.length > 2 && (f.includes(F) || (many && F.length > 6 && snd(f)) || (!many && F.length > 3 && snd(f))), any: f => W.some(w => f.includes(w)) };
};
asker.fd = w => { const c = asker.c = asker.c || new Map(); let t = c.get(w); if (!t) { if (c.size > 60000) c.clear(); c.set(w, t = fidel(w)); } return t; };
