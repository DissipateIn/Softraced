package dev.softraced.core;

import java.io.StringReader;
import java.util.*;

/** Tests for the core features: 3D shapes, config, light limit, slots, .vox, engine. Run: java dev.softraced.core.FeatureSelfTest */
public final class FeatureSelfTest {
    static int fails;
    static void check(boolean c, String w) { if (!c) { fails++; System.out.println("FAIL: " + w); } else System.out.println("ok:   " + w); }
    /** Run deterministic engine fixtures without the production per-tick time cap. */
    static void exhaustive(SrEngine e) { e.config.perfMode = SrConfig.PERF_OFF; e.config.scanColumnsPerTick = 2000; e.config.scanBudgetOverrideNanos = Long.MAX_VALUE; }

    static boolean waterAtRayOrigin(boolean sourceVoxelIsWater, double sourceY, double sourceSurfaceY) {
        return sourceVoxelIsWater && sourceY < sourceSurfaceY;
    }

    static double waterInterfaceReflectance(double cosTheta, boolean enteringWater) {
        double cosI = Math.max(0.0, Math.min(1.0, cosTheta));
        double n1 = enteringWater ? 1.0 : 1.333;
        double n2 = enteringWater ? 1.333 : 1.0;
        double eta = n1 / n2;
        double sinT2 = eta * eta * Math.max(0.0, 1.0 - cosI * cosI);
        if (sinT2 >= 1.0) return 1.0;
        double cosT = Math.sqrt(Math.max(0.0, 1.0 - sinT2));
        double rs = (n1 * cosI - n2 * cosT) / (n1 * cosI + n2 * cosT);
        double rp = (n2 * cosI - n1 * cosT) / (n2 * cosI + n1 * cosT);
        return 0.5 * (rs * rs + rp * rp);
    }

    /** Fake world: floor of stone at y=0, a slab, a stair, a glowstone-ish light, a red glass pane column. */
    static class FakeWorld implements WorldView {
        final Map<Long, String> blocks = new HashMap<>();
        final Map<String, BlockData> defs = new HashMap<>();
        FakeWorld() {
            defs.put("minecraft:air", BlockData.airBlock());
            defs.put("minecraft:stone", new BlockData("minecraft:stone", null, 0, false, true, false, 0x7d7d7d, null));
            defs.put("minecraft:oak_slab", new BlockData("minecraft:oak_slab", null, 0, false, false, false, 0xa0824b, List.of(new double[]{0, 0, 0, 1, .5, 1})));
            defs.put("minecraft:red_stained_glass", new BlockData("minecraft:red_stained_glass", null, 0, false, false, false, 0xff0000, null));
            defs.put("minecraft:glowstone", new BlockData("minecraft:glowstone", null, 15, false, true, false, 0xffd890, null));
            defs.put("minecraft:torch", new BlockData("minecraft:torch", null, 14, false, false, false, -1, null));
            defs.put("minecraft:water", new BlockData("minecraft:water", null, 0, false, false, true, 0x3f76e4, null));
        }
        static long k(int x, int y, int z) { return ((long) (x & 0xFFFFF) << 40) ^ ((long) (y & 0xFFFFF) << 20) ^ (z & 0xFFFFF); }
        void put(int x, int y, int z, String b) { blocks.put(k(x, y, z), b); }
        public int minY() { return 0; }
        public int maxYExclusive() { return 128; }
        public Object stateAt(int x, int y, int z) { return blocks.getOrDefault(k(x, y, z), "minecraft:air"); }
        public BlockData describe(Object s) { return defs.get(s); }
    }

