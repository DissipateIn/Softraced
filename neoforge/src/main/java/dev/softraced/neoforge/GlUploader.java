package dev.softraced.neoforge;

import dev.softraced.core.*;

import java.nio.ByteBuffer;

/** Keeps the pack's six SSBOs in sync with the CPU voxel grid. Call once per client tick on the render thread. */
final class GlUploader {

    private Object lastHolder;
    private final int[] ids = new int[9];                          // GL ids by SSBO index (3..8 used)
    private long uploadedVersion = -1;
    private int ticksSinceFull = 1000, frame;
    private boolean everUploaded, disabled;
    private int originX, originY, originZ;

    boolean isLive() { return everUploaded && !disabled; }
    void invalidate() { everUploaded = false; uploadedVersion = -1; }

    void tick(SrEngine engine) {
        VoxelGrid grid = engine.grid; BlockPalette palette = engine.palette; SceneState scene = engine.scene;
        Object h = IrisBridge.holder();
        if (h == null) { lastHolder = null; everUploaded = false; return; }
        if (h != lastHolder) {
            lastHolder = h; uploadedVersion = -1; everUploaded = false; disabled = false; ticksSinceFull = 1000;
            if (!resolveBuffers(h)) { disabled = true; return; }
        }
        if (disabled) return;
        try {
            ticksSinceFull++;
            if (grid.dataVersion() != uploadedVersion && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
                put(SrLayout.BUF_FACES, GpuPacker.faces(palette));
                put(SrLayout.BUF_SHAPES, GpuPacker.shapes(grid.shapes));
                put(SrLayout.BUF_BRICK_INDEX, GpuPacker.brickIndex(grid));
                put(SrLayout.BUF_OCCUPANCY, GpuPacker.occupancy(grid));
                put(SrLayout.BUF_BLOCK_IDS, GpuPacker.blockIds(grid));
                put(SrLayout.BUF_PALETTE, GpuPacker.palette(palette));
                originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
                uploadedVersion = grid.dataVersion(); ticksSinceFull = 0; everUploaded = true;
            }
            if (everUploaded) {
                scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
                put(SrLayout.BUF_SCENE, GpuPacker.scene(scene));
            }
        } catch (Throwable t) {
            SoftracedNeoForge.LOGGER.error("Softraced upload failed - disabled until the pack is reloaded", t);
            disabled = true;
        }
    }

    private void put(int index, ByteBuffer data) { IrisBridge.write(ids[index], data); }

    private boolean resolveBuffers(Object holder) {
        int[] idx = {SrLayout.BUF_FACES, SrLayout.BUF_SHAPES, SrLayout.BUF_BRICK_INDEX, SrLayout.BUF_OCCUPANCY, SrLayout.BUF_BLOCK_IDS, SrLayout.BUF_SCENE, SrLayout.BUF_PALETTE};
        long[] want = {SrLayout.SIZE_FACES, SrLayout.SIZE_SHAPES, SrLayout.SIZE_BRICK_INDEX, SrLayout.SIZE_OCCUPANCY, SrLayout.SIZE_BLOCK_IDS, SrLayout.SIZE_SCENE, SrLayout.SIZE_PALETTE};
        for (int i = 0; i < idx.length; i++) {
            int id = IrisBridge.bufferId(holder, idx[i]);
            if (id <= 0) { SoftracedNeoForge.LOGGER.info("Active shader pack does not declare SSBO {} - Softraced idle (not a Softraced pack).", idx[i]); return false; }
            long got = IrisBridge.bufferSize(id);
            if (got != want[i]) { SoftracedNeoForge.LOGGER.warn("SSBO {} is {} bytes in the pack, Softraced needs {} - version mismatch (is the pack's \"Wide Voxel Window\" option the same as wideWindow in config/softraced.json?), idle.", idx[i], got, want[i]); return false; }
            ids[idx[i]] = id;
        }
        SoftracedNeoForge.LOGGER.info("Softraced-enabled shader pack detected; uploading voxel data.");
        return true;
    }
}
