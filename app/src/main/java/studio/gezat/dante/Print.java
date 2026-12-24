package studio.gezat.dante;

import java.util.Arrays;

/** Fingerprint of a recording as AcoustID knows it. After Chromaprint (algorithm 2), © 2010-2016 Lukas Lalinsky, MIT License. */
final class Print {
    private static final int N = 4096, HOP = N / 3, RATE = 11025, HALF = 48, PH = 256;
    private static final double[] SMOOTH = {.25, .75, 1, .75, .25};
    /* kind, first note, notes, width, then three steps */
    private static final double[][] C = {{0, 4, 3, 15, 1.98215, 2.35817, 2.63523}, {4, 4, 6, 15, -1.03809, -.651211, -.282167}, {1, 0, 4, 16, -.298702, .119262, .558497}, {3, 8, 2, 12, -.105439, .0153946, .135898}, {3, 4, 4, 8, -.142891, .0258736, .200632}, {4, 0, 3, 5, -.826319, -.590612, -.368214}, {1, 2, 2, 9, -.557409, -.233035, .0534525}, {2, 7, 3, 4, -.0646826, .00620476, .0784847}, {2, 6, 2, 16, -.192387, -.029699, .215855}, {2, 1, 3, 2, -.0397818, -.00568076, .0292026}, {5, 10, 1, 15, -.53823, -.369934, -.190235}, {3, 6, 2, 10, -.124877, .0296483, .139239}, {2, 1, 1, 14, -.101475, .0225617, .231971}, {3, 5, 6, 4, -.0799915, -.00729616, .063262}, {1, 9, 2, 12, -.272556, .019424, .302559}, {3, 4, 2, 14, -.164292, -.0321188, .0846339}};
    private final double[] re = new double[N], im = new double[N], win = new double[N]; private final int[] note = new int[N], rev = new int[N]; private final int lo, hi;
    private final float[] buf = new float[N]; private int have; private double[][] rows = new double[2048][]; private int n;
    private int rate, half, hn; private double pos, step; private float[][] tab; private float[] h = new float[0];

    Print() {
        for (int i = 0; i < N; i++) { win[i] = .54 - .46 * Math.cos(i * 2 * Math.PI / (N - 1)); int r = 0; for (int b = 0; b < 12; b++) if ((i >> b & 1) != 0) r |= 1 << (11 - b); rev[i] = r; }
        lo = Math.max(1, (int) Math.round(28. * N / RATE)); hi = Math.min(N / 2, (int) Math.round(3520. * N / RATE)); for (int i = lo; i < hi; i++) { double o = Math.log(i * (double) RATE / N / 27.5) / Math.log(2); note[i] = (int) (12 * (o - Math.floor(o))); }
    }

    private void tune(int r) {
        rate = r; step = r / (double) RATE; double c = Math.min(1, RATE / (double) r); half = (int) Math.ceil(HALF / 4 / c); tab = new float[PH + 1][2 * half]; pos = half; hn = half; h = new float[half];
        for (int p = 0; p <= PH; p++) { double s = 0; for (int i = 0; i < 2 * half; i++) { double x = i - half + 1 - p / (double) PH, w = Math.abs(x) >= half ? 0 : .5 + .5 * Math.cos(Math.PI * x / half), v = (Math.abs(x) < 1e-9 ? c * .96 : Math.sin(Math.PI * c * .96 * x) / (Math.PI * x)) * w; tab[p][i] = (float) v; s += v; } for (int i = 0; i < 2 * half; i++) tab[p][i] /= s; }
    }

    void feed(float[] l, float[] r, int k, int sampleRate) {
        if (rate != sampleRate) tune(sampleRate); if (h.length < hn + k) h = Arrays.copyOf(h, hn + k + 8192); for (int i = 0; i < k; i++) h[hn++] = (l[i] + r[i]) * .5f;
        if (rate == RATE) { for (int i = half; i < hn; i++) put(h[i]); System.arraycopy(h, hn - half, h, 0, half); hn = half; pos = half; return; }
        while (pos + half + 1 < hn) { int i = (int) pos; float[] t = tab[(int) ((pos - i) * PH + .5)]; float a = 0; int o = i - half + 1; for (int j = 0; j < t.length; j++) a += h[o + j] * t[j]; put(a); pos += step; }
        int cut = Math.max(0, (int) pos - half); if (cut > 0) { System.arraycopy(h, cut, h, 0, hn - cut); hn -= cut; pos -= cut; }
    }

    private void put(float v) { buf[have] = v; if (++have == N) { frame(); System.arraycopy(buf, HOP, buf, 0, N - HOP); have = N - HOP; } }