    public static void main(String[] a) throws Exception {
        ShaderIntegrationContractReference.run();
        check(!waterAtRayOrigin(false, 0.25, 0.75),
                "horizontal water entry starts in air even when the ray later enters a water voxel below its surface");
        check(waterAtRayOrigin(true, 0.25, 0.75),
                "a ray originating inside the water volume starts in the water medium");
        check(!waterAtRayOrigin(true, 0.9, 0.75),
                "a ray originating above a fluid surface starts in air within a water voxel");
        double normalIncidenceFresnel = waterInterfaceReflectance(1.0, true);
        check(Math.abs(normalIncidenceFresnel - 0.0203731878419714) < 1e-12,
                "air-water normal-incidence Fresnel reflectance matches the unpolarized dielectric solution");
        check(Math.abs(waterInterfaceReflectance(1.0, false) - normalIncidenceFresnel) < 1e-12,
                "water-air normal-incidence Fresnel reflectance is reciprocal");
        check(waterInterfaceReflectance(0.5, false) == 1.0,
                "water-to-air incidence beyond the critical angle produces total internal reflection");
        check(waterInterfaceReflectance(0.8, false) < 1.0
                        && waterInterfaceReflectance(0.8, false) >= 0.0,
                "water-to-air incidence below the critical angle has finite Fresnel reflectance");
        double criticalCosine = Math.sqrt(1.0 - (1.0 / 1.333) * (1.0 / 1.333));
        check(Math.abs(waterInterfaceReflectance(criticalCosine, false) - 1.0) < 1e-12,
                "water-to-air Fresnel reflectance reaches unity at the critical angle");
        check(waterInterfaceReflectance(criticalCosine - 1e-6, false) == 1.0,
                "water-to-air incidence just beyond the critical angle remains total internal reflection");
        double justBelowCriticalReflectance = waterInterfaceReflectance(criticalCosine + 1e-4, false);
        check(justBelowCriticalReflectance < 1.0 && justBelowCriticalReflectance > 0.9,
                "water-to-air reflectance approaches unity continuously just below the critical angle");
        double grazingAirEntryReflectance = waterInterfaceReflectance(0.01, true);
        check(grazingAirEntryReflectance > 0.9 && grazingAirEntryReflectance < 1.0,
                "near-grazing air-to-water incidence has high but finite Fresnel reflectance");
        double enteringCosine = 0.8;
        double transmittedCosine = Math.sqrt(1.0 - (1.0 / 1.333) * (1.0 / 1.333)
                * (1.0 - enteringCosine * enteringCosine));
        check(Math.abs(waterInterfaceReflectance(enteringCosine, true)
                        - waterInterfaceReflectance(transmittedCosine, false)) < 1e-12,
                "air-to-water and reciprocal water-to-air angles produce equal Fresnel reflectance");
        // A ray exactly on a sloped fluid surface must classify its medium at the same
        // direction-offset point used by the shader, not at the unshifted surface point.
        VoxelGrid slopedWater = new VoxelGrid(16, 8, 8);
        slopedWater.setOrigin(0, 0, 0);
        slopedWater.setFluid(1, 1, 1, 1, 0.5f);
        slopedWater.setFluid(2, 1, 1, 1, 1.0f);
        float[] waterPalette = new float[SrLayout.MAX_PALETTE * 4];
        waterPalette[4] = waterPalette[5] = waterPalette[6] = 0.2f;
        waterPalette[7] = -1.0f;
        long sourceFluidCorners = FluidSurface.corners(slopedWater, 1, 1, 1, 1);
        double surfaceOriginY = 1.0 + FluidSurface.height(sourceFluidCorners, 0.5, 0.5);
        float[] slopedWaterVisibility = new float[3];
        VoxelTracer.transmittance(slopedWater, waterPalette,
                1.5, surfaceOriginY, 1.5, 2.25, surfaceOriginY, 1.5,
                VoxelTracer.TRANSPARENCY_PER_VOXEL, slopedWaterVisibility);
        double slopedIncidenceCosine = FluidSurface.incidenceCosine(sourceFluidCorners,
                0.5, 0.5, 1.0, 0.0, 0.0);
        float slopedEntryTransmission = 1f - VoxelTracer.waterInterfaceReflectance(
                slopedIncidenceCosine, true);
        float expectedSlopedWaterTransmission = slopedEntryTransmission * (float) Math.exp(-0.2 * 0.75);
        check(Math.abs(slopedWaterVisibility[0] - expectedSlopedWaterTransmission) < 1e-5
                        && Math.abs(slopedWaterVisibility[1] - expectedSlopedWaterTransmission) < 1e-5
                        && Math.abs(slopedWaterVisibility[2] - expectedSlopedWaterTransmission) < 1e-5,
                "CPU transmittance applies sloped-surface entry Fresnel and Beer-Lambert absorption when a horizontal ray enters rising water");

        // Modded emitters may use weak but valid light levels; do not require a vanilla-style minimum.
        check(SrEngine.shouldCreateAutomaticEmitter(1) && SrEngine.shouldCreateAutomaticEmitter(3)
            && SrEngine.shouldCreateAutomaticEmitter(15) && !SrEngine.shouldCreateAutomaticEmitter(0),
            "automatic light detection accepts every positive modded emission level");
        // ---- ShapeRaster / ShapeTable ----
        int[] full = ShapeRaster.rasterize(List.of(new double[]{0, 0, 0, 1, 1, 1}));
        int[] slab = ShapeRaster.rasterize(List.of(new double[]{0, 0, 0, 1, .5, 1}));
        int[] none = ShapeRaster.rasterize(List.of());
        check(ShapeRaster.isFull(full) && !ShapeRaster.isFull(slab) && ShapeRaster.isEmpty(none), "rasterize full / slab / empty");
        check(ShapeRaster.popcount(slab) == 2048, "slab fills half of 4096 sub-voxels");
        VoxelGrid tinyGrid = new VoxelGrid(16, 8, 8, 1);
        tinyGrid.setOrigin(0, 0, 0);
        check(tinyGrid.setKind(0, 0, 0, 1, VoxelGrid.OPAQUE)
                && !tinyGrid.setKind(8, 0, 0, 2, VoxelGrid.OPAQUE)
                && tinyGrid.droppedBricks() == 1 && tinyGrid.usedBricks() == 1,
            "voxel-brick pool exhaustion is counted and bounded");
        VoxelGrid denseGrid = new VoxelGrid(64, 64, 64, 32);
        denseGrid.setOrigin(0, 0, 0);
        int denseAccepted = 0, denseRejected = 0;
        for (int bz = 0; bz < 8; bz++) for (int by = 0; by < 8; by++) for (int bx = 0; bx < 8; bx++) {
            if (denseGrid.setKind(bx * 8, by * 8, bz * 8, 1, VoxelGrid.OPAQUE)) denseAccepted++;
            else denseRejected++;
        }
        check(denseAccepted == 32 && denseRejected == 480 && denseGrid.usedBricks() == 32
                && denseGrid.droppedBricks() == 480,
            "dense voxel-window stress respects the fixed brick-pool capacity");
        ShapeTable st = new ShapeTable();
        int s1 = st.register(3, slab), s2 = st.register(3, slab.clone()), s3 = st.register(4, slab);
        check(s1 == 1 && s2 == s1 && s3 == 2, "shape dedupe");
        check(st.bit(s1, 5, 7, 5) && !st.bit(s1, 5, 8, 5), "slab top is at y=8");
        ShapeTable fullShapes = new ShapeTable();
        for (int i = 0; i < ShapeTable.MAX_SHAPES; i++) fullShapes.register(i, slab);
        check(fullShapes.count() == ShapeTable.MAX_SHAPES && fullShapes.droppedRegistrations() == 1,
            "shape-table exhaustion is counted without writing beyond its fixed buffer");
        int[] plantMask = PlantVoxelizer.mask();
        check(PlantVoxelizer.supports("minecraft:short_grass") && PlantVoxelizer.supports("minecraft:poppy")
            && !PlantVoxelizer.supports("minecraft:oak_sapling") && ShapeRaster.popcount(plantMask) == 512,
            "common crossed plants get a thin, sparse voxel mask");
        check(ShapeRaster.popcount(PlantVoxelizer.mask("minecraft:tall_grass[half=lower]")) == 256
            && ShapeRaster.popcount(PlantVoxelizer.mask("minecraft:tall_grass[half=upper]")) == 256
            && ShapeRaster.popcount(PlantVoxelizer.mask("minecraft:tall_grass")) == 512,
            "double-plant halves use the correct sparse vertical segment");
        check(CutoutVoxelizer.supports("minecraft:vine")
            && CutoutVoxelizer.supports("minecraft:tall_seagrass")
            && !CutoutVoxelizer.supports("minecraft:oak_sapling"),
            "common foliage cutouts are recognized");
        int vineMask = ShapeRaster.popcount(CutoutVoxelizer.mask("minecraft:vine", "minecraft:vine[north=true,west=true]"));
        int lowerSeagrass = ShapeRaster.popcount(CutoutVoxelizer.mask("minecraft:tall_seagrass", "minecraft:tall_seagrass[half=lower]"));
        int upperSeagrass = ShapeRaster.popcount(CutoutVoxelizer.mask("minecraft:tall_seagrass", "minecraft:tall_seagrass[half=upper]"));
        check(vineMask == 496 && lowerSeagrass == 128 && upperSeagrass == 128,
            "vine faces and tall-seagrass halves use sparse cutout masks");

        // ---- partial tracing vs fine marching of the shape ----
        VoxelGrid g = new VoxelGrid(64, 64, 64);
        g.setOrigin(0, 0, 0);
        int sid = g.shapes.register(9, ShapeRaster.rasterize(List.of(new double[]{0, 0, 0, 1, .5, 1})));
        g.setKind(10, 10, 10, sid, VoxelGrid.PARTIAL);
        var over = VoxelTracer.trace(g, 10.5, 12, 10.5, 0, -1, 0, 10);
        check(over.hit && Math.abs(over.t - 1.5) < 1e-6 && over.ny == 1, "ray from above hits slab top at y=10.5 (t=" + over.t + ")");
        var through = VoxelTracer.trace(g, 10.5, 10.75, 10.5 - 3, 0, 0, 1, 10);
        check(!through.hit, "ray over a slab (y=10.75) passes through the empty upper half");
        var side = VoxelTracer.trace(g, 10.5 - 3, 10.25, 10.5, 1, 0, 0, 10);
        check(side.hit && Math.abs(side.t - 2.5) < 1e-6 && side.nx == -1, "ray at y=10.25 hits slab side");
        int plantShape = g.shapes.register(10, plantMask);
        g.setKind(12, 10, 12, plantShape, VoxelGrid.PARTIAL);
        var plantHit = VoxelTracer.trace(g, 12.5, 12, 12.5, 0, -1, 0, 4);
        check(plantHit.hit && plantHit.x == 12 && plantHit.y == 10 && plantHit.z == 12,
            "crossed plant geometry blocks a vertical lighting ray");
        var insidePartial = VoxelTracer.trace(g, 10.5, 10.25, 10.5, 1, 0, 0, 4);
        check(insidePartial.hit && insidePartial.t == 0.0
                        && insidePartial.nx == 0 && insidePartial.ny == 0 && insidePartial.nz == 0,
                "ray starting inside a partial shape reports an immediate hit without inventing an entry face");
        var slabBoundaryGrazing = VoxelTracer.trace(g, 10.5, 10.5, 7.5, 0, 0, 1, 5);
        check(!slabBoundaryGrazing.hit,
                "ray exactly on the half-open slab top boundary does not enter the slab volume");

        int[] cornerMask = new int[ShapeTable.MASK_UINTS];
        int cornerBit = (8 * 16 + 8) * 16 + 8;
        cornerMask[cornerBit >> 5] |= 1 << (cornerBit & 31);
        int cornerShape = g.shapes.register(11, cornerMask);
        g.setKind(30, 30, 30, cornerShape, VoxelGrid.PARTIAL);
        double inverseSqrt3 = 1.0 / Math.sqrt(3.0);
        double cornerStart = 30.96875;
        double cornerExpectedT = (0.96875 - 0.5625) / inverseSqrt3;
        var diagonalCorner = VoxelTracer.trace(g, cornerStart, cornerStart, cornerStart,
                -inverseSqrt3, -inverseSqrt3, -inverseSqrt3, 2);
        check(diagonalCorner.hit && Math.abs(diagonalCorner.t - cornerExpectedT) < 1e-8
                        && diagonalCorner.nx == 1 && diagonalCorner.ny == 1 && diagonalCorner.nz == 1,
                "diagonal sub-voxel corner crossing advances all tied axes and preserves the corner normal");

        var diagonalEdge = VoxelTracer.trace(g, cornerStart, cornerStart, 30.53125,
                -1.0 / Math.sqrt(2.0), -1.0 / Math.sqrt(2.0), 0, 2);
        double edgeExpectedT = (0.96875 - 0.5625) * Math.sqrt(2.0);
        check(diagonalEdge.hit && Math.abs(diagonalEdge.t - edgeExpectedT) < 1e-8
                        && diagonalEdge.nx == 1 && diagonalEdge.ny == 1 && diagonalEdge.nz == 0,
                "diagonal sub-voxel edge crossing advances both tied axes");
        // randomised comparison with brute-force fine marching on a stair
        int sid2 = g.shapes.register(9, ShapeRaster.rasterize(List.of(new double[]{0, 0, 0, 1, .5, 1}, new double[]{0, .5, 0, .5, 1, 1})));
        g.setKind(20, 20, 20, sid2, VoxelGrid.PARTIAL);
        Random r = new Random(3); int bad = 0, tested = 0;
        for (int i = 0; i < 3000; i++) {
            double ox = 18 + r.nextDouble() * 5, oy = 18 + r.nextDouble() * 5, oz = 18 + r.nextDouble() * 5;
            if ((int) ox == 20 && (int) oy == 20 && (int) oz == 20) continue;
            double dx = r.nextGaussian(), dy = r.nextGaussian(), dz = r.nextGaussian(), l = Math.sqrt(dx * dx + dy * dy + dz * dz); dx /= l; dy /= l; dz /= l;
            var h = VoxelTracer.trace(g, ox, oy, oz, dx, dy, dz, 12);
            boolean brute = false; double bt = 0;
            for (double t = 0; t < 12; t += 0.002) {
                int bx = (int) Math.floor(ox + dx * t), by = (int) Math.floor(oy + dy * t), bz = (int) Math.floor(oz + dz * t);
                if (bx == 20 && by == 20 && bz == 20) {
                    int cx = (int) Math.floor(((ox + dx * t) - 20) * 16), cy = (int) Math.floor(((oy + dy * t) - 20) * 16), cz = (int) Math.floor(((oz + dz * t) - 20) * 16);
                    if (g.shapes.bit(sid2, cx, cy, cz)) { brute = true; bt = t; break; }
                }
            }
            tested++;
            if (brute != h.hit || (brute && Math.abs(bt - h.t) > 0.02)) bad++;
        }
        check(bad <= tested / 100, "stair sub-voxel DDA matches fine marching (" + bad + "/" + tested + " off)");

        // Adjacent same-fluid voxels reconstruct identical shared edge heights.
        // A ray fully below that continuous surface must not receive a second
        // Fresnel event or reset its Beer-Lambert path at the voxel seam.
        VoxelGrid seamWater = new VoxelGrid(16, 8, 8);
        seamWater.setOrigin(0, 0, 0);
        seamWater.setFluid(1, 1, 1, 1, 0.5f);
        seamWater.setFluid(2, 1, 1, 1, 1.0f);
        long leftFluidCorners = FluidSurface.corners(seamWater, 1, 1, 1, 1);
        long rightFluidCorners = FluidSurface.corners(seamWater, 2, 1, 1, 1);
        double leftSeamHeight = FluidSurface.height(leftFluidCorners, 1.0, 0.5);
        double rightSeamHeight = FluidSurface.height(rightFluidCorners, 0.0, 0.5);
        check(Math.abs(leftSeamHeight - rightSeamHeight) < 1e-12,
                "adjacent same-fluid voxels reconstruct an identical shared edge height");
        float[] seamWaterVisibility = new float[3];
        VoxelTracer.transmittance(seamWater, waterPalette,
                1.25, 1.25, 1.5, 2.75, 1.25, 1.5,
                VoxelTracer.TRANSPARENCY_PER_VOXEL, seamWaterVisibility);
        float expectedSeamWaterTransmission = (float) Math.exp(-0.2 * 1.5);
        check(Math.abs(seamWaterVisibility[0] - expectedSeamWaterTransmission) < 1e-5
                        && Math.abs(seamWaterVisibility[1] - expectedSeamWaterTransmission) < 1e-5
                        && Math.abs(seamWaterVisibility[2] - expectedSeamWaterTransmission) < 1e-5,
                "crossing a continuous same-fluid voxel seam preserves one Beer-Lambert water segment");

        // A diagonal ray that starts in water and rises through a sloped top surface
        // must absorb only to the intersection, then apply water-to-air Fresnel once.
        float[] diagonalExitVisibility = new float[3];
        VoxelTracer.transmittance(seamWater, waterPalette,
                1.25, 1.5, 1.5, 1.75, 2.3, 1.5,
                VoxelTracer.TRANSPARENCY_PER_VOXEL, diagonalExitVisibility);
        double diagonalRayLength = Math.sqrt(0.5 * 0.5 + 0.8 * 0.8);
        double diagonalDx = 0.5 / diagonalRayLength, diagonalDy = 0.8 / diagonalRayLength;
        double diagonalSurfaceT = FluidSurface.intersectionT(leftFluidCorners, 1, 1, 1,
                1.25, 1.5, 1.5, diagonalDx, diagonalDy, 0.0, 0.0, diagonalRayLength);
        double diagonalSurfaceX = 1.25 + diagonalDx * diagonalSurfaceT - 1.0;
        double diagonalSurfaceZ = 0.5;
        double diagonalIncidenceCosine = FluidSurface.incidenceCosine(leftFluidCorners,
                diagonalSurfaceX, diagonalSurfaceZ, diagonalDx, diagonalDy, 0.0);
        float diagonalExitTransmission = 1f - VoxelTracer.waterInterfaceReflectance(
                diagonalIncidenceCosine, false);
        float expectedDiagonalExit = diagonalExitTransmission * (float) Math.exp(-0.2 * diagonalSurfaceT);
        check(Math.abs(diagonalExitVisibility[0] - expectedDiagonalExit) < 1e-5
                        && Math.abs(diagonalExitVisibility[1] - expectedDiagonalExit) < 1e-5
                        && Math.abs(diagonalExitVisibility[2] - expectedDiagonalExit) < 1e-5,
                "diagonal water-to-air surface crossing applies one Fresnel event after in-water absorption"
                        + " (actual=" + diagonalExitVisibility[0] + ", expected=" + expectedDiagonalExit
                        + ", t=" + diagonalSurfaceT + ", cosine=" + diagonalIncidenceCosine + ")");

        // ---- transmittance: partial blocks block light ----
        float[] pal = new float[SrLayout.MAX_PALETTE * 4]; float[] out = new float[3];
        VoxelTracer.transmittance(g, pal, 10.5, 10.25, 7.5, 10.5, 10.25, 13.5, out);
        check(out[0] == 0, "slab body blocks light");
        VoxelTracer.transmittance(g, pal, 10.5, 10.75, 7.5, 10.5, 10.75, 13.5, out);
        check(out[0] == 1, "light passes above a slab");

        // Photonics-style transparency controls: opaque, first translucent boundary, or every voxel.
        g.setKind(11, 10, 10, 1, VoxelGrid.TRANSLUCENT);
        g.setKind(12, 10, 10, 1, VoxelGrid.TRANSLUCENT);
        pal[4] = pal[5] = pal[6] = 0.5f; pal[7] = 1.0f;
        VoxelTracer.transmittance(g, pal, 10.5, 10.5, 10.5, 13.5, 10.5, 10.5,
            VoxelTracer.TRANSPARENCY_OPAQUE, out);
        check(out[0] == 0f, "opaque transparency mode blocks translucent blocks");
        VoxelTracer.transmittance(g, pal, 10.5, 10.5, 10.5, 13.5, 10.5, 10.5,
            VoxelTracer.TRANSPARENCY_PER_BLOCK, out);
        check(Math.abs(out[0] - 0.5f) < 1e-6, "per-block mode applies one translucent boundary tint");
        VoxelTracer.transmittance(g, pal, 10.5, 10.5, 10.5, 13.5, 10.5, 10.5,
            VoxelTracer.TRANSPARENCY_PER_VOXEL, out);
        check(Math.abs(out[0] - 0.25f) < 1e-6, "per-voxel mode accumulates every translucent tint");

        // ---- .vox round trip ----
        VoxModel m = new VoxModel(); m.sizeX = 16; m.sizeY = 16; m.sizeZ = 16;
        for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) m.voxels.add(new int[]{x, y, 0, 1 + (x & 1)});
        m.palette[0] = 0xFF0000FF; m.palette[1] = 0xFF00FF00;
        VoxModel back = VoxFormat.read(VoxFormat.write(m));
        check(back.sizeX == 16 && back.voxels.size() == 256 && back.palette[1] == 0xFF00FF00, ".vox write -> read round trip");
        int[] mask = back.toMask(new float[3]);
        check(ShapeRaster.popcount(mask) == 256, "vox -> mask keeps voxel count");
        boolean rejected = false;
        try { VoxModel big = new VoxModel(); big.sizeX = 32; big.sizeY = 1; big.sizeZ = 1; big.toMask(null); } catch (RuntimeException e) { rejected = true; }
        check(rejected, "vox larger than 16^3 is rejected");

