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
    private static final QueueTiming QUEUE_TIMING = new QueueTiming();
    private static final PipelineTiming PIPELINE_TIMING = new PipelineTiming();

    /** CPU latency from oldest snapshot capture in a completed batch to render-thread upload submission. */
    private static final class PipelineTiming {
        private static final int WINDOW = 120;
        private final long[] samples = new long[WINDOW];
        private int size;
        synchronized void record(long nanos) {
            samples[size++] = Math.max(0L, nanos);
            if (size < WINDOW) return;
            long[] sorted = java.util.Arrays.copyOf(samples, size);
            java.util.Arrays.sort(sorted);
            long sum = 0L;
            for (long sample : sorted) sum += sample;
            SoftracedNeoForge.LOGGER.info("Snapshot capture-to-render-upload latency over {} uploads: p50={} ms, p95={} ms, p99={} ms, avg={} ms", WINDOW, sorted[59] / 1_000_000L, sorted[113] / 1_000_000L, sorted[118] / 1_000_000L, sum / WINDOW / 1_000_000L);
            size = 0;
        }
    }


    /** Measures publication-to-upload queue delay, not GPU execution time. */
    private static final class QueueTiming {
        private static final int WINDOW = 120;
        private final long[] samples = new long[WINDOW];
        private int size;
        synchronized void record(long nanos) {
            samples[size++] = Math.max(0L, nanos);
            if (size < WINDOW) return;
            long[] sorted = java.util.Arrays.copyOf(samples, size);
            java.util.Arrays.sort(sorted);
            long sum = 0L;
            for (long sample : sorted) sum += sample;
            SoftracedNeoForge.LOGGER.info("Worker publish-to-render upload queue delay over {} uploads: p50={} us, p95={} us, p99={} us, avg={} us", WINDOW, sorted[59] / 1000L, sorted[113] / 1000L, sorted[118] / 1000L, sum / WINDOW / 1000L);
            size = 0;
        }
    }


    /** Packed buffers by SSBO index; null entries are unchanged. */
    static final class Packed { final ByteBuffer[] data = new ByteBuffer[9];
        final java.util.List<GpuPacker.BufferUpdate> updates = new java.util.ArrayList<>();
        int epoch; long publishedNanos; long snapshotStartedNanos; }

    private Object lastHolder;
    private final int[] ids = new int[9];                          // GL ids by SSBO index (3..8 used)
    private final AtomicReference<Packed> pending = new AtomicReference<>();
    private volatile boolean ready, disabled, everUploaded;
    private volatile int epoch;
    // worker-side state (guarded by the engine lock)
    private int seenEpoch = -1, ticksSinceFull = 1000, frame;
    private final long[] uploadedVersions = new long[6]; // faces, shapes, brick index, occupancy, block IDs, palette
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
            if (seenEpoch != epoch) { seenEpoch = epoch; java.util.Arrays.fill(uploadedVersions, -1L); ticksSinceFull = 1000; sentFull = false; }
            ticksSinceFull++;
            Packed p = null;
            boolean dirty = palette.faceVersion() != uploadedVersions[0]
                    || grid.shapes.version() != uploadedVersions[1]
                    || grid.brickIndexVersion() != uploadedVersions[2]
                    || grid.occupancyVersion() != uploadedVersions[3]
                    || grid.blockIdVersion() != uploadedVersions[4]
                    || palette.paletteVersion() != uploadedVersions[5];
            if (dirty && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
                p = new Packed();
                if (palette.faceVersion() != uploadedVersions[0]) { p.data[SrLayout.BUF_FACES] = GpuPacker.faces(palette); uploadedVersions[0] = palette.faceVersion(); }
                if (grid.shapes.version() != uploadedVersions[1]) { p.data[SrLayout.BUF_SHAPES] = GpuPacker.shapes(grid.shapes); uploadedVersions[1] = grid.shapes.version(); }
                if (grid.brickIndexVersion() != uploadedVersions[2]) {
        int[] range = grid.consumeBrickIndexDirtyRange();
        int count = range[1] - range[0];
        if (uploadedVersions[2] < 0L || count <= 0 || (long) count * Integer.BYTES >= SrLayout.SIZE_BRICK_INDEX / 2L) {
            p.data[SrLayout.BUF_BRICK_INDEX] = GpuPacker.brickIndex(grid);
        } else {
            p.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_BRICK_INDEX,
                    (long) range[0] * Integer.BYTES, GpuPacker.brickIndexRange(grid, range[0], count)));
        }
        uploadedVersions[2] = grid.brickIndexVersion();
    }
    if (grid.occupancyVersion() != uploadedVersions[3]) {
        int[] range = grid.consumeOccupancyDirtyRange();
        int count = range[1] - range[0];
        long bytes = (long) count * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES;
        if (uploadedVersions[3] < 0L || count <= 0 || bytes >= SrLayout.SIZE_OCCUPANCY / 2L) {
            p.data[SrLayout.BUF_OCCUPANCY] = GpuPacker.occupancy(grid);
        } else {
            p.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_OCCUPANCY,
                    (long) range[0] * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES,
                    GpuPacker.occupancyRange(grid, range[0], count)));
        }
        uploadedVersions[3] = grid.occupancyVersion();
    }
    if (grid.blockIdVersion() != uploadedVersions[4]) {
        int[] range = grid.consumeBlockIdDirtyRange();
        int count = range[1] - range[0];
        long bytes = (long) count * VoxelGrid.BRICK_VOXELS * Short.BYTES;
        if (uploadedVersions[4] < 0L || count <= 0 || bytes >= SrLayout.SIZE_BLOCK_IDS / 2L) {
            p.data[SrLayout.BUF_BLOCK_IDS] = GpuPacker.blockIds(grid);
        } else {
            p.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_BLOCK_IDS,
                    (long) range[0] * VoxelGrid.BRICK_VOXELS * Short.BYTES,
                    GpuPacker.blockIdsRange(grid, range[0], count)));
        }
        uploadedVersions[4] = grid.blockIdVersion();
    }
