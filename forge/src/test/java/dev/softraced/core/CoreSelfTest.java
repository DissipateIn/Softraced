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

        VoxelGrid dirtyGrid = new VoxelGrid(8, 8, 8, 4);
        long brickVersion = dirtyGrid.brickIndexVersion();
        long occupancyVersion = dirtyGrid.occupancyVersion();
        long idVersion = dirtyGrid.blockIdVersion();
        dirtyGrid.setKind(1, 1, 1, 7, VoxelGrid.OPAQUE);
        check(dirtyGrid.brickIndexVersion() > brickVersion
                && dirtyGrid.occupancyVersion() > occupancyVersion
                && dirtyGrid.blockIdVersion() > idVersion,
                "first voxel in a brick dirties index, occupancy and block-id SSBOs");
        brickVersion = dirtyGrid.brickIndexVersion();
        dirtyGrid.setKind(2, 1, 1, 8, VoxelGrid.OPAQUE);
        check(dirtyGrid.brickIndexVersion() == brickVersion
                && dirtyGrid.occupancyVersion() > occupancyVersion,
                "additional voxel in an allocated brick does not dirty brick-index SSBO");
        long stableOccupancy = dirtyGrid.occupancyVersion();
        long priorIdVersion = dirtyGrid.blockIdVersion();
        dirtyGrid.setKind(2, 1, 1, 9, VoxelGrid.OPAQUE);
        check(dirtyGrid.occupancyVersion() == stableOccupancy
                && dirtyGrid.blockIdVersion() > priorIdVersion,
                "block-id-only edits do not dirty occupancy SSBO");
        dirtyGrid.setKind(1, 1, 1, 0, VoxelGrid.AIR);
        check(dirtyGrid.brickIndexVersion() == brickVersion,
                "removing a voxel from a non-empty brick does not dirty brick-index SSBO");
        dirtyGrid.setKind(2, 1, 1, 0, VoxelGrid.AIR);
        check(dirtyGrid.brickIndexVersion() > brickVersion,
                "removing the final voxel dirties brick-index SSBO");
        long clearOccupancyVersion = dirtyGrid.occupancyVersion();
        dirtyGrid.clear();
        check(dirtyGrid.occupancyVersion() > clearOccupancyVersion
                && dirtyGrid.blockIdVersion() > idVersion,
                "grid clear invalidates voxel payload versions");

        VoxelGrid recycledGrid = new VoxelGrid(16, 8, 8, 1);
        recycledGrid.setKind(1, 1, 1, 23, VoxelGrid.OPAQUE);
        recycledGrid.setKind(1, 1, 1, 0, VoxelGrid.AIR);
        long recycledIdVersion = recycledGrid.blockIdVersion();
        recycledGrid.setKind(9, 1, 1, 0, VoxelGrid.OPAQUE);
        check(recycledGrid.blockIdVersion() > recycledIdVersion,
                "recycled slot clears stale GPU block IDs even when the replacement ID is zero");

        VoxelGrid rangeGrid = new VoxelGrid(16, 8, 8, 4);
        rangeGrid.setKind(1, 1, 1, 31, VoxelGrid.OPAQUE);
        rangeGrid.setKind(9, 1, 1, 32, VoxelGrid.OPAQUE);
        int[] brickRange = rangeGrid.consumeBrickIndexDirtyRange();
        int[] occupancyRange = rangeGrid.consumeOccupancyDirtyRange();
        int[] idRange = rangeGrid.consumeBlockIdDirtyRange();
        check(brickRange[0] == 0 && brickRange[1] == 2
                && occupancyRange[0] == 0 && occupancyRange[1] == 2
                && idRange[0] == 0 && idRange[1] == 2,
                "dirty voxel data coalesces adjacent brick/slot edits into bounded ranges");
        java.nio.ByteBuffer packedBrickRange = GpuPacker.brickIndexRange(rangeGrid, brickRange[0], 2);
        java.nio.ByteBuffer packedOccupancyRange = GpuPacker.occupancyRange(rangeGrid, occupancyRange[0], 2);
        java.nio.ByteBuffer packedIdRange = GpuPacker.blockIdsRange(rangeGrid, idRange[0], 2);
        check(packedBrickRange.remaining() == 2 * Integer.BYTES
                && packedBrickRange.asIntBuffer().get(0) == rangeGrid.brickIndexData()[0]
                && packedBrickRange.asIntBuffer().get(1) == rangeGrid.brickIndexData()[1],
                "brick-index range packer preserves cell order and exact byte length");
        check(packedOccupancyRange.remaining() == 2 * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES
                && packedOccupancyRange.asIntBuffer().get(0) == rangeGrid.occupancyData()[0],
                "occupancy range packer preserves complete slot records");
        check(packedIdRange.remaining() == 2 * VoxelGrid.BRICK_VOXELS * Short.BYTES
                && packedIdRange.asShortBuffer().get(0) == rangeGrid.blockIdData()[0],
                "block-ID range packer preserves complete u16 slot records");
        rangeGrid.clear();
        int[] clearBrickRange = rangeGrid.consumeBrickIndexDirtyRange();
        int[] clearOccupancyRange = rangeGrid.consumeOccupancyDirtyRange();
        int[] clearIdRange = rangeGrid.consumeBlockIdDirtyRange();
        check(clearBrickRange[0] == 0 && clearBrickRange[1] == 2
                && clearOccupancyRange[0] == 0 && clearOccupancyRange[1] == 2
                && clearIdRange[0] == 0 && clearIdRange[1] == 2,
                "grid clear marks all previously allocated index and slot payloads dirty");

        VoxelGrid shiftRangeGrid = new VoxelGrid(16, 8, 8, 4);
        shiftRangeGrid.setKind(1, 1, 1, 41, VoxelGrid.OPAQUE);
        shiftRangeGrid.consumeBrickIndexDirtyRange();
        shiftRangeGrid.consumeOccupancyDirtyRange();
        shiftRangeGrid.consumeBlockIdDirtyRange();
        long shiftOccupancyVersion = shiftRangeGrid.occupancyVersion();
        long shiftIdVersion = shiftRangeGrid.blockIdVersion();
        shiftRangeGrid.shiftOrigin(8, 0, 0);
        int[] shiftIndexRange = shiftRangeGrid.consumeBrickIndexDirtyRange();
        int[] shiftOccupancyRange = shiftRangeGrid.consumeOccupancyDirtyRange();
        int[] shiftIdRange = shiftRangeGrid.consumeBlockIdDirtyRange();
        check(shiftIndexRange[0] == 0 && shiftIndexRange[1] == 2
                && shiftOccupancyRange[1] <= shiftOccupancyRange[0]
                && shiftIdRange[1] <= shiftIdRange[0]
                && shiftRangeGrid.occupancyVersion() == shiftOccupancyVersion
                && shiftRangeGrid.blockIdVersion() == shiftIdVersion,
                "window shifts dirty the brick index without uploading unchanged pooled voxel slots");

        BlockPalette dirtyPalette = new BlockPalette();
        long faceVersion = dirtyPalette.faceVersion(), paletteVersion = dirtyPalette.paletteVersion();
        dirtyPalette.setFace(3, 0, 1f, 0f, 0f);
        check(dirtyPalette.faceVersion() > faceVersion && dirtyPalette.paletteVersion() == paletteVersion,
                "face colour changes only dirty the face-colour SSBO");
        faceVersion = dirtyPalette.faceVersion();
        dirtyPalette.setMaterial(3, 0.4f, 0.2f);
        check(dirtyPalette.faceVersion() == faceVersion && dirtyPalette.paletteVersion() > paletteVersion,
                "material changes only dirty the material-palette SSBO");

        ShapeTable dirtyShapes = new ShapeTable();
        long shapeVersion = dirtyShapes.version();
        dirtyShapes.register(3, new int[ShapeTable.MASK_UINTS]);
        check(dirtyShapes.version() > shapeVersion,
                "new shape registration advances the shape SSBO version");
        int[] shapeMask = new int[ShapeTable.MASK_UINTS];
        shapeMask[7] = 0x10203040;
        int shapeId = dirtyShapes.register(11, shapeMask);
        int[] equalShapeMask = shapeMask.clone();
        check(dirtyShapes.register(11, equalShapeMask) == shapeId
                && dirtyShapes.register(12, equalShapeMask) != shapeId,
                "shape keys deduplicate equal masks but retain palette identity");
        shapeMask[7] = 0;
        check(dirtyShapes.register(11, equalShapeMask) == shapeId,
                "shape-key storage is immutable when caller reuses or mutates its mask");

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
        check(frozen.boxes().get(0)[0] == 0.0 && frozen.faceColors()[0] == 1
                && Math.abs(frozen.material()[0] - 0.4f) < 1e-6,
                "column snapshot deep-copies mutable geometry and material metadata");
        ColumnSnapshot compactSnapshot = ColumnSnapshot.capture(liveWorld, 0, 0, 0, 8, descriptions, 8L, false);
        check(compactSnapshot.capturedCellCount() == 8 * 8 * 8
                && compactSnapshot.describe(compactSnapshot.stateAt(-1, 0, 0)).air()
                && compactSnapshot.describe(compactSnapshot.stateAt(0, 0, 0)) == compactSnapshot.describe(compactSnapshot.stateAt(0, 0, 0)),
                "compact snapshots retain the full target column without allocating a neighbour halo");
        check(snapshot.capturedCellCount() == 9 * 9 * 8
                && !snapshot.describe(snapshot.stateAt(-1, 0, 0)).air(),
                "halo snapshots preserve neighbour spill lookup when required");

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

        // Opaque block DDA must cross simultaneous edge/corner boundaries without visiting side-only voxels.
        VoxelGrid edgeTraceGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        edgeTraceGrid.setKind(6, 5, 5, 1, VoxelGrid.OPAQUE);
        PackedTracerMirror edgeTraceMirror = new PackedTracerMirror(edgeTraceGrid);
        float[] edgeTraceT = new float[1];
        double invSqrt2 = 1.0 / Math.sqrt(2.0);
        var edgeSideOnly = VoxelTracer.trace(edgeTraceGrid, 5.5, 5.5, 5.5, invSqrt2, invSqrt2, 0, 20);
        int[] edgeSideOnlyMirror = edgeTraceMirror.trace(5.5f, 5.5f, 5.5f, (float) invSqrt2, (float) invSqrt2, 0f, 20f, edgeTraceT);
        check(!edgeSideOnly.hit && edgeSideOnlyMirror == null,
                "2D edge DDA ignores opaque side voxel touched only at the boundary");
        edgeTraceGrid.setKind(6, 5, 5, 0, VoxelGrid.AIR);
        edgeTraceGrid.setKind(6, 6, 5, 1, VoxelGrid.OPAQUE);
        edgeTraceMirror = new PackedTracerMirror(edgeTraceGrid);
        var edgeDiagonal = VoxelTracer.trace(edgeTraceGrid, 5.5, 5.5, 5.5, invSqrt2, invSqrt2, 0, 20);
        int[] edgeDiagonalMirror = edgeTraceMirror.trace(5.5f, 5.5f, 5.5f, (float) invSqrt2, (float) invSqrt2, 0f, 20f, edgeTraceT);
        check(edgeDiagonal.hit && edgeDiagonal.x == 6 && edgeDiagonal.y == 6
                && edgeDiagonal.nx == -1 && edgeDiagonal.ny == -1
                && edgeDiagonalMirror != null && edgeDiagonalMirror[0] == 6 && edgeDiagonalMirror[1] == 6
                && edgeDiagonalMirror[3] == -1 && edgeDiagonalMirror[4] == -1,
                "2D edge DDA enters diagonal voxel with two-axis normal");

        VoxelGrid cornerTraceGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        cornerTraceGrid.setKind(6, 5, 5, 1, VoxelGrid.OPAQUE);
        cornerTraceGrid.setKind(6, 6, 5, 1, VoxelGrid.OPAQUE);
        PackedTracerMirror cornerTraceMirror = new PackedTracerMirror(cornerTraceGrid);
        double invSqrt3 = 1.0 / Math.sqrt(3.0);
        var cornerSideOnly = VoxelTracer.trace(cornerTraceGrid, 5.5, 5.5, 5.5, invSqrt3, invSqrt3, invSqrt3, 20);
        int[] cornerSideOnlyMirror = cornerTraceMirror.trace(5.5f, 5.5f, 5.5f, (float) invSqrt3, (float) invSqrt3, (float) invSqrt3, 20f, edgeTraceT);
        check(!cornerSideOnly.hit && cornerSideOnlyMirror == null,
                "3D corner DDA ignores opaque side voxels touched only at the boundary");
        cornerTraceGrid.setKind(6, 5, 5, 0, VoxelGrid.AIR);
        cornerTraceGrid.setKind(6, 6, 5, 0, VoxelGrid.AIR);
        cornerTraceGrid.setKind(6, 6, 6, 1, VoxelGrid.OPAQUE);
        cornerTraceMirror = new PackedTracerMirror(cornerTraceGrid);
        var cornerDiagonal = VoxelTracer.trace(cornerTraceGrid, 5.5, 5.5, 5.5, invSqrt3, invSqrt3, invSqrt3, 20);
        int[] cornerDiagonalMirror = cornerTraceMirror.trace(5.5f, 5.5f, 5.5f, (float) invSqrt3, (float) invSqrt3, (float) invSqrt3, 20f, edgeTraceT);
        check(cornerDiagonal.hit && cornerDiagonal.x == 6 && cornerDiagonal.y == 6 && cornerDiagonal.z == 6
                && cornerDiagonal.nx == -1 && cornerDiagonal.ny == -1 && cornerDiagonal.nz == -1
                && cornerDiagonalMirror != null && cornerDiagonalMirror[0] == 6 && cornerDiagonalMirror[1] == 6
                && cornerDiagonalMirror[2] == 6 && cornerDiagonalMirror[3] == -1
                && cornerDiagonalMirror[4] == -1 && cornerDiagonalMirror[5] == -1,
                "3D corner DDA enters diagonal voxel with three-axis normal");

        // A distinct Y crossing at long range must not be merged into the later X crossing.
        // The old distance-scaled epsilon skipped voxel (105,106,5).
        VoxelGrid nearTieGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        nearTieGrid.setKind(105, 106, 5, 1, VoxelGrid.OPAQUE);
        PackedTracerMirror nearTieMirror = new PackedTracerMirror(nearTieGrid);
        var nearTieHit = VoxelTracer.trace(nearTieGrid, 5.5, 5.5, 5.5, 1, 1.0000005, 0, 101);
        int[] nearTieMirrorHit = nearTieMirror.trace(5.5f, 5.5f, 5.5f, 1f, 1.0000005f, 0f, 101f, edgeTraceT);
        check(nearTieHit.hit && nearTieHit.x == 105 && nearTieHit.y == 106 && nearTieHit.z == 5
                && nearTieHit.nx == 0 && nearTieHit.ny == -1,
                "CPU long-distance near-tie preserves distinct Y crossing");
        check(nearTieMirrorHit != null && nearTieMirrorHit[0] == 105 && nearTieMirrorHit[1] == 106
                && nearTieMirrorHit[3] == 0 && nearTieMirrorHit[4] == -1,
                "packed long-distance near-tie preserves distinct Y crossing");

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

        // Long empty-brick corridors should preserve the CPU reference while reducing GPU DDA work.
        VoxelGrid sparseGrid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        sparseGrid.setKind(40, 5, 5, 5, VoxelGrid.TRANSLUCENT);
        sparseGrid.setKind(180, 5, 5, 5, VoxelGrid.TRANSLUCENT);
        PackedTracerMirror sparseMirror = new PackedTracerMirror(sparseGrid);
        VoxelTracer.transmittance(sparseGrid, pal.colorOpacity, 1.5, 5.5, 5.5, 220.5, 5.5, 5.5, tr);
        sparseMirror.transmittance(packedPalette, 1.5f, 5.5f, 5.5f, 220.5f, 5.5f, 5.5f, packedTr);
        check(Math.abs(tr[1] - 0.04f) < 1e-5
                && Math.abs(tr[1] - packedTr[1]) < 1e-5
                && Math.abs(tr[2] - packedTr[2]) < 1e-5,
                "empty-brick skipping preserves two translucent crossings across a sparse corridor");
        VoxelGrid sparseDiagonal = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z);
        sparseDiagonal.setKind(40, 39, 5, 5, VoxelGrid.TRANSLUCENT);
        sparseDiagonal.setKind(39, 40, 5, 5, VoxelGrid.TRANSLUCENT);
        sparseDiagonal.setKind(80, 80, 5, 5, VoxelGrid.TRANSLUCENT);
        PackedTracerMirror sparseDiagonalMirror = new PackedTracerMirror(sparseDiagonal);
        VoxelTracer.transmittance(sparseDiagonal, pal.colorOpacity,
                1.5, 1.5, 5.5, 100.5, 100.5, 5.5, tr);
        sparseDiagonalMirror.transmittance(packedPalette,
                1.5f, 1.5f, 5.5f, 100.5f, 100.5f, 5.5f, packedTr);
        check(Math.abs(tr[1] - 0.2f) < 1e-5
                && Math.abs(tr[1] - packedTr[1]) < 1e-5,
                "empty-brick DDA skipping preserves simultaneous diagonal crossings");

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