        // ---- config ----
        SrConfig c = SrConfig.parse(new StringReader("{\"configVersion\":2,\"maxLightsPerChunk\":500,\"handheldLights\":false}"));
        check(c.maxLightsPerChunk == 100 && !c.handheldLights, "config clamps lights per chunk to 100");
        check(SrConfig.parse(new StringReader("{}")).maxLightsPerChunk == 8, "config default is 8 lights per chunk");
        check(SrConfig.parse(new StringReader(new SrConfig().toJson())).maxLightsPerChunk == 8, "config toJson -> parse");
        SettingsModel lightLimitSettings = new SettingsModel(new SrConfig(), false);
        lightLimitSettings.cycle(SettingsModel.MAX_LIGHTS);
        check(lightLimitSettings.edited.maxLights == 256, "global light limit can be raised from 128 to 256 in settings");
        lightLimitSettings.cycle(SettingsModel.MAX_LIGHTS);
        lightLimitSettings.cycle(SettingsModel.MAX_LIGHTS);
        check(lightLimitSettings.edited.maxLights == 508
                && lightLimitSettings.label(SettingsModel.MAX_LIGHTS).contains("508")
                && lightLimitSettings.hint(SettingsModel.MAX_LIGHTS).contains("Four slots"),
                "global light limit respects four reserved handheld/glint slots");

