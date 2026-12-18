package dev.softraced.core;

import java.util.Arrays;

/**
 * Two-level sparse voxel grid over a window that follows the player.
 * Level 1: dense brick-index array (8x8x8 blocks per brick). Level 2: pooled bricks with two 512-bit
 * masks (opaque, translucent) and 512 block ids. Flat arrays map 1:1 onto the GPU buffers in SrLayout.
 * The pool has a fixed capacity (SrLayout.MAX_SLOTS): when full, new bricks are dropped and counted.
 */
public final class VoxelGrid {
    public static final int BRICK = 8, BRICK_VOXELS = 512;
    public static final int AIR = 0, OPAQUE = 1, TRANSLUCENT = 2, PARTIAL = 3;   // PARTIAL: blockId holds a ShapeTable id

    public final int sizeX, sizeY, sizeZ, bricksX, bricksY, bricksZ;
    private int originX, originY, originZ;

    private final int[] brickIndex;                 // 0 = empty, else slot+1
    // Reused shift scratch avoids four per-window-move allocations on the client thread.
    private final int[] shiftPrevious, shiftScratch;
    private final boolean[] shiftUsed, shiftRetained;
    private final int[] occupancy;                  // 48 ints per slot: [0..15] opaque, [16..31] translucent, [32..47] partial (sub-block shape)
    private final short[] blockIds;                 // 512 per slot
    private final int maxSlots;
    public final ShapeTable shapes = new ShapeTable();
    private int slotCount;
    private int[] freeSlots = new int[64];
    private int freeCount;
    private long version;                           // aggregate compatibility version
    private long brickIndexVersion, occupancyVersion, blockIdVersion;
    private int brickDirtyMin = Integer.MAX_VALUE, brickDirtyMax = -1;
    private int occupancyDirtyMin = Integer.MAX_VALUE, occupancyDirtyMax = -1;
    private int blockIdDirtyMin = Integer.MAX_VALUE, blockIdDirtyMax = -1;
    private long dropped;                           // bricks refused because the pool was full

    public VoxelGrid(int sizeX, int sizeY, int sizeZ) { this(sizeX, sizeY, sizeZ, SrLayout.MAX_SLOTS); }

    public VoxelGrid(int sizeX, int sizeY, int sizeZ, int maxSlots) {
        if (sizeX % BRICK != 0 || sizeY % BRICK != 0 || sizeZ % BRICK != 0)
            throw new IllegalArgumentException("window size must be a multiple of " + BRICK);
        this.sizeX = sizeX; this.sizeY = sizeY; this.sizeZ = sizeZ;
        bricksX = sizeX / BRICK; bricksY = sizeY / BRICK; bricksZ = sizeZ / BRICK;
        this.maxSlots = maxSlots;
        brickIndex = new int[bricksX * bricksY * bricksZ];
        shiftPrevious = new int[brickIndex.length];
        shiftScratch = new int[brickIndex.length];
        shiftUsed = new boolean[maxSlots];
        shiftRetained = new boolean[maxSlots];
        occupancy = new int[maxSlots * SrLayout.OCC_UINTS_PER_SLOT];
        blockIds = new short[maxSlots * BRICK_VOXELS];
    }

    public int sizeX() { return sizeX; }
    public void setOrigin(int x, int y, int z) { originX = x; originY = y; originZ = z; version++; }

    /** Move by whole 8-block bricks, retaining overlapping voxel storage without rebuilding it. */
    public void shiftOrigin(int x, int y, int z) {
        int dxBlocks = x - originX, dyBlocks = y - originY, dzBlocks = z - originZ;
        if (dxBlocks == 0 && dyBlocks == 0 && dzBlocks == 0) return;
        if (dxBlocks % BRICK != 0 || dyBlocks % BRICK != 0 || dzBlocks % BRICK != 0) {
            clear(); setOrigin(x, y, z); return;
        }
        int sx = dxBlocks / BRICK, sy = dyBlocks / BRICK, sz = dzBlocks / BRICK;
        System.arraycopy(brickIndex, 0, shiftPrevious, 0, brickIndex.length);
        Arrays.fill(shiftScratch, 0);
        Arrays.fill(shiftUsed, false);
        Arrays.fill(shiftRetained, false);
        for (int value : shiftPrevious) if (value > 0) shiftUsed[value - 1] = true;
        for (int bz = 0; bz < bricksZ; bz++) for (int by = 0; by < bricksY; by++) for (int bx = 0; bx < bricksX; bx++) {
            int oldX = bx + sx, oldY = by + sy, oldZ = bz + sz;
            if (oldX < 0 || oldY < 0 || oldZ < 0 || oldX >= bricksX || oldY >= bricksY || oldZ >= bricksZ) continue;
            int value = shiftPrevious[cell(oldX, oldY, oldZ)];
            shiftScratch[cell(bx, by, bz)] = value;
            if (value > 0) shiftRetained[value - 1] = true;
        }
        for (int slot = 0; slot < slotCount; slot++)
            if (shiftUsed[slot] && !shiftRetained[slot]) freeSlot(slot);
        System.arraycopy(shiftScratch, 0, brickIndex, 0, brickIndex.length);
        markAllBrickIndexDirty();
        originX = x; originY = y; originZ = z; version++; brickIndexVersion++;
    }
    public int originX() { return originX; }
    public int originY() { return originY; }
    public int originZ() { return originZ; }
    public long version() { return version; }
    public long brickIndexVersion() { return brickIndexVersion; }
    public long occupancyVersion() { return occupancyVersion; }
    public long blockIdVersion() { return blockIdVersion; }

