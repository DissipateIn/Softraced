package dev.softraced.core;

import java.util.Random;

/**
 * Deterministic CPU reference for proposal-PDF-corrected ReSTIR candidate sampling.
 * The power proposal is deliberately mixed with a uniform floor so every light
 * remains sampleable even when the proxy power estimate is poor.
 */
public final class ProposalSamplingReference {
    private static final int LIGHTS = 64;
    private static final int CANDIDATES = 4;
    private static final int TRIALS = 100_000;

    private static double luminance(double[] rgb) {
        return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2];
    }

    private static double[] makeDistribution(double[] proxyPower, double uniformFloor) {
        double total = 0.0;
        for (double p : proxyPower) total += Math.max(0.0, p);
        double[] q = new double[proxyPower.length];
        for (int i = 0; i < q.length; i++) {
            double powerPdf = total > 0.0 ? Math.max(0.0, proxyPower[i]) / total : 1.0 / q.length;
            q[i] = uniformFloor / q.length + (1.0 - uniformFloor) * powerPdf;
        }
        return q;
    }

    private static int sample(double[] q, Random random) {
        double u = random.nextDouble(), cumulative = 0.0;
        for (int i = 0; i < q.length; i++) {
            cumulative += q[i];
            if (u < cumulative || i == q.length - 1) return i;
        }
        throw new AssertionError("unreachable");
    }

    private static double[] estimate(double[][] contribution, double[] target, double[] q, Random random) {
        double weightSum = 0.0;
        int selected = -1;
        for (int c = 0; c < CANDIDATES; c++) {
            int index = sample(q, random);
            double weight = target[index] / q[index];
            weightSum += weight;
            if (weight > 0.0 && random.nextDouble() * weightSum < weight) selected = index;
        }
        double[] result = new double[3];
        if (selected < 0 || target[selected] <= 0.0) return result;
        double scale = weightSum / (CANDIDATES * target[selected]);
        for (int channel = 0; channel < 3; channel++) result[channel] = contribution[selected][channel] * scale;
        return result;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("ok: " + message);
    }

    private static void testGpuProposalPacking() {
        SceneState scene = new SceneState();
        scene.slots[0] = new SceneState.LightRec(1L, 0, 0, 0, 0.5f, 1, 0.2f, 0.1f, 100, false, true);
        scene.slots[2] = new SceneState.LightRec(2L, 2, 0, 0, 0.5f, 0, 0, 0, 0, false, true);
        scene.slots[5] = new SceneState.LightRec(3L, 5, 0, 0, 1.0f, 0.1f, 0.4f, 1, 8, false, true);
        scene.slotCount = 6;
        GpuPacker.LightProposal d = GpuPacker.lightProposal(scene.slots);
        check(d.activeCount() == 3, "proposal distribution counts only occupied light slots");
        check(d.pdf()[1] == 0.0f && d.pdf()[3] == 0.0f && d.pdf()[4] == 0.0f,
                "empty stable slots have zero proposal probability");
        check(d.pdf()[0] >= 0.10f / 3.0f - 1e-6 && d.pdf()[2] >= 0.10f / 3.0f - 1e-6
                && d.pdf()[5] >= 0.10f / 3.0f - 1e-6,
                "uniform floor keeps even zero-power active lights sampleable");
        check(d.cdf()[0] <= d.cdf()[1] && d.cdf()[1] <= d.cdf()[2]
                && d.cdf()[2] <= d.cdf()[3] && d.cdf()[3] <= d.cdf()[4]
                && d.cdf()[4] <= d.cdf()[5] && d.cdf()[5] == 1.0f,
                "proposal CDF is monotonic across stable-slot holes and ends at one");
        double pdfSum = 0.0;
        for (float q : d.pdf()) pdfSum += q;
        check(Math.abs(pdfSum - 1.0) < 1e-6, "packed proposal PDF intervals sum to one");
        SceneState.LightRec[] darkLights = {
                new SceneState.LightRec(10L, 0, 0, 0, 0.5f, 0, 0, 0, 0, false, true),
                new SceneState.LightRec(11L, 1, 0, 0, 0.5f, 0, 0, 0, 0, false, true)
        };
        GpuPacker.LightProposal dark = GpuPacker.lightProposal(darkLights);
        check(Math.abs(dark.pdf()[0] - 0.5f) < 1e-6 && Math.abs(dark.pdf()[1] - 0.5f) < 1e-6,
                "all-zero proxy power falls back to a uniform proposal");

        java.nio.ByteBuffer packed = GpuPacker.scene(scene);
        int flagsOffset = 3 * 16 + 32;
        check(Math.abs(packed.getFloat(flagsOffset + 8) - d.cdf()[0]) < 1e-7
                && Math.abs(packed.getFloat(flagsOffset + 12) - d.pdf()[0]) < 1e-7,
                "scene SSBO stores proposal CDF and PDF in unused light flag components");
        int holeFlagsOffset = 3 * 16 + 1 * 48 + 32;
        check(Math.abs(packed.getFloat(holeFlagsOffset + 8) - d.cdf()[1]) < 1e-7
                && packed.getFloat(holeFlagsOffset + 12) == 0.0f,
                "scene SSBO preserves CDF across an unused stable slot");

        check(packed.getFloat(44) == 1.0f, "scene SSBO enables Softraced compute by default");
        scene.enabled = false;
        java.nio.ByteBuffer paused = GpuPacker.scene(scene);
        check(paused.getFloat(44) == 0.0f, "scene SSBO disables Softraced compute while a GUI screen is open");
        scene.enabled = true;
    }

    public static void main(String[] args) {
        double[][] rgb = new double[LIGHTS][3];
        double[] target = new double[LIGHTS], proxy = new double[LIGHTS];
        double[] exact = new double[3];
        for (int i = 0; i < LIGHTS; i++) {
            double strength = Math.pow(new Random(13L + i).nextDouble(), 4.0) * 10.0;
            rgb[i][0] = strength * (0.5 + (i % 5) * 0.1);
            rgb[i][1] = strength * (0.2 + (i % 7) * 0.08);
            rgb[i][2] = strength * (0.1 + (i % 3) * 0.2);
            target[i] = luminance(rgb[i]);
            // A deliberately imperfect cheap proxy, not the exact receiver target.
            proxy[i] = Math.sqrt(target[i]) + 0.05;
            for (int channel = 0; channel < 3; channel++) exact[channel] += rgb[i][channel];
        }

        double[] uniform = new double[LIGHTS];
        java.util.Arrays.fill(uniform, 1.0 / LIGHTS);
        double[] power = makeDistribution(proxy, 0.10);
        double uniformError = 0.0, powerError = 0.0;
        double uniformVariance = 0.0, powerVariance = 0.0;
        double[] uniformMean = new double[3], powerMean = new double[3];
        Random uniformRandom = new Random(0x51A7L), powerRandom = new Random(0x51A7L);

        for (int trial = 0; trial < TRIALS; trial++) {
            double[] u = estimate(rgb, target, uniform, uniformRandom);
            double[] p = estimate(rgb, target, power, powerRandom);
            for (int channel = 0; channel < 3; channel++) {
                uniformMean[channel] += u[channel] / TRIALS;
                powerMean[channel] += p[channel] / TRIALS;
                uniformVariance += (u[channel] - exact[channel]) * (u[channel] - exact[channel]) / TRIALS;
                powerVariance += (p[channel] - exact[channel]) * (p[channel] - exact[channel]) / TRIALS;
            }
        }
        for (int channel = 0; channel < 3; channel++) {
            uniformError = Math.max(uniformError, Math.abs(uniformMean[channel] - exact[channel]) / exact[channel]);
            powerError = Math.max(powerError, Math.abs(powerMean[channel] - exact[channel]) / exact[channel]);
        }

        check(uniformError < 0.02, "uniform proposal reproduces exact RGB sum within Monte Carlo tolerance");
        check(powerError < 0.02, "PDF-corrected power proposal reproduces exact RGB sum within Monte Carlo tolerance");
        check(powerVariance < uniformVariance * 0.98,
                "power proposal reduces RGB estimator variance by at least 2% in the synthetic test ("
                        + String.format("%.1f", uniformVariance) + " -> " + String.format("%.1f", powerVariance) + ")");
        check(java.util.Arrays.stream(power).allMatch(q -> q >= 0.10 / LIGHTS),
                "uniform mixture floor keeps every light sampleable");
        double sum = java.util.Arrays.stream(power).sum();
        check(Math.abs(sum - 1.0) < 1e-12, "power proposal probabilities normalize to one");
        testGpuProposalPacking();
    }
}
