package dev.softraced.core;

/** Plain-main harness (no JUnit needed): java -cp out dev.softraced.core.CoreSelfTest */
public final class CoreSelfTest {
    static int fails = 0;
    static void check(boolean c, String what) { if (!c) { fails++; System.out.println("FAIL: " + what); } else System.out.println("ok:   " + what); }

    public static void main(String[] a) {
        VoxelGrid g = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        g.set(10, 5, 10, 1, true);
        check(g.isSolid(10, 5, 10), "set/isSolid");
        check(!g.isSolid(11, 5, 10), "neighbour empty");
        g.set(10, 5, 10, 0, false);
        check(!g.isSolid(10, 5, 10), "clear voxel");

        VoxelGrid versionedGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        long brickVersion0 = versionedGrid.brickIndexVersion(), voxelVersion0 = versionedGrid.voxelVersion();
        versionedGrid.setKind(1, 1, 1, 3, VoxelGrid.OPAQUE);
        long brickVersion1 = versionedGrid.brickIndexVersion(), voxelVersion1 = versionedGrid.voxelVersion();
        versionedGrid.setKind(2, 1, 1, 4, VoxelGrid.OPAQUE);
        check(brickVersion1 == brickVersion0 + 1 && voxelVersion1 == voxelVersion0 + 1
                && versionedGrid.brickIndexVersion() == brickVersion1
                && versionedGrid.voxelVersion() == voxelVersion1 + 1,
                "voxel payload and sparse-brick map expose independent dirty versions");
        BlockPalette versionedPalette = new BlockPalette();
        long paletteVersion0 = versionedPalette.paletteVersion(), faceVersion0 = versionedPalette.faceVersion();
        versionedPalette.set(1, 0.2f, 0.3f, 0.4f, 0.5f, 0f, 0f, 0f);
        long paletteVersion1 = versionedPalette.paletteVersion(), faceVersion1 = versionedPalette.faceVersion();
        versionedPalette.setFace(1, 2, 0.8f, 0.7f, 0.6f);
        versionedPalette.setMaterial(1, 0.4f, 0.2f);
        check(paletteVersion1 > paletteVersion0 && faceVersion1 > faceVersion0
                && versionedPalette.faceVersion() == faceVersion1 + 1
                && versionedPalette.paletteVersion() == paletteVersion1 + 1,
                "palette material and face-color changes expose independent dirty versions");
        long tintPaletteVersion = versionedPalette.paletteVersion(), tintFaceVersion = versionedPalette.faceVersion();
        versionedPalette.applyTint(1, new float[]{0.7f, 0.6f, 0.5f}, false, true);
        check(versionedPalette.paletteVersion() == tintPaletteVersion + 1
                && versionedPalette.faceVersion() == tintFaceVersion + 1,
                "biome tint mutations increment their upload versions");

        VoxelGrid shifted = new VoxelGrid(16, 8, 16, 8);
        shifted.setOrigin(0, 0, 0);
        shifted.set(2, 2, 2, 17, true);
        shifted.set(10, 2, 2, 29, true);
        shifted.shiftOrigin(8, 0, 0);
        check(shifted.isSolid(10, 2, 2) && shifted.blockId(10, 2, 2) == 29, "window shift retains overlapping brick data");
        check(!shifted.contains(2, 2, 2), "window shift drops cells outside the new bounds");
        shifted.shiftOrigin(16, 0, 0);
        check(!shifted.isSolid(10, 2, 2), "second window shift drops old non-overlapping data");
        check(shifted.set(18, 2, 2, 31, true) && shifted.blockId(18, 2, 2) == 31, "shifted grid safely reuses released brick slots");

        SrConfig legacyConfig = SrConfig.parse(new java.io.StringReader(
                "{\"scanColumnsPerTick\":24,\"traceRadius\":256,\"maxLightsPerChunk\":20,\"maxLights\":510,\"perfMode\":0,\"textureColors\":true,\"multiThread\":true}"));
        check(legacyConfig.configVersion == 2 && legacyConfig.scanColumnsPerTick == 4 && legacyConfig.traceRadius == 64
                && legacyConfig.maxLightsPerChunk == 8 && legacyConfig.maxLights == 128
                && legacyConfig.perfMode == SrConfig.PERF_LOW_LATENCY && !legacyConfig.textureColors && !legacyConfig.multiThread,
                "legacy high-cost configs migrate to safe defaults");

        SrConfig safeDefaults = new SrConfig();
        check(safeDefaults.perfMode == SrConfig.PERF_LOW_LATENCY && safeDefaults.scanColumnsPerTick <= 4
                && safeDefaults.traceRadius <= 64 && !safeDefaults.textureColors && !safeDefaults.multiThread,
                "safe defaults avoid costly texture I/O and unsafe worker access");

        // Immutable world snapshots must contain no Minecraft state handles and must deep-copy mutable block metadata.
        Object liveState = new Object();
        double[] liveBox = {0, 0, 0, 1, 1, 1};
        int[] liveFaces = {1, 2, 3, 4, 5, 6};
        float[] liveMaterial = {0.4f, 0.2f};
        BlockData liveData = new BlockData("test:shape", null, 0, false, false, false, 0,
                java.util.List.of(liveBox), liveFaces, liveMaterial);
        WorldView liveWorld = new WorldView() {
            public int minY() { return 0; }
            public int maxYExclusive() { return 8; }
            public Object stateAt(int x, int y, int z) { return liveState; }
            public BlockData describe(Object state) { return liveData; }
        };
        java.util.IdentityHashMap<Object, BlockData> descriptions = new java.util.IdentityHashMap<>();
        ColumnSnapshot snapshot = ColumnSnapshot.capture(liveWorld, 0, 0, 0, 8, descriptions, 7L);
        Object snapshotState = snapshot.stateAt(0, 0, 0);
        liveBox[0] = 0.75;
        liveFaces[0] = 99;
        liveMaterial[0] = 0.9f;
        BlockData frozen = snapshot.describe(snapshotState);
        check(snapshotState != liveState && snapshot.generation() == 7L && snapshot.uniqueStateCount() == 1
                && snapshot.capturedCellCount() == 9 * 9 * 8 && descriptions.size() == 1,
                "column snapshot stores deduplicated opaque tokens and a bounded halo");
        check(snapshot.describe(snapshot.stateAt(0, -1, 0)).air(), "snapshot reads outside world height as air");
        ColumnSnapshot compactSnapshot = ColumnSnapshot.capture(liveWorld, 0, 0, 0, 8,
                new java.util.IdentityHashMap<>(), 9L, false);
        check(compactSnapshot.capturedCellCount() == 8 * 8 * 8
                && compactSnapshot.describe(compactSnapshot.stateAt(-1, 0, 0)).air(),
                "compact snapshot omits unused neighbour halo when multi-block models are absent");
        check(frozen.boxes().get(0)[0] == 0.0 && frozen.faceColors()[0] == 1
                && Math.abs(frozen.material()[0] - 0.4f) < 1e-6,
                "column snapshot deep-copies mutable geometry and material metadata");

        BlockData flowingWater = new BlockData("minecraft:water", "minecraft:water[level=4]", 0,
                false, false, true, 0x3F76E4, null);
        WorldView flowingWorld = new WorldView() {
            public int minY() { return 0; }
            public int maxYExclusive() { return 8; }
            public Object stateAt(int x, int y, int z) { return y == 5 ? "flowing" : "air"; }
            public BlockData describe(Object state) { return "flowing".equals(state) ? flowingWater : BlockData.airBlock(); }
        };
        ColumnSnapshot flowingSnapshot = ColumnSnapshot.capture(flowingWorld, 0, 0, 0, 8,
                new java.util.IdentityHashMap<>(), 8L);
        check(Math.abs(flowingWorld.fluidHeightAt(0, 5, 0) - 4f / 9f) < 1e-6
                && Math.abs(flowingSnapshot.fluidHeightAt(0, 5, 0) - 4f / 9f) < 1e-6,
                "flowing-fluid height is state-derived and preserved by immutable snapshots");

        WorldView nativeHeightWorld = new WorldView() {
            public int minY() { return 0; }
            public int maxYExclusive() { return 8; }
            public Object stateAt(int x, int y, int z) { return y == 5 ? "flowing" : "air"; }
            public BlockData describe(Object state) { return "flowing".equals(state) ? flowingWater : BlockData.airBlock(); }
            @Override public float fluidHeight(Object state, BlockData data, int x, int y, int z) {
                return data != null && data.fluid() ? 0.25f : 0f;
            }
        };
        ColumnSnapshot nativeHeightSnapshot = ColumnSnapshot.capture(nativeHeightWorld, 0, 0, 0, 8,
                new java.util.IdentityHashMap<>(), 10L);
        check(Math.abs(nativeHeightWorld.fluidHeightAt(0, 5, 0) - 0.25f) < 1e-6
                && Math.abs(nativeHeightSnapshot.fluidHeightAt(0, 5, 0) - 0.25f) < 1e-6,
                "native fluid-height override is used by snapshot capture");

        LightDefinitions rgbDefs = LightDefinitions.parse(new java.io.StringReader(
                "{\"format\":\"softraced\",\"lights\":{\"test:emitter\":{\"color\":\"#20a0ff\",\"intensity\":120,\"radius\":8,\"traced\":true}}}"));
        LightDefinitions.Light rgb = rgbDefs.lookup("test:emitter", null);
        check(rgb != null && Math.abs(rgb.r() - 32f / 255f) < 1e-5 && Math.abs(rgb.g() - 160f / 255f) < 1e-5
                && Math.abs(rgb.b() - 1f) < 1e-5, "native light definitions preserve RGB emitter colour");

        g.set(20, 5, 5, 7, true);
        var h = VoxelTracer.trace(g, 5.5, 5.5, 5.5, 1, 0, 0, 64);
        check(h.hit && h.x == 20 && h.nx == -1 && Math.abs(h.t - 14.5) < 1e-6, "ray +X hits voxel 20 with normal -X, t=14.5");
        var m = VoxelTracer.trace(g, 5.5, 6.5, 5.5, 1, 0, 0, 64);
        check(!m.hit, "ray one row above misses");
        var s = VoxelTracer.trace(g, 30.5, 5.5, 5.5, -1, 0, 0, 64);
        check(s.hit && s.x == 20 && s.nx == 1, "ray -X hits from other side, normal +X");
        check(!VoxelTracer.trace(g, 5.5, 5.5, 5.5, 1, 0, 0, 10).hit, "maxT respected");
        check(VoxelTracer.visible(g, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5), "visible before wall");
        check(!VoxelTracer.visible(g, 5.5, 5.5, 5.5, 25.5, 5.5, 5.5), "blocked by wall");

        // diagonal, cross-brick
        g.set(40, 40, 40, 3, true);
        double inv = 1 / Math.sqrt(3);
        var d = VoxelTracer.trace(g, 33.5, 33.5, 33.5, inv, inv, inv, 64);
        check(d.hit && d.x == 40 && d.y == 40 && d.z == 40, "diagonal hit");

        // brute-force cross-check against dense sampling
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < 300; i++) g.set(r.nextInt(64), r.nextInt(64), r.nextInt(64), 1, true);
        int bad = 0;
        for (int i = 0; i < 2000; i++) {
            double ox = r.nextDouble() * 64, oy = r.nextDouble() * 64, oz = r.nextDouble() * 64;
            double dx = r.nextGaussian(), dy = r.nextGaussian(), dz = r.nextGaussian(), l = Math.sqrt(dx*dx+dy*dy+dz*dz);
            dx /= l; dy /= l; dz /= l;
            if (g.isSolid((int)Math.floor(ox),(int)Math.floor(oy),(int)Math.floor(oz))) continue;
            var hit = VoxelTracer.trace(g, ox, oy, oz, dx, dy, dz, 40);
            // march finely
            boolean ref = false; double tref = -1;
            for (double t = 0; t < 40; t += 0.002) {
                int x=(int)Math.floor(ox+dx*t), y=(int)Math.floor(oy+dy*t), z=(int)Math.floor(oz+dz*t);
                if (x<0||y<0||z<0||x>=64||y>=64||z>=64) { ref=false; break; }
                if (g.isSolid(x,y,z)) { ref = true; tref = t; break; }
            }
            if (ref != hit.hit || (ref && Math.abs(tref - hit.t) > 0.01)) bad++;
        }
        check(bad <= 5, "DDA matches fine marching (mismatches=" + bad + "/2000, tolerance 5 for grazing edges)");
        // ---- translucency ----
        VoxelGrid tg = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        BlockPalette pal = new BlockPalette();
        pal.set(5, 1f, 0f, 0f, 0.8f, 0, 0, 0);
        tg.setKind(10, 5, 5, 5, VoxelGrid.TRANSLUCENT);
        float[] tr = new float[3];
        VoxelTracer.transmittance(tg, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        check(Math.abs(tr[0] - 1f) < 1e-5 && Math.abs(tr[1] - 0.2f) < 1e-5, "red glass tints light (r=1, g=0.2)");
        check(!tg.isSolid(10, 5, 5) && tg.kindAt(10, 5, 5) == VoxelGrid.TRANSLUCENT, "translucent is not opaque");

        // Glass tint comes from the block state's map colour, including unknown modded glass IDs.
        float[] moddedGlass = SrEngine.glassTransmissionColor(
                new BlockData("example:amber_glass", null, 0, false, false, false, 0xFF8000, null), "amber_glass");
        check(moddedGlass != null && Math.abs(moddedGlass[0] - 1f) < 1e-5
                && Math.abs(moddedGlass[1] - (float)Math.pow(128 / 255f, 2.2)) < 1e-5
                && moddedGlass[2] == 0f, "modded glass tint uses its map colour in linear-light space");
        float[] fallbackGlass = SrEngine.glassTransmissionColor(
                new BlockData("minecraft:red_stained_glass", null, 0, false, false, false, -1, null), "red_stained_glass");
        check(fallbackGlass != null && Math.abs(fallbackGlass[0] - .8f) < 1e-5
                && Math.abs(fallbackGlass[1] - .15f) < 1e-5, "vanilla dye tint remains available when map colour is absent");
        BlockPalette glassPalette = new BlockPalette();
        glassPalette.set(6, moddedGlass[0], moddedGlass[1], moddedGlass[2], .7f, 0, 0, 0);
        VoxelGrid glassGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        glassGrid.setKind(10, 5, 5, 6, VoxelGrid.TRANSLUCENT);
        VoxelTracer.transmittance(glassGrid, glassPalette.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        check(Math.abs(tr[0] - 1f) < 1e-5
                && Math.abs(tr[1] - (.3f + moddedGlass[1] * .7f)) < 1e-5
                && Math.abs(tr[2] - .3f) < 1e-5, "modded glass map tint reaches the RGB transmission estimator");
        check(!VoxelTracer.trace(tg, 5.5, 5.5, 5.5, 1, 0, 0, 30).hit, "opaque tracer passes through glass");
        tg.setKind(12, 5, 5, 1, VoxelGrid.OPAQUE);
        VoxelTracer.transmittance(tg, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        check(tr[0] == 0f, "opaque behind glass blocks light");

        // ---- packed-buffer transmittance mirror vs CPU reference ----
        var packedPalette = GpuPacker.palette(pal);
        float[] packedTr = new float[3];
        tg.setKind(12, 5, 5, 0, VoxelGrid.AIR);
        PackedTracerMirror transMirror = new PackedTracerMirror(tg);
        VoxelTracer.transmittance(tg, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        transMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 15.5f, 5.5f, 5.5f, packedTr);
        check(Math.abs(tr[0] - packedTr[0]) < 1e-5 && Math.abs(tr[1] - packedTr[1]) < 1e-5
                && Math.abs(tr[2] - packedTr[2]) < 1e-5 && Math.abs(packedTr[1] - 0.2f) < 1e-5,
                "packed transmittance preserves RGB glass tint");
        tg.setKind(12, 5, 5, 1, VoxelGrid.OPAQUE);
        VoxelTracer.transmittance(tg, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        transMirror = new PackedTracerMirror(tg);
        transMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 15.5f, 5.5f, 5.5f, packedTr);
        check(tr[0] == 0f && packedTr[0] == 0f && packedTr[1] == 0f && packedTr[2] == 0f,
                "packed transmittance blocks on opaque voxel");

        // Water uses path-length absorption rather than a fixed tint per occupied block.
        float[] waterSigma = SrEngine.waterAbsorptionCoefficients(
                new BlockData("minecraft:water", null, 0, false, false, true, 0x3F76E4, null));
        check(waterSigma[0] > waterSigma[1] && waterSigma[1] > waterSigma[2] && waterSigma[2] > 0f,
                "water map colour produces wavelength-dependent absorption");
        BlockPalette waterPalette = new BlockPalette();
        waterPalette.set(7, waterSigma[0], waterSigma[1], waterSigma[2], -1f, 0, 0, 0);

        // Fluid geometry is per voxel, independent of the shared material palette.
        BlockPalette surfacePalette = new BlockPalette();
        surfacePalette.set(9, waterSigma[0], waterSigma[1], waterSigma[2], -1f, 0, 0, 0);
        VoxelGrid surfaceGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        surfaceGrid.setFluid(10, 5, 5, 9, 0.5f);
        float surfaceHeight = surfaceGrid.fluidHeightAt(10, 5, 5);
        check((surfaceGrid.blockId(10, 5, 5) & 0xFFF) == 9
                && Math.abs(surfaceHeight - 8f / 15f) < 1e-6,
                "fluid height is packed per voxel without changing the palette ID");
        float[] partialWaterTr = new float[3];
        VoxelTracer.transmittance(surfaceGrid, surfacePalette.colorOpacity,
                10.5, 6.5, 5.5, 10.5, 4.5, 5.5, partialWaterTr);
        double waterF0BaseForSurface = (1.333 - 1.0) / (1.333 + 1.0);
        double surfaceInterfaceT = 1.0 - waterF0BaseForSurface * waterF0BaseForSurface;
        float expectedPartialWater = (float)Math.exp(-waterSigma[0] * surfaceHeight)
                * (float)(surfaceInterfaceT * surfaceInterfaceT);
        check(Math.abs(partialWaterTr[0] - expectedPartialWater) < 2e-5,
                "vertical transmission integrates only actual fluid height and both interfaces");
        VoxelTracer.transmittance(surfaceGrid, surfacePalette.colorOpacity,
                5.5, 5.75, 5.5, 15.5, 5.75, 5.5, partialWaterTr);
        check(Math.abs(partialWaterTr[0] - 1f) < 1e-5
                && Math.abs(partialWaterTr[1] - 1f) < 1e-5
                && Math.abs(partialWaterTr[2] - 1f) < 1e-5,
                "rays above a flowing-fluid surface do not absorb or refract");
        PackedTracerMirror surfaceMirror = new PackedTracerMirror(surfaceGrid);
        float[] packedPartialWater = new float[3];
        surfaceMirror.transmittance(GpuPacker.palette(surfacePalette),
                10.5f, 6.5f, 5.5f, 10.5f, 4.5f, 5.5f, packedPartialWater);
        check(Math.abs(packedPartialWater[0] - expectedPartialWater) < 2e-5
                && Math.abs(packedPartialWater[1] - (float)Math.exp(-waterSigma[1] * surfaceHeight)
                    * (float)(surfaceInterfaceT * surfaceInterfaceT)) < 2e-5,
                "packed-buffer reference preserves partial-fluid absorption and interface losses");

        VoxelGrid waterGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        for (int wy = 5; wy <= 10; wy++) {
            waterGrid.setKind(10, wy, 5, 7, VoxelGrid.TRANSLUCENT);
            waterGrid.setKind(11, wy, 5, 7, VoxelGrid.TRANSLUCENT);
        }
        float[] waterTr = new float[3];
        VoxelTracer.transmittance(waterGrid, waterPalette.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, waterTr);
        double waterF0Base = (1.333 - 1.0) / (1.333 + 1.0);
        double waterF0 = waterF0Base * waterF0Base;
        float normalInterfaceT = (float)(1.0 - waterF0);
        check(Math.abs(waterTr[0] - (float)Math.exp(-waterSigma[0] * 2f) * normalInterfaceT * normalInterfaceT) < 1e-5
                && Math.abs(waterTr[1] - (float)Math.exp(-waterSigma[1] * 2f) * normalInterfaceT * normalInterfaceT) < 1e-5
                && Math.abs(waterTr[2] - (float)Math.exp(-waterSigma[2] * 2f) * normalInterfaceT * normalInterfaceT) < 1e-5,
                "normal-incidence water transmission includes entry and exit Fresnel losses plus Beer-Lambert absorption");
        float[] angledWaterTr = new float[3];
        VoxelTracer.transmittance(waterGrid, waterPalette.colorOpacity,
                5.5, 5.5, 5.5, 15.5, 10.5, 5.5, angledWaterTr);
        double angledCos = 2.0 / Math.sqrt(5.0);
        double angledFEnter = VoxelTracer.waterInterfaceReflectance(angledCos, true);
        double angledFExit = VoxelTracer.waterInterfaceReflectance(angledCos, false);
        double angledWaterLength = 2.0 / angledCos;
        double angledInterfaceT = (1.0 - angledFEnter) * (1.0 - angledFExit);
        check(Math.abs(angledWaterTr[0] - (float)Math.exp(-waterSigma[0] * angledWaterLength)
                        * (float)angledInterfaceT) < 2e-5,
                "oblique water transmission increases Fresnel loss and preserves physical path length");
        float normalReflectance = VoxelTracer.waterInterfaceReflectance(1.0, true);
        float grazingAirReflectance = VoxelTracer.waterInterfaceReflectance(0.1, true);
        float totalInternalReflectance = VoxelTracer.waterInterfaceReflectance(0.5, false);
        float packedNormalReflectance = PackedTracerMirror.waterInterfaceReflectance(1f, true);
        float packedTotalInternalReflectance = PackedTracerMirror.waterInterfaceReflectance(0.5f, false);
        check(Math.abs(normalReflectance - (float)waterF0) < 1e-6
                && Math.abs(normalReflectance + normalInterfaceT - 1f) < 1e-6
                && grazingAirReflectance > normalReflectance
                && totalInternalReflectance == 1f
                && Math.abs(packedNormalReflectance - normalReflectance) < 1e-6
                && Math.abs(packedTotalInternalReflectance - totalInternalReflectance) < 1e-6,
                "exact water Fresnel conserves energy, distinguishes entry/exit, handles total internal reflection, and matches packed reference");
        float[] normalRefracted = VoxelTracer.waterRefractDirection(0, -1, 0, 0, 1, 0, true);
        float[] obliqueRefracted = VoxelTracer.waterRefractDirection(0.5, -Math.sqrt(0.75), 0, 0, 1, 0, true);
        float[] packedObliqueRefracted = PackedTracerMirror.waterRefractDirection(0.5f, (float)-Math.sqrt(0.75), 0f, 0f, 1f, 0f, true);
        float[] totalInternalRefracted = VoxelTracer.waterRefractDirection(0.8660254, 0.5, 0, 0, -1, 0, false);
        check(normalRefracted != null && Math.abs(normalRefracted[1] + 1f) < 1e-6
                && obliqueRefracted != null && obliqueRefracted[0] < 0.5f
                && Math.abs(obliqueRefracted[0] - packedObliqueRefracted[0]) < 1e-6
                && totalInternalRefracted == null,
                "Snell refraction bends rays toward the normal, matches packed reference, and rejects total internal transmission");
        float[] waterBlockMode = new float[3];
        VoxelTracer.transmittance(waterGrid, waterPalette.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5,
                VoxelTracer.TRANSPARENCY_PER_BLOCK, waterBlockMode);
        check(Math.abs(waterBlockMode[2] - waterTr[2]) < 1e-5,
                "per-block transparency mode still integrates continuous water depth");
        BlockPalette mixedWaterGlassPalette = new BlockPalette();
        mixedWaterGlassPalette.set(7, waterSigma[0], waterSigma[1], waterSigma[2], -1f, 0, 0, 0);
        mixedWaterGlassPalette.set(8, 0.2f, 0.4f, 0.8f, 0.5f, 0, 0, 0);
        VoxelGrid mixedWaterGlassGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        mixedWaterGlassGrid.setKind(10, 5, 5, 7, VoxelGrid.TRANSLUCENT);
        mixedWaterGlassGrid.setKind(11, 5, 5, 7, VoxelGrid.TRANSLUCENT);
        mixedWaterGlassGrid.setKind(12, 5, 5, 8, VoxelGrid.TRANSLUCENT);
        float[] waterThenGlass = new float[3];
        VoxelTracer.transmittance(mixedWaterGlassGrid, mixedWaterGlassPalette.colorOpacity,
                5.5, 5.5, 5.5, 15.5, 5.5, 5.5,
                VoxelTracer.TRANSPARENCY_PER_BLOCK, waterThenGlass);
        float glassR = 0.5f + 0.5f * 0.2f, glassG = 0.5f + 0.5f * 0.4f, glassB = 0.5f + 0.5f * 0.8f;
        check(Math.abs(waterThenGlass[0] - waterTr[0] * glassR) < 1e-5
                && Math.abs(waterThenGlass[1] - waterTr[1] * glassG) < 1e-5
                && Math.abs(waterThenGlass[2] - waterTr[2] * glassB) < 1e-5,
                "water absorption does not consume the first glass tint in per-block mode");
        float[] waterOpaqueMode = new float[3];
        VoxelTracer.transmittance(waterGrid, waterPalette.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5,
                VoxelTracer.TRANSPARENCY_OPAQUE, waterOpaqueMode);
        check(waterOpaqueMode[0] == 0f && waterOpaqueMode[1] == 0f && waterOpaqueMode[2] == 0f,
                "opaque transparency mode treats water as blocking");
        float[] waterPartialPath = new float[3];
        VoxelTracer.transmittance(waterGrid, waterPalette.colorOpacity, 10.25, 5.5, 5.5, 11.75, 5.5, 5.5,
                waterPartialPath);
        check(Math.abs(waterPartialPath[0] - (float)Math.exp(-waterSigma[0] * 1.5f)) < 1e-5,
                "water source and destination voxels contribute only their in-segment path length");
        var packedWaterPalette = GpuPacker.palette(waterPalette);
        PackedTracerMirror waterMirror = new PackedTracerMirror(waterGrid);
        float[] packedWaterTr = new float[3];
        waterMirror.transmittance(packedWaterPalette, 10.25f, 5.5f, 5.5f, 11.75f, 5.5f, 5.5f, packedWaterTr);
        check(Math.abs(packedWaterTr[0] - waterPartialPath[0]) < 1e-5
                && Math.abs(packedWaterTr[1] - waterPartialPath[1]) < 1e-5
                && Math.abs(packedWaterTr[2] - waterPartialPath[2]) < 1e-5,
                "packed water transmission mirror matches the CPU Beer-Lambert reference");
        float[] packedInterfaceTr = new float[3];
        waterMirror.transmittance(packedWaterPalette, 5.5f, 5.5f, 5.5f, 15.5f, 10.5f, 5.5f, packedInterfaceTr);
        check(Math.abs(packedInterfaceTr[0] - angledWaterTr[0]) < 2e-5
                && Math.abs(packedInterfaceTr[1] - angledWaterTr[1]) < 2e-5
                && Math.abs(packedInterfaceTr[2] - angledWaterTr[2]) < 2e-5,
                "packed water mirror matches oblique Fresnel interface transmission");

        // Axis-aligned Y/Z rays and a corner-crossing diagonal exercise all DDA axes.
        VoxelGrid axisGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        axisGrid.setKind(5, 10, 5, 5, VoxelGrid.TRANSLUCENT);
        axisGrid.setKind(5, 5, 10, 5, VoxelGrid.TRANSLUCENT);
        axisGrid.setKind(10, 10, 10, 5, VoxelGrid.TRANSLUCENT);
        PackedTracerMirror axisMirror = new PackedTracerMirror(axisGrid);
        VoxelTracer.transmittance(axisGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 5.5, 15.5, 5.5, tr);
        axisMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 5.5f, 15.5f, 5.5f, packedTr);
        check(Math.abs(tr[1] - packedTr[1]) < 1e-5 && Math.abs(packedTr[1] - 0.2f) < 1e-5,
                "packed transmittance matches CPU on +Y ray");
        VoxelTracer.transmittance(axisGrid, pal.colorOpacity, 5.5, 5.5, 15.5, 5.5, 5.5, 5.5, tr);
        axisMirror.transmittance(packedPalette, 5.5f, 5.5f, 15.5f, 5.5f, 5.5f, 5.5f, packedTr);
        check(Math.abs(tr[1] - packedTr[1]) < 1e-5 && Math.abs(packedTr[1] - 0.2f) < 1e-5,
                "packed transmittance matches CPU on -Z ray");
        VoxelTracer.transmittance(axisGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 15.5, 15.5, tr);
        axisMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 15.5f, 15.5f, 15.5f, packedTr);
        check(Math.abs(tr[1] - packedTr[1]) < 1e-5 && Math.abs(packedTr[1] - 0.2f) < 1e-5,
                "packed transmittance matches CPU on diagonal corner crossings");
        
        // A 2D edge crossing enters the diagonal cell directly; side-only voxels have zero ray length.
        VoxelGrid edgeGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        edgeGrid.setKind(6, 5, 5, 5, VoxelGrid.TRANSLUCENT);
        PackedTracerMirror edgeMirror = new PackedTracerMirror(edgeGrid);
        VoxelTracer.transmittance(edgeGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 10.5, 10.5, 5.5, tr);
        edgeMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 10.5f, 10.5f, 5.5f, packedTr);
        check(tr[0] == 1f && tr[1] == 1f && tr[2] == 1f
                && packedTr[0] == 1f && packedTr[1] == 1f && packedTr[2] == 1f,
                "2D edge crossing ignores a translucent side voxel touched only at the boundary");
        edgeGrid.setKind(6, 5, 5, 1, VoxelGrid.OPAQUE);
        edgeMirror = new PackedTracerMirror(edgeGrid);
        VoxelTracer.transmittance(edgeGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 10.5, 10.5, 5.5, tr);
        edgeMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 10.5f, 10.5f, 5.5f, packedTr);
        check(tr[0] == 1f && packedTr[0] == 1f,
                "2D edge crossing ignores an opaque side voxel touched only at the boundary");
        edgeGrid.setKind(6, 5, 5, 0, VoxelGrid.AIR);
        edgeGrid.setKind(6, 6, 5, 5, VoxelGrid.TRANSLUCENT);
        edgeMirror = new PackedTracerMirror(edgeGrid);
        VoxelTracer.transmittance(edgeGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 10.5, 10.5, 5.5, tr);
        edgeMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 10.5f, 10.5f, 5.5f, packedTr);
        check(Math.abs(tr[1] - .2f) < 1e-5 && Math.abs(packedTr[1] - .2f) < 1e-5,
                "2D edge crossing still transmits through the diagonal glass voxel");
        
        // A 3D corner crossing must skip both intermediate side voxels and visit the 3-axis diagonal voxel.
        VoxelGrid cornerGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        cornerGrid.setKind(6, 5, 5, 5, VoxelGrid.TRANSLUCENT);
        cornerGrid.setKind(6, 6, 5, 5, VoxelGrid.TRANSLUCENT);
        PackedTracerMirror cornerMirror = new PackedTracerMirror(cornerGrid);
        VoxelTracer.transmittance(cornerGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 10.5, 10.5, 10.5, tr);
        cornerMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 10.5f, 10.5f, 10.5f, packedTr);
        check(tr[0] == 1f && tr[1] == 1f && tr[2] == 1f
                && packedTr[0] == 1f && packedTr[1] == 1f && packedTr[2] == 1f,
                "3D corner crossing ignores two side voxels touched only at the boundary");
        cornerGrid.setKind(6, 5, 5, 0, VoxelGrid.AIR);
        cornerGrid.setKind(6, 6, 5, 0, VoxelGrid.AIR);
        cornerGrid.setKind(6, 6, 6, 5, VoxelGrid.TRANSLUCENT);
        cornerMirror = new PackedTracerMirror(cornerGrid);
        VoxelTracer.transmittance(cornerGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 10.5, 10.5, 10.5, tr);
        cornerMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 10.5f, 10.5f, 10.5f, packedTr);
        check(Math.abs(tr[1] - .2f) < 1e-5 && Math.abs(packedTr[1] - .2f) < 1e-5,
                "3D corner crossing still transmits through the diagonal glass voxel");

        // Partial geometry: a lower-half slab blocks a ray through its occupied sub-voxels but not above it.
        VoxelGrid partialGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        int[] lowerHalf = new int[ShapeTable.MASK_UINTS];
        for (int z = 0; z < 16; z++) for (int y = 0; y < 8; y++) for (int x = 0; x < 16; x++) {
            int bit = (z * 16 + y) * 16 + x;
            lowerHalf[bit >> 5] |= 1 << (bit & 31);
        }
        int slabId = partialGrid.shapes.register(5, lowerHalf);
        partialGrid.setKind(10, 5, 5, slabId, VoxelGrid.PARTIAL);
        PackedTracerMirror partialMirror = new PackedTracerMirror(partialGrid);
        VoxelTracer.transmittance(partialGrid, pal.colorOpacity, 5.5, 5.25, 5.5, 15.5, 5.25, 5.5, tr);
        partialMirror.transmittance(packedPalette, 5.5f, 5.25f, 5.5f, 15.5f, 5.25f, 5.5f, packedTr);
        check(tr[0] == 0f && packedTr[0] == 0f, "packed transmittance blocks on intersected partial geometry");
        VoxelTracer.transmittance(partialGrid, pal.colorOpacity, 5.5, 5.75, 5.5, 15.5, 5.75, 5.5, tr);
        partialMirror.transmittance(packedPalette, 5.5f, 5.75f, 5.5f, 15.5f, 5.75f, 5.5f, packedTr);
        check(tr[0] == 1f && packedTr[0] == 1f, "packed transmittance passes above partial geometry");
        
        // The 16^3 sub-voxel DDA must also cross tied X/Y boundaries atomically.
        int[] sideOnlyMask = new int[ShapeTable.MASK_UINTS];
        int sideOnlyBit = (8 * 16 + 0) * 16 + 1; // (1,0,8): touched only at the (1/16,1/16) corner
        sideOnlyMask[sideOnlyBit >> 5] |= 1 << (sideOnlyBit & 31);
        int sideOnlyShape = partialGrid.shapes.register(8, sideOnlyMask);
        PackedTracerMirror subvoxelMirror = new PackedTracerMirror(partialGrid);
        int[] sideNormal = {0, 0, 0}, sideMirrorNormal = {0, 0, 0};
        double sideOnlyHit = VoxelTracer.partialHit(partialGrid.shapes, sideOnlyShape,
                .03125, .03125, .53125, 1, 1, 0, 0, 0, 0, 0, .8, sideNormal);
        float sideOnlyMirrorHit = subvoxelMirror.partialHit(sideOnlyShape,
                new float[]{.03125f, .03125f, .53125f}, new float[]{1, 1, 0},
                new int[]{0, 0, 0}, 0, .8f, sideMirrorNormal);
        check(sideOnlyHit < 0 && sideOnlyMirrorHit < 0,
                "sub-voxel edge crossing ignores a partial-shape cell touched only at the boundary");
        int[] diagonalMask = new int[ShapeTable.MASK_UINTS];
        int diagonalBit = (8 * 16 + 1) * 16 + 1; // (1,1,8): the actual diagonal path cell
        diagonalMask[diagonalBit >> 5] |= 1 << (diagonalBit & 31);
        int diagonalShape = partialGrid.shapes.register(9, diagonalMask);
        subvoxelMirror = new PackedTracerMirror(partialGrid);
        int[] diagonalNormal = {0, 0, 0}, diagonalMirrorNormal = {0, 0, 0};
        double diagonalHit = VoxelTracer.partialHit(partialGrid.shapes, diagonalShape,
                .03125, .03125, .53125, 1, 1, 0, 0, 0, 0, 0, .8, diagonalNormal);
        float diagonalMirrorHit = subvoxelMirror.partialHit(diagonalShape,
                new float[]{.03125f, .03125f, .53125f}, new float[]{1, 1, 0},
                new int[]{0, 0, 0}, 0, .8f, diagonalMirrorNormal);
        check(diagonalHit >= 0 && diagonalMirrorHit >= 0
                && Math.abs(diagonalHit - diagonalMirrorHit) < 1e-5
                && diagonalNormal[0] == -1 && diagonalNormal[1] == -1
                && diagonalMirrorNormal[0] == -1 && diagonalMirrorNormal[1] == -1,
                "sub-voxel diagonal hit preserves the simultaneous two-face entry normal");

        // Endpoint voxels are excluded, and a ray entering the allocated window from outside still sees blockers.
        VoxelGrid endpointGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        endpointGrid.setKind(5, 5, 5, 1, VoxelGrid.OPAQUE);
        endpointGrid.setKind(15, 5, 5, 1, VoxelGrid.OPAQUE);
        PackedTracerMirror endpointMirror = new PackedTracerMirror(endpointGrid);
        VoxelTracer.transmittance(endpointGrid, pal.colorOpacity, 5.5, 5.5, 5.5, 15.5, 5.5, 5.5, tr);
        endpointMirror.transmittance(packedPalette, 5.5f, 5.5f, 5.5f, 15.5f, 5.5f, 5.5f, packedTr);
        check(tr[0] == 1f && packedTr[0] == 1f, "packed transmittance ignores source and destination voxels");
        endpointGrid.setKind(2, 5, 5, 1, VoxelGrid.OPAQUE);
        PackedTracerMirror outsideMirror = new PackedTracerMirror(endpointGrid);
        VoxelTracer.transmittance(endpointGrid, pal.colorOpacity, -2.5, 5.5, 5.5, 5.5, 5.5, 5.5, tr);
        outsideMirror.transmittance(packedPalette, -2.5f, 5.5f, 5.5f, 5.5f, 5.5f, 5.5f, packedTr);
        check(tr[0] == 0f && packedTr[0] == 0f, "packed transmittance detects blockers after entering the voxel window");
        tg.setKind(12, 5, 5, 0, VoxelGrid.AIR); tg.setKind(10, 5, 5, 0, VoxelGrid.AIR);
        check(tg.usedBricks() == 0, "bricks freed when emptied");

        // ---- pool exhaustion ----
        VoxelGrid small = new VoxelGrid(64, 64, 64, 2);
        small.set(0, 0, 0, 1, true); small.set(16, 0, 0, 1, true); boolean ok3 = small.set(32, 0, 0, 1, true);
        check(!ok3 && small.droppedBricks() == 1, "pool exhaustion is reported, not fatal");

        // ---- packed layout + GLSL algorithm mirror vs reference ----
        VoxelGrid pg = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        pg.setOrigin(0, 0, 0);
        java.util.Random rr = new java.util.Random(7);
        for (int i = 0; i < 4000; i++) pg.set(rr.nextInt(200), rr.nextInt(100), rr.nextInt(200), 1 + rr.nextInt(300), true);
        for (int i = 0; i < 300; i++) pg.setKind(rr.nextInt(200), rr.nextInt(100), rr.nextInt(200), 7, VoxelGrid.TRANSLUCENT);
        java.util.List<double[]> slab = java.util.List.of(new double[]{0, 0, 0, 1, 0.5, 1}), post = java.util.List.of(new double[]{0.375, 0, 0.375, 0.625, 1, 0.625}), stair = java.util.List.of(new double[]{0, 0, 0, 1, .5, 1}, new double[]{0, .5, 0, .5, 1, 1});
        int[] sids = {pg.shapes.register(5, ShapeRaster.rasterize(slab)), pg.shapes.register(6, ShapeRaster.rasterize(post)), pg.shapes.register(7, ShapeRaster.rasterize(stair))};
        for (int i = 0; i < 1500; i++) pg.setKind(rr.nextInt(200), rr.nextInt(100), rr.nextInt(200), sids[rr.nextInt(3)], VoxelGrid.PARTIAL);
        PackedTracerMirror m2 = new PackedTracerMirror(pg);
        int mism = 0, tested = 0; float[] ot = new float[1];
        for (int i = 0; i < 20000; i++) {
            double ox = 20 + rr.nextDouble() * 160, oy = 10 + rr.nextDouble() * 80, oz = 20 + rr.nextDouble() * 160;
            double dx = rr.nextGaussian(), dy = rr.nextGaussian(), dz = rr.nextGaussian(), l = Math.sqrt(dx*dx+dy*dy+dz*dz);
            dx /= l; dy /= l; dz /= l;
            if (pg.isSolid((int)Math.floor(ox),(int)Math.floor(oy),(int)Math.floor(oz))) continue;
            tested++;
            var ref = VoxelTracer.trace(pg, ox, oy, oz, dx, dy, dz, 60);
            int[] gl = m2.trace((float)ox,(float)oy,(float)oz,(float)dx,(float)dy,(float)dz,60f, ot);
            boolean same = (gl != null) == ref.hit && (!ref.hit || (gl[0]==ref.x && gl[1]==ref.y && gl[2]==ref.z && Math.abs(ot[0]-ref.t) < 1e-2));
            if (!same) mism++;
        }
        check(mism <= tested / 500, "GLSL mirror on packed buffers matches reference (mismatch " + mism + "/" + tested + ")");
        // block ids survive packing (odd and even voxel)
        pg.set(3, 3, 3, 1234, true); pg.set(4, 3, 3, 4001, true);
        PackedTracerMirror m3 = new PackedTracerMirror(pg);
        check(m3.blockId(3, 3, 3) == 1234 && m3.blockId(4, 3, 3) == 4001, "packed u16 block ids round-trip");
        check(GpuPacker.scene(new SceneState()).capacity() == SrLayout.SIZE_SCENE, "scene buffer size");

        // ---- GLSL/Java layout agreement ----
        try {
            String glsl = java.nio.file.Files.readString(java.nio.file.Path.of("packkit/shaders/softraced/sr_buffers.glsl"));
            check(glsl.contains("ivec3(256, 128, 256)") && glsl.contains("ivec3(32, 16, 32)") && glsl.contains("SR_MAX_SLOTS " + SrLayout.MAX_SLOTS)
                  && glsl.contains("SR_MAX_LIGHTS " + SrLayout.MAX_LIGHTS) && glsl.contains("binding = " + SrLayout.BUF_BRICK_INDEX)
                  && glsl.contains("binding = " + SrLayout.BUF_PALETTE) && glsl.contains("0x53520001u"), "sr_buffers.glsl matches SrLayout");
        } catch (java.io.IOException e) { check(false, "read sr_buffers.glsl: " + e); }
        // ---- bounded CPU task pool ----
        try (SrTaskPool pool = new SrTaskPool(2)) {
            var ordered = pool.invokeAll(java.util.List.of(
                    () -> 17,
                    () -> 23,
                    () -> 42
            ));
            check(pool.workerCount() == 2 && ordered.equals(java.util.List.of(17, 23, 42)),
                    "bounded CPU pool executes independent tasks and preserves result order");
            check(pool.queuedTaskCount() >= 0, "CPU pool exposes bounded queue telemetry");
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
            var threadNames = pool.<String>invokeAll(java.util.List.of(
                    () -> { barrier.await(2, java.util.concurrent.TimeUnit.SECONDS); return Thread.currentThread().getName(); },
                    () -> { barrier.await(2, java.util.concurrent.TimeUnit.SECONDS); return Thread.currentThread().getName(); }
            ));
            check(!threadNames.get(0).equals(threadNames.get(1))
                    && threadNames.get(0).startsWith("Softraced-CPU-")
                    && threadNames.get(1).startsWith("Softraced-CPU-"),
                    "CPU pool executes independent packing work on distinct background workers");
        }

        java.nio.ByteBuffer[] packedBuffers = GpuPacker.packVoxelBuffers(g, new BlockPalette());
        check(packedBuffers.length == 6
                && packedBuffers[0].remaining() == SrLayout.SIZE_FACES
                && packedBuffers[1].remaining() == SrLayout.SIZE_SHAPES
                && packedBuffers[2].remaining() == SrLayout.SIZE_BRICK_INDEX
                && packedBuffers[3].remaining() == SrLayout.SIZE_OCCUPANCY
                && packedBuffers[4].remaining() == SrLayout.SIZE_BLOCK_IDS
                && packedBuffers[5].remaining() == SrLayout.SIZE_PALETTE,
                "parallel voxel packing produces all six correctly sized SSBO payloads");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
