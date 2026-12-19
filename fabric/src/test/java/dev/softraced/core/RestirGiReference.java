package dev.softraced.core;

/** CPU reference checks for ReSTIR GI history metadata, surface gating, and reuse Jacobians. */
public final class RestirGiReference {
    private static double[] octEncode(double[] n) {
        double sum = Math.abs(n[0]) + Math.abs(n[1]) + Math.abs(n[2]);
        double x = n[0] / sum, y = n[1] / sum;
        if (n[2] < 0.0) {
            double oldX = x;
            x = (1.0 - Math.abs(y)) * (oldX < 0.0 ? -1.0 : 1.0);
            y = (1.0 - Math.abs(oldX)) * (y < 0.0 ? -1.0 : 1.0);
        }
        return new double[]{x, y};
    }

    private static double[] octDecode(double ox, double oy) {
        double z = 1.0 - Math.abs(ox) - Math.abs(oy);
        if (z < 0.0) {
            double oldX = ox;
            ox = (1.0 - Math.abs(oy)) * (oldX < 0.0 ? -1.0 : 1.0);
            oy = (1.0 - Math.abs(oldX)) * (oy < 0.0 ? -1.0 : 1.0);
        }
        return normalize(new double[]{ox, oy, z});
    }

    private static double[] encodeReceiverNormal(double[] normal) {
        double[] oct = octEncode(normalize(normal));
        return new double[]{oct[0] * 0.5 + 0.5, oct[1] * 0.5 + 0.5};
    }

    private static double[] decodeReceiverNormal(double[] encoded) {
        return octDecode(encoded[0] * 2.0 - 1.0, encoded[1] * 2.0 - 1.0);
    }

    private static long packMeta(int m, double[] normal) {
        return packMeta(m, normal, 0);
    }

    // Mirrors srGiPackMeta: sky:1 | M:5 | oct-normal:6+6 | age:6.
    private static long packMeta(int m, double[] normal, int age) {
        boolean sky = dot(normal, normal) < 0.5;
        double[] oct = sky ? new double[]{0.0, 0.0} : octEncode(normalize(normal));
        long x = Math.round((oct[0] * 0.5 + 0.5) * 63.0);
        long y = Math.round((oct[1] * 0.5 + 0.5) * 63.0);
        return (sky ? 1L << 23 : 0)
                | ((long) Math.max(0, Math.min(m, 31)) << 18)
                | (x << 12) | (y << 6) | Math.max(0, Math.min(age, 63));
    }

    private static double[] unpackNormal(long packed) {
        if ((packed & (1L << 23)) != 0) return new double[]{0.0, 0.0, 0.0};
        return octDecode(((packed >> 12) & 63) / 63.0 * 2.0 - 1.0, ((packed >> 6) & 63) / 63.0 * 2.0 - 1.0);
    }

    private static double jacobianUnclamped(double[] hit, double[] normal, double[] source, double[] target) {
        if (dot(normal, normal) < 0.5) return 1.0;
        double[] oldV = subtract(source, hit), newV = subtract(target, hit);
        double oldD2 = dot(oldV, oldV), newD2 = dot(newV, newV);
        if (oldD2 < 1e-6 || newD2 < 1e-6) return 0.0;
        double oldCos = dot(normal, scale(oldV, 1.0 / Math.sqrt(oldD2)));
        double newCos = dot(normal, scale(newV, 1.0 / Math.sqrt(newD2)));
        if (oldCos <= 0.0 || newCos <= 0.0) return 0.0;
        return (newCos / newD2) / (oldCos / oldD2);
    }

    private static double jacobian(double[] hit, double[] normal, double[] source, double[] target) {
        // Match the shader's exact positive area-measure Jacobian; do not clamp
        // valid corrections, since either bound introduces systematic bias.
        double raw = jacobianUnclamped(hit, normal, source, target);
        return raw > 0.0 ? raw : 0.0;
    }

    private static boolean historySurfaceMatches(double historyDepth, double expectedDepth, double[] historyNormal,
                                                 double[] currentNormal, boolean historyValid) {
        return historyValid && historyDepth > 0.0
                && Math.abs(historyDepth - expectedDepth) <= Math.max(0.1, 0.02 * expectedDepth)
                && dot(historyNormal, currentNormal) >= 0.90;
    }

    private static double temporalReuseM(double historyM, double mCap) {
        return Math.min(historyM, mCap);
    }