    private void frame() {
        for (int i = 0; i < N; i++) { re[rev[i]] = buf[i] * win[i]; im[i] = 0; }
        for (int s = 2; s <= N; s <<= 1) { double a = -2 * Math.PI / s, cr = Math.cos(a), ci = Math.sin(a); for (int k = 0; k < N; k += s) { double wr = 1, wi = 0; for (int j = 0; j < s / 2; j++) { int p = k + j, q = p + s / 2; double xr = re[q] * wr - im[q] * wi, xi = re[q] * wi + im[q] * wr; re[q] = re[p] - xr; im[q] = im[p] - xi; re[p] += xr; im[p] += xi; double t = wr * cr - wi * ci; wi = wr * ci + wi * cr; wr = t; } } }
        double[] f = new double[12]; for (int i = lo; i < hi; i++) f[note[i]] += re[i] * re[i] + im[i] * im[i]; if (n == rows.length) rows = Arrays.copyOf(rows, 2 * n); rows[n++] = f;
    }

    /** the compressed text AcoustID wants; empty when there was too little sound */
    String text() { int[] p = raw(); return p.length == 0 ? "" : pack(p); }

    int[] raw() {
        int m = n - SMOOTH.length + 1, z = m - 15; if (z < 1) return new int[0]; double[][] sum = new double[m + 1][13];
        for (int t = 0; t < m; t++) { double[] v = new double[12]; double q = 0; for (int b = 0; b < 12; b++) { for (int j = 0; j < 5; j++) v[b] += rows[t + j][b] * SMOOTH[j]; q += v[b] * v[b]; } q = Math.sqrt(q); double run = 0; for (int b = 0; b < 12; b++) { run += q < .01 ? 0 : v[b] / q; sum[t + 1][b + 1] = sum[t][b + 1] + run; } }
        int[] out = new int[z];
        for (int x = 0; x < z; x++) for (double[] c : C) {
            int y = (int) c[1], h = (int) c[2], w = (int) c[3], h2 = h / 2, w2 = w / 2, h3 = h / 3, w3 = w / 3; double a, b = 0;
            switch ((int) c[0]) {
                case 0: a = area(sum, x, y, x + w, y + h); break;
                case 1: a = area(sum, x, y + h2, x + w, y + h); b = area(sum, x, y, x + w, y + h2); break;
                case 2: a = area(sum, x + w2, y, x + w, y + h); b = area(sum, x, y, x + w2, y + h); break;
                case 3: a = area(sum, x, y + h2, x + w2, y + h) + area(sum, x + w2, y, x + w, y + h2); b = area(sum, x, y, x + w2, y + h2) + area(sum, x + w2, y + h2, x + w, y + h); break;
                case 4: a = area(sum, x, y + h3, x + w, y + 2 * h3); b = area(sum, x, y, x + w, y + h3) + area(sum, x, y + 2 * h3, x + w, y + h); break;
                default: a = area(sum, x + w3, y, x + 2 * w3, y + h); b = area(sum, x, y, x + w3, y + h) + area(sum, x + 2 * w3, y, x + w, y + h);
            }
            double v = Math.log((1 + a) / (1 + b)); int q = v < c[4] ? 0 : v < c[5] ? 1 : v < c[6] ? 3 : 2; out[x] = out[x] << 2 | q;
        }
        return out;
    }
    private static double area(double[][] s, int x, int y, int x2, int y2) { return s[x2][y2] - s[x][y2] - s[x2][y] + s[x][y]; }

    private static String pack(int[] p) {
        int[] a = new int[p.length * 33], e = new int[p.length * 33]; int an = 0, en = 0, was = 0;
        for (int v : p) { int x = v ^ was; was = v; int last = 0; for (int b = 1; x != 0; b++, x >>>= 1) if ((x & 1) != 0) { int d = b - last; if (d >= 7) { a[an++] = 7; e[en++] = d - 7; } else a[an++] = d; last = b; } a[an++] = 0; }
        byte[] o = new byte[4 + (an * 3 + 7) / 8 + (en * 5 + 7) / 8]; o[0] = 1; o[1] = (byte) (p.length >> 16); o[2] = (byte) (p.length >> 8); o[3] = (byte) p.length;
        for (int i = 0; i < an; i++) bits(o, 32 + i * 3, 3, a[i]); int from = 32 + (an * 3 + 7) / 8 * 8; for (int i = 0; i < en; i++) bits(o, from + i * 5, 5, e[i]);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(o);
    }
    private static void bits(byte[] o, int at, int n, int v) { for (int i = 0; i < n; i++) if ((v >> i & 1) != 0) o[(at + i) >> 3] |= 1 << ((at + i) & 7); }
}
