package dev.softraced.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic CPU-side comparison of full SSBO repacks/copies versus dirty-range repacks/copies.
 *
 * The destination buffers model already-allocated GPU storage, but the timed copy is a direct
 * ByteBuffer copy, not a graphics-driver call. Results therefore quantify packing, bytes and
 * host-side copy/submission overhead only; use an external GPU capture for actual GPU timings.
 */
public final class VoxelUploadBenchmark {
    private static final int[] CHANGE_PERCENT = {0, 1, 5, 10, 25, 50, 75, 100};
    private static final String[] PATTERNS = {"contiguous", "fragmented"};
    private static final int BUFFER_BRICKS = 0, BUFFER_OCCUPANCY = 1, BUFFER_IDS = 2;

    private VoxelUploadBenchmark() {}

    private record Update(int buffer, long offset, ByteBuffer data) {}
    private record DirtyRanges(int[][] bricks, int[][] occupancy, int[][] ids) {}
    private record Sample(long packNanos, long submitNanos, long bytes, int operations) {}
    private record Result(String pattern, int percent, int changedSlots, long fullBytes, long partialBytes,
                          int fullOperations, int partialOperations,
                          long fullPackP50, long partialPackP50,
                          long fullSubmitP50, long partialSubmitP50,
                          long fullTotalP50, long partialTotalP50,
                          long fullTotalP95, long partialTotalP95) {}

    private static final class BufferSet {
        final ByteBuffer[] buffers = {
                ByteBuffer.allocateDirect(SrLayout.SIZE_BRICK_INDEX),
                ByteBuffer.allocateDirect(SrLayout.SIZE_OCCUPANCY),
                ByteBuffer.allocateDirect(SrLayout.SIZE_BLOCK_IDS)
        };

        void write(int index, long offset, ByteBuffer source) {
            ByteBuffer dst = buffers[index].duplicate();
            ByteBuffer src = source.duplicate();
            if (offset < 0 || offset > dst.capacity() - src.remaining())
                throw new IllegalArgumentException("benchmark upload range exceeds destination buffer");
            dst.position((int) offset);
            dst.put(src);
        }

        boolean contentEquals(BufferSet other) {
            for (int b = 0; b < buffers.length; b++) {
                if (buffers[b].capacity() != other.buffers[b].capacity()) return false;
                for (int i = 0; i < buffers[b].capacity(); i++)
                    if (buffers[b].get(i) != other.buffers[b].get(i)) return false;
            }
            return true;
        }
    }

    public static void main(String[] args) throws IOException {
        int warmup = Math.max(1, Integer.getInteger("softraced.bench.warmup", 5));
        int iterations = Math.max(5, Integer.getInteger("softraced.bench.iterations", 15));
        List<Result> results = new ArrayList<>();
        System.out.println("Softraced voxel SSBO upload benchmark");
        System.out.println("Scope: brick-index, occupancy and block-ID SSBOs; direct-memory copy simulation, not GPU timings.");
        System.out.printf(Locale.ROOT, "Warm-up=%d, measured iterations=%d, slots=%d%n",
                warmup, iterations, SrLayout.MAX_SLOTS);

        for (String pattern : PATTERNS) for (int percent : CHANGE_PERCENT) {
            results.add(runScenario(percent, pattern, warmup, iterations));
        }

        StringBuilder csv = new StringBuilder("pattern,changed_percent,changed_slots,full_bytes,partial_bytes,bytes_saved_percent,full_ops,partial_ops,full_pack_p50_ms,partial_pack_p50_ms,full_submit_p50_ms,partial_submit_p50_ms,full_total_p50_ms,partial_total_p50_ms,full_total_p95_ms,partial_total_p95_ms,full_mib_s,partial_mib_s\n");
        System.out.println();
        System.out.println("| Pattern | Changed slots | Full bytes | Partial bytes | Saved | Full ops | Partial ops | Pack p50 full/partial (ms) | Copy p50 full/partial (ms) | Total p50 full/partial (ms) |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|");
        for (Result r : results) {
            double saved = r.fullBytes == 0 ? 0 : 100.0 * (r.fullBytes - r.partialBytes) / r.fullBytes;
            double fullMiB = r.fullSubmitP50 <= 0 ? 0 : r.fullBytes / (1024.0 * 1024.0) / (r.fullSubmitP50 / 1_000_000_000.0);
            double partialMiB = r.partialSubmitP50 <= 0 ? 0 : r.partialBytes / (1024.0 * 1024.0) / (r.partialSubmitP50 / 1_000_000_000.0);
            System.out.printf(Locale.ROOT, "| %s | %d%% (%d) | %,d | %,d | %.1f%% | %d | %d | %.3f / %.3f | %.3f / %.3f | %.3f / %.3f |%n",
                    r.pattern, r.percent, r.changedSlots, r.fullBytes, r.partialBytes, saved,
                    r.fullOperations, r.partialOperations,
                    ms(r.fullPackP50), ms(r.partialPackP50),
                    ms(r.fullSubmitP50), ms(r.partialSubmitP50),
                    ms(r.fullTotalP50), ms(r.partialTotalP50));
            csv.append(String.format(Locale.ROOT,
                    "%s,%d,%d,%d,%d,%.3f,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.3f,%.3f%n",
                    r.pattern, r.percent, r.changedSlots, r.fullBytes, r.partialBytes, saved,
                    r.fullOperations, r.partialOperations,
                    ms(r.fullPackP50), ms(r.partialPackP50),
                    ms(r.fullSubmitP50), ms(r.partialSubmitP50),
                    ms(r.fullTotalP50), ms(r.partialTotalP50),
                    ms(r.fullTotalP95), ms(r.partialTotalP95), fullMiB, partialMiB));
        }

        Path report = Path.of("build", "reports", "voxel-upload-benchmark.csv");
        Files.createDirectories(report.getParent());
        Files.writeString(report, csv);
        System.out.println();
        System.out.println("CSV report: " + report);
        System.out.println("NOTE: 'copy/submit' is a host-side direct-buffer copy simulation. It is not GL/Vulkan driver time or GPU execution time.");
    }