    private static boolean giTraceSampleValid(boolean hit, int nx, int ny, int nz) {
        return !hit || nx != 0 || ny != 0 || nz != 0;
    }

    private static int giInitialRepresentedSamples(boolean valid) {
        return valid ? 1 : 0;
    }

    private static double waterBeerLambert(double absorption, double segmentLength) {
        return Math.exp(-Math.max(0.0, absorption) * Math.max(0.0, segmentLength));
    }

    private static double[] inversePreviousReceiver(double[] prevViewPosition, double[] modelViewRow0,
                                                     double[] modelViewRow1, double[] modelViewRow2,
                                                     double[] modelViewTranslation, double[] previousCamera) {
        double[] shifted = subtract(prevViewPosition, modelViewTranslation);
        return new double[]{
            modelViewRow0[0] * shifted[0] + modelViewRow1[0] * shifted[1] + modelViewRow2[0] * shifted[2] + previousCamera[0],
            modelViewRow0[1] * shifted[0] + modelViewRow1[1] * shifted[1] + modelViewRow2[1] * shifted[2] + previousCamera[1],
            modelViewRow0[2] * shifted[0] + modelViewRow1[2] * shifted[1] + modelViewRow2[2] * shifted[2] + previousCamera[2]
        };
    }

    private static double[] normalize(double[] v) {
        return scale(v, 1.0 / Math.sqrt(dot(v, v)));
    }

    private static double[] subtract(double[] a, double[] b) {
        return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] scale(double[] v, double s) {
        return new double[]{v[0] * s, v[1] * s, v[2] * s};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double compressedWeight(double weight, double accumulatedM, double mCap) {
        double storedM = Math.min(accumulatedM, mCap);
        return storedM > 0.0 ? weight * accumulatedM / Math.max(storedM, 1.0) : 0.0;
    }

    private static boolean materialClassesMatch(int a, int b) {
        return a == b;
    }

    private static boolean materialSignaturesMatch(double[] a, double[] b) {
        double delta = Math.max(Math.abs(a[0] - b[0]),
                Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
        return materialClassesMatch((int) a[3], (int) b[3]) && delta <= 0.08;
    }


    private static final class GiCandidate {
        final double[] contribution;
        final double target, W, M, J;

        GiCandidate(double[] contribution, double W, double M, double J) {
            this.contribution = contribution;
            this.target = luminance(contribution);
            this.W = W;
            this.M = M;
            this.J = J;
        }
    }

    private static double luminance(double[] rgb) {
        return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2];
    }

    private static double giCandidateWeight(GiCandidate candidate, double mCap) {
        return candidate.target * candidate.W * Math.min(candidate.M, mCap) * candidate.J;
    }

    private static double[] giSelectedEstimate(GiCandidate selected, double weightSum, double totalM) {
        double scale = weightSum / (Math.max(totalM, 1.0) * selected.target);
        return scale(selected.contribution, scale);
    }

    private static double[] giEnumeratedExpectedEstimate(GiCandidate[] candidates, double mCap) {
        double weightSum = 0.0, totalM = 0.0;
        for (GiCandidate candidate : candidates) {
            weightSum += giCandidateWeight(candidate, mCap);
            totalM += Math.min(candidate.M, mCap);
        }
        double[] expected = new double[3];
        for (GiCandidate candidate : candidates) {
            double weight = giCandidateWeight(candidate, mCap);
            if (weight <= 0.0) continue;
            double probability = weight / weightSum;
            double[] selected = giSelectedEstimate(candidate, weightSum, totalM);
            for (int channel = 0; channel < 3; channel++) expected[channel] += probability * selected[channel];
        }
        return expected;
    }

    private static double[] giReferenceExpectedEstimate(GiCandidate[] candidates, double mCap) {
        double totalM = 0.0;
        double[] expected = new double[3];
        for (GiCandidate candidate : candidates) {
            double m = Math.min(candidate.M, mCap);
            totalM += m;
            // The selection probability contributes target / weightSum, which cancels
            // the selected estimator's weightSum / (totalM * target) factor.
            // The expectation therefore contains W * m * J * contribution.
            double scale = candidate.W * m * candidate.J;
            for (int channel = 0; channel < 3; channel++) {
                expected[channel] += scale * candidate.contribution[channel];
            }
        }
        for (int channel = 0; channel < 3; channel++) expected[channel] /= Math.max(totalM, 1.0);
        return expected;
    }

    private static double closeError(double[] a, double[] b) {
        double error = 0.0;
        for (int channel = 0; channel < 3; channel++) error = Math.max(error, Math.abs(a[channel] - b[channel]));
        return error;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("ok: " + message);
    }

    private static double[] weightedFaceAlbedo(double[][] faces, double[] normal) {
        double[] n = normalizedHitNormal(normal);
        double sum = Math.abs(n[0]) + Math.abs(n[1]) + Math.abs(n[2]);
        if (sum == 0.0) return new double[]{0.0, 0.0, 0.0};
        int[] face = {n[0] > 0.0 ? 0 : 1, n[1] > 0.0 ? 2 : 3, n[2] > 0.0 ? 4 : 5};
        double[] result = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            double weight = Math.abs(n[axis]) / sum;
            for (int channel = 0; channel < 3; channel++) result[channel] += faces[face[axis]][channel] * weight;
        }
        return result;
    }

