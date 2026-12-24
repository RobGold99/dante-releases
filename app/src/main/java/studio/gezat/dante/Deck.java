package studio.gezat.dante;

import java.nio.ByteBuffer;

/**
 * The DJ. The player's sound runs through here on its way out. When a blend is due, the start of the next song, stretched to the tempo of this one,
 * is laid over it to the exact sample; the basses trade places in the middle; then the player is hurried forward to the point the next song has reached
 * and takes over without a seam. Nothing here knows about Android, so all of it can be tried on a desk.
 */
final class Deck {
    /** everything worked out beforehand, off the playback thread. All positions are frames at the house rate, two channels */
    static final class Plan {
        /** 0 beats matched, 1 the old song echoes away, 2 a plain fade */
        int mode; int rate; long at, total; int len, swap, beat; float gain = 1;
        /** the next song as it will sound from the first moment of the blend on; from frame nat it runs untouched, and that frame is frame base of the song */
        short[] next; int nat; long base;
        /** a piece of each song as decoded here, to find the same spot in what the player decodes */
        float[] ref; long refAt; float[] nref; long nrefAt; double err;
    }

    private static final int PLAY = 0, MIX = 1, HURRY = 2; static final int EASE = 8, JOIN = 512, LAG = 6000;
    volatile Plan plan; volatile boolean busy; volatile long skipped; volatile String told = "";
    private int state = PLAY, inRate, ch, rate; private long n; private boolean fresh; private Plan p; private int i, join; private long shift; private boolean found; private float ease = 1; private double pace, due; short[] o = new short[16384]; private int on;
    private float[] cap = new float[0]; private int capN; private final Biquad lo = new Biquad(), ln = new Biquad(), eh = new Biquad(); private float[] echo = new float[0], hist = new float[0]; private int hw; private float lim = 1; private Bend bend;

    /** the last seconds that went through, one channel, so a spot can be recognised in them */
    private final float[] ring = new float[1 << 17]; private volatile long rn;

    /** a new stretch of sound begins. smooth: it follows the last one without a break */
    void begin(int inRate, int ch, int rate, boolean smooth) {
        this.inRate = inRate; this.ch = ch; this.rate = rate; n = 0; bend = inRate == rate ? null : new Bend(inRate, rate); skipped = 0; synchronized (ring) { rn = 0; }
        if (smooth && (state == MIX || state == HURRY)) { state = HURRY; fresh = true; found = false; capN = 0; shift = 0; pace(p.base); } else { if (state != PLAY) told = "cut"; state = PLAY; p = null; plan = null; busy = false; join = 0; ease = 1; if (hist.length != rate * 2 * 2) hist = new float[rate * 2 * 2]; hw = 0; }
    }

    /** where in this stretch frame 'at' of the song sits, given a piece of the song and a guess; -1 when it is not there. Called from outside while music runs */
    long spot(float[] ref, long guess) {
        int L = ref.length; float[] w = new float[L + 2 * LAG]; long have; synchronized (ring) { have = rn; long a = guess - LAG; if (a < Math.max(0, have - ring.length + 4096) || a + w.length > have) return -1; for (int j = 0; j < w.length; j++) w[j] = ring[(int) ((a + j) & (ring.length - 1))]; }
        double[] r = match(w, ref); return r[1] < .9 ? -1 : guess - LAG + (long) r[0];
    }
    long seen() { return rn; }

    /** where ref sits inside w, and how alike the two are */
    static double[] match(float[] w, float[] ref) {
        int L = ref.length, S = w.length - L; double er = 1e-9; for (float v : ref) er += v * v; double best = -1; int at = 0;
        /* first by every fourth sample of a smoothed copy, then sample by sample around the best few */
        int D = 4; float[] a = thin(w, D), b = thin(ref, D); int l = b.length, s = a.length - l; double eb = 1e-9; for (float v : b) eb += v * v; double[] c = new double[s + 1]; double ea = 0; for (int j = 0; j < l; j++) ea += a[j] * a[j];
        for (int o = 0; o <= s; o++) { double t = 0; for (int j = 0; j < l; j++) t += a[o + j] * b[j]; c[o] = t / Math.sqrt((ea + 1e-9) * eb); if (o < s) ea += a[o + l] * a[o + l] - a[o] * a[o]; }
        for (int q = 0; q < 6; q++) { int m = 0; for (int o = 1; o <= s; o++) if (c[o] > c[m]) m = o; if (c[m] <= -1) break; int f = m * D; for (int o = Math.max(0, f - 8); o <= Math.min(S, f + 8); o++) { double t = 0, e = 1e-9; for (int j = 0; j < L; j++) { t += w[o + j] * ref[j]; e += w[o + j] * w[o + j]; } t /= Math.sqrt(e * er); if (t > best + 1e-6) { best = t; at = o; } } for (int o = Math.max(0, m - 6); o <= Math.min(s, m + 6); o++) c[o] = -2; if (best > .999) break; }
        return new double[] {at, best};
    }
    private static float[] thin(float[] x, int d) { float[] y = new float[x.length / d]; for (int j = 0; j < y.length; j++) { float s = 0; for (int q = 0; q < d; q++) s += x[j * d + q]; y[j] = s / d; } return y; }