    private static Result runScenario(int percent, String pattern, int warmup, int iterations) {
        VoxelGrid grid = populatedGrid();
        BufferSet initial = new BufferSet();
        copyFullSnapshot(grid, initial);

        int changed = (SrLayout.MAX_SLOTS * percent + 99) / 100;
        // Mix brick removal (dirties the index plus pooled slot data) with an in-place
        // voxel edit (dirties occupancy and IDs without changing the brick index).
        int removedBricks = (changed + 1) / 2;
        for (int i = 0; i < changed; i++) {
            int slot;
            if (pattern.equals("fragmented")) {
                int clusterCount = (SrLayout.MAX_SLOTS + 7) / 8;
                int cluster = (int) (((long) (i / 8) * 37L) % clusterCount);
                slot = cluster * 8 + (i % 8);
                if (slot >= SrLayout.MAX_SLOTS) slot %= SrLayout.MAX_SLOTS;
            } else slot = i;
            int bx = slot % 32;
            int by = (slot / 32) % 16;
            int bz = slot / (32 * 16);
            boolean ok = i < removedBricks
                    ? grid.setKind(bx * 8, by * 8, bz * 8, 0, VoxelGrid.AIR)
                    : grid.setKind(bx * 8 + 1, by * 8, bz * 8,
                            2 + (slot % 100), VoxelGrid.TRANSLUCENT);
            if (!ok) throw new IllegalStateException("benchmark failed to update slot " + slot);
        }

        int[][] brickRanges = grid.consumeBrickIndexDirtyRanges();
        int[][] occupancyRanges = grid.consumeOccupancyDirtyRanges();
        int[][] idRanges = grid.consumeBlockIdDirtyRanges();
        DirtyRanges dirtyRanges = new DirtyRanges(brickRanges, occupancyRanges, idRanges);

        BufferSet fullTarget = copyOf(initial);
        BufferSet partialTarget = copyOf(initial);
        for (int i = 0; i < warmup; i++) {
            runFull(grid, fullTarget);
            runPartial(grid, dirtyRanges, partialTarget);
        }

        List<Sample> fullSamples = new ArrayList<>(iterations);
        List<Sample> partialSamples = new ArrayList<>(iterations);
        for (int i = 0; i < iterations; i++) {
            if ((i & 1) == 0) {
                fullSamples.add(runFull(grid, fullTarget));
                partialSamples.add(runPartial(grid, dirtyRanges, partialTarget));
            } else {
                partialSamples.add(runPartial(grid, dirtyRanges, partialTarget));
                fullSamples.add(runFull(grid, fullTarget));
            }
        }
        if (!fullTarget.contentEquals(partialTarget))
            throw new IllegalStateException("full and partial upload destinations differ at " + percent + "% dirty slots");

        Sample full = aggregate(fullSamples);
        Sample partial = aggregate(partialSamples);
        return new Result(pattern, percent, changed, full.bytes, partial.bytes,
                full.operations, partial.operations,
                percentile(fullSamples.stream().mapToLong(Sample::packNanos).toArray(), 0.50),
                percentile(partialSamples.stream().mapToLong(Sample::packNanos).toArray(), 0.50),
                percentile(fullSamples.stream().mapToLong(Sample::submitNanos).toArray(), 0.50),
                percentile(partialSamples.stream().mapToLong(Sample::submitNanos).toArray(), 0.50),
                percentile(fullSamples.stream().mapToLong(s -> s.packNanos + s.submitNanos).toArray(), 0.50),
                percentile(partialSamples.stream().mapToLong(s -> s.packNanos + s.submitNanos).toArray(), 0.50),
                percentile(fullSamples.stream().mapToLong(s -> s.packNanos + s.submitNanos).toArray(), 0.95),
                percentile(partialSamples.stream().mapToLong(s -> s.packNanos + s.submitNanos).toArray(), 0.95));
    }