        // ---- light limit per chunk ----
        List<SceneState.LightRec> many = new ArrayList<>();
        for (int i = 0; i < 100; i++) many.add(new SceneState.LightRec(i, 1 + (i % 10), 70, 1 + (i / 10), 1f, 1, 1, 1, 100f, false, true));        // 100 lights in chunk (0,0)
        for (int i = 0; i < 5; i++) many.add(new SceneState.LightRec(1000 + i, 40 + i, 70, 5, 1f, 1, 1, 1, 100f, false, true));                      // 5 lights in chunk (2,0)
        SrConfig c20 = new SrConfig(); c20.maxLightsPerChunk = 20; c20.perfMode = SrConfig.PERF_OFF;
        var sel = LightSelector.select(many, c20, 8, 70, 8);
        long inChunk0 = sel.stream().filter(l -> (int) Math.floor(l.x()) >> 4 == 0 && (int) Math.floor(l.z()) >> 4 == 0).count();
        check(inChunk0 == 20 && sel.size() == 25, "20 lights per chunk limit (chunk0=" + inChunk0 + ", total=" + sel.size() + ")");
        SrConfig c100 = new SrConfig(); c100.maxLightsPerChunk = 100; c100.perfMode = SrConfig.PERF_OFF;
        check(LightSelector.select(many, c100, 8, 70, 8).size() == 105, "100 lights per chunk keeps all");
        // nearest wins
        var near = LightSelector.select(many, c20, 1, 70, 1);
        check(near.stream().anyMatch(l -> l.key() == 0), "closest light survives the cap");
        SceneState.LightRec weakNear = new SceneState.LightRec(2001, 1, 70, 1, 0.3f, 1, 1, 1, 1f, false, true);
        SceneState.LightRec strongFar = new SceneState.LightRec(2002, 5, 70, 1, 1f, 1, 1, 1, 100f, false, true);
        SrConfig onePerChunk = new SrConfig(); onePerChunk.maxLightsPerChunk = 1;
        var contributionSelected = LightSelector.select(List.of(weakNear, strongFar), onePerChunk, 0, 70, 0);
        check(contributionSelected.size() == 1 && contributionSelected.get(0).key() == strongFar.key(),
            "per-chunk selection favors estimated irradiance over distance alone");
        SceneState.LightRec beyondRange = new SceneState.LightRec(2003, 11, 70, 0, 1f, 1, 1, 1, 100f, false, true);
        SceneState.LightRec nearSource = new SceneState.LightRec(2007, 3, 70, 0, 1f, 1, 1, 1, 100f, false, true);
        check(LightSelector.score(beyondRange, 0, 70, 0) > 0
            && LightSelector.score(beyondRange, 0, 70, 0) < LightSelector.score(nearSource, 0, 70, 0),
            "range softly reduces distant light weights without discarding useful distant sources");
        SceneState.LightRec pointLight = new SceneState.LightRec(2004, 2, 70, 0, 0.3f, 1, 0, 0, 20f, false, true);
        SceneState.LightRec largeLight = new SceneState.LightRec(2005, 2, 70, 0, 4f, 1, 0, 0, 20f, false, true);
        SceneState.LightRec whiteLight = new SceneState.LightRec(2006, 2, 70, 0, 0.3f, 1, 1, 1, 20f, false, true);
        check(LightSelector.score(pointLight, 0, 70, 0) > LightSelector.score(largeLight, 0, 70, 0)
            && LightSelector.score(whiteLight, 0, 70, 0) > LightSelector.score(pointLight, 0, 70, 0),
            "selection accounts for emitter size and emitted color");
        SceneState.LightRec tiedHighKey = new SceneState.LightRec(2010, 1, 70, 1, 1f, 1, 1, 1, 10f, false, true);
        SceneState.LightRec tiedLowKey = new SceneState.LightRec(2009, 1, 70, 1, 1f, 1, 1, 1, 10f, false, true);
        var deterministic = LightSelector.select(List.of(tiedHighKey, tiedLowKey), onePerChunk, 0, 70, 0);
        check(deterministic.size() == 1 && deterministic.get(0).key() == tiedLowKey.key(),
            "equal-contribution lights have deterministic key ordering");
        var withInvalid = new ArrayList<>(many);
        withInvalid.add(new SceneState.LightRec(9999, 1, 70, 1, 1f, 1, 1, 1, 0f, false, true));
        var lightStats = LightSelector.selectDetailed(withInvalid, c20, 8, 70, 8);
        check(lightStats.candidates() == 106 && lightStats.selected().size() == 25
                && lightStats.perChunkDropped() == 81 && lightStats.globalDropped() == 0
                && lightStats.invalidCandidates() == 1,
            "light capacity diagnostics distinguish per-chunk drops and invalid candidates");
        List<SceneState.LightRec> acrossChunks = new ArrayList<>();
        for (int i = 0; i < 10; i++) acrossChunks.add(new SceneState.LightRec(3000 + i, i * 16, 70, 0, 1f, 1, 1, 1, 100f, false, true));
        SrConfig globalCap = new SrConfig(); globalCap.maxLightsPerChunk = 100; globalCap.maxLights = 5; globalCap.perfMode = SrConfig.PERF_OFF;
        var globalStats = LightSelector.selectDetailed(acrossChunks, globalCap, 0, 70, 0);
        check(globalStats.selected().size() == 5 && globalStats.perChunkDropped() == 0 && globalStats.globalDropped() == 5,
            "global light cap drops are counted separately from per-chunk truncation");
        List<SceneState.LightRec> denseLights = new ArrayList<>();
        for (int chunk = 0; chunk < 6; chunk++) for (int i = 0; i < 100; i++) {
            denseLights.add(new SceneState.LightRec(4000 + chunk * 100 + i,
                    chunk * 16 + (i % 10), 70, 1 + (i / 10), 0.5f, 1, 0.9f, 0.8f, 100f, false, true));
        }
        SrConfig denseCap = new SrConfig(); denseCap.maxLightsPerChunk = 100; denseCap.maxLights = 510; denseCap.perfMode = SrConfig.PERF_OFF;
        var denseSelectionA = LightSelector.selectDetailed(denseLights, denseCap, 48, 70, 5);
        var denseSelectionB = LightSelector.selectDetailed(denseLights, denseCap, 48, 70, 5);
        check(denseSelectionA.candidates() == 600 && denseSelectionA.selected().size() == 510
                && denseSelectionA.perChunkDropped() == 0 && denseSelectionA.globalDropped() == 90
                && denseSelectionA.selected().stream().map(SceneState.LightRec::key).toList()
                    .equals(denseSelectionB.selected().stream().map(SceneState.LightRec::key).toList()),
            "dense 600-light scene remains capped and selects deterministically");

        // ---- stable slots ----
        SceneState sc = new SceneState();
        int initialEpoch = sc.lightEpoch;
        List<SceneState.LightRec> A = new ArrayList<>(many.subList(0, 30)); sc.assign(A);
        check(sc.lightEpoch != initialEpoch, "adding selected lights advances the reservoir identity epoch");
        int[] before = new int[30]; for (int i = 0; i < 30; i++) before[i] = sc.slotOfKey(i);
        int stableEpoch = sc.lightEpoch; sc.assign(A);
        check(sc.lightEpoch == stableEpoch, "reselecting the same light sources preserves history");
        List<SceneState.LightRec> B = new ArrayList<>(A.subList(5, 30)); B.add(many.get(50)); sc.assign(B);
        boolean stable = true; for (int i = 5; i < 30; i++) stable &= sc.slotOfKey(i) == before[i];
        check(stable && sc.slotOfKey(0) < 0 && sc.slotOfKey(50) >= 0, "light slots stay stable when other lights come and go");
        sc.setHandheld(0, new SceneState.LightRec(-1, 0, 0, 0, 1f, 1, 1, 1, 50f, true, false));
        check(sc.slotOfKey(-1) == 0, "handheld light uses reserved slot 0");
        int handheldEpoch = sc.lightEpoch;
        sc.setHandheld(0, new SceneState.LightRec(-1, 2, 0, 0, 1f, 1, 1, 1, 50f, true, false));
        check(sc.lightEpoch == handheldEpoch, "moving a handheld light preserves its source identity");
        sc.setHandheld(0, new SceneState.LightRec(-1, 2, 0, 0, 1f, 1, 0, 0, 50f, true, false));
        check(sc.lightEpoch != handheldEpoch, "changing a handheld light invalidates old reservoirs");
        check(GpuPacker.scene(sc).getInt(12) == sc.lightEpoch, "scene buffer carries the light identity epoch");