    /** Returns [first, last-exclusive] for pending dirty cells/slots and clears that range. */
    public int[] consumeBrickIndexDirtyRange() {
        int[] range = {brickDirtyMin, brickDirtyMax + 1};
        brickDirtyMin = Integer.MAX_VALUE; brickDirtyMax = -1;
        return range;
    }
    public int[] consumeOccupancyDirtyRange() {
        int[] range = {occupancyDirtyMin, occupancyDirtyMax + 1};
        occupancyDirtyMin = Integer.MAX_VALUE; occupancyDirtyMax = -1;
        return range;
    }
    public int[] consumeBlockIdDirtyRange() {
        int[] range = {blockIdDirtyMin, blockIdDirtyMax + 1};
        blockIdDirtyMin = Integer.MAX_VALUE; blockIdDirtyMax = -1;
        return range;
    }
    private void markBrickIndexDirty(int cell) {
        brickDirtyMin = Math.min(brickDirtyMin, cell); brickDirtyMax = Math.max(brickDirtyMax, cell);
    }
    private void markOccupancyDirty(int slot) {
        occupancyDirtyMin = Math.min(occupancyDirtyMin, slot); occupancyDirtyMax = Math.max(occupancyDirtyMax, slot);
    }
    private void markBlockIdsDirty(int slot) {
        blockIdDirtyMin = Math.min(blockIdDirtyMin, slot); blockIdDirtyMax = Math.max(blockIdDirtyMax, slot);
    }
    private void markAllBrickIndexDirty() {
        if (brickIndex.length > 0) { brickDirtyMin = 0; brickDirtyMax = brickIndex.length - 1; }
    }
    private void markAllVoxelSlotsDirty(int slots) {
        if (slots <= 0) return;
        occupancyDirtyMin = 0; occupancyDirtyMax = Math.max(occupancyDirtyMax, slots - 1);
        blockIdDirtyMin = 0; blockIdDirtyMax = Math.max(blockIdDirtyMax, slots - 1);
    }
    public long droppedBricks() { return dropped; }

    public boolean contains(int wx, int wy, int wz) {
        int x = wx - originX, y = wy - originY, z = wz - originZ;
        return x >= 0 && y >= 0 && z >= 0 && x < sizeX && y < sizeY && z < sizeZ;
    }

    private int cell(int bx, int by, int bz) { return (bz * bricksY + by) * bricksX + bx; }
    private static int local(int x, int y, int z) { return ((z & 7) * 8 + (y & 7)) * 8 + (x & 7); }

    /** Compatibility helper: solid=true -> OPAQUE. */
    public boolean set(int wx, int wy, int wz, int blockId, boolean solid) {
        return setKind(wx, wy, wz, blockId, solid ? OPAQUE : AIR);
    }

    /** kind: AIR, OPAQUE or TRANSLUCENT. Returns false if outside the window or the pool is full. */
    /** Store a fluid palette ID in the low 12 bits and a quantized 1/15 surface height in the high nibble. */
    public boolean setFluid(int wx, int wy, int wz, int paletteId, float height) {
        int q = Math.max(1, Math.min(15, Math.round(Math.max(0f, Math.min(1f, height)) * 15f)));
        return setKind(wx, wy, wz, ((q & 15) << 12) | (paletteId & 0xFFF), TRANSLUCENT);
    }

    /** Quantized block-local fluid height; untagged legacy fluid voxels retain full-height behavior. */
    public float fluidHeightAt(int wx, int wy, int wz) {
        int q = (blockId(wx, wy, wz) >>> 12) & 15;
        return q == 0 ? 1f : q / 15f;
    }

