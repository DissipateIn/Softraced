package dev.softraced.core;

/** CPU reference checks for the temporal filter's surface validation and history confidence. */
public final class TemporalFilterReference {
    private static boolean sameSurface(double historyDepth, double expectedDepth, double[] historyNormal,
                                       double[] currentNormal) {
        return historyDepth > 0.0
                && Math.abs(historyDepth - expectedDepth) <= Math.max(0.1, 0.02 * expectedDepth)
                && dot(historyNormal, currentNormal) >= 0.85;
    }

    private static double historyWeight(double temporalStrength, double motionPixels) {
        return temporalStrength * Math.exp(-0.02 * motionPixels);
    }

    private static double clampHistory(double value, double minimum, double maximum) {
        double margin = (maximum - minimum) * 0.1 + 0.01;
        return Math.max(minimum - margin, Math.min(maximum + margin, value));
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("ok: " + message);
    }

    public static void main(String[] args) {
        double[] normal = {0.0, 0.0, 1.0};
        check(sameSurface(10.1, 10.0, normal, normal), "history accepts matching depth and normal");
        check(!sameSurface(10.3, 10.0, normal, normal), "history rejects disoccluded depth");
        check(!sameSurface(10.0, 10.0, normal, new double[]{0.0, 0.0, -1.0}),
                "history rejects a different surface orientation");
        check(!sameSurface(0.0, 10.0, normal, normal), "history rejects missing history");

        double stationary = historyWeight(0.92, 0.0);
        double moving = historyWeight(0.92, 20.0);
        check(stationary == 0.92 && moving > 0.0 && moving < stationary,
                "history confidence decreases with reprojection motion");
        check(clampHistory(5.0, 0.0, 1.0) <= 1.11 && clampHistory(-5.0, 0.0, 1.0) >= -0.11,
                "history color is bounded by the current neighborhood");
    }
}
