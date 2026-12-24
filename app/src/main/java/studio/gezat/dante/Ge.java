package studio.gezat.dante;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Ethiopic words in the English spellings people use online, so ጥቁር ሰው and "Tikur Sew" are known to be one song. No Android in here. */
final class Ge {
    private static final String[] ROW = {"h", "l", "h", "m", "s", "r", "s", "sh", "k", "kw", "k", "kw", "b", "v", "t", "ch", "h", "hw", "n", "gn", "", "k", "kw", "h", "hw", "w", "", "z", "zh", "y", "d", "d", "j", "g", "gw", "g", "t", "ch", "p", "ts", "ts", "f", "p"};
    private static final String[] VOW = {"e", "u", "i", "a", "e", "", "o", "wa"};
    static boolean has(String s) { if (s == null) return false; for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= '\u1200' && s.charAt(i) <= '\u135a') return true; return false; }

    /** full: a small "i" between any two bare consonants (tizita); otherwise only where nobody could say it without one (tizta). q: ቀ as q */
    static String roman(String s, boolean full, boolean q) {
        StringBuilder o = new StringBuilder(); int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i); if (c < '\u1200' || c > '\u135a') { o.append(c >= '\u1361' && c <= '\u1368' ? ' ' : c); continue; }
            int r = (c - 0x1200) >> 3, v = c & 7; if (r >= ROW.length) continue; String k = ROW[r]; if (q && (r == 8 || r == 10)) k = "q"; boolean first = i == 0 || !eth(s, i - 1), last = i + 1 >= n || !eth(s, i + 1);
            if (k.isEmpty()) { o.append(v == 0 ? "a" : v == 5 ? (first ? "e" : "") : v == 7 ? "wa" : VOW[v]); continue; }
            if (k.equals("h") && v == 0) { o.append("ha"); continue; } if (k.length() == 2 && k.charAt(1) == 'w' && r != 7) { o.append(k).append(v == 5 ? "i" : v == 7 ? "a" : VOW[v]); continue; }
            o.append(k); if (v != 5) { o.append(VOW[v]); continue; } if (last) continue;
            boolean bare = i > 0 && !first && (s.charAt(i - 1) & 7) == 5 && !vowel(o, k.length()), next = (s.charAt(i + 1) & 7) == 5, end = i + 2 >= n || !eth(s, i + 2); if (full || first || bare || (next && end)) o.append('i');
        }
        return o.toString();
    }
    private static boolean vowel(StringBuilder o, int back) { int i = o.length() - back - 1; return i >= 0 && "aeiou".indexOf(o.charAt(i)) >= 0; }
    private static boolean eth(String s, int i) { char c = s.charAt(i); return c >= '\u1200' && c <= '\u135a'; }

    /** spellings worth asking a website for, most usual first; empty when there is nothing Ethiopic */
    static List<String> ways(String s) { LinkedHashSet<String> l = new LinkedHashSet<>(); if (has(s)) { l.add(roman(s, false, false)); l.add(roman(s, true, false)); l.add(roman(s, false, true)); } return new ArrayList<>(l); }

    /** letters that sound the same, written the same */
    static String same(String s) {
        StringBuilder o = new StringBuilder(s.length()); for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); int v = c & 7, r = c & ~7; if (r == 0x1210 || r == 0x1280) c = (char) (0x1200 + v); else if (r == 0x1220) c = (char) (0x1230 + v); else if (r == 0x12d0) c = (char) (0x12a0 + v); else if (r == 0x1340 && v < 7) c = (char) (0x1338 + v); if (c == '\u1203') c = '\u1200'; if (c == '\u12a3') c = '\u12a0'; o.append(c); } return o.toString();
    }

    /** what is left of a word when spelling habits are taken away: consonants by sound */
    static String bones(String s) {
        s = (has(s) ? roman(s, false, false) : s).toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", ""); s = s.replace("ph", "f").replaceAll("tch|ch", "C").replace("sh", "X").replace("zh", "j").replaceAll("t[sz]", "s").replace("th", "t").replace("kh", "h").replaceAll("gn|ny", "n").replaceAll("[qc]", "k");
        return s.replaceAll("[aeiouwy]", "").replaceAll("([a-zA-Z])\\1+", "$1").trim();
    }
}
