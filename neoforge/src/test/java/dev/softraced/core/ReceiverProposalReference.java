package dev.softraced.core;

import java.util.Random;

/**
 * Deterministic CPU reference for receiver-aware light proposals.
 *
 * This is deliberately a reference model, not a GPU implementation: each receiver
 * builds a proposal from a cheap proxy for its own unshadowed Lambertian contribution.
 * The sampled RGB contribution is divided by the exact proposal PDF.
 */
public final class ReceiverProposalReference {
    private static final int LIGHTS = 64;
    private static final int TRIALS = 200_000;
    private static final double UNIFORM_FLOOR = 0.10;
    private static final double[] RECEIVER = {0.0, 0.0, 0.0};
    private static final double[] NORMAL = {0.0, 0.0, 1.0};

    private record Light(double x, double y, double z, double radius,
                         double r, double g, double b, double intensity) {}
    private record Estimate(double[] mean, double variance) {}

    private static double luminance(double r, double g, double b) {
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    /** Mirrors srLightRange + srLightIrradiance + the receiver's positive N.L term. */
    private static double[] receiverContribution(Light light, double[] position, double[] normal) {
        double dx = light.x - position[0], dy = light.y - position[1], dz = light.z - position[2];
        double distanceSquared = dx * dx + dy * dy + dz * dz;
        if (!(distanceSquared > 1e-8)) return new double[3];
        double distance = Math.sqrt(distanceSquared);
        double ndotl = Math.max(0.0, (normal[0] * dx + normal[1] * dy + normal[2] * dz) / distance);
        double intensity = Double.isFinite(light.intensity) ? Math.max(0.0, light.intensity) : 0.0;
        double range = Math.max(4.0, Math.min(48.0, Math.sqrt(intensity)));
        double x = distanceSquared / (range * range);
        double window = Math.max(0.0, Math.min(1.0, 1.0 - x * x));
        double radius = Math.max(0.3, Double.isFinite(light.radius) ? light.radius : 0.3);
        double attenuation = intensity * 0.01 * window * window
                / (distanceSquared + radius * radius);
        double r = Math.max(0.0, Double.isFinite(light.r) ? light.r : 0.0) * attenuation * ndotl;
        double g = Math.max(0.0, Double.isFinite(light.g) ? light.g : 0.0) * attenuation * ndotl;
        double b = Math.max(0.0, Double.isFinite(light.b) ? light.b : 0.0) * attenuation * ndotl;
        return new double[]{r, g, b};
    }

    private static double[] proposal(double[] proxy, double uniformFloor) {
        double total = 0.0;
        for (double value : proxy) total += Math.max(0.0, Double.isFinite(value) ? value : 0.0);
        double[] q = new double[proxy.length];
        for (int i = 0; i < q.length; i++) {
            double p = Math.max(0.0, Double.isFinite(proxy[i]) ? proxy[i] : 0.0);
            double normalized = total > 0.0 ? p / total : 1.0 / q.length;
            q[i] = uniformFloor / q.length + (1.0 - uniformFloor) * normalized;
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

    /** One-sample PDF-corrected RGB estimate of the sum of all light contributions. */
    private static Estimate estimate(double[][] contribution, double[] q, long seed) {
        double[] exact = new double[3], mean = new double[3];
        for (double[] rgb : contribution) {
            for (int c = 0; c < 3; c++) exact[c] += rgb[c];
        }
        double variance = 0.0;
        Random random = new Random(seed);
        for (int trial = 0; trial < TRIALS; trial++) {
            int selected = sample(q, random);
            for (int c = 0; c < 3; c++) {
                double value = contribution[selected][c] / q[selected];
                mean[c] += value / TRIALS;
                double error = value - exact[c];
                variance += error * error / (TRIALS * 3.0);
            }
        }
        return new Estimate(mean, variance);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("ok: " + message);
    }

    private static Light[] syntheticLights() {
        Light[] lights = new Light[LIGHTS];
        for (int i = 0; i < LIGHTS; i++) {
            double angle = 2.0 * Math.PI * ((i * 17) % LIGHTS) / LIGHTS;
            double z = 2.0 + ((i * 7) % 11) * 1.8;
            if (i % 4 == 0) z = -z;
            double spread = 1.5 + (i % 9) * 1.2;
            double strength = 0.2 + (i % 13) * 0.6;
            lights[i] = new Light(Math.cos(angle) * spread, Math.sin(angle) * spread, z,
                    0.3 + (i % 5) * 0.2,
                    strength * (0.3 + (i % 5) * 0.15),
                    strength * (0.2 + (i % 7) * 0.1),
                    strength * (0.1 + (i % 3) * 0.3),
                    10.0 + ((i * 19) % 31) * 4.0);
        }
        return lights;
    }


    private record ProposalSample(int slot, double pdf) {}

    /** Mirrors the GPU's one-pass mixture of uniform and proxy-weighted reservoir sampling. */
    private static ProposalSample sampleStreaming(double[] proxy, boolean[] active,
                                                   double uniformFloor, Random random) {
        int activeCount = 0, uniformPick = -1, proxyPick = -1;
        double uniformProxy = 0.0, selectedProxy = 0.0, proxySum = 0.0;
        for (int i = 0; i < proxy.length; i++) {
            if (!active[i]) continue;
            activeCount++;
            double w = Math.max(0.0, Double.isFinite(proxy[i]) ? proxy[i] : 0.0);
            proxySum += w;
            if (random.nextDouble() * activeCount < 1.0) {
                uniformPick = i;
                uniformProxy = w;
            }
            if (random.nextDouble() * proxySum < w) {
                proxyPick = i;
                selectedProxy = w;
            }
        }
        if (activeCount == 0 || !(proxySum > 0.0)) return new ProposalSample(-1, 0.0);
        int selected;
        double selectedWeight;
        if (random.nextDouble() < uniformFloor) {
            selected = uniformPick;
            selectedWeight = uniformProxy;
        } else {
            selected = proxyPick;
            selectedWeight = selectedProxy;
        }
        return new ProposalSample(selected,
                uniformFloor / activeCount + (1.0 - uniformFloor) * selectedWeight / proxySum);
    }

    private static double[] activeProposal(double[] proxy, boolean[] active, double uniformFloor) {
        int activeCount = 0;
        double total = 0.0;
        for (int i = 0; i < proxy.length; i++) if (active[i]) {
            activeCount++;
            total += Math.max(0.0, Double.isFinite(proxy[i]) ? proxy[i] : 0.0);
        }
        double[] q = new double[proxy.length];
        if (activeCount == 0) return q;
        for (int i = 0; i < proxy.length; i++) if (active[i]) {
            double p = Math.max(0.0, Double.isFinite(proxy[i]) ? proxy[i] : 0.0);
            q[i] = uniformFloor / activeCount
                    + (1.0 - uniformFloor) * (total > 0.0 ? p / total : 1.0 / activeCount);
        }
        return q;
    }

    public static void main(String[] args) {
        double[] near = receiverContribution(new Light(0, 0, 2, 0.5, 1, 1, 1, 64), RECEIVER, NORMAL);
        double[] far = receiverContribution(new Light(0, 0, 4, 0.5, 1, 1, 1, 64), RECEIVER, NORMAL);
        double[] behind = receiverContribution(new Light(0, 0, -2, 0.5, 1, 1, 1, 64), RECEIVER, NORMAL);
        double[] outsideRange = receiverContribution(new Light(0, 0, 10, 0.5, 1, 1, 1, 1), RECEIVER, NORMAL);
        double[] tangent = receiverContribution(new Light(2, 0, 0, 0.5, 1, 1, 1, 64), RECEIVER, NORMAL);
        check(luminance(near[0], near[1], near[2]) > luminance(far[0], far[1], far[2]),
                "receiver target decreases with distance under the shader attenuation model");
        check(luminance(behind[0], behind[1], behind[2]) == 0.0,
                "receiver target rejects lights behind the surface");
        check(luminance(outsideRange[0], outsideRange[1], outsideRange[2]) == 0.0,
                "receiver target rejects lights outside the soft influence range");
        check(luminance(tangent[0], tangent[1], tangent[2]) == 0.0,
                "receiver target rejects tangent light directions");

        Light[] lights = syntheticLights();
        double[][] contribution = new double[LIGHTS][3];
        double[] scenePower = new double[LIGHTS], receiverProxy = new double[LIGHTS];
        for (int i = 0; i < LIGHTS; i++) {
            Light light = lights[i];
            contribution[i] = receiverContribution(light, RECEIVER, NORMAL);
            scenePower[i] = light.intensity * luminance(light.r, light.g, light.b);
            double target = luminance(contribution[i][0], contribution[i][1], contribution[i][2]);
            // Square-root compression is a cheap, deliberately non-exact proxy for target.
            receiverProxy[i] = Math.sqrt(target) + 0.0001;
        }
        double[] sceneProposal = proposal(scenePower, UNIFORM_FLOOR);
        double[] receiverProposal = proposal(receiverProxy, UNIFORM_FLOOR);
        double sceneSum = 0.0, receiverSum = 0.0;
        boolean receiverFloor = true;
        for (int i = 0; i < LIGHTS; i++) {
            sceneSum += sceneProposal[i];
            receiverSum += receiverProposal[i];
            receiverFloor &= receiverProposal[i] >= UNIFORM_FLOOR / LIGHTS - 1e-12;
        }
        check(receiverFloor, "receiver proposal retains a positive uniform floor for every light");
        check(Math.abs(sceneSum - 1.0) < 1e-12 && Math.abs(receiverSum - 1.0) < 1e-12,
                "scene-wide and receiver-aware proposal PDFs both normalize to one");

        Estimate sceneEstimate = estimate(contribution, sceneProposal, 0x51A7L);
        Estimate receiverEstimate = estimate(contribution, receiverProposal, 0x51A7L);
        double[] exact = new double[3];
        for (double[] rgb : contribution) for (int c = 0; c < 3; c++) exact[c] += rgb[c];
        double maxRelativeError = 0.0;
        for (int c = 0; c < 3; c++) {
            maxRelativeError = Math.max(maxRelativeError,
                    Math.abs(receiverEstimate.mean[c] - exact[c]) / Math.max(exact[c], 1e-12));
        }
        check(maxRelativeError < 0.03,
                "receiver-aware PDF-corrected RGB estimate converges within 3% of the exact sum");
        check(receiverEstimate.variance < sceneEstimate.variance * 0.50,
                "receiver-aware proposal cuts synthetic RGB estimator variance by at least 50% ("
                        + String.format("%.4f", sceneEstimate.variance) + " -> "
                        + String.format("%.4f", receiverEstimate.variance) + ")");
        double[] zero = proposal(new double[LIGHTS], UNIFORM_FLOOR);
        check(Math.abs(zero[0] - 1.0 / LIGHTS) < 1e-12
                        && Math.abs(zero[LIGHTS - 1] - 1.0 / LIGHTS) < 1e-12,
                "zero receiver contribution falls back to a uniform proposal");

        boolean[] active = new boolean[LIGHTS];
        int activeCount = 0;
        for (int i = 0; i < LIGHTS; i++) {
            active[i] = i % 5 != 0 && i % 7 != 0; // exercise sparse slots and interior gaps
            if (active[i]) activeCount++;
        }
        double[] sparseProposal = activeProposal(receiverProxy, active, UNIFORM_FLOOR);
        double sparseSum = 0.0;
        for (int i = 0; i < LIGHTS; i++) {
            sparseSum += sparseProposal[i];
            check(sparseProposal[i] == 0.0 || active[i],
                    "sparse proposal never selects an unused light slot");
        }
        check(Math.abs(sparseSum - 1.0) < 1e-12 && activeCount > 0,
                "sparse receiver proposal PDF normalizes over active slots only");

        Random streamingRandom = new Random(0x5A17L);
        int[] observed = new int[LIGHTS];
        boolean exactSelectedPdf = true;
        for (int trial = 0; trial < 200_000; trial++) {
            ProposalSample sample = sampleStreaming(receiverProxy, active, UNIFORM_FLOOR, streamingRandom);
            if (sample.slot < 0 || !active[sample.slot]) throw new AssertionError("streaming sampler selected an inactive slot");
            observed[sample.slot]++;
            exactSelectedPdf &= Math.abs(sample.pdf - sparseProposal[sample.slot]) < 1e-12;
        }
        check(exactSelectedPdf, "streaming GPU-style sampler returns the exact mixture PDF for every selected slot");
        boolean frequenciesMatch = true;
        for (int i = 0; i < LIGHTS; i++) {
            double observedPdf = observed[i] / 200_000.0;
            frequenciesMatch &= Math.abs(observedPdf - sparseProposal[i]) < 0.002;
        }
        check(frequenciesMatch, "one-pass streaming sampler frequencies match the sparse receiver proposal");
    }
}