    public boolean setKind(int wx, int wy, int wz, int blockId, int kind) {
        if (!contains(wx, wy, wz)) return false;
        int x = wx - originX, y = wy - originY, z = wz - originZ;
        int c = cell(x >> 3, y >> 3, z >> 3);
        int slot = brickIndex[c] - 1;
        int l = local(x, y, z);
        if (slot < 0) {
            if (kind == AIR) return true;
            slot = allocSlot();
            if (slot < 0) { dropped++; return false; }
            brickIndex[c] = slot + 1;
            markBrickIndexDirty(c);
            brickIndexVersion++;
        }
        int S = SrLayout.OCC_UINTS_PER_SLOT;
        int ow = slot * S + (l >> 5), tw = ow + 16, pw = ow + 32, bit = 1 << (l & 31);
        int newO = kind == OPAQUE ? (occupancy[ow] | bit) : (occupancy[ow] & ~bit);
        int newT = kind == TRANSLUCENT ? (occupancy[tw] | bit) : (occupancy[tw] & ~bit);
        int newP = kind == PARTIAL ? (occupancy[pw] | bit) : (occupancy[pw] & ~bit);
        short newId = (short) (kind == AIR ? 0 : blockId);
        boolean occupancyChanged = newO != occupancy[ow] || newT != occupancy[tw] || newP != occupancy[pw];
        boolean blockIdChanged = blockIds[slot * BRICK_VOXELS + l] != newId;
        if (!occupancyChanged && !blockIdChanged) return true;
        occupancy[ow] = newO; occupancy[tw] = newT; occupancy[pw] = newP;
        blockIds[slot * BRICK_VOXELS + l] = newId;
        if (occupancyChanged) { occupancyVersion++; markOccupancyDirty(slot); }
        if (blockIdChanged) { blockIdVersion++; markBlockIdsDirty(slot); }
        version++;
        if (kind == AIR && isBrickEmpty(slot)) { freeSlot(slot); brickIndex[c] = 0; markBrickIndexDirty(c); brickIndexVersion++; }
        return true;
    }

    public int kindAt(int wx, int wy, int wz) {
        if (!contains(wx, wy, wz)) return AIR;
        int x = wx - originX, y = wy - originY, z = wz - originZ;
        int slot = brickIndex[cell(x >> 3, y >> 3, z >> 3)] - 1;
        if (slot < 0) return AIR;
        int l = local(x, y, z), bit = 1 << (l & 31);
        int S = SrLayout.OCC_UINTS_PER_SLOT;
        if ((occupancy[slot * S + (l >> 5)] & bit) != 0) return OPAQUE;
        if ((occupancy[slot * S + 16 + (l >> 5)] & bit) != 0) return TRANSLUCENT;
        if ((occupancy[slot * S + 32 + (l >> 5)] & bit) != 0) return PARTIAL;
        return AIR;
    }

    public boolean isSolid(int wx, int wy, int wz) { return kindAt(wx, wy, wz) == OPAQUE; }

    /** Version counter that also changes when shapes are registered (upload trigger). */
    public long dataVersion() { return version + shapes.version(); }

    public int blockId(int wx, int wy, int wz) {
        if (!contains(wx, wy, wz)) return 0;
        int x = wx - originX, y = wy - originY, z = wz - originZ;
        int slot = brickIndex[cell(x >> 3, y >> 3, z >> 3)] - 1;
        return slot < 0 ? 0 : blockIds[slot * BRICK_VOXELS + local(x, y, z)] & 0xFFFF;
    }

    public boolean isBrickEmptyAt(int wx, int wy, int wz) {
        int x = wx - originX, y = wy - originY, z = wz - originZ;
        return brickIndex[cell(x >> 3, y >> 3, z >> 3)] == 0;
    }

    public void clear() {
        Arrays.fill(brickIndex, 0); Arrays.fill(occupancy, 0, Math.max(slotCount, 1) * SrLayout.OCC_UINTS_PER_SLOT, 0);
        Arrays.fill(blockIds, 0, Math.max(slotCount, 1) * BRICK_VOXELS, (short) 0);
        markAllBrickIndexDirty(); markAllVoxelSlotsDirty(slotCount);
        slotCount = 0; freeCount = 0; version++; brickIndexVersion++; occupancyVersion++; blockIdVersion++;
    }

    public int usedBricks() { return slotCount - freeCount; }

    public int[] brickIndexData() { return brickIndex; }
    public int[] occupancyData() { return occupancy; }
    public short[] blockIdData() { return blockIds; }
    public int slotsInUse() { return slotCount; }

    private boolean isBrickEmpty(int slot) {
        for (int i = 0; i < SrLayout.OCC_UINTS_PER_SLOT; i++) if (occupancy[slot * SrLayout.OCC_UINTS_PER_SLOT + i] != 0) return false;
        return true;
    }

    private int allocSlot() {
        if (freeCount > 0) {
            int s = freeSlots[--freeCount];
            Arrays.fill(occupancy, s * SrLayout.OCC_UINTS_PER_SLOT, (s + 1) * SrLayout.OCC_UINTS_PER_SLOT, 0);
            Arrays.fill(blockIds, s * BRICK_VOXELS, (s + 1) * BRICK_VOXELS, (short) 0);
            // Reused slots may still contain stale IDs in the GPU buffer, even when the new ID is zero.
            blockIdVersion++; markBlockIdsDirty(s); markOccupancyDirty(s);
            return s;
        }
        if (slotCount >= maxSlots) return -1;
        int s = slotCount++;
        Arrays.fill(blockIds, s * BRICK_VOXELS, (s + 1) * BRICK_VOXELS, (short) 0);
        Arrays.fill(occupancy, s * SrLayout.OCC_UINTS_PER_SLOT, (s + 1) * SrLayout.OCC_UINTS_PER_SLOT, 0);
        return s;
    }

    private void freeSlot(int slot) {
        if (freeCount == freeSlots.length) freeSlots = Arrays.copyOf(freeSlots, freeCount * 2);
        freeSlots[freeCount++] = slot;
    }
}
