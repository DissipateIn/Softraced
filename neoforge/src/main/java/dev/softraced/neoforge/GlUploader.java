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
    static final class Packed { final ByteBuffer[] data = new ByteBuffer[9]; }

    private Object lastHolder;
    private final int[] ids = new int[9];                          // GL ids by SSBO index (3..8 used)
    private final AtomicReference<Packed> pending = new AtomicReference<>();
    private volatile boolean ready, disabled, everUploaded;
    private volatile int epoch;
    // worker-side state (guarded by the engine lock)
    private int seenEpoch = -1, ticksSinceFull = 1000, frame;
    private long uploadedVersion = -1;
    private boolean sentFull;
    private int originX, originY, originZ;

    boolean isLive() { return everUploaded && !disabled; }
    /** Forces a full re-upload (call with the engine lock held or from the render thread in single-thread mode). */
    void invalidate() { pending.set(null); everUploaded = false; epoch++; }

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
        Packed p = prepare(engine);
        if (p != null) upload(p);
    }

    /** CPU only: builds the buffers that changed. May run on the worker thread (engine lock held). */
    Packed prepare(SrEngine engine) {
        if (!ready || disabled) return null;
        try {
            VoxelGrid grid = engine.grid; BlockPalette palette = engine.palette; SceneState scene = engine.scene;
            if (seenEpoch != epoch) { seenEpoch = epoch; uploadedVersion = -1; ticksSinceFull = 1000; sentFull = false; }
            ticksSinceFull++;
            Packed p = null;
            if (grid.dataVersion() != uploadedVersion && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
                p = new Packed();
                p.data[SrLayout.BUF_FACES] = GpuPacker.faces(palette);
                p.data[SrLayout.BUF_SHAPES] = GpuPacker.shapes(grid.shapes);
                p.data[SrLayout.BUF_BRICK_INDEX] = GpuPacker.brickIndex(grid);
                p.data[SrLayout.BUF_OCCUPANCY] = GpuPacker.occupancy(grid);
                p.data[SrLayout.BUF_BLOCK_IDS] = GpuPacker.blockIds(grid);
                p.data[SrLayout.BUF_PALETTE] = GpuPacker.palette(palette);
                originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
                uploadedVersion = grid.dataVersion(); ticksSinceFull = 0; sentFull = true;
            }
            if (sentFull) {
                if (p == null) p = new Packed();
                scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
                p.data[SrLayout.BUF_SCENE] = GpuPacker.scene(scene);
            }
            return p;
        } catch (Throwable t) {
            SoftracedNeoForge.LOGGER.error("Softraced packing failed - disabled until the pack is reloaded", t);
            disabled = true;
            return null;
        }
    }

    /** Worker thread: hands a packed set to the render thread (merging with one it has not picked up yet). */
    void publish(Packed p) {
        if (p == null) return;
        pending.updateAndGet(old -> {
            if (old == null) return p;
            for (int i = 0; i < p.data.length; i++) if (p.data[i] == null) p.data[i] = old.data[i];
            return p;
        });
    }

    /** Render thread: uploads whatever the worker published. */
    void uploadPending() {
        Packed p = pending.getAndSet(null);
        if (p != null && ready && !disabled) upload(p);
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
