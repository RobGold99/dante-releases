package studio.gezat.dante;

/** Decides how one song goes into the next, and prepares the sound for it. */
final class Mix {
    /** one end of a song: its beat, its loudness, and where the music is. Positions are frames of the whole song */
    static final class Side { double period, first, sure, from, till, loud, start, stop; int bar; public String toString() { return String.format(java.util.Locale.US, "%.2f bpm sure %.2f loud %.3f", 60 * rate / Math.max(1, period), sure, loud); } int rate; }

    static Side side(float[] x, int rate, long at, boolean ending) {
        Side s = new Side(); s.rate = rate; double[] e = Deck.edges(x, rate); double k = rate / 1000.; s.start = at + e[0] * k; s.stop = at + e[1] * k; s.loud = e[2]; int a = (int) (e[0] * k), b = Math.min(x.length, (int) (e[1] * k)); Beat t = Beat.find(java.util.Arrays.copyOfRange(x, a, b), rate);
        if (t != null) { s.period = t.period * k; s.first = at + a + (t.first + t.bar * t.period) * k; s.from = at + a + t.from * k; s.till = at + a + t.till * k; s.sure = t.sure; } return s;
    }

    static final class Shape {
        int mode, len, swap, beat; double v = 1, gain = 1; long at, src; int glide;
        /** how much of the next song has to be decoded, from src on */
        int need(int rate) { return (int) (len * v) + glide + rate * 11; }
        public String toString() { return String.format(java.util.Locale.US, "mode %d, %.1f s, next song at %.3f times its speed, gain %.2f, from frame %d", mode, len / 44100., v, gain, src); }
    }

    static final double SURE = .5;
    /** o: the end of the song that plays, n: the start of the next one, total: how long the first one is */
    static Shape shape(Side o, Side n, int bars, int rate, long total) {
        Shape s = new Shape(); s.gain = Math.max(.5, Math.min(1.5, o.loud / Math.max(1e-4, n.loud))); boolean ob = o.sure >= SURE && o.till - o.from > o.period * 15, nb = n.sure >= SURE;
        if (ob && nb) {
            /* 70 and 140 beats a minute go together: count one of them double */
            double v = n.period / o.period; for (double h : new double[] {1, 2, .5}) { double w = v * h; if (w > .92 && w < 1.087) { s.v = w; double p = o.period; int b = bars; int beats = b * 4; while (beats * p > Math.min(24 * rate, o.till - o.from + p * .5) && beats > 8) beats -= 8 > beats - 8 ? 4 : 8; if (beats * p > o.till - o.from + p * .5) break;
                s.len = (int) Math.round(beats * p); s.at = Math.round(o.till - beats * p); s.beat = (int) Math.round(p); s.swap = (int) Math.round(beats / 2 * p); s.glide = (int) Math.round((Math.abs(w - 1) < 4e-4 ? 0 : 16) * p); s.src = Math.max(0, Math.round(n.from)); return s; } }
        }
        if (ob && nb) { s.mode = 1; s.beat = (int) Math.round(o.period); s.len = s.beat * 6; s.at = Math.round(o.till); if (s.at + s.len / 6 > total) s.at -= Math.round(o.period * 4); s.src = Math.max(0, Math.round(n.from)); s.swap = s.len / 2; return s; }
        /* no steady beat on one side: a plain fade, over the last seconds that still sound */
        s.mode = 2; s.len = (int) Math.min(6.0 * rate, (o.stop - o.start) / 3); s.at = Math.max(0, Math.round(o.stop) - s.len); s.beat = rate / 2; s.swap = s.len / 2; s.src = Math.max(0, Math.round(n.start) - rate / 20); return s;
    }

    /** x: the next song from frame src on, two channels */
    static Deck.Plan render(Shape s, short[] x, int rate) {
        Deck.Plan p = new Deck.Plan(); int[] at = new int[2]; p.mode = s.mode; p.rate = rate; p.len = s.len; p.swap = s.swap; p.beat = s.beat; p.gain = (float) s.gain; p.next = Deck.stretch(x, s.v, s.len, s.glide, rate * 9, rate, at); p.nat = at[0]; p.base = s.src + at[1];
        /* with no stretching the song is untouched from its first frame; hand over only after the blend, and leave room to recognise the place */
        int L = 8192, room = L + 2 * Deck.LAG + 4096; if (p.nat < s.len) { int d = s.len - p.nat; p.nat += d; p.base += d; } long need = room - (p.base - s.src); if (need > 0 && p.base < room) { p.nat += need; p.base += need; }
        p.nrefAt = p.base - room + Deck.LAG; int o = (int) (p.nrefAt - s.src); p.nref = new float[L]; for (int i = 0; i < L; i++) { int j = (o + i) * 2; if (j >= 0 && j + 1 < x.length) p.nref[i] = (x[j] + x[j + 1]) * .5f; } return p;
    }
}
