package dev.softraced.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Serialises core data into the exact byte layouts of the five SSBOs (little-endian, std430). */
public final class GpuPacker {
    private GpuPacker() {}

    /** A compact byte-range update for one existing shader-storage buffer. */
    public record BufferUpdate(int bufferIndex, long offset, ByteBuffer data) {}

    /**
     * Packs independent voxel SSBO payloads concurrently. Caller must hold the engine lock so the
     * arrays remain stable until all tasks complete. No graphics API is called by these tasks.
     * Result order: faces, shapes, brick index, occupancy, block IDs, palette.
     */
    public static ByteBuffer[] packVoxelBuffers(VoxelGrid grid, BlockPalette palette) {
        java.util.List<ByteBuffer> packed = SrTaskPool.shared().invokeAll(java.util.List.of(
                () -> faces(palette),
                () -> shapes(grid.shapes),
                () -> brickIndex(grid),
                () -> occupancy(grid),
                () -> blockIds(grid),
                () -> palette(palette)
        ));
        return packed.toArray(new ByteBuffer[0]);
    }


    /** Result of packing one independently versioned SSBO payload. */
    public record PreparedBuffer(int bufferIndex, int versionIndex, long version,
                                 ByteBuffer fullData, BufferUpdate update) {}

    /**
     * Packs every changed voxel/palette SSBO concurrently. Dirty ranges are claimed on the
     * coordinator before dispatch; workers only read stable engine arrays while the caller
     * holds the engine lock. Versions are committed by the caller only after every task succeeds.
     */
    public static java.util.List<PreparedBuffer> packDirtyBuffers(
            VoxelGrid grid, BlockPalette palette, long[] uploadedVersions) {
        java.util.List<java.util.concurrent.Callable<PreparedBuffer>> tasks = new java.util.ArrayList<>(6);
        if (palette.faceVersion() != uploadedVersions[0]) {
            final long version = palette.faceVersion();
            tasks.add(() -> new PreparedBuffer(SrLayout.BUF_FACES, 0, version, faces(palette), null));
        }
        if (grid.shapes.version() != uploadedVersions[1]) {
            final long version = grid.shapes.version();
            tasks.add(() -> new PreparedBuffer(SrLayout.BUF_SHAPES, 1, version, shapes(grid.shapes), null));
        }
        if (grid.brickIndexVersion() != uploadedVersions[2]) {
            final long version = grid.brickIndexVersion();
            final int[] range = grid.consumeBrickIndexDirtyRange();
            final int count = range[1] - range[0];
            final boolean full = uploadedVersions[2] < 0L || count <= 0
                    || (long) count * Integer.BYTES >= SrLayout.SIZE_BRICK_INDEX / 2L;
            tasks.add(() -> full
                    ? new PreparedBuffer(SrLayout.BUF_BRICK_INDEX, 2, version, brickIndex(grid), null)
                    : new PreparedBuffer(SrLayout.BUF_BRICK_INDEX, 2, version, null,
                        new BufferUpdate(SrLayout.BUF_BRICK_INDEX, (long) range[0] * Integer.BYTES,
                                brickIndexRange(grid, range[0], count))));
        }
        if (grid.occupancyVersion() != uploadedVersions[3]) {
            final long version = grid.occupancyVersion();
            final int[] range = grid.consumeOccupancyDirtyRange();
            final int count = range[1] - range[0];
            final long bytes = (long) count * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES;
            final boolean full = uploadedVersions[3] < 0L || count <= 0 || bytes >= SrLayout.SIZE_OCCUPANCY / 2L;
            tasks.add(() -> full
                    ? new PreparedBuffer(SrLayout.BUF_OCCUPANCY, 3, version, occupancy(grid), null)
                    : new PreparedBuffer(SrLayout.BUF_OCCUPANCY, 3, version, null,
                        new BufferUpdate(SrLayout.BUF_OCCUPANCY,
                                (long) range[0] * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES,
                                occupancyRange(grid, range[0], count))));
        }
        if (grid.blockIdVersion() != uploadedVersions[4]) {
            final long version = grid.blockIdVersion();
            final int[] range = grid.consumeBlockIdDirtyRange();
            final int count = range[1] - range[0];
            final long bytes = (long) count * VoxelGrid.BRICK_VOXELS * Short.BYTES;
            final boolean full = uploadedVersions[4] < 0L || count <= 0 || bytes >= SrLayout.SIZE_BLOCK_IDS / 2L;
            tasks.add(() -> full
                    ? new PreparedBuffer(SrLayout.BUF_BLOCK_IDS, 4, version, blockIds(grid), null)
                    : new PreparedBuffer(SrLayout.BUF_BLOCK_IDS, 4, version, null,
                        new BufferUpdate(SrLayout.BUF_BLOCK_IDS,
                                (long) range[0] * VoxelGrid.BRICK_VOXELS * Short.BYTES,
                                blockIdsRange(grid, range[0], count))));
        }
        if (palette.paletteVersion() != uploadedVersions[5]) {
            final long version = palette.paletteVersion();
            tasks.add(() -> new PreparedBuffer(SrLayout.BUF_PALETTE, 5, version, palette(palette), null));
        }
        return SrTaskPool.shared().invokeAll(tasks);
    }

