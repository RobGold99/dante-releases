package studio.gezat.dante;

import java.util.Arrays;

/**
 * Finds the beat in a stretch of a song: how long one beat lasts, where the beats fall and which one opens the bar.
 * It looks at how much new sound arrives in each of 24 bands, about 172 times a second, and tries every steady pulse against that.
 */
final class Beat {
    private static final int N = 1024, HOP = 128, B = 24, RATE = 22050; static final double FPS = RATE / (double) HOP;
    private static final float[] win = new float[N], cs = new float[N / 2], sn = new float[N / 2]; private static final int[] rev = new int[N], band = new int[N / 2];
    static {
        for (int i = 0; i < N; i++) { int r = 0; for (int b = 0; b < 10; b++) if ((i >> b & 1) != 0) r |= 1 << (9 - b); rev[i] = r; win[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / N)); }
        for (int i = 0; i < N / 2; i++) { cs[i] = (float) Math.cos(-2 * Math.PI * i / N); sn[i] = (float) Math.sin(-2 * Math.PI * i / N); double hz = i * (double) RATE / N; band[i] = hz < 30 || hz > 10000 ? -1 : (int) Math.min(B - 1, Math.log(hz / 30) / Math.log(10000 / 30.) * B); }
    }

    /** milliseconds per beat; where the first beat falls; which of the first four beats opens the bar; how sure, 0 to 1 */
    double period, first, sure; int bar;
    /** the bar lines, in milliseconds, between which the pulse is really there: an intro or an ending without drums stays outside */
    double from, till;

    private static void fft(float[] re, float[] im) {
        for (int i = 0; i < N; i++) { int j = rev[i]; if (j > i) { float t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
        for (int s = 1; s < N; s <<= 1) { int st = N / (2 * s); for (int k = 0; k < N; k += 2 * s) for (int j = 0; j < s; j++) { float c = cs[j * st], d = sn[j * st]; int a = k + j, b = a + s; float x = re[b] * c - im[b] * d, y = re[b] * d + im[b] * c; re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y; } }
    }

    /** x: mono samples at any rate; answers null when there is too little to go by */
    static Beat find(float[] x, int rate) {
        /* down to about 22 kHz: plain averaging is enough, this only listens for hits */
        double st = rate / (double) RATE; int m = (int) (x.length / st) - 2; if (m < RATE * 6) return null; float[] y = new float[m]; double acc = 0; float[] sum = new float[x.length + 1]; double run = 0;
        for (int i = 0; i < x.length; i++) { run += x[i]; sum[i + 1] = (float) run; }
        if (st <= 1.01) for (int i = 0; i < m; i++) { double p = i * st; int k = (int) p; float f = (float) (p - k); y[i] = x[k] * (1 - f) + x[Math.min(k + 1, x.length - 1)] * f; }
        else for (int i = 0; i < m; i++) { int a = (int) (i * st), b = Math.max(a + 1, Math.min(x.length, (int) ((i + 1) * st))); float s = 0; for (int j = a; j < b; j++) s += x[j]; y[i] = s / (b - a); }
        int T = (m - N) / HOP; float[] re = new float[N], im = new float[N], e = new float[T], low = new float[T]; float[] was = new float[B], was2 = new float[B], now = new float[B];
        /* two frames per transform: one in the real part, one in the imaginary part */
        float[][] F = new float[T][B];
        for (int t = 0; t < T; t += 2) {
            int a = t * HOP, b = Math.min(T - 1, t + 1) * HOP; for (int i = 0; i < N; i++) { re[i] = y[a + i] * win[i]; im[i] = y[b + i] * win[i]; } fft(re, im);
            float[] p = F[t], q = F[Math.min(T - 1, t + 1)]; Arrays.fill(p, 0); if (q != p) Arrays.fill(q, 0);
            for (int i = 1; i < N / 2; i++) { int k = band[i]; if (k < 0) continue; float r1 = (re[i] + re[N - i]) / 2, i1 = (im[i] - im[N - i]) / 2, r2 = (im[i] + im[N - i]) / 2, i2 = (re[N - i] - re[i]) / 2; p[k] += r1 * r1 + i1 * i1; if (q != p) q[k] += r2 * r2 + i2 * i2; }
        }
        for (int t = 0; t < T; t++) for (int k = 0; k < B; k++) F[t][k] = (float) Math.log1p(20 * Math.sqrt(F[t][k]));
        for (int t = 3; t < T; t++) { float s = 0, l = 0; for (int k = 0; k < B; k++) { float d = F[t][k] - Math.max(F[t - 2][k], F[t - 3][k]); if (d > 0) { s += d; if (k < 6) l += d; } } e[t] = s; low[t] = l; }
        level(e); level(low); return new Beat().fit(e, low);
    }

    /* what stands out from the half second around it, blurred over about 10 ms so a hit a hair off still counts */
    private static void level(float[] e) {
        int T = e.length, w = (int) (FPS * .25); double[] c = new double[T + 1]; for (int i = 0; i < T; i++) c[i + 1] = c[i] + e[i]; float[] o = new float[T];
        for (int i = 0; i < T; i++) { int a = Math.max(0, i - w), b = Math.min(T, i + w); o[i] = (float) Math.max(0, e[i] - (c[b] - c[a]) / (b - a)); }
        double s = 0; for (float v : o) s += v * v; s = Math.sqrt(s / T) + 1e-9; float[] k = {.05f, .25f, .4f, .25f, .05f}; for (int i = 0; i < T; i++) { double v = 0; for (int j = 0; j < 5; j++) { int q = i + j - 2; if (q >= 0 && q < T) v += k[j] * o[q]; } e[i] = (float) Math.min(6, v / s); }
    }

    private static double at(float[] e, double t) { int i = (int) t; if (i < 0 || i + 1 >= e.length) return 0; double f = t - i; return e[i] * (1 - f) + e[i + 1] * f; }

    private Beat fit(float[] e, float[] low) {
        int T = e.length, L = (int) (FPS * 60 / 45) * 4 + 2; double[] ac = new double[Math.min(L, T / 2)]; double mean = 0; for (float v : e) mean += v; mean /= T;
        for (int l = (int) (FPS * .2); l < ac.length; l++) { double s = 0; for (int i = l; i < T; i++) s += (e[i] - mean) * (e[i - l] - mean); ac[l] = s / (T - l); }
        /* a real beat repeats after two, three and four beats as well; tempos near 115 are the most common in music */
        double[] sc = new double[ac.length]; for (int l = (int) (FPS * 60 / 190); l <= FPS * 60 / 62 && l < ac.length; l++) { double s = 0, w = 0; for (int k = 1; k <= 4; k++) { int c = l * k, r = k; double b = 0; for (int q = c - r; q <= c + r && q < ac.length; q++) b = Math.max(b, ac[q]); if (c < ac.length) { double v = k == 1 ? 1 : k == 2 ? .9 : k == 3 ? .5 : .8; s += v * b; w += v; } } double bpm = FPS * 60 / l, z = Math.log(bpm / 112) / Math.log(2) / .75; sc[l] = s / w * Math.exp(-.5 * z * z); }
        double best = -1; int kept = 0; double[] used = new double[4];
        for (int c = 0; c < 4; c++) {
            int l = -1; for (int i = 2; i < sc.length - 1; i++) { if (sc[i] <= 0 || sc[i] < sc[i - 1] || sc[i] < sc[i + 1] || (l >= 0 && sc[i] <= sc[l])) continue; boolean near = false; for (int k = 0; k < kept; k++) near |= Math.abs(i / used[k] - 1) < .04; if (!near) l = i; } if (l < 0) break; used[kept++] = l;
            double[] r = steady(e, l, mean); double bpm = FPS * 60 / r[0], z = Math.log(bpm / 112) / Math.log(2) / .75, v = r[2] * Math.exp(-.5 * z * z) * (.6 + .4 * sc[l] / Math.max(1e-9, sc[(int) used[0]])); if (v > best) { best = v; period = r[0]; first = r[1]; sure = r[2]; }
        }
        if (best < 0) return null;
        /* the bar: the low drum and the change of chord usually sit on one of every four beats */
        double[] g = new double[4]; int n = 0; for (double t = first; t < T; t += period, n++) g[n % 4] += 1.5 * at(low, t) + at(e, t); for (int i = 0; i < 4; i++) if (g[i] > g[bar]) bar = i;
        double[] q = new double[n]; double m = 0; n = 0; for (double t = first; t < T && n < q.length; t += period) { q[n] = at(e, t); m += q[n++]; } m /= Math.max(1, n); int a = bar, b = bar + (n - 1 - bar) / 4 * 4;
        for (; a + 8 < n; a += 4) { double v = 0; for (int i = 0; i < 8; i++) v += q[a + i]; if (v / 8 > .55 * m) break; } for (; b - 8 > a; b -= 4) { double v = 0; for (int i = 1; i <= 8; i++) v += q[b - i]; if (v / 8 > .55 * m) break; }
        double ms = 1000 / FPS; period *= ms; first = first * ms + N / 2. / RATE * 1000 + 8.5; /* a hit shows up a little after it has entered the window */ from = first + a * period; till = first + b * period; return this;
    }

    /* the pulse with exactly the same step all the way through that meets the most hits: step, start and how much better than chance */
    private static double[] steady(float[] e, double l, double mean) {
        int T = e.length; double bp = l, bo = 0, bs = -1, span = Math.min(.03 * l, 4), dp = 1.2 / (T / l), var = 0;
        for (double p = l - span; p <= l + span; p += dp) for (double o = 0; o < p; o += 1.5) { double s = 0; int n = 0; for (double t = o; t < T - 1; t += p) { int i = (int) (t + .5); s += e[i]; n++; } s /= n; if (s > bs) { bs = s; bp = p; bo = o; } }
        for (double st = dp / 3, so = .5; so > .05; st /= 2, so /= 2) { double cp = bp, co = bo; for (int i = -3; i <= 3; i++) for (int j = -3; j <= 3; j++) { double p = cp + i * st, o = co + j * so - i * st * (T / l) / 2, s = 0; int n = 0; if (o < 0) continue; for (double t = o; t < T - 1; t += p) { s += at(e, t); n++; } s /= n; if (s > bs) { bs = s; bp = p; bo = o; } } }
        return new double[] {bp, bo, Math.max(0, Math.min(1, (bs - mean) / 2.2))};
    }
}
