package dev.softraced.core;

import java.util.Random;

/** CPU transcription of sr_restir.glsl's reservoir math (RIS + temporal merge) with an unbiasedness check against exact light sums. */
public final class RestirReference {
    static final class Res { int y = -1; double wSum, M, W; int age; }
    static Random rnd = new Random(11);

    static boolean materialSignaturesMatch(double[] a, double[] b) {
        double delta = Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
        return (int) a[3] == (int) b[3] && delta <= 0.08;
    }
    static double target(double[] contrib, int s) { return s < 0 ? 0 : contrib[s]; }
    static boolean update(Res r, int slot, double w, double mAdd) { r.wSum += w; r.M += mAdd; if (w > 0 && rnd.nextDouble() * r.wSum < w) { r.y = slot; return true; } return false; }
    static Res initial(double[] c, int cands) {
        Res r = new Res(); int n = c.length;
        for (int i = 0; i < cands; i++) { int s = Math.min((int) (rnd.nextDouble() * n), n - 1); update(r, s, target(c, s) * n, 1); }
        finish(r, c); return r;
    }
    static void finish(Res r, double[] c) { double t = target(c, r.y); r.W = (r.y >= 0 && t > 0) ? r.wSum / (Math.max(r.M, 1) * t) : 0; }
    static boolean merge(Res r, Res o, double[] c, double mCap, int maxAge) {
        if (o.y < 0 || o.M <= 0 || o.age > maxAge) return false;
        double m = Math.min(o.M, mCap);
        boolean selected = update(r, o.y, target(c, o.y) * o.W * m, m);
        if (selected) r.age = o.age;
        return selected;
    }

    static boolean temporalEligible(Res previous, boolean cameraCut, boolean inBounds,
            boolean sameSurface, int maxAge) {
        return !cameraCut && inBounds && sameSurface && previous.y >= 0
                && previous.M > 0.0 && previous.W > 0.0 && previous.age < maxAge;
    }

    static int ageAfterTemporalReuse(int previousAge) {
        return Math.min(previousAge + 1, 63);
    }

    /** Mirrors srAdaptiveCandidateCount: invalid history gets the full budget. */
    static int adaptiveCandidateCount(int maxCandidates, double historyM, double historyAge, double maxAge) {
        int baseCount = Math.max(maxCandidates, 1);
        if (historyM < 2.0 || maxAge <= 0.0 || historyAge >= maxAge) return baseCount;
        double maturity = Math.max(0.0, Math.min(1.0, (historyM - 2.0) / 10.0));
        double freshness = Math.max(0.0, Math.min(1.0, 1.0 - historyAge / maxAge));
        int reduction = (int) Math.floor(maturity * freshness * (baseCount - 1) + 1e-6);
        return Math.max(1, Math.min(baseCount, baseCount - reduction));
    }

    static boolean historySurfaceMatches(double expectedDepth, double historyDepth,
            double normalDot, boolean materialMatches) {
        return materialMatches && historyDepth > 0.0
                && Math.abs(historyDepth - expectedDepth) <= Math.max(0.1, 0.02 * expectedDepth)
                && normalDot >= 0.85;
    }

    static boolean withinSpatialRadius(double dx, double dy, double radius) {
        return radius >= 0.0 && Math.abs(dx) <= radius && Math.abs(dy) <= radius;
    }

    static int giGridSize(int fullSize, double scale) {
        return Math.max(1, (int) Math.floor(Math.max(0, fullSize - 1) * scale) + 1);
    }

    static int giGridPixel(int fullPixel, int fullSize, double scale) {
        int gridSize = giGridSize(fullSize, scale);
        return Math.max(0, Math.min((int) Math.floor((fullPixel + 0.5) * scale), gridSize - 1));
    }

    static int giFullPixel(int gridPixel, int fullSize, double scale) {
        int gridSize = giGridSize(fullSize, scale);
        return Math.max(0, Math.min((int) Math.floor((gridPixel + 0.5) / scale), fullSize - 1));
    }

    static boolean giIsRepresentativePixel(int x, int y, int width, int height, double scale) {
        return giFullPixel(giGridPixel(x, width, scale), width, scale) == x
                && giFullPixel(giGridPixel(y, height, scale), height, scale) == y;
    }