    /* the prepared sound has to last until it runs untouched and the player has caught up: how much of it goes out per frame thrown away */
    private void pace(long left) { pace = Math.max(1. / EASE, (p.nat - i) / (double) Math.max(1, left)); }

    /** 16-bit sound in, 16-bit stereo out at the house rate, into o; answers how many frames came out */
    int run(ByteBuffer in, int frames) {
        on = 0; if (bend != null) { bend.put(in, frames, ch); float[] l = bend.l, r = bend.r; int m = bend.n; for (int j = 0; j < m; j++) one(l[j], r[j]); bend.n = 0; return on / 2; }
        for (int j = 0; j < frames; j++) { float l = in.getShort(), r = ch > 1 ? in.getShort() : l; for (int c = 2; c < ch; c++) in.getShort(); one(l, r); } return on / 2;
    }
    private void put(float l, float r) { if (on + 2 > o.length) o = java.util.Arrays.copyOf(o, o.length * 2); o[on++] = (short) Math.max(-32768, Math.min(32767, Math.round(l))); o[on++] = (short) Math.max(-32768, Math.min(32767, Math.round(r))); }

    private void one(float l, float r) {
        ring[(int) (n & (ring.length - 1))] = (l + r) * .5f; n++; if ((n & 511) == 0) synchronized (ring) { rn = n; }
        switch (state) {
            case PLAY: {
                Plan q = plan; if (q != null && n - 1 >= q.at && q.rate == rate) { if (n - 1 - q.at > rate / 50) { plan = null; told = "late"; } else { p = q; state = MIX; busy = true; i = 0; lim = 1; lo.low(170, rate); ln.low(170, rate); eh.low(320, rate); int b = Math.max(1, q.beat); if (q.mode == 1) { echo = new float[b * 2]; for (int j = 0; j < b; j++) { int s = Math.floorMod(hw - (b - j) * 2, hist.length); echo[j * 2] = hist[s]; echo[j * 2 + 1] = hist[s + 1]; } } mix(l, r); return; } }
                if (join > 0) { float t = 1 - join / (float) JOIN; int a = Math.min(i++, p.next.length / 2 - 1) * 2; float g = p.gain; l = l * t * g + p.next[a] * (1 - t) * g; r = r * t * g + p.next[a + 1] * (1 - t) * g; if (--join == 0) { told = "joined"; ease = g; p = null; plan = null; busy = false; } put(l, r); return; }
                hist[hw] = l; hist[hw + 1] = r; hw = (hw + 2) % hist.length; if (ease != 1) { l *= ease; r *= ease; ease += (1 - ease) / (rate * 5f); if (Math.abs(ease - 1) < .002) ease = 1; } put(l, r); return;
            }
            case MIX: mix(l, r); return;
            default: hurry(l, r);
        }
    }

    private void mix(float l, float r) {
        int a = i * 2; float nl = 0, nr = 0; if (a + 1 < p.next.length) { nl = p.next[a] * p.gain; nr = p.next[a + 1] * p.gain; } float ol = l, or = r, t = i / (float) p.len;
        if (p.mode == 0) {
            float half = p.beat * .5f, sw = Math.max(0, Math.min(1, (i - p.swap + half) / (2 * half))); sw = sw * sw * (3 - 2 * sw); lo.run(l, r); ln.run(nl, nr); float up = (float) Math.sin(Math.min(1, i / (float) p.swap) * Math.PI / 2), down = i < p.swap ? 1 : (float) Math.cos(Math.min(1, (i - p.swap) / (float) Math.max(1, p.len - p.swap)) * Math.PI / 2);
            l = lo.l * (1 - sw) + (ol - lo.l) * down + ln.l * sw + (nl - ln.l) * up; r = lo.r * (1 - sw) + (or - lo.r) * down + ln.r * sw + (nr - ln.r) * up;
        } else if (p.mode == 1) {
            int b = p.beat, q = i % b, rep = i / b; float g = (float) Math.pow(.58, rep + 1) * (1 - t), old = Math.max(0, 1 - i / 400f), in1 = Math.min(1, i / 200f); eh.run(echo[q * 2], echo[q * 2 + 1]); l = ol * old + (echo[q * 2] - eh.l) * g * (1 - old) + nl * in1; r = or * old + (echo[q * 2 + 1] - eh.r) * g * (1 - old) + nr * in1;
        } else { float u = (float) Math.sin(t * Math.PI / 2), d = (float) Math.cos(t * Math.PI / 2); l = ol * d + nl * u; r = or * d + nr * u; }
        float pk = Math.max(Math.abs(l), Math.abs(r)), want = pk > 31000 ? 31000 / pk : 1; lim = want < lim ? want : lim + (want - lim) / (rate * .1f); put(l * lim, r * lim); if (++i >= p.len) { state = HURRY; fresh = false; due = 0; pace(p.total - n + p.base); }
    }

