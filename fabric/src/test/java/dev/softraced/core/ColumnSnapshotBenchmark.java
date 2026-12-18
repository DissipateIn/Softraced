package dev.softraced.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Measures client-thread column snapshot capture for the compact 8x8 and halo 9x9 layouts.
 * The reported primitive-array footprint is an exact payload estimate, not a JVM retained-heap
 * measurement; timings are synthetic WorldView capture timings, not Minecraft frame timings.
 */
public final class ColumnSnapshotBenchmark {
    private static final int WARMUP = Math.max(2, Integer.getInteger("softraced.snapshot.warmup", 8));
    private static final int ITERATIONS = Math.max(5, Integer.getInteger("softraced.snapshot.iterations", 40));
    private static final int ORIGIN_Y = 64;
    private static final int TOP_Y = 320;
    private static final int MIN_Y = 0;
    private static final int HEIGHT = TOP_Y - Math.max(MIN_Y, ORIGIN_Y - 1);

    private record Result(boolean halo, int cells, long primitiveBytes, long stateReads,
                          long captureP50, long captureP95) {}

    private static final class SyntheticWorld implements WorldView {
        private final Object[] states = {new Object(), new Object(), new Object(), new Object()};
        private final BlockData[] descriptions = {
                new BlockData("minecraft:stone", "minecraft:stone", 0, false, true, false, 0x777777, null),
                new BlockData("minecraft:dirt", "minecraft:dirt", 0, false, true, false, 0x866043, null),
                new BlockData("minecraft:glass", "minecraft:glass", 0, false, false, false, 0xDDEEFF, null),
                new BlockData("minecraft:air", null, 0, true, false, false, -1, null)
        };
        private long reads;

        @Override public int minY() { return MIN_Y; }
        @Override public int maxYExclusive() { return TOP_Y; }

        @Override public Object stateAt(int x, int y, int z) {
            reads++;
            int pattern = Math.floorMod(x * 31 + y * 17 + z * 13, 100);
            return states[pattern < 70 ? 0 : pattern < 88 ? 1 : pattern < 96 ? 2 : 3];
        }

        @Override public BlockData describe(Object state) {
            for (int i = 0; i < states.length; i++) if (states[i] == state) return descriptions[i];
            return BlockData.airBlock();
        }

        long reads() { return reads; }
        void resetReads() { reads = 0; }
    }

    private ColumnSnapshotBenchmark() {}

    public static void main(String[] args) {
        SyntheticWorld world = new SyntheticWorld();
        IdentityHashMap<Object, BlockData> descriptionCache = new IdentityHashMap<>();
        List<Result> results = new ArrayList<>();
        System.out.println("Softraced column snapshot capture benchmark");
        System.out.println("Synthetic WorldView; client-thread capture only; no Minecraft frame or GPU timings.");
        System.out.printf(Locale.ROOT, "Vertical cells=%d, warm-up=%d, measured iterations=%d%n",
                HEIGHT, WARMUP, ITERATIONS);

        for (boolean halo : new boolean[]{true, false}) {
            results.add(run(world, descriptionCache, halo));
        }

        Result halo = results.get(0), compact = results.get(1);
        double saved = halo.primitiveBytes == 0 ? 0
                : 100.0 * (halo.primitiveBytes - compact.primitiveBytes) / halo.primitiveBytes;
        System.out.println();
        System.out.println("| Layout | Captured cells | Per-cell primitive payload | Capture p50 (ms) | Capture p95 (ms) | World reads/iteration |");
        System.out.println("|---|---:|---:|---:|---:|---:|");
        print(halo, "9x9 halo");
        print(compact, "8x8 compact");
        System.out.printf(Locale.ROOT, "%nPrimitive per-cell array payload reduction: %.2f%%%n", saved);
        if (compact.cells >= halo.cells || compact.primitiveBytes >= halo.primitiveBytes)
            throw new IllegalStateException("compact snapshot did not reduce captured cell payload");
        if (compact.stateReads >= halo.stateReads)
            throw new IllegalStateException("compact snapshot did not reduce world-state reads");
        System.out.println("NOTE: byte counts cover only int[] state IDs and float[] fluid heights; they exclude JVM headers, references, BlockData copies, and allocator effects.");
    }

    private static Result run(SyntheticWorld world, IdentityHashMap<Object, BlockData> cache, boolean halo) {
        for (int i = 0; i < WARMUP; i++)
            ColumnSnapshot.capture(world, 128, 128, ORIGIN_Y, TOP_Y, cache, 1L, halo);
        long[] times = new long[ITERATIONS];
        long readsBefore = world.reads();
        int cells = 0;
        for (int i = 0; i < ITERATIONS; i++) {
            long start = System.nanoTime();
            ColumnSnapshot snapshot = ColumnSnapshot.capture(world, 128, 128, ORIGIN_Y, TOP_Y, cache, 1L, halo);
            times[i] = System.nanoTime() - start;
            cells = snapshot.capturedCellCount();
        }
        long reads = (world.reads() - readsBefore) / ITERATIONS;
        long bytes = (long) cells * (Integer.BYTES + Float.BYTES);
        return new Result(halo, cells, bytes, reads, percentile(times, 0.50), percentile(times, 0.95));
    }

    private static void print(Result r, String label) {
        System.out.printf(Locale.ROOT, "| %s | %,d | %,d bytes | %.3f | %.3f | %,d |%n",
                label, r.cells, r.primitiveBytes, ms(r.captureP50), ms(r.captureP95), r.stateReads);
    }

    private static long percentile(long[] values, double p) {
        long[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1)];
    }

    private static double ms(long nanos) { return nanos / 1_000_000.0; }
}