    public static void main(String[] a) {
        int fails = 0;
        boolean giMappingBounds = true;
        boolean giRepresentativeRoundTrip = true;
        boolean giFullResolutionIdentity = true;
        int[][] giTestSizes = {{1, 1}, {2, 3}, {5, 7}, {1919, 1079}, {1920, 1080}};
        double[] giScales = {0.5, 0.75, 1.0};
        for (int[] dimensions : giTestSizes) {
            int width = dimensions[0], height = dimensions[1];
            for (double scale : giScales) {
                int gridWidth = giGridSize(width, scale), gridHeight = giGridSize(height, scale);
                for (int gy = 0; gy < gridHeight; gy++) for (int gx = 0; gx < gridWidth; gx++) {
                    int fx = giFullPixel(gx, width, scale), fy = giFullPixel(gy, height, scale);
                    giMappingBounds &= fx >= 0 && fx < width && fy >= 0 && fy < height;
                    giRepresentativeRoundTrip &= giGridPixel(fx, width, scale) == gx
                            && giGridPixel(fy, height, scale) == gy;
                }
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    int gx = giGridPixel(x, width, scale), gy = giGridPixel(y, height, scale);
                    int fx = giFullPixel(gx, width, scale), fy = giFullPixel(gy, height, scale);
                    giMappingBounds &= gx >= 0 && gx < gridWidth && gy >= 0 && gy < gridHeight;
                    giRepresentativeRoundTrip &= giIsRepresentativePixel(fx, fy, width, height, scale);
                    if (scale == 1.0) giFullResolutionIdentity &= fx == x && fy == y;
                }
            }
        }
        boolean[] giResolutionChecks = {giMappingBounds, giRepresentativeRoundTrip, giFullResolutionIdentity};
        String[] giResolutionLabels = {"GI grid mapping remains in bounds for odd, even, and 1-pixel dimensions",
                "every reduced-grid cell maps to a unique stable full-resolution representative",
                "full-resolution GI mapping is an exact identity"};
        for (int i = 0; i < giResolutionChecks.length; i++) {
            System.out.println((giResolutionChecks[i] ? "ok:   " : "FAIL: ") + "adaptive GI resolution " + giResolutionLabels[i]);
            if (!giResolutionChecks[i]) fails++;
        }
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
        // Temporal-history boundaries: age 31 may be reused once to become 32; age 32 expires.
        Res history = new Res(); history.y = 2; history.M = 4; history.W = 1.0; history.age = 31;
        boolean age31Accepted = temporalEligible(history, false, true, true, 32)
                && ageAfterTemporalReuse(history.age) == 32;
        history.age = 32;
        boolean age32Rejected = !temporalEligible(history, false, true, true, 32);
        history.age = 63;
        boolean saturatedAgeRejected = !temporalEligible(history, false, true, true, 32);
        history.age = 0;
        boolean cutRejected = !temporalEligible(history, true, true, true, 32);
        boolean outOfBoundsRejected = !temporalEligible(history, false, false, true, 32);
        int[] adaptiveBudgets = {
                adaptiveCandidateCount(4, 0.0, 0.0, 32.0),
                adaptiveCandidateCount(4, 1.0, 0.0, 32.0),
                adaptiveCandidateCount(4, 7.0, 0.0, 32.0),
                adaptiveCandidateCount(4, 12.0, 0.0, 32.0),
                adaptiveCandidateCount(4, 12.0, 16.0, 32.0),
                adaptiveCandidateCount(4, 12.0, 32.0, 32.0),
                adaptiveCandidateCount(0, 12.0, 0.0, 32.0)
        };
        boolean adaptiveBudgetChecks = java.util.Arrays.equals(adaptiveBudgets, new int[]{4, 4, 3, 1, 3, 4, 1});
        boolean adaptiveBudgetBounds = true;
        for (int m = 0; m <= 16; m++) for (int age = 0; age <= 32; age++) {
            int budget = adaptiveCandidateCount(4, m, age, 32.0);
            adaptiveBudgetBounds &= budget >= 1 && budget <= 4;
        }
        boolean invalidSurfaceRejected = !temporalEligible(history, false, true, false, 32);
        boolean depthValid = historySurfaceMatches(10.0, 10.2, 0.90, true);
        boolean depthDisocclusion = !historySurfaceMatches(10.0, 10.21, 0.90, true);
        boolean normalDisocclusion = !historySurfaceMatches(10.0, 10.0, 0.84, true);
        boolean materialDisocclusion = !historySurfaceMatches(10.0, 10.0, 0.95, false);
        Res mergeTarget = new Res();
        Res mergeSource = new Res(); mergeSource.y = 2; mergeSource.M = 1; mergeSource.W = 1.0; mergeSource.age = 31;
        boolean selectedAgeCopied = merge(mergeTarget, mergeSource, new double[]{0.2, 0.4, 0.6}, 12, 32)
                && mergeTarget.age == 31;
        mergeSource.age = 33;
        boolean expiredSpatialRejected = !merge(mergeTarget, mergeSource, new double[]{0.2, 0.4, 0.6}, 12, 32);
        mergeSource.age = 32;
        boolean maxAgeSpatialAccepted = merge(new Res(), mergeSource, new double[]{0.2, 0.4, 0.6}, 12, 32);
        boolean radiusBoundary = withinSpatialRadius(12.0, -12.0, 12.0)
                && !withinSpatialRadius(12.01, 0.0, 12.0)
                && withinSpatialRadius(32.0, -32.0, 32.0)
                && !withinSpatialRadius(32.01, 0.0, 32.0);
        boolean[] temporalChecks = {adaptiveBudgetChecks, adaptiveBudgetBounds, age31Accepted, age32Rejected, saturatedAgeRejected,
                cutRejected, outOfBoundsRejected, invalidSurfaceRejected, selectedAgeCopied,
                expiredSpatialRejected, maxAgeSpatialAccepted, depthValid,
                depthDisocclusion, normalDisocclusion, materialDisocclusion, radiusBoundary};
        String[] temporalLabels = {"adaptive candidate budget uses full count without history and reduces for mature validated history", "adaptive candidate budget remains within [1, maximum] across history ages/counts", "age 31 is reusable and advances to 32",
                "age 32 is expired for temporal reuse", "saturated age 63 is rejected",
                "camera cuts invalidate temporal history", "out-of-bounds reprojection is rejected",
                "invalid surface history is rejected", "selected spatial reservoir inherits its source age",
                "spatial reuse rejects reservoirs older than the configured maximum",
                "spatial reuse accepts a reservoir at the inclusive maximum age", "depth within the disocclusion tolerance is accepted",
                "depth discontinuity rejects history", "normal discontinuity rejects history",
                "material discontinuity rejects history", "spatial and disocclusion radius boundaries are enforced"};
        for (int i = 0; i < temporalChecks.length; i++) {
            System.out.println((temporalChecks[i] ? "ok:   " : "FAIL: ") + "direct ReSTIR " + temporalLabels[i]);
            if (!temporalChecks[i]) fails++;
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
                    merge(m, prev, c, 12, 32); finish(m, c); r = m;
                }
                sum += r.W * target(c, r.y);                       // contribution f(y) * W  (f == p^ here)
            }
            double est = sum / trials, err = Math.abs(est - exact) / exact;
            boolean ok = err < 0.02;
            System.out.println((ok ? "ok:   " : "FAIL: ") + (mode == 0 ? "RIS initial" : "RIS + temporal merge") + " estimator unbiased (exact " + String.format("%.3f", exact) + ", est " + String.format("%.3f", est) + ", err " + String.format("%.2f%%", err * 100) + ")");
            if (!ok) fails++;
        }
        // Adaptive fresh-candidate counts remain unbiased when merged with a represented temporal reservoir.
        double adaptiveSum = 0.0;
        int adaptiveTrials = 200000;
        int adaptiveFresh = adaptiveCandidateCount(4, 12.0, 0.0, 32.0);
        for (int t = 0; t < adaptiveTrials; t++) {
            Res fresh = initial(c, adaptiveFresh);
            Res previous = initial(c, 4);
            Res merged = new Res();
            update(merged, fresh.y, target(c, fresh.y) * fresh.W * fresh.M, fresh.M);
            merge(merged, previous, c, 12.0, 32);
            finish(merged, c);
            adaptiveSum += merged.W * target(c, merged.y);
        }
        double adaptiveEstimate = adaptiveSum / adaptiveTrials;
        boolean adaptiveUnbiased = Math.abs(adaptiveEstimate - exact) / exact < 0.02;
        System.out.println((adaptiveUnbiased ? "ok:   " : "FAIL: ") + "adaptive one-candidate fresh budget + temporal reuse remains unbiased (exact "
                + String.format("%.3f", exact) + ", est " + String.format("%.3f", adaptiveEstimate) + ")");
        if (!adaptiveUnbiased) fails++;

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
