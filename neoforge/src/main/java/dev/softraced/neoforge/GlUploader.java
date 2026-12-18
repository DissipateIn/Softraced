package dev.softraced.neoforge;

import dev.softraced.core.*;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Keeps the pack's SSBOs in sync with the CPU voxel grid.
 * Single-thread mode: {@link #tick} does everything on the render thread.
 * Multi-thread mode: the worker calls {@link #prepare} (CPU packing only, engine lock held) and the render thread calls
 * {@link #syncHolder} + {@link #uploadPending} (the only parts that touch OpenGL).
 */
final class GlUploader {

    /** Packed buffers by SSBO index; null entries are unchanged. */
    static final class Packed { final ByteBuffer[] data = new ByteBuffer[9]; int epoch; }

    private Object lastHolder;
    private final int[] ids = new int[9];                          // GL ids by SSBO index (3..8 used)
    private final AtomicReference<Packed> pending = new AtomicReference<>();
    private volatile boolean ready, disabled, everUploaded;
    private volatile int epoch;
    // worker-side state (guarded by the engine lock)
    private int seenEpoch = -1, ticksSinceFull = 1000, frame;
    private long uploadedVoxelVersion = -1, uploadedBrickIndexVersion = -1;
    private long uploadedShapeVersion = -1, uploadedPaletteVersion = -1, uploadedFaceVersion = -1;
    private boolean sentFull;
    private int originX, originY, originZ;

    boolean isLive() { return everUploaded && !disabled; }
    /** Forces a full re-upload (call with the engine lock held or from the render thread in single-thread mode). */
    void invalidate() { pending.set(null); everUploaded = false; ready = false; disabled = false; lastHolder = null; epoch++; }

    /** Render thread: follows pipeline changes. Returns true when the pack's buffers are usable. */
    boolean syncHolder() {
        Object h = IrisBridge.holder();
        if (h == null) { lastHolder = null; ready = false; everUploaded = false; return false; }
        if (h != lastHolder) {
            lastHolder = h; disabled = false; everUploaded = false; pending.set(null); epoch++;
            ready = resolveBuffers(h);
            if (!ready) disabled = true;
        }
        return ready && !disabled;
    }

    /** Single-thread mode entry (render thread). */
    void tick(SrEngine engine) {
        if (!syncHolder()) return;
        uploadPending();
    }

    /** CPU only: builds the buffers that changed. May run on the worker thread (engine lock held). */
    Packed prepare(SrEngine engine) {
        if (!ready || disabled) return null;
        final int packingEpoch = epoch;
        try {
            VoxelGrid grid = engine.grid; BlockPalette palette = engine.palette; SceneState scene = engine.scene;
            if (seenEpoch != epoch) { seenEpoch = epoch; uploadedVoxelVersion = uploadedBrickIndexVersion = uploadedShapeVersion = uploadedPaletteVersion = uploadedFaceVersion = -1;
            ticksSinceFull = 1000; sentFull = false; }
            ticksSinceFull++;
            Packed p = null;
            boolean facesDirty = palette.faceVersion() != uploadedFaceVersion;
boolean shapesDirty = grid.shapes.version() != uploadedShapeVersion;
boolean bricksDirty = grid.brickIndexVersion() != uploadedBrickIndexVersion;
boolean voxelsDirty = grid.voxelVersion() != uploadedVoxelVersion;
boolean paletteDirty = palette.paletteVersion() != uploadedPaletteVersion;
boolean originChanged = grid.originX() != originX || grid.originY() != originY || grid.originZ() != originZ;
if ((facesDirty || shapesDirty || bricksDirty || voxelsDirty || paletteDirty || originChanged)
        && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
    p = new Packed();
    boolean allDirty = facesDirty && shapesDirty && bricksDirty && voxelsDirty && paletteDirty;
    if (allDirty) {
        ByteBuffer[] voxelBuffers = GpuPacker.packVoxelBuffers(grid, palette);
        p.data[SrLayout.BUF_FACES] = voxelBuffers[0];
        p.data[SrLayout.BUF_SHAPES] = voxelBuffers[1];
        p.data[SrLayout.BUF_BRICK_INDEX] = voxelBuffers[2];
        p.data[SrLayout.BUF_OCCUPANCY] = voxelBuffers[3];
        p.data[SrLayout.BUF_BLOCK_IDS] = voxelBuffers[4];
        p.data[SrLayout.BUF_PALETTE] = voxelBuffers[5];
    } else {
        if (facesDirty) p.data[SrLayout.BUF_FACES] = GpuPacker.faces(palette);
        if (shapesDirty) p.data[SrLayout.BUF_SHAPES] = GpuPacker.shapes(grid.shapes);
        if (bricksDirty) p.data[SrLayout.BUF_BRICK_INDEX] = GpuPacker.brickIndex(grid);
        if (voxelsDirty) {
            p.data[SrLayout.BUF_OCCUPANCY] = GpuPacker.occupancy(grid);
            p.data[SrLayout.BUF_BLOCK_IDS] = GpuPacker.blockIds(grid);
        }
        if (paletteDirty) p.data[SrLayout.BUF_PALETTE] = GpuPacker.palette(palette);
    }
    uploadedFaceVersion = palette.faceVersion();
    uploadedShapeVersion = grid.shapes.version();
    uploadedBrickIndexVersion = grid.brickIndexVersion();
    uploadedVoxelVersion = grid.voxelVersion();
    uploadedPaletteVersion = palette.paletteVersion();
    originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
    ticksSinceFull = 0; sentFull = true;
}
if (sentFull) {
                if (p == null) p = new Packed();
                scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
                p.data[SrLayout.BUF_SCENE] = GpuPacker.scene(scene);
            }
            if (p != null) p.epoch = packingEpoch;
            return p;
        } catch (Throwable t) {
            SoftracedNeoForge.LOGGER.error("Softraced packing failed - disabled until the pack is reloaded", t);
            disabled = true;
            return null;
        }
    }

    /** Worker thread: hands a packed set to the render thread (merging with one it has not picked up yet). */
    void publish(Packed p) {
        if (p == null || p.epoch != epoch) return;
        pending.updateAndGet(old -> {
            if (p.epoch != epoch) return old;
            if (old == null || old.epoch != p.epoch) return p;
            for (int i = 0; i < p.data.length; i++) if (p.data[i] == null) p.data[i] = old.data[i];
            return p;
        });
    }

    /** Render thread: uploads whatever the worker published. */
    void uploadPending() {
        Packed p = pending.getAndSet(null);
        if (p != null && p.epoch == epoch && ready && !disabled) upload(p);
    }

    private void upload(Packed p) {
        try {
            for (int i = 0; i < p.data.length; i++) if (p.data[i] != null) IrisBridge.write(ids[i], p.data[i]);
            everUploaded = true;
        } catch (Throwable t) {
            SoftracedNeoForge.LOGGER.error("Softraced upload failed - disabled until the pack is reloaded", t);
            disabled = true;
        }
    }

    private boolean resolveBuffers(Object holder) {
        ShaderIntegrationContract.Assessment contract = ShaderIntegrationContract.parse(
                PackFiles.read("shaders/softraced_integration.json").orElse(null));
        if (!contract.compatible()) { SoftracedNeoForge.LOGGER.warn("Softraced shader contract rejected: {}", contract.reason()); return false; }
        if (contract.legacy()) { SoftracedNeoForge.LOGGER.info("Legacy shader pack: optional capabilities are unknown; using legacy ABI gates."); }
        contract.missingOptionalCapabilities().forEach((name, fallback) -> SoftracedNeoForge.LOGGER.info(
                "Shader pack does not declare optional capability '{}'; fallback: {}", name, fallback));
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
