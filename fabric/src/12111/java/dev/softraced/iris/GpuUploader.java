package dev.softraced.iris;

import dev.softraced.core.*;
import dev.softraced.client.SoftracedClient;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

public final class GpuUploader {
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
            SoftracedClient.LOG.info("Snapshot capture-to-render-upload latency over {} uploads: p50={} ms, p95={} ms, p99={} ms, avg={} ms", WINDOW, sorted[59] / 1_000_000L, sorted[113] / 1_000_000L, sorted[118] / 1_000_000L, sum / WINDOW / 1_000_000L);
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
            SoftracedClient.LOG.info("Worker publish-to-render upload queue delay over {} uploads: p50={} us, p95={} us, p99={} us, avg={} us", WINDOW, sorted[59] / 1000L, sorted[113] / 1000L, sorted[118] / 1000L, sum / WINDOW / 1000L);
            size = 0;
        }
    }

    public static final class Packed { final ByteBuffer[] data = new ByteBuffer[9];
        final java.util.List<GpuPacker.BufferUpdate> updates = new java.util.ArrayList<>();
        int epoch; long publishedNanos; long snapshotStartedNanos; }

    private static final TimingWindow PACK_TIMING = new TimingWindow("CPU buffer packing");
    private static final TimingWindow UPLOAD_TIMING = new TimingWindow("GPU buffer upload submission");

    /** Fixed-size rolling sample window; reports CPU-side durations only, never GPU execution time. */
    private static final class TimingWindow {
        private static final int WINDOW = 120;
        private final String label;
        private final long[] samples = new long[WINDOW];
        private int size;
        private long totalBytes;
        private long totalBuffers;

        TimingWindow(String label) { this.label = label; }

        synchronized void record(long nanos, long bytes, int buffers, org.slf4j.Logger logger) {
            samples[size++] = Math.max(0L, nanos);
            totalBytes += bytes;
            totalBuffers += buffers;
            if (size < WINDOW) return;
            long[] sorted = java.util.Arrays.copyOf(samples, size);
            java.util.Arrays.sort(sorted);
            logger.info("{} over {} samples: p50={} us, p95={} us, p99={} us, avg={} us, avgBytes={}, avgBuffers={}",
                    label, WINDOW, sorted[59] / 1000L, sorted[113] / 1000L, sorted[118] / 1000L,
                    (java.util.Arrays.stream(sorted).sum() / WINDOW) / 1000L,
                    totalBytes / WINDOW, totalBuffers / WINDOW);
            size = 0;
            totalBytes = 0L;
            totalBuffers = 0L;
        }
    }


    private Object lastHolder;
    private final AtomicReference<Packed> pending = new AtomicReference<>();
    private volatile boolean ready, disabled, everUploaded;
    private volatile int epoch;
    private int seenEpoch = -1, ticksSinceFull = 1000, frame;
    private final long[] uploadedVersions = new long[6]; // faces, shapes, brick index, occupancy, block IDs, palette
    private boolean sentFull;
    private int originX, originY, originZ;

    public boolean isLive() { return everUploaded && !disabled; }
    public void invalidate() { pending.set(null); everUploaded = false; ready = false; disabled = false; lastHolder = null; epoch++; }

    public boolean syncHolder() {
        Object holder = IrisBridge.holder();
        if (holder == null) { lastHolder = null; ready = false; everUploaded = false; return false; }
        if (holder != lastHolder) {
            lastHolder = holder;
            disabled = false;
            everUploaded = false;
            pending.set(null);
            epoch++;
            ready = sizesMatch(holder);
        }
        return ready && !disabled;
    }

    public void tick(SrEngine engine) {
        if (!syncHolder()) return;
        uploadPending();
    }

    public Packed prepare(SrEngine engine) {
        if (!ready || disabled) return null;
        final int packingEpoch = epoch;
        long startedNanos = System.nanoTime();
        long packedBytes = 0L;
        int packedBuffers = 0;
        VoxelGrid grid = engine.grid;
        BlockPalette palette = engine.palette;
        SceneState scene = engine.scene;
        if (seenEpoch != epoch) { seenEpoch = epoch; java.util.Arrays.fill(uploadedVersions, -1L); ticksSinceFull = 1000; sentFull = false; }
        ticksSinceFull++;
        Packed packed = null;
        boolean dirty = palette.faceVersion() != uploadedVersions[0]
                || grid.shapes.version() != uploadedVersions[1]
                || grid.brickIndexVersion() != uploadedVersions[2]
                || grid.occupancyVersion() != uploadedVersions[3]
                || grid.blockIdVersion() != uploadedVersions[4]
                || palette.paletteVersion() != uploadedVersions[5];
        if (dirty && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
            packed = new Packed();
            if (palette.faceVersion() != uploadedVersions[0]) { packed.data[SrLayout.BUF_FACES] = GpuPacker.faces(palette); uploadedVersions[0] = palette.faceVersion(); }
            if (grid.shapes.version() != uploadedVersions[1]) { packed.data[SrLayout.BUF_SHAPES] = GpuPacker.shapes(grid.shapes); uploadedVersions[1] = grid.shapes.version(); }
            if (grid.brickIndexVersion() != uploadedVersions[2]) {
        int[] range = grid.consumeBrickIndexDirtyRange();
        int count = range[1] - range[0];
        if (uploadedVersions[2] < 0L || count <= 0 || (long) count * Integer.BYTES >= SrLayout.SIZE_BRICK_INDEX / 2L) {
            packed.data[SrLayout.BUF_BRICK_INDEX] = GpuPacker.brickIndex(grid);
        } else {
            packed.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_BRICK_INDEX,
                    (long) range[0] * Integer.BYTES, GpuPacker.brickIndexRange(grid, range[0], count)));
        }
        uploadedVersions[2] = grid.brickIndexVersion();
    }
    if (grid.occupancyVersion() != uploadedVersions[3]) {
        int[] range = grid.consumeOccupancyDirtyRange();
        int count = range[1] - range[0];
        long bytes = (long) count * SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES;
        if (uploadedVersions[3] < 0L || count <= 0 || bytes >= SrLayout.SIZE_OCCUPANCY / 2L) {
            packed.data[SrLayout.BUF_OCCUPANCY] = GpuPacker.occupancy(grid);
        } else {
            packed.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_OCCUPANCY,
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
            packed.data[SrLayout.BUF_BLOCK_IDS] = GpuPacker.blockIds(grid);
        } else {
            packed.updates.add(new GpuPacker.BufferUpdate(SrLayout.BUF_BLOCK_IDS,
                    (long) range[0] * VoxelGrid.BRICK_VOXELS * Short.BYTES,
                    GpuPacker.blockIdsRange(grid, range[0], count)));
        }
        uploadedVersions[4] = grid.blockIdVersion();
    }