    private static VoxelGrid populatedGrid() {
        VoxelGrid grid = new VoxelGrid(SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z, SrLayout.MAX_SLOTS);
        grid.setOrigin(0, 0, 0);
        for (int slot = 0; slot < SrLayout.MAX_SLOTS; slot++) {
            int bx = slot % 32;
            int by = (slot / 32) % 16;
            int bz = slot / (32 * 16);
            if (!grid.setKind(bx * 8, by * 8, bz * 8, 1, VoxelGrid.OPAQUE))
                throw new IllegalStateException("benchmark grid capacity insufficient at slot " + slot);
        }
        grid.consumeBrickIndexDirtyRange();
        grid.consumeOccupancyDirtyRange();
        grid.consumeBlockIdDirtyRange();
        return grid;
    }

    private static void copyFullSnapshot(VoxelGrid grid, BufferSet target) {
        target.write(BUFFER_BRICKS, 0, GpuPacker.brickIndex(grid));
        target.write(BUFFER_OCCUPANCY, 0, GpuPacker.occupancy(grid));
        target.write(BUFFER_IDS, 0, GpuPacker.blockIds(grid));
    }

    private static BufferSet copyOf(BufferSet source) {
        BufferSet copy = new BufferSet();
        for (int i = 0; i < source.buffers.length; i++) copy.write(i, 0, source.buffers[i]);
        return copy;
    }

    private static List<Update> packPartial(VoxelGrid grid, int[][] bricks, int[][] occupancy, int[][] ids) {
        List<Update> updates = new ArrayList<>();
        addUpdate(updates, BUFFER_BRICKS, bricks, SrLayout.SIZE_BRICK_INDEX, Integer.BYTES,
                (start, count) -> GpuPacker.brickIndexRange(grid, start, count), () -> GpuPacker.brickIndex(grid));
        addUpdate(updates, BUFFER_OCCUPANCY, occupancy, SrLayout.SIZE_OCCUPANCY,
                SrLayout.OCC_UINTS_PER_SLOT * Integer.BYTES,
                (start, count) -> GpuPacker.occupancyRange(grid, start, count), () -> GpuPacker.occupancy(grid));
        addUpdate(updates, BUFFER_IDS, ids, SrLayout.SIZE_BLOCK_IDS,
                VoxelGrid.BRICK_VOXELS * Short.BYTES,
                (start, count) -> GpuPacker.blockIdsRange(grid, start, count), () -> GpuPacker.blockIds(grid));
        return updates;
    }

    @FunctionalInterface private interface RangeFactory { ByteBuffer pack(int start, int count); }
    @FunctionalInterface private interface BufferFactory { ByteBuffer pack(); }

    private static void addUpdate(List<Update> updates, int buffer, int[][] ranges,
                                  int fullBytes, int bytesPerSlot, RangeFactory partial, BufferFactory full) {
        if (ranges.length == 0) return;
        if (GpuPacker.shouldUseFullUpload(ranges, bytesPerSlot, fullBytes)) {
            updates.add(new Update(buffer, 0, full.pack()));
            return;
        }
        for (int[] range : ranges) {
            int count = range[1] - range[0];
            updates.add(new Update(buffer, (long) range[0] * bytesPerSlot, partial.pack(range[0], count)));
        }
    }

    private static Sample runFull(VoxelGrid grid, BufferSet target) {
        long packStart = System.nanoTime();
        ByteBuffer[] packed = {
                GpuPacker.brickIndex(grid), GpuPacker.occupancy(grid), GpuPacker.blockIds(grid)
        };
        long packEnd = System.nanoTime();
        long bytes = 0;
        for (ByteBuffer b : packed) bytes += b.remaining();
        long submitStart = System.nanoTime();
        for (int i = 0; i < packed.length; i++) target.write(i, 0, packed[i]);
        long submitEnd = System.nanoTime();
        return new Sample(packEnd - packStart, submitEnd - submitStart, bytes, packed.length);
    }

    private static Sample runPartial(VoxelGrid grid, DirtyRanges ranges, BufferSet target) {
        long packStart = System.nanoTime();
        List<Update> updates = packPartial(grid, ranges.bricks, ranges.occupancy, ranges.ids);
        long packEnd = System.nanoTime();
        long bytes = 0;
        for (Update update : updates) bytes += update.data.remaining();
        long submitStart = System.nanoTime();
        for (Update update : updates) target.write(update.buffer, update.offset, update.data);
        long submitEnd = System.nanoTime();
        return new Sample(packEnd - packStart, submitEnd - submitStart, bytes, updates.size());
    }

    private static Sample aggregate(List<Sample> samples) {
        long bytes = samples.get(0).bytes;
        int ops = samples.get(0).operations;
        return new Sample(0, 0, bytes, ops);
    }

    private static long percentile(long[] values, double p) {
        java.util.Arrays.sort(values);
        int index = Math.max(0, Math.min(values.length - 1, (int) Math.ceil(p * values.length) - 1));
        return values[index];
    }

    private static double ms(long nanos) { return nanos / 1_000_000.0; }
}
