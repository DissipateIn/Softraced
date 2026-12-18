package dev.softraced.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Immutable, Minecraft-object-free snapshot of one 8x8xH voxel column plus the one-block
 * west/north halo needed by multi-block model spill checks. Capture and BlockData description
 * happen on the client thread; this value object is safe to consume on a CPU worker.
 */
public final class ColumnSnapshot implements WorldView {
    private static final int HALO_WIDTH = 9;
    private static final BlockData AIR_DATA = BlockData.airBlock();
    private final int blockX, blockZ, originY, minY, maxYExclusive;
    private final int startX, startZ, width;
    private final int captureOriginY;
    private final long generation;
    private final Object[] tokens;
    private final BlockData[] states;
    private final int[] stateIds;
    private final float[] fluidHeights;

    private static final StateToken AIR_TOKEN = new StateToken(-1);

    private static final class StateToken {
        final int id;
        StateToken(int id) { this.id = id; }
    }

    private ColumnSnapshot(int blockX, int blockZ, int originY, int minY, int maxYExclusive,
                           long generation, Object[] tokens, BlockData[] states, int[] stateIds, float[] fluidHeights,
                           int startX, int startZ, int width) {
        this.blockX = blockX;
        this.blockZ = blockZ;
        this.originY = originY;
        this.startX = startX;
        this.startZ = startZ;
        this.width = width;
        this.captureOriginY = Math.max(minY, originY - 1);
        this.minY = minY;
        this.maxYExclusive = maxYExclusive;
        this.generation = generation;
        this.tokens = tokens;
        this.states = states;
        this.stateIds = stateIds;
        this.fluidHeights = fluidHeights;
    }

    public static ColumnSnapshot capture(WorldView world, int blockX, int blockZ, int originY,
                                          int top, IdentityHashMap<Object, BlockData> descriptionCache,
                                          long generation) {
        return capture(world, blockX, blockZ, originY, top, descriptionCache, generation, true);
    }

    /** Omits the one-block west/north halo when no multi-block model spill checks are needed. */
    public static ColumnSnapshot capture(WorldView world, int blockX, int blockZ, int originY,
                                          int top, IdentityHashMap<Object, BlockData> descriptionCache,
                                          long generation, boolean includeHalo) {
        int minY = world.minY();
        int maxY = world.maxYExclusive();
        int y0 = Math.max(minY, originY - 1);
        int height = Math.max(0, top - y0);
        int width = includeHalo ? HALO_WIDTH : 8;
        int startX = blockX - (includeHalo ? 1 : 0);
        int startZ = blockZ - (includeHalo ? 1 : 0);
        int[] ids = new int[width * width * height];
        float[] heights = new float[ids.length];
        IdentityHashMap<Object, Integer> localIds = new IdentityHashMap<>();
        List<BlockData> descriptions = new ArrayList<>();
        int index = 0;
        for (int y = y0; y < top; y++) {
            for (int z = startZ; z < startZ + width; z++) {
                for (int x = startX; x < startX + width; x++) {
                    Object state = world.stateAt(x, y, z);
                    Integer id = localIds.get(state);
                    if (id == null) {
                        id = descriptions.size();
                        localIds.put(state, id);
                        BlockData data = descriptionCache.get(state);
                        if (data == null) {
                            data = copy(world.describe(state));
                            descriptionCache.put(state, data);
                        }
                        descriptions.add(data);
                    }
                    ids[index] = id;
                    BlockData captured = descriptions.get(id);
                    String stateKey = captured == null ? null : captured.stateKey();
                    boolean embeddedFluid = stateKey != null
                            && (stateKey.contains("waterlogged=true") || stateKey.contains("fluidlogged=true"));
                    heights[index] = captured != null && captured.fluid() && !embeddedFluid
                            ? Math.max(0f, Math.min(1f, world.fluidHeight(state, captured, x, y, z))) : 0f;
                    index++;
                }
            }
        }
        Object[] tokens = new Object[descriptions.size()];
        for (int i = 0; i < tokens.length; i++) tokens[i] = new StateToken(i);
        return new ColumnSnapshot(blockX, blockZ, originY, minY, maxY, generation,
                tokens, descriptions.toArray(new BlockData[0]), ids, heights, startX, startZ, width);
    }

    private static BlockData copy(BlockData d) {
        if (d == null) return BlockData.airBlock();
        List<double[]> boxes = null;
        if (d.boxes() != null) {
            boxes = new ArrayList<>(d.boxes().size());
            for (double[] box : d.boxes()) boxes.add(box == null ? null : box.clone());
        }
        int[] faces = d.faceColors() == null ? null : d.faceColors().clone();
        float[] material = d.material() == null ? null : d.material().clone();
        return new BlockData(d.key(), d.stateKey(), d.emission(), d.air(), d.opaqueCube(),
                d.fluid(), d.mapColor(), boxes, faces, material);
    }

    @Override public int minY() { return minY; }
    @Override public int maxYExclusive() { return maxYExclusive; }

    @Override public Object stateAt(int x, int y, int z) {
        int y0 = captureOriginY;
        int ix = x - startX, iz = z - startZ, iy = y - y0;
        if (ix < 0 || ix >= width || iz < 0 || iz >= width || iy < 0
                || iy >= stateIds.length / (width * width)) return AIR_TOKEN;
        return tokens[stateIds[(iy * width + iz) * width + ix]];
    }

    @Override public BlockData describe(Object state) {
        if (!(state instanceof StateToken token) || token.id < 0 || token.id >= states.length)
            return AIR_DATA;
        return states[token.id];
    }

    @Override public float fluidHeightAt(int x, int y, int z) {
        int ix = x - startX, iz = z - startZ, iy = y - captureOriginY;
        if (ix < 0 || ix >= width || iz < 0 || iz >= width || iy < 0
                || iy >= fluidHeights.length / (width * width)) return 0f;
        return fluidHeights[(iy * width + iz) * width + ix];
    }

    public int blockX() { return blockX; }
    public int blockZ() { return blockZ; }
    public int originY() { return originY; }
    public long generation() { return generation; }
    public int uniqueStateCount() { return states.length; }
    public int capturedCellCount() { return stateIds.length; }
}
