package studio.gezat.dante;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Decides whether a song found online really is the song on the phone. When in doubt the answer is no. No Android in here, so it can be tested on a computer. */
final class Match {
    /** letters and digits only, no accents, no "(Official Video)", "feat. ...", "- Remastered 2011" */
    static String plain(String s) {
        if (s == null) return ""; s = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replace('’', '\'').replace("&", " and ").replace("ß", "ss").replace("ø", "o").replace("æ", "ae");
        s = s.replaceAll("[(\\[][^)\\]]*\\b(official|video|audio|lyrics?|remaster(ed)?|feat\\.?|ft\\.?|featuring|with|hd|hq|mono|stereo|album version|single version|radio edit|explicit|bonus)\\b[^)\\]]*[)\\]]", " ").replaceAll("\\s[-–—]\\s.*\\b(remaster(ed)?|mono|stereo|single version|album version|radio edit)\\b.*$", " ").replaceAll("\\s(feat\\.?|ft\\.?|featuring)\\s.*$", " ");
        return s.replace("'", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
    /** takes, covers and edits that share a name but not a recording */
    static String kind(String s) { s = s == null ? "" : s.toLowerCase(Locale.ROOT); StringBuilder b = new StringBuilder(); for (String k : new String[]{"live", "remix", "acoustic", "instrumental", "karaoke", "demo", "cover", "slowed", "sped up", "reprise", "unplugged", "extended"}) if (s.matches(".*(?<!\\p{L})" + k + "(?!\\p{L}).*")) b.append(k).append(' '); return b.toString(); }

    /** 0 to 1, by shared letter pairs */
    static double like(String a, String b) {
        boolean x1 = Ge.has(a), x2 = Ge.has(b); if (x1 != x2) { double m = 0; for (String w : Ge.ways(x1 ? a : b)) m = Math.max(m, pairs(w, x1 ? b : a)); String p = Ge.bones(plain(a)), q = Ge.bones(plain(b)); return p.length() > 1 && p.equals(q) ? Math.max(m, .9) : m; }
        return x1 ? pairs(Ge.same(a), Ge.same(b)) : pairs(a, b);
    }
    private static double pairs(String a, String b) {
        a = plain(a); b = plain(b); if (a.isEmpty() || b.isEmpty()) return 0; if (a.equals(b)) return 1; String x = a.replace(" ", ""), y = b.replace(" ", ""); if (x.equals(y)) return 1; if (x.length() < 3 || y.length() < 3) return 0;
        Map<String, Integer> m = new HashMap<>(); for (int i = 0; i + 1 < x.length(); i++) m.merge(x.substring(i, i + 2), 1, Integer::sum); int c = 0; for (int i = 0; i + 1 < y.length(); i++) { String p = y.substring(i, i + 2); Integer n = m.get(p); if (n != null && n > 0) { m.put(p, n - 1); c++; } } return 2. * c / (x.length() + y.length() - 2);
    }
    private static boolean bone(String a, String b) { a = Ge.bones(plain(a)); b = Ge.bones(plain(b)); return a.length() > 2 && a.equals(b); }
    /** any of the credited names, or the whole credit */
    static double artist(String mine, List<String> theirs) {
        double b = 0; List<String> A = new ArrayList<>(); A.add(mine); for (String p : mine.split("(?i)\\s*(?:;|/|,|&|\\bfeat\\.?|\\bft\\.?|\\bfeaturing|\\bx\\b|\\band\\b)\\s*")) if (p.length() > 1) A.add(p);
        for (String a : A) for (String t : theirs) b = Math.max(b, like(a.replaceAll("(?i)^the\\s+", ""), t.replaceAll("(?i)^the\\s+", ""))); return b;
    }

    /** how sure: 0 means no. lengths in milliseconds, 0 when unknown */
    static double sure(String t, String a, long d, String t2, List<String> a2, long d2) {
        if (!kind(t).equals(kind(t2))) return 0; double x = like(t, t2), y = artist(a, a2); long gap = d2 <= 0 || d <= 0 ? -1 : Math.abs(d - d2);
        /* Tizita or Tizeta, Gossaye or Gosaye: one habit of spelling is forgiven when the length is the same too */
        if (gap >= 0 && gap < 3000) { if (x < .86 && x > .15 && bone(t, t2)) x = .88; if (y < .8 && y > .45) for (String o : a2) if (bone(a, o)) y = .82; }
        if (x < .86 || y < .8) return 0; long off = d2 <= 0 || d <= 0 ? -1 : Math.abs(d - d2); if (off > 12000) return 0; return x * .45 + y * .35 + (off < 0 ? -.1 : off < 2500 ? .2 : off < 6000 ? .15 : .08);
    }

    /** the title someone already has, when only the extras differ */
    static String title(String mine, String found) { return mine != null && !mine.isEmpty() && !mine.equals(mine.toLowerCase(Locale.ROOT)) && plain(mine).equals(plain(found)) ? mine : found; }

    /** near enough to offer as a choice, never to use without asking */
    static double near(String t, String a, String t2, List<String> a2) { return like(t, t2) * .6 + artist(a, a2) * .4; }

    /** collections, by name */
    static boolean many(String title) { return title != null && title.matches("(?i).*\\b(essentials?|greatest|best of|hits|anthology|collection|now that|karaoke|tribute|workout|summer|party|nye|new year.?s|playlist|top \\d+|\\d0s|remixe[sd]|anniversary|drumless)\\b.*"); }

    /** which of its releases to name as the album: the one the file already names, else an official studio album, else a single, never a compilation when there is a choice */
    static double release(String mine, String title, String type, List<String> second, String status, String date) {
        double s = 0; if (mine != null && !mine.isEmpty()) s += like(mine, title) > .85 ? 20 : -4; String k = type == null ? "" : type.toLowerCase(Locale.ROOT); s += k.equals("album") ? 5 : k.equals("ep") ? 4 : k.equals("single") ? 3 : 0;
        for (String x : second) { x = x.toLowerCase(Locale.ROOT); s -= x.equals("soundtrack") ? 1.5 : x.equals("compilation") || x.equals("dj-mix") || x.equals("mixtape/street") ? 5 : x.equals("live") || x.equals("remix") ? 3 : 2; }
        s += status == null || status.isEmpty() ? 0 : status.equalsIgnoreCase("Official") ? 2 : -4; int y = 0; try { y = Integer.parseInt(date.substring(0, 4)); } catch (Exception e) { /* no year */ } if (many(title)) s -= 5; s += y == 0 ? -3 : (2100 - y) / 200.; return s;
    }
}