        // ---- engine on a fake world ----
        FakeWorld w = new FakeWorld();
        for (int x = 100; x < 160; x++) for (int z = 100; z < 160; z++) w.put(x, 0, z, "minecraft:stone");
        w.put(128, 1, 128, "minecraft:oak_slab"); w.put(130, 1, 128, "minecraft:red_stained_glass"); w.put(132, 1, 128, "minecraft:glowstone"); w.put(134, 1, 128, "minecraft:torch");
        w.put(136, 1, 128, "minecraft:water");
        SrEngine e = new SrEngine();
        exhaustive(e);
        PlayerView pv = new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, w.describe("minecraft:glowstone"), null);
        for (int i = 0; i < 4; i++) e.tick(w, pv);
        int ox = e.grid.originX(), oy = e.grid.originY(), oz = e.grid.originZ();
        check(e.grid.kindAt(120, 0, 120) == VoxelGrid.OPAQUE, "engine scans stone as opaque");
        check(e.grid.kindAt(128, 1, 128) == VoxelGrid.PARTIAL, "engine turns a slab into a 3D PARTIAL block");
        check(e.grid.kindAt(130, 1, 128) == VoxelGrid.TRANSLUCENT && e.grid.kindAt(136, 1, 128) == VoxelGrid.TRANSLUCENT, "glass and water are translucent");
        check(e.grid.kindAt(132, 1, 128) == VoxelGrid.OPAQUE, "glowstone is an opaque cube");
        float[] red = new float[3];
        VoxelTracer.transmittance(e.grid, e.palette.colorOpacity, 129.5, 1.5, 128.5, 131.5, 1.5, 128.5, red);
        check(red[0] > red[1] * 2 && red[0] > 0.5, "red glass tints light through the engine palette (" + red[0] + "," + red[1] + ")");
        int active = e.scene.activeLights();
        check(active >= 3, "engine collected glowstone, torch (+ handheld): " + active);
        check(e.scene.slotOfKey(-1) == 0, "handheld glowstone occupies slot 0");
        check(e.scene.slotCount > 0, "scene slotCount set");

        // user overrides: disable handheld
        e.config.handheldLights = false; e.tick(w, pv);
        check(e.scene.slotOfKey(-1) < 0, "handheld lights can be disabled in config");

        // export
        byte[] vox = e.exportVox(w, 130, 1, 128, 6);
        VoxModel ex = VoxFormat.read(vox);
        check(ex.sizeX == 13 && ex.voxels.size() > 10, "vox export produces a readable model (" + ex.voxels.size() + " voxels)");

        // ---- custom .vox model replaces block shape ----
        SrEngine e2 = new SrEngine(); exhaustive(e2);
        VoxModel post = new VoxModel(); post.sizeX = 16; post.sizeY = 16; post.sizeZ = 16;
        for (int z = 0; z < 16; z++) for (int x = 6; x < 10; x++) for (int y = 6; y < 10; y++) post.voxels.add(new int[]{x, y, z, 1});
        post.palette[0] = 0xFF2080C0;
        e2.setModel("minecraft:red_stained_glass", post);    // (translucent blocks keep their block shape; use stone to test)
        e2.setModel("minecraft:stone", post);
        e2.tick(w, pv); e2.tick(w, pv);
        check(e2.grid.kindAt(120, 0, 120) == VoxelGrid.PARTIAL, "custom .vox model turns a full cube into a 3D shape");
        var hit = VoxelTracer.trace(e2.grid, 120.1, 5, 120.1, 0, -1, 0, 10);
        check(!hit.hit, "ray beside the model post misses it");
        hit = VoxelTracer.trace(e2.grid, 120.5, 5, 120.5, 0, -1, 0, 10);
        check(hit.hit, "ray down the middle hits the model post");

        // ---- 0.4: outline voxelisation list + tint ----
        check(SrEngine.wantsOutline("minecraft:oak_sign") && SrEngine.wantsOutline("minecraft:player_head") && SrEngine.wantsOutline("minecraft:lantern") && !SrEngine.wantsOutline("minecraft:short_grass"), "outline voxelisation list (signs, heads, lanterns yes; grass no)");
        FakeWorld w2 = new FakeWorld();
        w2.defs.put("minecraft:oak_sign", new BlockData("minecraft:oak_sign", null, 0, false, false, false, 0x8f7748, List.of(new double[]{0.25, 0, 0.25, 0.75, 1, 0.75})));
        w2.defs.put("minecraft:grass_block", new BlockData("minecraft:grass_block", null, 0, false, true, false, 0x7fb238, null));
        w2.put(120, 1, 120, "minecraft:oak_sign"); w2.put(121, 1, 120, "minecraft:grass_block");
        SrEngine e3 = new SrEngine(); exhaustive(e3);
        for (int i = 0; i < 3; i++) e3.tick(w2, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        check(e3.grid.kindAt(120, 1, 120) == VoxelGrid.PARTIAL, "sign outline voxelised as a 3D block");
        int gid = e3.grid.blockId(121, 1, 120);
        float lin = (float) Math.pow(0x7f / 255.0, 2.2);
        check(Math.abs(e3.palette.colorOpacity[gid * 4] - lin) < 1e-4f, "no biome tint: grass block keeps its plain map colour");

        // ---- 0.5: tall outlines spill into the block above (fences/walls) ----
        w2.defs.put("minecraft:oak_fence", new BlockData("minecraft:oak_fence", null, 0, false, false, false, 0x8f7748, List.of(new double[]{0.375, 0, 0.375, 0.625, 1.5, 0.625})));
        w2.put(125, 1, 125, "minecraft:oak_fence");
        SrEngine e4 = new SrEngine(); exhaustive(e4); e4.config.textureColors = true;
        for (int i = 0; i < 3; i++) e4.tick(w2, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        check(e4.grid.kindAt(125, 1, 125) == VoxelGrid.PARTIAL && e4.grid.kindAt(125, 2, 125) == VoxelGrid.PARTIAL, "1.5-block-tall fence fills the half block above it");
        var fh = VoxelTracer.trace(e4.grid, 125.5, 2.4, 125.5, 0, -1, 0, 3);
        check(fh.hit && Math.abs(fh.t - 0.0) < 0.2, "ray from above hits the fence overflow at y=2.5");
        var fm = VoxelTracer.trace(e4.grid, 125.5, 2.8, 123.0, 0, 0, 1, 6);
        check(!fm.hit, "ray at y=2.8 passes above a 1.5 high fence");

        // ---- per-face colours ----
        w2.defs.put("minecraft:oak_log", new BlockData("minecraft:oak_log", null, 0, false, true, false, 0x8f7748, null));
        w2.put(126, 1, 126, "minecraft:oak_log");
        e4.resetWorld(); for (int i = 0; i < 3; i++) e4.tick(w2, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        int lid = e4.grid.blockId(126, 1, 126);
        int topO = (lid * 6 + 2) * 4, sideO = (lid * 6 + 0) * 4;
        check(e4.palette.faceColor[topO] > e4.palette.faceColor[sideO] * 1.5f, "oak log top face is lighter than its bark sides");
        check(GpuPacker.faces(e4.palette).capacity() == SrLayout.SIZE_FACES, "faces buffer size");
        int[] custom = {0xFF0000, 0xFF0000, 0x00FF00, 0x00FF00, 0x0000FF, 0x0000FF};
        SrEngine e5 = new SrEngine(); exhaustive(e5); e5.config.textureColors = true;
        w2.defs.put("minecraft:stone", new BlockData("minecraft:stone", null, 0, false, true, false, 0x7d7d7d, null, custom));
        w2.put(127, 1, 127, "minecraft:stone");
        for (int i = 0; i < 3; i++) e5.tick(w2, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        int sid5 = e5.grid.blockId(127, 1, 127);
        check(e5.palette.faceColor[(sid5 * 6 + 2) * 4 + 1] > 0.9f && e5.palette.faceColor[(sid5 * 6 + 0) * 4] > 0.9f, "glue-supplied face colours are used");

        // ---- tall / modded dimensions: the window follows the player vertically ----
        FakeWorld tall = new FakeWorld() { public int minY() { return -64; } public int maxYExclusive() { return 320; } };
        tall.put(100, 150, 100, "minecraft:stone");
        SrEngine et = new SrEngine(); exhaustive(et);
        for (int i = 0; i < 4; i++) et.tick(tall, new PlayerView(100.5, 152, 100.5, 0, 0, 1, null, null));
        check(et.grid.originY() <= 152 - 32 && et.grid.originY() + 128 > 152 && et.grid.kindAt(100, 150, 100) == VoxelGrid.OPAQUE, "overworld-height world: window follows the player up to y=150 (origin " + et.grid.originY() + ")");
        int o1 = et.grid.originY(); et.tick(tall, new PlayerView(100.5, 160, 100.5, 0, 0, 1, null, null));
        check(et.grid.originY() == o1, "small vertical moves do not recentre the window");
        FakeWorld huge = new FakeWorld() { public int minY() { return -2048; } public int maxYExclusive() { return 2048; } };
        huge.put(100, 1500, 100, "minecraft:stone");
        et.onWorldChanged();
        for (int i = 0; i < 4; i++) et.tick(huge, new PlayerView(100.5, 1502, 100.5, 0, 0, 1, null, null));
        check(et.grid.kindAt(100, 1500, 100) == VoxelGrid.OPAQUE, "custom dimension with a 4096-block height range works (y=1500)");
        et.onWorldChanged();
        for (int i = 0; i < 4; i++) et.tick(new FakeWorld() { public int minY() { return 0; } public int maxYExclusive() { return 64; } }, new PlayerView(10.5, 5, 10.5, 0, 0, 1, null, null));
        check(et.grid.kindAt(100, 1500, 100) == VoxelGrid.AIR, "changing dimension clears old voxels");

        // ---- wide window profile ----
        SrLayout.setWide(true);
        check(SrLayout.WINDOW_X == 512 && SrLayout.BRICK_CELLS == 65536 && SrLayout.SIZE_BRICK_INDEX == 262144 && SrLayout.SIZE_OCCUPANCY == 3932160, "wide profile sizes (512 x 128 x 512)");
        VoxelGrid wg = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        wg.setOrigin(0, 0, 0); wg.set(500, 100, 500, 3, true);
        check(wg.isSolid(500, 100, 500) && GpuPacker.brickIndex(wg).capacity() == SrLayout.SIZE_BRICK_INDEX && GpuPacker.blockIds(wg).capacity() == SrLayout.SIZE_BLOCK_IDS, "wide grid stores/packs blocks far from the centre");
        PackedTracerMirror wm = new PackedTracerMirror(wg);
        float[] ot = new float[1];
        int[] wh = wm.trace(450.5f, 100.5f, 500.5f, 1, 0, 0, 100f, ot);
        check(wh != null && wh[0] == 500, "wide-window GLSL mirror finds the block at x=500");
        SrLayout.setWide(false);
        check(SrLayout.SIZE_BRICK_INDEX == 65536, "layout reset to the normal profile");
        // ---- trace area (radius independent of render distance) ----
        w.put(156, 1, 128, "minecraft:glowstone");
        SrEngine tr = new SrEngine(); exhaustive(tr); tr.config.traceRadius = 16; tr.config.handheldLights = false;
        PlayerView tp = new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null);
        for (int i = 0; i < 6; i++) tr.tick(w, tp);
        check(tr.grid.kindAt(125, 0, 128) == VoxelGrid.OPAQUE && tr.grid.kindAt(152, 0, 128) == VoxelGrid.AIR, "trace radius 16: block 3 away traced, block 24 away not");
        SrEngine fullArea = new SrEngine(); exhaustive(fullArea); fullArea.config.handheldLights = false;
        for (int i = 0; i < 6; i++) fullArea.tick(w, tp);
        check(fullArea.grid.kindAt(152, 0, 128) == VoxelGrid.OPAQUE && fullArea.scene.activeLights() > tr.scene.activeLights(), "full area traces far blocks and more lights (" + fullArea.scene.activeLights() + " vs " + tr.scene.activeLights() + ")");
        // Async backpressure must defer the next column without advancing past it.
        SrEngine asyncArea = new SrEngine(); exhaustive(asyncArea); asyncArea.config.handheldLights = false;
        asyncArea.setAsyncSnapshotProcessing(true);
        for (int i = 0; i < 20; i++) {
            asyncArea.tick(w, tp);
            check(asyncArea.pendingSnapshotCount() <= 16, "async snapshot queue remains bounded");
            asyncArea.processPendingSnapshots();
        }
        check(asyncArea.grid.kindAt(152, 0, 128) == VoxelGrid.OPAQUE,
            "async backpressure resumes the rolling scan and reaches far columns");
        long completedBatchStarted = asyncArea.consumeProcessedSnapshotBatchStartedNanos();
        check(completedBatchStarted > 0L, "completed snapshot batch preserves its oldest capture timestamp");
        check(asyncArea.consumeProcessedSnapshotBatchStartedNanos() == 0L,
            "snapshot batch capture timestamp is consumed exactly once");
        tp = new PlayerView(150.5, 3.6, 130.5, 0, 0, 1, null, null);
        for (int i = 0; i < 12; i++) tr.tick(w, tp);
        check(tr.grid.kindAt(152, 0, 128) == VoxelGrid.OPAQUE && tr.grid.kindAt(108, 0, 128) == VoxelGrid.AIR, "trace area follows the player: new columns scanned, left columns cleared");
        SrConfig tc = new SrConfig(); tc.traceRadius = 4000; tc.clamp();
        check(tc.traceRadius == 256 && tc.effTraceRadius(256) == 128 && tc.effTraceRadius(512) == 256, "traceRadius clamped and capped by window");
        SettingsModel tm = new SettingsModel(new SrConfig(), false);
        for (int i = 0; i < 12; i++) { tm.cycle(SettingsModel.TRACE); check(Math.min(tm.edited.traceRadius, 128) >= 16, "trace cycle stays valid"); }
        tm.cycle(SettingsModel.WIDE);
        for (int i = 0; i < 20; i++) tm.cycle(SettingsModel.TRACE);
        check(tm.label(SettingsModel.TRACE).startsWith("Lighting trace area"), "trace label");
        // ---- shader-pack-provided settings (SR_MOD_*) ----
        String glsl = "#define SR_MOD_PERF_MODE 1 // [0 1 2]\n#define SR_MOD_TRACE_RADIUS 64 // [16 32]\n//#define SR_MOD_HANDHELD_LIGHTS // x\n#define SR_OTHER 5\n  #define SR_MOD_LIGHTS_PER_CHUNK 40\n";
        var defs = PackOptions.parseDefaults(glsl);
        check("1".equals(defs.get("SR_MOD_PERF_MODE")) && "64".equals(defs.get("SR_MOD_TRACE_RADIUS")) && "false".equals(defs.get("SR_MOD_HANDHELD_LIGHTS")) && "40".equals(defs.get("SR_MOD_LIGHTS_PER_CHUNK")) && !defs.containsKey("SR_OTHER"), "pack defaults parsed from Settings.glsl " + defs);
        var ovs = PackOptions.parseOverrides("FOO=1\nSR_MOD_TRACE_RADIUS=32\nSR_MOD_HANDHELD_LIGHTS=true\n");
        var mg = PackOptions.merge(defs, ovs);
        check("32".equals(mg.get("SR_MOD_TRACE_RADIUS")) && "true".equals(mg.get("SR_MOD_HANDHELD_LIGHTS")) && !mg.containsKey("FOO"), "player's choices override pack defaults");
        SrEngine po = new SrEngine(); po.config.handheldLights = true; po.config.perfMode = SrConfig.PERF_OFF; po.config.traceRadius = 256;
        int n = po.applyPackOptions(mg);
        check(n == 4 && po.config.perf() == 1 && po.config.effTraceRadius(256) == 32 && po.config.effMaxLightsPerChunk() == 30 && po.config.handheld(), "engine applies pack options (perf balanced, radius 32, 40 lights x0.75)");
        check(po.packControlled().contains(SettingsModel.TRACE) && po.packControlled().contains(SettingsModel.PERF) && !po.packControlled().contains(SettingsModel.WIDE), "pack-controlled entries reported");
        check(po.config.perfMode == SrConfig.PERF_OFF && po.config.traceRadius == 256, "pack options never overwrite the user's file values");
        check(!SrConfig.parse(new StringReader(po.config.toJson())).overlay.containsKey("perf") && !po.config.toJson().contains("overlay"), "overlay is not saved to softraced.json");
        po.setConfig(new StringReader("{}"));
        check(po.config.perf() == 1, "config reload keeps the pack overlay");
        SettingsModel pm = new SettingsModel(po.config, false, po.packControlled());
        check(pm.isPackControlled(SettingsModel.TRACE) && pm.label(SettingsModel.TRACE).contains("[shader pack]") && !pm.isPackControlled(SettingsModel.WIDE), "settings screen marks pack-controlled entries");
        check(po.applyPackOptions(java.util.Map.of()) == 0 && po.config.perf() == SrConfig.PERF_LOW_LATENCY && po.packControlled().isEmpty(), "switching to a pack without options restores user settings");
        check(PackOptions.asInt("x") == null && PackOptions.asBool("maybe") == null && PackOptions.asBool("1") == 1, "bad option values are ignored");
        // ---- texture colours, materials, foliage tint toggle ----
        TextureColors.Source src = (ns, path) -> switch (path) {
            case "block/oak_log" -> new TextureColors.Tex(2, 2, new int[]{0xFF604020, 0xFF604020, 0xFF604020, 0xFF604020});
            case "block/oak_log_top" -> new TextureColors.Tex(2, 4, new int[]{0xFFC0A060, 0xFFC0A060, 0xFFC0A060, 0xFFC0A060, 0xFF000000, 0xFF000000, 0xFF000000, 0xFF000000});   // animated strip: only 1st frame
            case "block/gold_block_s" -> new TextureColors.Tex(1, 1, new int[]{0xFFE6FF00});   // R=230 (smooth), G=255 (metal)
            case "block/glass" -> new TextureColors.Tex(2, 1, new int[]{0x00FFFFFF, 0x00FFFFFF});   // fully transparent
            case "block/grass_block_top" -> new TextureColors.Tex(1, 1, new int[]{0xFF8E8E8E});
            case "block/dirt" -> new TextureColors.Tex(1, 1, new int[]{0xFF866043});
            default -> null;
        };
        int[] lf = TextureColors.faces(src, "minecraft:oak_log");
        check(lf != null && lf[2] == 0xC0A060 && lf[0] == 0x604020 && lf[3] == 0xC0A060, "log faces: top/side from textures, animated strip uses first frame");
        check(TextureColors.faces(src, "minecraft:glass") == null && TextureColors.faces(src, "minecraft:nothing") == null, "transparent/missing textures give no colours");
        int[] gf = TextureColors.faces(src, "minecraft:grass_block");
        check(gf != null && gf[2] == 0x8E8E8E && gf[3] == 0x866043, "grass block bottom uses the dirt texture");
        float[] gm = TextureColors.material(src, "minecraft:gold_block");
        check(gm != null && gm[1] == 1f && gm[0] < 0.02f + 0.01f && TextureColors.material(src, "minecraft:oak_log") == null, "LabPBR _s: gold is smooth + metal (" + (gm == null ? "null" : gm[0] + "," + gm[1]) + ")");
        MaterialTable mt = new MaterialTable();
        mt.loadUser("{\"minecraft:stone\":{\"roughness\":0.1,\"metallic\":0.5}}");
        check(mt.lookup("minecraft:stone", "stone", false, null)[1] == 0.5f && mt.lookup("minecraft:gold_block", "gold_block", false, null)[1] == 1f
                && mt.lookup("minecraft:gold_block", "gold_block", false, new float[]{0.7f, 0f})[0] == 0.7f && mt.lookup("minecraft:dirt", "dirt", false, null)[1] == 0f, "materials: user > texture > guess");
        BlockPalette bp = new BlockPalette(); bp.setMaterial(3, 0.25f, 1f); bp.setMaterial(4, 0.9f, 0f);
        float w3 = bp.materialWord(3), w4 = bp.materialWord(4);
        check(Math.floor(w3) == 255 && Math.abs((w3 - Math.floor(w3)) - 0.25f) < 1e-3 && Math.floor(w4) == 0 && Math.abs(w4 - 0.9f) < 1e-3, "material word packs metal + roughness (" + w3 + "," + w4 + ")");

        FakeWorld tw = new FakeWorld();
        tw.defs.put("minecraft:oak_leaves", new BlockData("minecraft:oak_leaves", null, 0, false, true, false, 0x4a7a2a, null, new int[]{0x707070, 0x707070, 0x707070, 0x707070, 0x707070, 0x707070}));
        tw.put(10, 5, 10, "minecraft:oak_leaves");
        SrEngine te = new SrEngine(); exhaustive(te); te.config.textureColors = true;
        PlayerView tpv = new PlayerView(10.5, 8, 10.5, 0, 0, 1, null, null);
        for (int i = 0; i < 3; i++) te.tick(tw, tpv);
        int llid = te.grid.blockId(10, 5, 10);
        float plain = te.palette.faceColor[(llid * 6 + 2) * 4 + 1], plainR = te.palette.faceColor[(llid * 6 + 2) * 4];
        check(Math.abs(plainR - plain) < 1e-4, "foliage tint is off by default (leaves stay grey: " + plainR + "," + plain + ")");
        SrConfig tcfg = te.config.copy(); tcfg.tintFoliage = true; te.applySettings(tcfg);
        for (int i = 0; i < 3; i++) te.tick(tw, tpv);
        llid = te.grid.blockId(10, 5, 10);
        float ttg = te.palette.faceColor[(llid * 6 + 2) * 4 + 1], ttr = te.palette.faceColor[(llid * 6 + 2) * 4];
        check(ttg > ttr * 1.5f, "tint ON makes leaves green (r=" + ttr + " g=" + ttg + ")");
        tcfg.tintFoliage = false; te.applySettings(tcfg);
        for (int i = 0; i < 3; i++) te.tick(tw, tpv);
        llid = te.grid.blockId(10, 5, 10);
        check(Math.abs(te.palette.faceColor[(llid * 6 + 2) * 4 + 1] - te.palette.faceColor[(llid * 6 + 2) * 4]) < 1e-4, "tint OFF again restores grey leaves live");
        tcfg.textureColors = false; te.applySettings(tcfg);
        for (int i = 0; i < 3; i++) te.tick(tw, tpv);
        llid = te.grid.blockId(10, 5, 10);
        check(te.palette.faceColor[(llid * 6 + 2) * 4 + 1] > te.palette.faceColor[(llid * 6 + 2) * 4] + 0.01f, "texture colours OFF falls back to the map colour (green-ish 0x4a7a2a)");
        check(te.packControlled().isEmpty() && te.applyPackOptions(java.util.Map.of(PackOptions.TINT, "true", PackOptions.TEXTURES, "false")) == 2 && te.config.tintFoliage() && !te.config.textureColors()
                && te.packControlled().contains(SettingsModel.TINT) && te.packControlled().contains(SettingsModel.TEXTURES), "pack options SR_MOD_FOLIAGE_TINT / SR_MOD_TEXTURE_COLORS");
        check(!SrConfig.parse(new StringReader("{}")).tintFoliage && !SrConfig.parse(new StringReader("{}")).textureColors, "defaults: tint off, textures off");
        // ---- performance mode + settings model ----
        SrConfig pc = new SrConfig();
        pc.perfMode = SrConfig.PERF_OFF;
        check(pc.effScanColumns(false) == 4 && pc.effMaxLightsPerChunk() == 8 && pc.lightReselectTicks() == 4 && pc.uploadMinTicks(false) == 5, "perf off = unchanged safe defaults");
        pc.perfMode = SrConfig.PERF_BALANCED;
        check(pc.effScanColumns(false) == 2 && pc.effMaxLightsPerChunk() == 6 && pc.uploadMinTicks(true) == 16, "balanced scales work down");
        pc.perfMode = SrConfig.PERF_LOW_LATENCY;
        check(pc.effScanColumns(false) == 1 && pc.effMaxLightsPerChunk() == 4 && pc.lightReselectTicks() == 10 && pc.uploadMinTicks(false) == 12, "low latency scales work down more");
        SrConfig pc2 = SrConfig.parse(new StringReader("{\"perfMode\":9,\"settingsKey\":-4}"));
        check(pc2.perfMode == 2 && pc2.settingsKey == 0, "perfMode / settingsKey clamped");
        check(SrConfig.parse(new StringReader(pc.toJson())).perfMode == 2, "perfMode survives toJson -> parse");
        SrEngine pe = new SrEngine(); exhaustive(pe);
        SrConfig ed = pe.config.copy(); ed.perfMode = 2; ed.wideWindow = true; ed.maxLightsPerChunk = 7;
        check(pe.applySettings(ed) && pe.config.perfMode == 2 && pe.config.maxLightsPerChunk == 7 && !pe.config.wideWindow && !SrLayout.wide(), "applySettings is live but keeps the running window size and asks for a restart");
        pe.setConfig(new StringReader("{}"));                       // first load
        pe.setConfig(new StringReader("{\"wideWindow\":true}"));   // later reload
        check(!pe.config.wideWindow && !SrLayout.wide(), "reloading config never changes the window size while running");
        SettingsModel sm = new SettingsModel(new SrConfig(), false);
        sm.cycle(SettingsModel.PERF); sm.cycle(SettingsModel.PERF); sm.cycle(SettingsModel.PERF);
        check(sm.edited.perfMode == SrConfig.PERF_LOW_LATENCY, "perf mode cycles through 3 values and wraps");
        for (int i = 0; i < 7; i++) sm.cycle(SettingsModel.LIGHTS_PER_CHUNK);
        check(sm.edited.maxLightsPerChunk >= 5 && sm.edited.maxLightsPerChunk <= 100, "lights-per-chunk cycle stays in range");
        sm.cycle(SettingsModel.WIDE); check(sm.label(SettingsModel.WIDE).contains("restart"), "wide label warns about restart");
        sm.reset(); check(sm.edited.maxLightsPerChunk == 8 && !sm.edited.wideWindow, "reset restores defaults");
        for (int i = 0; i < SettingsModel.COUNT; i++) check(!sm.label(i).isEmpty() && !sm.hint(i).isEmpty(), "label+hint for entry " + i);

        // ---- 0.9: blockstate / model JSON random variants ----
        java.util.Map<String, String> files = new java.util.HashMap<>();
        files.put("blockstates/mossy.json", "{\"variants\":{\"\":[{\"model\":\"block/mossy_a\"},{\"model\":\"block/mossy_b\"}]}}");
        files.put("models/block/mossy_a.json", "{\"parent\":\"block/cube_all\",\"textures\":{\"all\":\"block/ta\"}}");
        files.put("models/block/mossy_b.json", "{\"parent\":\"block/cube_all\",\"textures\":{\"all\":\"block/tb\"}}");
        files.put("models/block/cube_all.json", "{\"parent\":\"block/cube\",\"textures\":{\"particle\":\"#all\",\"down\":\"#all\",\"up\":\"#all\",\"north\":\"#all\",\"east\":\"#all\",\"south\":\"#all\",\"west\":\"#all\"}}");
        files.put("models/block/cube.json", "{\"elements\":[{\"from\":[0,0,0],\"to\":[16,16,16],\"faces\":{\"down\":{\"texture\":\"#down\"},\"up\":{\"texture\":\"#up\"},\"north\":{\"texture\":\"#north\"},\"south\":{\"texture\":\"#south\"},\"west\":{\"texture\":\"#west\"},\"east\":{\"texture\":\"#east\"}}}]}");
        files.put("blockstates/post.json", "{\"multipart\":[{\"apply\":{\"model\":\"block/post_core\"}},{\"when\":{\"north\":\"true\"},\"apply\":{\"model\":\"block/post_arm\"}}]}");
        files.put("models/block/post_core.json", "{\"textures\":{\"t\":\"block/ta\"},\"elements\":[{\"from\":[6,0,6],\"to\":[10,16,10],\"faces\":{\"up\":{\"texture\":\"#t\"},\"east\":{\"texture\":\"#t\"}}}]}");
        files.put("models/block/post_arm.json", "{\"textures\":{\"t\":\"block/tb\"},\"elements\":[{\"from\":[7,6,0],\"to\":[9,9,6],\"faces\":{\"up\":{\"texture\":\"#t\"}}}]}");
        TextureColors.Source jsrc = new TextureColors.Source() {
            public TextureColors.Tex load(String ns, String path) {
                if (path.equals("block/ta")) return new TextureColors.Tex(1, 1, new int[]{0xFF202020});
                if (path.equals("block/tb")) return new TextureColors.Tex(1, 1, new int[]{0xFF606060});
                return null;
            }
            public String loadText(String ns, String path) { return files.get(path); }
        };
        int[] mv = TextureColors.faces(jsrc, "minecraft:mossy");
        check(mv != null && mv[2] == 0x404040 && mv[0] == 0x404040 && mv[3] == 0x404040, "random variants: colours of both models are averaged");
        int[] pv2 = TextureColors.faces(jsrc, "minecraft:post");
        check(pv2 != null && pv2[2] == 0x202020 && pv2[0] == 0x202020, "multipart: unconditional parts decide, conditional arms are ignored (up=" + (pv2 == null ? "null" : Integer.toHexString(pv2[2])) + ")");
        check(pv2 != null && pv2[1] == 0x202020, "faces no element covers borrow a covered face");
        check(TextureColors.faces(jsrc, "minecraft:nothing") == null, "no blockstate and no texture -> null");

        // ---- 0.9: multi-block (2x1x1) vox model ----
        VoxModel wide = new VoxModel(); wide.sizeX = 32; wide.sizeY = 16; wide.sizeZ = 16;
        for (int x = 16; x < 32; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) wide.voxels.add(new int[]{x, y, z, 1});
        check(wide.cellCounts()[0] == 2 && wide.cellCounts()[1] == 1 && wide.toCells(null).length == 2, "32x16x16 model spans 2 cells");
        boolean tooBig = false;
        try { VoxModel hu = new VoxModel(); hu.sizeX = 33; hu.sizeY = 1; hu.sizeZ = 1; hu.cellCounts(); } catch (RuntimeException ex2) { tooBig = true; }
        check(tooBig, "models above 32^3 are rejected");
        FakeWorld w5 = new FakeWorld();
        w5.put(120, 5, 120, "minecraft:stone");
        SrEngine eBig = new SrEngine(); exhaustive(eBig);
        eBig.setModel("minecraft:stone", wide);
        for (int i = 0; i < 3; i++) eBig.tick(w5, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        check(eBig.grid.kindAt(121, 5, 120) == VoxelGrid.PARTIAL, "multi-block model fills the neighbouring empty cell");
        check(eBig.grid.kindAt(122, 5, 120) == VoxelGrid.AIR && eBig.grid.kindAt(119, 5, 120) == VoxelGrid.AIR, "...and only that cell");
        var whit = VoxelTracer.trace(eBig.grid, 121.5, 9, 120.5, 0, -1, 0, 10);
        check(whit.hit && Math.abs(whit.t - (9 - 5 - 1)) < 1e-6, "ray hits the spilled part of the model (t=" + whit.t + ")");

        // ---- 0.9.1: multi-thread setting + worker ----
        check(!SrConfig.parse(new StringReader("{}")).multiThread, "unsafe worker-thread world scanning is disabled by default");
        check(!SrConfig.parse(new StringReader("{\"multiThread\":true}")).multiThread, "unsafe worker-thread scanning remains disabled when requested");
        SettingsModel smt = new SettingsModel(new SrConfig(), false);
        smt.cycle(SettingsModel.MULTI);
        check(!smt.edited.multiThread && SettingsModel.MULTI == SettingsModel.COUNT, "unsafe worker-thread toggle is hidden from settings");
        SrWorker wk = new SrWorker(5);
        java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        wk.start(runs::incrementAndGet);
        Thread.sleep(150);
        check(wk.isRunning() && runs.get() >= 3, "worker runs its job repeatedly (" + runs.get() + " runs)");
        wk.lock();                                      // the game thread can take the lock (waits at most one iteration)
        int held = runs.get(); Thread.sleep(60);
        check(runs.get() == held, "worker is paused while the engine lock is held");
        wk.unlock();
        wk.stop();
        check(!wk.isRunning(), "worker stops");
        // The engine's world adapter must never be scheduled on the generic worker.
        SrEngine emt = new SrEngine();
        check(!emt.config.multiThread, "engine config prevents Minecraft world access from worker threads");

        // ---- 0.9.2: undefined emitters get a texture-coloured light ----
        float[] blueC = SrEngine.emitterColour(new BlockData("mod:glow", null, 12, false, true, false, 0x808080, null, new int[]{0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF}));
        check(blueC[2] == 1f && blueC[0] < 0.4f, "emitter colour follows the block's texture (blue: " + blueC[0] + "," + blueC[1] + "," + blueC[2] + ")");
        float[] unk = SrEngine.emitterColour(new BlockData("mod:x", null, 12, false, true, false, -1, null));
        check(unk[0] == 1f && unk[2] < 0.5f, "unknown emitter colour falls back to warm orange");
        FakeWorld wfl = new FakeWorld();
        wfl.defs.put("mod:glow_lamp", new BlockData("mod:glow_lamp", null, 12, false, true, false, 0x808080, null, new int[]{0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF, 0x2040FF}));
        wfl.put(120, 5, 120, "mod:glow_lamp");
        SrEngine efl = new SrEngine(); exhaustive(efl); efl.config.textureColors = true;
        efl.loadPack("{\"format\":\"softraced\",\"lights\":{\"minecraft:torch\":{\"intensity\":100}}}", null);
        for (int i = 0; i < 3; i++) efl.tick(wfl, new PlayerView(128.5, 3.6, 130.5, 0, 0, 1, null, null));
        boolean blueLight = false;
        for (var sl : efl.scene.slots) if (sl != null && sl.b() > sl.r() * 2) blueLight = true;
        check(blueLight, "modded emitter without definition still lights the scene in its own colour");
        SrEngine diagnosticsEngine = new SrEngine();
        for (int i = 0; i < SrLayout.MAX_PALETTE; i++) diagnosticsEngine.paletteIdFor("test:palette_" + i);
        SrEngine.CapacityDiagnostics capacity = diagnosticsEngine.capacityDiagnostics();
        check(capacity.lightSlotCapacity() == SrLayout.MAX_LIGHTS
                && capacity.paletteCapacity() == SrLayout.MAX_PALETTE - 1
                && capacity.shapeCapacity() == ShapeTable.MAX_SHAPES - 1
                && capacity.brickCapacity() == SrLayout.MAX_SLOTS
                && capacity.paletteEntries() == SrLayout.MAX_PALETTE - 1 && capacity.paletteOverflow() == 1
                && capacity.lightSlotsUsed() == 0 && capacity.droppedBricks() == 0,
            "engine exposes a consistent snapshot of GPU resource capacities");
        // ---- independent handheld enchantment-glint light slots ----
        SceneState handheldScene = new SceneState();
        SceneState.LightRec normalMain = new SceneState.LightRec(-1L, 1, 2, 3, 2, 1, 0.5f, 0.2f, 8, true, false);
        SceneState.LightRec glintMain = new SceneState.LightRec(-3L, 1, 2, 3, 2, 0.58f, 0.24f, 1, 2.8f, true, false);
        handheldScene.setHandheld(0, normalMain);
        int beforeGlintEpoch = handheldScene.lightEpoch;
        handheldScene.setHandheld(2, glintMain);
        check(handheldScene.slots[0] == normalMain && handheldScene.slots[2] == glintMain
                && handheldScene.lightEpoch != beforeGlintEpoch, "enchanted main hand adds a separate glint light and invalidates light reuse");
        handheldScene.setHandheld(2, null);
        check(handheldScene.slots[0] == normalMain && handheldScene.slots[2] == null, "removing enchantment glint preserves the normal held light");
        handheldScene.assign(java.util.List.of(new SceneState.LightRec(42L, 4, 5, 6, 1, 1, 1, 1, 1, false, false)));
        check(handheldScene.slotOfKey(42L) == SceneState.HANDHELD_SLOTS && SceneState.HANDHELD_SLOTS == 4,
                "world lights begin after all four normal/glint handheld reservations");
        PlayerView legacyPlayerView = new PlayerView(0, 0, 0, 0, 0, 1, null, null);
        PlayerView enchantedPlayerView = new PlayerView(0, 0, 0, 0, 0, 1, null, null, true, false);
        check(!legacyPlayerView.mainHandEnchanted() && enchantedPlayerView.mainHandEnchanted()
                && !enchantedPlayerView.offHandEnchanted(), "PlayerView preserves legacy construction and independent per-hand glint flags");
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
