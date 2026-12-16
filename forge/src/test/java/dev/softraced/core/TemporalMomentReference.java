package dev.softraced.core;

/** CPU reference checks for direct/GI luminance moment history. */
public final class TemporalMomentReference {
    private static double[] update(double[] previous, double currentMean, double currentSecond, double blend) {
        return new double[]{
            previous[0] * (1.0 - blend) + currentMean * blend,
            previous[1] * (1.0 - blend) + currentSecond * blend
        };
    }

    private static double variance(double[] moments) {
        return Math.max(0.0, moments[1] - moments[0] * moments[0]);
    }

    private static double varianceGuidedWeight(double localVariance, double luminanceDifference) {
        double sigma = Math.sqrt(localVariance) + 0.02;
        return Math.exp(-luminanceDifference / (sigma * 4.0 + 0.03));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("ok: " + message);
    }

    public static void main(String[] args) {
        double[] direct = update(new double[]{1.0, 1.0}, 0.25, 0.0625, 0.2);
        check(Math.abs(direct[0] - 0.85) < 1e-12 && Math.abs(direct[1] - 0.8125) < 1e-12,
                "direct luminance moments blend temporally");
        double[] gi = update(new double[]{0.5, 0.25}, 0.5, 0.25, 1.0);
        check(gi[0] == 0.5 && gi[1] == 0.25,
                "GI moments reset to the current sample on history rejection");
        check(variance(new double[]{2.0, 3.0}) >= 0.0,
                "moment variance is non-negative");
        check(variance(new double[]{2.0, 5.0}) == 1.0,
                "moment variance equals second moment minus squared mean");
        check(varianceGuidedWeight(0.0, 0.1) < 1.0,
                "stable variance regions tighten neighbor weights");
        check(varianceGuidedWeight(1.0, 0.1) > varianceGuidedWeight(0.0, 0.1),
                "high variance regions accept more spatial neighbors");
    }
}