if (palette.paletteVersion() != uploadedVersions[5]) { packed.data[SrLayout.BUF_PALETTE] = GpuPacker.palette(palette); uploadedVersions[5] = palette.paletteVersion(); }
            originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
            ticksSinceFull = 0; sentFull = true;
        }
        if (sentFull) {
            originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
            if (packed == null) packed = new Packed();
            scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
            packed.data[SrLayout.BUF_SCENE] = GpuPacker.scene(scene);
        }
        if (packed != null) for (ByteBuffer buffer : packed.data) if (buffer != null) {
            packedBuffers++;
            packedBytes += buffer.remaining();
        }
        if (packed != null) for (GpuPacker.BufferUpdate update : packed.updates) {
            packedBuffers++;
            packedBytes += update.data().remaining();
        }
        PACK_TIMING.record(System.nanoTime() - startedNanos, packedBytes, packedBuffers, SoftracedClient.LOG);
        if (packed != null) {

            packed.epoch = packingEpoch;

            packed.snapshotStartedNanos = engine.consumeProcessedSnapshotBatchStartedNanos();

        }
        return packed;
    }

    public void publish(Packed packed) {
        if (packed == null || packed.epoch != epoch) return;
        pending.updateAndGet(old -> {
            if (packed.epoch != epoch) return old;
            if (old == null || old.epoch != packed.epoch) { packed.publishedNanos = System.nanoTime(); return packed; }
            packed.publishedNanos = old.publishedNanos == 0L ? System.nanoTime() : old.publishedNanos;
            if (old.snapshotStartedNanos != 0L) packed.snapshotStartedNanos = packed.snapshotStartedNanos == 0L ? old.snapshotStartedNanos : Math.min(packed.snapshotStartedNanos, old.snapshotStartedNanos);
            for (int i = 0; i < packed.data.length; i++)
                if (packed.data[i] == null) packed.data[i] = old.data[i];
            java.util.List<GpuPacker.BufferUpdate> merged = new java.util.ArrayList<>();
            for (GpuPacker.BufferUpdate update : old.updates)
                if (packed.data[update.bufferIndex()] == null) merged.add(update);
            merged.addAll(packed.updates);
            packed.updates.clear();
            packed.updates.addAll(merged);
            return packed;
        });
    }

    public void uploadPending() {
        Packed packed = pending.getAndSet(null);
        if (packed != null && packed.epoch == epoch && ready && !disabled) upload(packed);
    }

    private void upload(Packed packed) {
        if (packed.snapshotStartedNanos != 0L) PIPELINE_TIMING.record(System.nanoTime() - packed.snapshotStartedNanos);
        if (packed == null) return;
        if (packed.publishedNanos != 0L) QUEUE_TIMING.record(System.nanoTime() - packed.publishedNanos);
        long startedNanos = System.nanoTime();
        long bytes = 0L;
        int buffers = 0;
        try {
            for (int i = 0; i < packed.data.length; i++) {
                if (packed.data[i] != null) {
                    bytes += packed.data[i].remaining();
                    buffers++;
                    IrisBridge.write(lastHolder, i, packed.data[i]);
                }
                for (GpuPacker.BufferUpdate update : packed.updates) if (update.bufferIndex() == i) {
                    bytes += update.data().remaining();
                    buffers++;
                    IrisBridge.writeRange(lastHolder, i, update.offset(), update.data());
                }
            }
            everUploaded = true;
        } catch (Throwable t) {
            if (!disabled) SoftracedClient.LOG.error("Softraced upload failed", t); disabled = true;
        } finally {
            UPLOAD_TIMING.record(System.nanoTime() - startedNanos, bytes, buffers, SoftracedClient.LOG);
        }
    }

    private boolean sizesMatch(Object holder) {
        ShaderIntegrationContract.Assessment contract = ShaderIntegrationContract.parse(
                PackFiles.read("shaders/softraced_integration.json").orElse(null));
        if (!contract.compatible()) { SoftracedClient.LOG.warn("Softraced shader contract rejected: {}", contract.reason()); return false; }
        if (contract.legacy()) { SoftracedClient.LOG.info("Legacy shader pack: optional capabilities are unknown; using legacy ABI gates."); }
        contract.missingOptionalCapabilities().forEach((name, fallback) -> SoftracedClient.LOG.info(
                "Shader pack does not declare optional capability '{}'; fallback: {}", name, fallback));
        int[] indices = {SrLayout.BUF_FACES, SrLayout.BUF_SHAPES, SrLayout.BUF_BRICK_INDEX,
            SrLayout.BUF_OCCUPANCY, SrLayout.BUF_BLOCK_IDS, SrLayout.BUF_SCENE, SrLayout.BUF_PALETTE};
        long[] wanted = {SrLayout.SIZE_FACES, SrLayout.SIZE_SHAPES, SrLayout.SIZE_BRICK_INDEX,
            SrLayout.SIZE_OCCUPANCY, SrLayout.SIZE_BLOCK_IDS, SrLayout.SIZE_SCENE, SrLayout.SIZE_PALETTE};
        for (int i = 0; i < indices.length; i++) {
            long got = IrisBridge.sizeOf(holder, indices[i]);
            if (got < 0) return false;
            if (got != wanted[i]) return false;
        }
        return true;
    }
}