    public static ByteBuffer alloc(int bytes) { return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN); }

    public static ByteBuffer brickIndex(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_BRICK_INDEX);
        int[] cells = g.brickIndexData();
        b.asIntBuffer().put(cells, 0, Math.min(cells.length, SrLayout.BRICK_CELLS));
        return b;
    }

    /** Packs a contiguous brick-index cell range; the returned byte offset is startCell * 4. */
    public static ByteBuffer brickIndexRange(VoxelGrid g, int startCell, int cellCount) {
        if (startCell < 0 || cellCount <= 0 || startCell + cellCount > g.brickIndexData().length)
            throw new IllegalArgumentException("invalid brick-index range");
        ByteBuffer b = alloc(cellCount * Integer.BYTES);
        b.asIntBuffer().put(g.brickIndexData(), startCell, cellCount);
        return b;
    }

    public static ByteBuffer occupancy(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_OCCUPANCY);
        int[] data = g.occupancyData();
        b.asIntBuffer().put(data, 0, Math.min(data.length, SrLayout.MAX_SLOTS * SrLayout.OCC_UINTS_PER_SLOT));
        return b;
    }

    /** Packs contiguous whole-brick occupancy records; offset is startSlot * 48 * 4. */
    public static ByteBuffer occupancyRange(VoxelGrid g, int startSlot, int slotCount) {
        if (startSlot < 0 || slotCount <= 0 || startSlot + slotCount > g.occupancyData().length / SrLayout.OCC_UINTS_PER_SLOT)
            throw new IllegalArgumentException("invalid occupancy slot range");
        int start = startSlot * SrLayout.OCC_UINTS_PER_SLOT;
        int count = slotCount * SrLayout.OCC_UINTS_PER_SLOT;
        ByteBuffer b = alloc(count * Integer.BYTES);
        b.asIntBuffer().put(g.occupancyData(), start, count);
        return b;
    }

    /** Two u16 ids per uint: low half = even voxel index. */
    public static ByteBuffer blockIds(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_BLOCK_IDS);
        short[] ids = g.blockIdData();
        b.asShortBuffer().put(ids, 0, Math.min(ids.length, SrLayout.MAX_SLOTS * VoxelGrid.BRICK_VOXELS)); // LE shorts == packed pairs
        return b;
    }

    /** Packs contiguous whole-brick u16 ID records; offset is startSlot * 512 * 2. */
    public static ByteBuffer blockIdsRange(VoxelGrid g, int startSlot, int slotCount) {
        if (startSlot < 0 || slotCount <= 0 || startSlot + slotCount > g.blockIdData().length / VoxelGrid.BRICK_VOXELS)
            throw new IllegalArgumentException("invalid block-ID slot range");
        int start = startSlot * VoxelGrid.BRICK_VOXELS;
        int count = slotCount * VoxelGrid.BRICK_VOXELS;
        ByteBuffer b = alloc(count * Short.BYTES);
        b.asShortBuffer().put(g.blockIdData(), start, count);
        return b;
    }

    public static ByteBuffer shapes(ShapeTable t) {
        ByteBuffer b = alloc(SrLayout.SIZE_SHAPES);
        b.asIntBuffer().put(t.raw(), 0, ShapeTable.MAX_SHAPES * ShapeTable.STRIDE);
        return b;
    }

    public static ByteBuffer faces(BlockPalette p) {
        ByteBuffer b = alloc(SrLayout.SIZE_FACES);
        b.asFloatBuffer().put(p.faceColor, 0, SrLayout.MAX_PALETTE * SrLayout.FACE_COUNT * 4);
        return b;
    }

    public static ByteBuffer palette(BlockPalette p) {
        ByteBuffer b = alloc(SrLayout.SIZE_PALETTE);
        for (int i = 0; i < SrLayout.MAX_PALETTE; i++) {
            for (int c = 0; c < 4; c++) b.putFloat(p.colorOpacity[i * 4 + c]);
            for (int c = 0; c < 3; c++) b.putFloat(p.emission[i * 4 + c]);
            b.putFloat(p.materialWord(i));
        }
        b.flip();
        return b;
    }

    /** Per-scene proposal CDF/PDF is stored in the unused z/w components of each light's flags vec4. */
    public record LightProposal(float[] cdf, float[] pdf, int activeCount) {}

    public static LightProposal lightProposal(SceneState.LightRec[] slots) {
        float[] cdf = new float[slots.length], pdf = new float[slots.length];
        double[] power = new double[slots.length];
        int active = 0;
        double totalPower = 0.0;
        for (int i = 0; i < slots.length; i++) {
            SceneState.LightRec l = slots[i];
            if (l == null) continue;
            active++;
            double intensity = Float.isFinite(l.intensity()) ? Math.max(0.0, l.intensity()) : 0.0;
            double r = Float.isFinite(l.r()) ? Math.max(0.0, l.r()) : 0.0;
            double g = Float.isFinite(l.g()) ? Math.max(0.0, l.g()) : 0.0;
            double bl = Float.isFinite(l.b()) ? Math.max(0.0, l.b()) : 0.0;
            power[i] = intensity * (0.2126 * r + 0.7152 * g + 0.0722 * bl);
            if (!Double.isFinite(power[i]) || power[i] < 0.0) power[i] = 0.0;
            totalPower += power[i];
        }
        if (active == 0) return new LightProposal(cdf, pdf, 0);

        double cumulative = 0.0;
        float previousCdf = 0.0f;
        int remaining = active;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null) {
                cdf[i] = previousCdf;
                continue;
            }
            double powerPdf = totalPower > 0.0 ? power[i] / totalPower : 1.0 / active;
            double q = 0.10 / active + 0.90 * powerPdf;
            cumulative += q;
            remaining--;
            float nextCdf = remaining == 0 ? 1.0f : (float) cumulative;
            cdf[i] = nextCdf;
            pdf[i] = nextCdf - previousCdf;
            previousCdf = nextCdf;
        }
        return new LightProposal(cdf, pdf, active);
    }

    /** header: uvec4(magic, slotCount, frame, lightEpoch), ivec4(origin, 0), vec4(eye, 0), then light slots. */
    public static ByteBuffer scene(SceneState s) {
        ByteBuffer b = alloc(SrLayout.SIZE_SCENE);
        b.putInt(SrLayout.SCENE_MAGIC).putInt(s.slotCount).putInt(s.frame).putInt(s.lightEpoch);
        b.putInt(s.originX).putInt(s.originY).putInt(s.originZ).putInt(0);
        b.putFloat(s.eyeX - s.originX).putFloat(s.eyeY - s.originY).putFloat(s.eyeZ - s.originZ).putFloat(s.enabled ? 1f : 0f);
        LightProposal proposal = lightProposal(s.slots);
        for (int i = 0; i < SrLayout.MAX_LIGHTS; i++) {
            var l = s.slots[i];
            if (l == null) {
                for (int k = 0; k < 8; k++) b.putFloat(0f);
                b.putFloat(0f).putFloat(0f).putFloat(proposal.cdf()[i]).putFloat(proposal.pdf()[i]);
                continue;
            }
            b.putFloat(l.x() - s.originX).putFloat(l.y() - s.originY).putFloat(l.z() - s.originZ).putFloat(l.radius());
            b.putFloat(l.r()).putFloat(l.g()).putFloat(l.b()).putFloat(l.intensity());
            b.putFloat(l.handheld() ? 1f : 0f).putFloat(l.traced() ? 1f : 0f)
                    .putFloat(proposal.cdf()[i]).putFloat(proposal.pdf()[i]);
        }
        b.clear();
        return b;
    }
}
