// The app's language. English unless chosen otherwise in Settings; the phone's own language is never followed.
import { AM, AMP } from './am.js';
export const LANGS = ['English', 'አማርኛ'];
let on = false; const seen = new Map();
export const setLang = l => { on = l === LANGS[1]; seen.clear(); if (typeof document !== 'undefined') document.documentElement.lang = on ? 'am' : 'en'; };
const find = s => { const d = AM[s]; if (d !== undefined) return d; for (const [r, f] of AMP) { const m = r.exec(s); if (m) return typeof f === 'string' ? f.replace(/\$(\d)/g, (_, i) => m[i] ?? '') : f(m, T); } return s; };
/* every word on the screen passes through here; what has no translation stays as it is */
export function T(s) {
  if (!on || typeof s !== 'string' || !s) return s; let v = seen.get(s); if (v !== undefined) return v;
  const t = s.trim(); if (window.miss && t && find(t) === t) window.miss.add(t); v = t ? s.replace(t, () => find(t)) : s; if (seen.size > 4000) seen.clear(); seen.set(s, v); return v;
}
if (typeof window !== 'undefined') window.T = T;