    private static double[] normalizedHitNormal(double[] normal) {
        double length = Math.sqrt(normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]);
        if (length < Math.sqrt(0.5)) return new double[]{0.0, 0.0, 0.0};
        return new double[]{normal[0] / length, normal[1] / length, normal[2] / length};
    }

    public static void main(String[] args) {
        check(materialClassesMatch(12, 12), "GI spatial reuse accepts matching receiver material classes");
        check(!materialClassesMatch(12, 13), "GI spatial reuse rejects different receiver material classes");
        double[] receiverMaterial = {0.2, 0.4, 0.6, 12.0};
        check(materialSignaturesMatch(receiverMaterial, new double[]{0.2, 0.4, 0.6, 12.0}),
                "GI spatial reuse accepts identical material signatures");
        check(!materialSignaturesMatch(receiverMaterial, new double[]{0.2, 0.4, 0.6, 13.0}),
                "GI spatial reuse rejects different material classes");
        check(materialSignaturesMatch(receiverMaterial, new double[]{0.279, 0.4, 0.6, 12.0}),
                "GI spatial reuse accepts albedo differences at the threshold");
        check(!materialSignaturesMatch(receiverMaterial, new double[]{0.281, 0.4, 0.6, 12.0}),
                "GI spatial reuse rejects albedo differences above the threshold");
        double sourceWeight = 0.375, sourceM = 57.0, mCap = 20.0, nextTarget = 2.75;
        double storedM = Math.min(sourceM, mCap);
        double storedWeight = compressedWeight(sourceWeight, sourceM, mCap);
        check(Math.abs(sourceWeight * sourceM - storedWeight * storedM) < 1e-12,
                "GI M-cap compression preserves aggregate weight during next-frame reuse");
        check(Math.abs(compressedWeight(0.4, 7.0, mCap) - 0.4) < 1e-12,
                "GI reservoir weights remain unchanged below the M cap");
        check(Math.abs(nextTarget * sourceWeight * sourceM - nextTarget * storedWeight * storedM) < 1e-12,
                "GI reused candidate weight is invariant under reservoir M compression");

        // Compose fresh, temporal, and spatial reservoirs so target re-evaluation,
        // source W/M, Jacobian weighting, selection probability, and M-cap all
        // participate in one deterministic expectation check.
        double giMCap = 20.0;
        GiCandidate[] giCandidates = {
            new GiCandidate(new double[]{1.2, 0.8, 0.4}, 1.0, 1.0, 1.0),
            new GiCandidate(new double[]{0.3, 1.4, 0.7}, 0.45, 37.0, 1.35),
            new GiCandidate(new double[]{1.8, 0.2, 0.1}, 0.80, 7.0, 0.65)
        };
        double giWeightSum = 0.0, giTotalM = 0.0;
        for (GiCandidate candidate : giCandidates) {
            giWeightSum += giCandidateWeight(candidate, giMCap);
            giTotalM += Math.min(candidate.M, giMCap);
        }
        double[] enumeratedGi = giEnumeratedExpectedEstimate(giCandidates, giMCap);
        double[] referenceGi = giReferenceExpectedEstimate(giCandidates, giMCap);
        check(closeError(enumeratedGi, referenceGi) < 1e-12,
                "composed GI reservoir selection reproduces the weighted RGB estimator across fresh, temporal, and spatial candidates");
        check(giTotalM > giMCap && giWeightSum > 0.0,
                "composed GI estimator exercises Jacobian-weighted reuse and the reservoir M cap");

        double nextReceiverTarget = 0.73, nextReceiverJacobian = 1.2;
        double storedGiM = Math.min(giTotalM, giMCap);
        boolean allSelectedWeightsPreserved = true;
        for (GiCandidate selected : giCandidates) {
            double selectedW = giWeightSum / (Math.max(giTotalM, 1.0) * selected.target);
            double storedSelectedW = selectedW * giTotalM / Math.max(storedGiM, 1.0);
            double beforeCompression = nextReceiverTarget * selectedW * giTotalM * nextReceiverJacobian;
            double afterCompression = nextReceiverTarget * storedSelectedW * storedGiM * nextReceiverJacobian;
            allSelectedWeightsPreserved &= Math.abs(beforeCompression - afterCompression) < 1e-12;
        }
        check(allSelectedWeightsPreserved,
                "composed GI estimator preserves every selected sample's next-frame reuse weight after M-cap storage");

        // Energy-conservation stress case: exact positive Jacobians are retained,
        // so the estimator remains linear in outgoing RGB radiance and invariant
        // to candidate enumeration order.
        GiCandidate[] energyCandidates = {
            new GiCandidate(new double[]{0.15, 0.80, 0.25}, 0.35, 0.5, 0.25),
            new GiCandidate(new double[]{1.20, 0.10, 0.45}, 0.90, 4.0, 0.75),
            new GiCandidate(new double[]{0.05, 0.30, 1.60}, 0.55, 33.0, 1.80),
            new GiCandidate(new double[]{0.70, 0.65, 0.20}, 0.20, 12.0, 3.25)
        };
        GiCandidate[] reversedEnergyCandidates = {
            energyCandidates[3], energyCandidates[2], energyCandidates[1], energyCandidates[0]
        };
        double[] energyEstimate = giEnumeratedExpectedEstimate(energyCandidates, giMCap);
        double[] reversedEnergyEstimate = giEnumeratedExpectedEstimate(reversedEnergyCandidates, giMCap);
        check(closeError(energyEstimate, reversedEnergyEstimate) < 1e-12,
                "GI expected RGB energy is invariant to candidate enumeration order");
        GiCandidate[] scaledEnergyCandidates = new GiCandidate[energyCandidates.length];
        for (int i = 0; i < energyCandidates.length; i++) {
            GiCandidate candidate = energyCandidates[i];
            scaledEnergyCandidates[i] = new GiCandidate(scale(candidate.contribution, 2.5),
                    candidate.W, candidate.M, candidate.J);
        }
        double[] scaledEnergyEstimate = giEnumeratedExpectedEstimate(scaledEnergyCandidates, giMCap);
        check(closeError(scaledEnergyEstimate, scale(energyEstimate, 2.5)) < 1e-12,
                "GI expected RGB energy scales linearly with outgoing radiance");
        GiCandidate singleEnergyCandidate =
                new GiCandidate(new double[]{0.4, 1.1, 0.2}, 0.4, 7.0, 2.5);
        double[] singleEnergyEstimate =
                giEnumeratedExpectedEstimate(new GiCandidate[]{singleEnergyCandidate}, giMCap);
        check(closeError(singleEnergyEstimate, scale(singleEnergyCandidate.contribution,
                        singleEnergyCandidate.W * singleEnergyCandidate.J)) < 1e-12,
                "single-candidate GI energy equals its radiance times reservoir weight and Jacobian");



        double[] hitNormal = normalize(new double[]{0.2, 0.7, -0.5});
        long packed = packMeta(17, hitNormal, 29);
        double[] decoded = unpackNormal(packed);
        check(((packed >> 18) & 31) == 17 && (packed & 63) == 29 && dot(hitNormal, decoded) > 0.998,
                "GI 6-bit hit normal, represented sample count, and 6-bit age match shader metadata");
        long skyPacked = packMeta(3, new double[]{0.0, 0.0, 0.0}, 41);
        double[] skyNormal = unpackNormal(skyPacked);
        check(skyNormal[0] == 0.0 && skyNormal[1] == 0.0 && skyNormal[2] == 0.0
                        && ((skyPacked >> 18) & 31) == 3 && (skyPacked & 63) == 41,
                "sky GI metadata preserves sky marker, M, and age");
        check(giTraceSampleValid(false, 0, 0, 0),
                "a genuine sky miss remains a valid GI sample");
        check(giTraceSampleValid(true, 1, 0, 0),
                "an opaque voxel face hit remains a valid GI sample");
        check(!giTraceSampleValid(true, 0, 0, 0) && giInitialRepresentedSamples(false) == 0,
                "a zero-normal t=0 opaque self-hit is rejected and contributes no reservoir samples");

        check(Math.abs(waterBeerLambert(0.8, 0.25) - Math.exp(-0.2)) < 1e-12,
                "water absorption attenuates a short segment contained entirely in one endpoint voxel");
        check(waterBeerLambert(0.8, 0.0) == 1.0 && waterBeerLambert(-0.8, 0.25) == 1.0,
                "water absorption remains neutral for zero-length segments and non-positive coefficients");

        double[][] faceColors = {
                {1.0, 0.0, 0.0}, {1.0, 0.0, 0.0},
                {0.0, 1.0, 0.0}, {0.0, 1.0, 0.0},
                {0.0, 0.0, 1.0}, {0.0, 0.0, 1.0}
        };
        double[] edgeAlbedo = weightedFaceAlbedo(faceColors, new double[]{-1.0, -1.0, 0.0});
        check(Math.abs(edgeAlbedo[0] - 0.5) < 1e-12 && Math.abs(edgeAlbedo[1] - 0.5) < 1e-12
                        && edgeAlbedo[2] == 0.0,
                "two-axis edge hits blend the two participating face albedos equally");
        double[] axisAlbedo = weightedFaceAlbedo(faceColors, new double[]{0.0, 0.0, 1.0});
        check(axisAlbedo[2] == 1.0 && axisAlbedo[0] == 0.0 && axisAlbedo[1] == 0.0,
                "single-axis face hits preserve the original face albedo exactly");
        double[] cornerAlbedo = weightedFaceAlbedo(faceColors, new double[]{-1.0, -1.0, -1.0});
        check(Math.abs(cornerAlbedo[0] - 1.0 / 3.0) < 1e-12
                        && Math.abs(cornerAlbedo[1] - 1.0 / 3.0) < 1e-12
                        && Math.abs(cornerAlbedo[2] - 1.0 / 3.0) < 1e-12,
                "three-axis corner hits blend all participating face albedos");

        double[] cornerHitNormal = normalizedHitNormal(new double[]{-1.0, -1.0, -1.0});
        check(Math.abs(cornerHitNormal[0] * cornerHitNormal[0]
                        + cornerHitNormal[1] * cornerHitNormal[1]
                        + cornerHitNormal[2] * cornerHitNormal[2] - 1.0) < 1e-12,
                "simultaneous three-axis voxel hits produce a unit shading normal");
        double[] degenerateHitNormal = normalizedHitNormal(new double[]{0.0, 0.0, 0.0});
        check(degenerateHitNormal[0] == 0.0 && degenerateHitNormal[1] == 0.0 && degenerateHitNormal[2] == 0.0,
                "degenerate zero hit normals are rejected before shading");

        double[] planeNormal = {0.0, 0.0, -1.0};
        double[] hit = {0.0, 0.0, 2.0}, source = {0.0, 0.0, 0.0};
        check(Math.abs(jacobian(hit, planeNormal, source, source) - 1.0) < 1e-12,
                "GI reuse Jacobian is one when the receiver is unchanged");
        double shifted = jacobian(hit, planeNormal, source, new double[]{1.0, 0.0, 0.0});
        check(shifted > 0.0 && shifted < 1.0, "GI reuse Jacobian adjusts a shifted receiver");
        double largeJacobian = jacobian(hit, planeNormal, source, new double[]{0.0, 0.0, 1.5});
        check(Math.abs(largeJacobian - 16.0) < 1e-12,
                "GI reuse preserves an exact Jacobian above the former upper clamp");
        double smallJacobian = jacobian(hit, planeNormal, source, new double[]{0.0, 0.0, -5.0});
        check(Math.abs(smallJacobian - (4.0 / 49.0)) < 1e-12,
                "GI reuse preserves an exact Jacobian below the former lower clamp");
        check(Math.abs(jacobian(hit, planeNormal, source, new double[]{0.0, 0.0, 1.0})
                        / jacobianUnclamped(hit, planeNormal, source, new double[]{0.0, 0.0, 1.0}) - 1.0) < 1e-12,
                "GI Jacobian matches the unclamped analytic area-measure correction");
        check(jacobian(hit, planeNormal, source, new double[]{0.0, 0.0, 4.0}) == 0.0,
                "GI reuse rejects a sample behind its hit surface");
        double nearGrazing = jacobian(new double[]{0.0, 0.0, 0.0}, new double[]{0.0, 0.0, 1.0},
                new double[]{1.0, 0.0, 1.0}, new double[]{1.0, 0.0, 5e-5});
        check(nearGrazing > 0.0 && Double.isFinite(nearGrazing),
                "GI Jacobian retains valid near-grazing samples with small positive cosine");
        double[] analyticHit = {0.0, 0.0, 2.0};
        double[] analyticNormal = {0.0, 0.0, -1.0};
        double[] analyticSource = {0.0, 0.0, 0.0};
        check(Math.abs(jacobian(analyticHit, analyticNormal, analyticSource,
                new double[]{0.0, 0.0, 1.0}) - 4.0) < 1e-12,
                "GI Jacobian follows inverse-square distance scaling");
        check(Math.abs(jacobian(analyticHit, analyticNormal, analyticSource,
                new double[]{0.0, 0.0, -2.0}) - 0.25) < 1e-12,
                "GI Jacobian decreases with the squared receiver distance");
        check(Math.abs(jacobian(analyticHit, analyticNormal, analyticSource,
                new double[]{1.0, 0.0, 1.0}) - Math.sqrt(2.0)) < 1e-12,
                "GI Jacobian includes the hit-surface cosine term");
        check(jacobian(analyticHit, analyticNormal, analyticSource, analyticHit) == 0.0,
                "GI Jacobian rejects a degenerate target at the hit point");
        check(jacobian(analyticHit, analyticNormal, analyticSource,
                new double[]{0.0, 0.0, 4.0}) == 0.0,
                "GI Jacobian rejects receivers behind the hit surface");
        check(jacobian(analyticHit, new double[]{0.0, 0.0, 0.0},
                analyticSource, new double[]{0.0, 0.0, 4.0}) == 1.0,
                "sky GI samples bypass the surface Jacobian");


        double[] normal = normalize(new double[]{0.2, 0.7, -0.5});
        double[] decodedReceiverNormal = decodeReceiverNormal(encodeReceiverNormal(normal));
        check(dot(normal, decodedReceiverNormal) > 0.99999, "GI receiver normal history round-trips through octahedral encoding");
        check(historySurfaceMatches(10.05, 10.0, decodedReceiverNormal, normal, true),
                "temporal GI history accepts matching depth and receiver normal");
        check(!historySurfaceMatches(12.0, 10.0, decodedReceiverNormal, normal, true), "temporal GI history rejects a depth mismatch");
        check(!historySurfaceMatches(10.0, 10.0, decodedReceiverNormal, new double[]{0.0, -1.0, 0.0}, true),
                "temporal GI history rejects a receiver-normal mismatch");
        check(!historySurfaceMatches(0.0, 10.0, decodedReceiverNormal, normal, true), "temporal GI history rejects missing history");
        check(!historySurfaceMatches(10.0, 10.0, decodedReceiverNormal, normal, false),
                "temporal GI history rejects invalid direct-reservoir history");

        double[] previousCamera = {100.0, 20.0, -50.0};
        double[] worldReceiver = {103.0, 22.0, -47.0};
        double[] relative = subtract(worldReceiver, previousCamera);
        double[] modelViewRow0 = {0.0, -1.0, 0.0};
        double[] modelViewRow1 = {1.0, 0.0, 0.0};
        double[] modelViewRow2 = {0.0, 0.0, 1.0};
        double[] viewPosition = {
            modelViewRow0[0] * relative[0] + modelViewRow0[1] * relative[1] + modelViewRow0[2] * relative[2],
            modelViewRow1[0] * relative[0] + modelViewRow1[1] * relative[1] + modelViewRow1[2] * relative[2],
            modelViewRow2[0] * relative[0] + modelViewRow2[1] * relative[1] + modelViewRow2[2] * relative[2]
        };
        double[] reconstructed = inversePreviousReceiver(viewPosition, modelViewRow0, modelViewRow1, modelViewRow2,
                new double[]{0.0, 0.0, 0.0}, previousCamera);
        check(Math.abs(reconstructed[0] - worldReceiver[0]) < 1e-12
                && Math.abs(reconstructed[1] - worldReceiver[1]) < 1e-12
                && Math.abs(reconstructed[2] - worldReceiver[2]) < 1e-12,
                "temporal GI receiver reconstruction undoes previous model-view rotation");
        check(Math.abs(temporalReuseM(20.0, 12.0) - 12.0) < 1e-12,
                "GI temporal reuse caps represented history at the configured M limit");
        check(Math.abs(temporalReuseM(8.0, 20.0) - 8.0) < 1e-12,
                "GI temporal reuse preserves history M below the cap");

    }
}
