package dev.softraced.core;

import java.util.Random;

/** CPU transcription of sr_restir.glsl's reservoir math (RIS + temporal merge) with an unbiasedness check against exact light sums. */
public final class RestirReference {
    static final class Res { int y = -1; double wSum, M, W; }
    static Random rnd = new Random(11);

    static boolean materialSignaturesMatch(double[] a, double[] b) {
        double delta = Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
        return (int) a[3] == (int) b[3] && delta <= 0.08;
    }
    static double target(double[] contrib, int s) { return s < 0 ? 0 : contrib[s]; }
    static void update(Res r, int slot, double w, double mAdd) { r.wSum += w; r.M += mAdd; if (w > 0 && rnd.nextDouble() * r.wSum < w) r.y = slot; }
    static Res initial(double[] c, int cands) {
        Res r = new Res(); int n = c.length;
        for (int i = 0; i < cands; i++) { int s = Math.min((int) (rnd.nextDouble() * n), n - 1); update(r, s, target(c, s) * n, 1); }
        finish(r, c); return r;
    }
    static void finish(Res r, double[] c) { double t = target(c, r.y); r.W = (r.y >= 0 && t > 0) ? r.wSum / (Math.max(r.M, 1) * t) : 0; }
    static void merge(Res r, Res o, double[] c, double mCap) {
        if (o.y < 0 || o.M <= 0) return;
        double m = Math.min(o.M, mCap);
        update(r, o.y, target(c, o.y) * o.W * m, m);
    }

    public static void main(String[] a) {
        int fails = 0;
        double[] receiver = {0.2, 0.4, 0.6, 12.0};
        boolean[] materialChecks = {
            materialSignaturesMatch(receiver, new double[]{0.2, 0.4, 0.6, 12.0}),
            !materialSignaturesMatch(receiver, new double[]{0.2, 0.4, 0.6, 13.0}),
            materialSignaturesMatch(receiver, new double[]{0.279, 0.4, 0.6, 12.0}),
            !materialSignaturesMatch(receiver, new double[]{0.281, 0.4, 0.6, 12.0})
        };
        String[] materialLabels = {"accepts matching material signatures", "rejects different material classes", "accepts albedo delta at 0.08 threshold", "rejects albedo delta above 0.08 threshold"};
        for (int i = 0; i < materialChecks.length; i++) {
            System.out.println((materialChecks[i] ? "ok:   " : "FAIL: ") + "direct ReSTIR " + materialLabels[i]);
            if (!materialChecks[i]) fails++;
        }
        // 64 lights with very different contributions; the estimate of the total must converge to the exact sum
        int n = 64; double[] c = new double[n]; double exact = 0;
        for (int i = 0; i < n; i++) { c[i] = Math.pow(rnd.nextDouble(), 4) * 10; exact += c[i]; }
        for (int mode = 0; mode < 2; mode++) {
            double sum = 0; int trials = 200000;
            for (int t = 0; t < trials; t++) {
                Res r = initial(c, 4);
                if (mode == 1) {                                   // temporal: merge a previous-frame reservoir built from the same scene
                    Res prev = initial(c, 4); prev.M = Math.min(prev.M, 12);
                    Res m = new Res(); update(m, r.y, target(c, r.y) * r.W * r.M, r.M); m.M = r.M;
                    merge(m, prev, c, 12); finish(m, c); r = m;
                }
                sum += r.W * target(c, r.y);                       // contribution f(y) * W  (f == p^ here)
            }
            double est = sum / trials, err = Math.abs(est - exact) / exact;
            boolean ok = err < 0.02;
            System.out.println((ok ? "ok:   " : "FAIL: ") + (mode == 0 ? "RIS initial" : "RIS + temporal merge") + " estimator unbiased (exact " + String.format("%.3f", exact) + ", est " + String.format("%.3f", est) + ", err " + String.format("%.2f%%", err * 100) + ")");
            if (!ok) fails++;
        }
        // variance: 4 candidates must beat 1 uniformly sampled light
        double v1 = 0, v4 = 0; int trials = 50000;
        for (int t = 0; t < trials; t++) {
            int s = (int) (rnd.nextDouble() * n); double e1 = c[s] * n - exact; v1 += e1 * e1;
            Res r = initial(c, 4); double e4 = r.W * target(c, r.y) - exact; v4 += e4 * e4;
        }
        boolean ok = v4 < v1 * 0.5;
        System.out.println((ok ? "ok:   " : "FAIL: ") + "ReSTIR candidates reduce variance (" + String.format("%.1f", v1 / trials) + " -> " + String.format("%.1f", v4 / trials) + ")");
        if (!ok) fails++;
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