    /* the player runs ahead as fast as it can decode what is not needed any more; meanwhile the prepared sound goes out */
    private void hurry(float l, float r) {
        if (fresh) {
            if (!found) { int want = p.nref.length + 2 * LAG; long a = p.nrefAt - LAG; if (n - 1 >= a && capN < want) { if (cap.length != want) cap = new float[want]; cap[capN++] = (l + r) * .5f; if (capN == want) { double[] m = match(cap, p.nref); found = true; p.err = m[1]; shift = m[1] > .8 ? (long) m[0] - LAG : 0; told = "found " + shift + " alike " + Math.round(m[1] * 1000) / 1000.; } } }
            else if (n - 1 - shift >= p.base + Math.max(0, i - p.nat)) {
                /* the same spot of the song on both sides: hand over, within a hundredth of a second */
                while (i < p.nat) { give(); skipped--; } long gap = n - 1 - shift - p.base - (i - p.nat); if (gap > 0) i += (int) gap; state = PLAY; join = JOIN; one(l, r); n--; return;
            }
        }
        skipped++; due += pace; while (due >= 1) { due--; if (i * 2 + 1 >= p.next.length) { if (fresh && found) { state = PLAY; ease = p.gain; p = null; plan = null; busy = false; told = "ran dry"; } return; } give(); skipped--; }
    }
    private void give() { int a = i++ * 2; put(p.next[a] * p.gain, p.next[a + 1] * p.gain); }

    /** two-pole low-pass, both channels */
    static final class Biquad {
        private double b0, b1, b2, a1, a2, x1, x2, y1, y2, u1, u2, v1, v2; float l, r;
        void low(double hz, int rate) { double w = 2 * Math.PI * hz / rate, al = Math.sin(w) / (2 * .707), c = Math.cos(w), a0 = 1 + al; b0 = (1 - c) / 2 / a0; b1 = (1 - c) / a0; b2 = b0; a1 = -2 * c / a0; a2 = (1 - al) / a0; x1 = x2 = y1 = y2 = u1 = u2 = v1 = v2 = 0; }
        void run(float a, float b) { double y = b0 * a + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = a; y2 = y1; y1 = y; l = (float) y; y = b0 * b + b1 * u1 + b2 * u2 - a1 * v1 - a2 * v2; u2 = u1; u1 = b; v2 = v1; v1 = y; r = (float) y; }
    }

    /** another sample rate, by windowed sinc */
    static final class Bend {
        private static final int PH = 128; private final double step; private double pos; private final int half; private final float[][] tab; private float[] hl, hr; private int hn; float[] l = new float[8192], r = new float[8192]; int n;
        Bend(int from, int to) {
            step = from / (double) to; double cut = Math.min(1, to / (double) from) * .95; half = (int) Math.ceil(16 / Math.min(1, to / (double) from)); tab = new float[PH + 1][2 * half]; pos = half; hn = half; hl = new float[half]; hr = new float[half];
            for (int p = 0; p <= PH; p++) { double s = 0; for (int i = 0; i < 2 * half; i++) { double x = i - half + 1 - p / (double) PH, w = Math.abs(x) >= half ? 0 : .42 + .5 * Math.cos(Math.PI * x / half) + .08 * Math.cos(2 * Math.PI * x / half), v = (Math.abs(x) < 1e-9 ? cut : Math.sin(Math.PI * cut * x) / (Math.PI * x)) * w; tab[p][i] = (float) v; s += v; } for (int i = 0; i < 2 * half; i++) tab[p][i] /= s; }
        }
        void put(ByteBuffer in, int frames, int ch) { room(frames); for (int j = 0; j < frames; j++) { float a = in.getShort(), b = ch > 1 ? in.getShort() : a; for (int c = 2; c < ch; c++) in.getShort(); hl[hn] = a; hr[hn++] = b; } go(); }
        void put(short[] x, int frames) { room(frames); for (int j = 0; j < frames; j++) { hl[hn] = x[j * 2]; hr[hn++] = x[j * 2 + 1]; } go(); }
        private void room(int f) { if (hl.length < hn + f) { hl = java.util.Arrays.copyOf(hl, hn + f + 4096); hr = java.util.Arrays.copyOf(hr, hn + f + 4096); } }
        private void go() {
            while (pos + half + 1 < hn) { int i = (int) pos; double f = (pos - i) * PH; int q = (int) f; float u = (float) (f - q); float[] t = tab[q], t2 = tab[q + 1]; float a = 0, b = 0; int o = i - half + 1; for (int k = 0; k < t.length; k++) { float w = t[k] + (t2[k] - t[k]) * u; a += hl[o + k] * w; b += hr[o + k] * w; } if (n == l.length) { l = java.util.Arrays.copyOf(l, n * 2); r = java.util.Arrays.copyOf(r, n * 2); } l[n] = a; r[n++] = b; pos += step; }
            int d = (int) pos - half; if (d > 0) { d = Math.min(d, hn); System.arraycopy(hl, d, hl, 0, hn - d); System.arraycopy(hr, d, hr, 0, hn - d); hn -= d; pos -= d; }
        }
    }