if (palette.paletteVersion() != uploadedVersions[5]) { p.data[SrLayout.BUF_PALETTE] = GpuPacker.palette(palette); uploadedVersions[5] = palette.paletteVersion(); }
                originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
                ticksSinceFull = 0; sentFull = true;
            }
            if (sentFull) {
                originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
                if (p == null) p = new Packed();
                scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
                p.data[SrLayout.BUF_SCENE] = GpuPacker.scene(scene);
            }
            if (p != null) {

                p.epoch = packingEpoch;

                p.snapshotStartedNanos = engine.consumeProcessedSnapshotBatchStartedNanos();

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
        if (p == null || p.epoch != epoch) return;
        pending.updateAndGet(old -> {
            if (p.epoch != epoch) return old;
            if (old == null || old.epoch != p.epoch) { p.publishedNanos = System.nanoTime(); return p; }
            p.publishedNanos = old.publishedNanos == 0L ? System.nanoTime() : old.publishedNanos;
            if (old.snapshotStartedNanos != 0L) p.snapshotStartedNanos = p.snapshotStartedNanos == 0L ? old.snapshotStartedNanos : Math.min(p.snapshotStartedNanos, old.snapshotStartedNanos);
            for (int i = 0; i < p.data.length; i++)
                if (p.data[i] == null) p.data[i] = old.data[i];
            java.util.List<GpuPacker.BufferUpdate> merged = new java.util.ArrayList<>();
            for (GpuPacker.BufferUpdate update : old.updates)
                if (p.data[update.bufferIndex()] == null) merged.add(update);
            merged.addAll(p.updates);
            p.updates.clear();
            p.updates.addAll(merged);
            return p;
        });
    }

    /** Render thread: uploads whatever the worker published. */
    void uploadPending() {
        Packed p = pending.getAndSet(null);
        if (p != null && p.epoch == epoch && ready && !disabled) upload(p);
    }

    private void upload(Packed p) {
        if (p.snapshotStartedNanos != 0L) PIPELINE_TIMING.record(System.nanoTime() - p.snapshotStartedNanos);
        if (p.publishedNanos != 0L) QUEUE_TIMING.record(System.nanoTime() - p.publishedNanos);
        try {
            for (int i = 0; i < p.data.length; i++) {
                if (p.data[i] != null) IrisBridge.write(ids[i], p.data[i]);
                for (GpuPacker.BufferUpdate update : p.updates) if (update.bufferIndex() == i)
                    IrisBridge.writeRange(ids[i], update.offset(), update.data());
            }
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