    /** x, stereo, played at speed v for len frames, easing back to its own tempo over glide frames, then untouched for rest frames. Pitch stays. at[0]: the first untouched frame, at[1]: which frame of x that is */
    static short[] stretch(short[] x, double v, int len, int glide, int rest, int rate, int[] at) {
        int N = x.length / 2; if (Math.abs(v - 1) < 4e-4) { at[0] = 0; at[1] = 0; int m = Math.min(N, len + glide + rest); return java.util.Arrays.copyOf(x, m * 2); }
        int H = rate / 50 / 2 * 2, W = H * 2, S = rate * 7 / 1000; float[] win = new float[H]; for (int i = 0; i < H; i++) win[i] = (float) (.5 - .5 * Math.cos(Math.PI * (i + .5) / H)); short[] y = new short[(len + glide + rest + W) * 2]; double src = 0; int prev = 0, o = 0; System.arraycopy(x, 0, y, 0, Math.min(H * 2, x.length)); o = H; src = 0; int cur = 0;
        while (o < len + glide) {
            double mid = o, sp = mid < len ? v : v + (1 - v) * Math.min(1, (mid - len) / glide); src += H * (o - H < len ? v : sp); int ideal = (int) Math.round(src), nat = cur + H; if (ideal + W + S >= N) break; int best = ideal; double bs = -1e18; double en = 1;
            for (int d = -S; d <= S; d += 4) { int c = ideal + d; if (c < 0) continue; double s = like(x, nat, c, H, 6) - Math.abs(d) * 1e-5; if (s > bs) { bs = s; best = c; } } int b0 = best; for (int c = b0 - 3; c <= b0 + 3; c++) { if (c < 0) continue; double s = like(x, nat, c, H, 3); if (s > bs) { bs = s; best = c; } }
            for (int i = 0; i < H; i++) { float w = win[i]; for (int q = 0; q < 2; q++) y[(o + i) * 2 + q] = (short) Math.round(x[(nat + i) * 2 + q] * (1 - w) + x[(best + i) * 2 + q] * w); } cur = best; o += H;
        }
        int from = cur + H, m = Math.min(len + glide + rest - o, N - from); at[0] = o; at[1] = from; if (m > 0) System.arraycopy(x, from * 2, y, o * 2, m * 2); return java.util.Arrays.copyOf(y, (o + Math.max(0, m)) * 2);
    }
    private static double like(short[] x, int a, int b, int n, int st) { double s = 0, e = 1, f = 1; for (int i = 0; i < n; i += st) { double p = x[(a + i) * 2] + x[(a + i) * 2 + 1], q = x[(b + i) * 2] + x[(b + i) * 2 + 1]; s += p * q; e += p * p; f += q * q; } return s / Math.sqrt(e * f); }

    /** loudest-tenth loudness and where the music itself starts and stops, in ms: {start, stop, loudness} */
    static double[] edges(float[] x, int rate) {
        int w = rate / 20, n = x.length / w; if (n < 4) return new double[] {0, x.length * 1000. / rate, .1}; double[] e = new double[n]; for (int i = 0; i < n; i++) { double s = 0; for (int j = i * w; j < (i + 1) * w; j++) s += x[j] * x[j]; e[i] = Math.sqrt(s / w); } double[] z = e.clone(); java.util.Arrays.sort(z); double top = z[(int) (n * .85)], th = top * .16; int a = 0, b = n - 1; while (a < b && e[a] < th) a++; while (b > a && e[b] < th) b--; double s = 0; int c = 0; for (int i = a; i <= b; i++) { s += e[i] * e[i]; c++; } return new double[] {a * 50, (b + 1) * 50, Math.sqrt(s / Math.max(1, c))};
    }
}
