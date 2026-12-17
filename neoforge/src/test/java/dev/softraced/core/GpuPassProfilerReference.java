package dev.softraced.core;

/** Plain-main regression tests for the asynchronous GPU timing result collector. */
public final class GpuPassProfilerReference {
    public static void main(String[] args) {
        GpuPassProfiler profiler = new GpuPassProfiler();
        check(!profiler.recordGpuTimeNanos(null, 10L), "null pass rejected");
        check(!profiler.recordGpuTimeNanos(GpuPassProfiler.Pass.SVGF_ATROUS, -1L), "negative duration rejected");
        check(profiler.pendingSamples(GpuPassProfiler.Pass.SVGF_ATROUS) == 0, "invalid samples do not enter a window");

        for (int i = 1; i <= 119; i++) {
            check(profiler.recordGpuTimeNanos(GpuPassProfiler.Pass.SVGF_ATROUS, i * 1_000L), "valid sample accepted");
        }
        check(profiler.pendingSamples(GpuPassProfiler.Pass.SVGF_ATROUS) == 119, "window retains 119 samples before report");
        check(profiler.pendingSamples(GpuPassProfiler.Pass.RESTIR_GI) == 0, "pass windows are independent");
        check(profiler.recordGpuTimeNanos(GpuPassProfiler.Pass.SVGF_ATROUS, 120_000L), "120th sample accepted");
        check(profiler.pendingSamples(GpuPassProfiler.Pass.SVGF_ATROUS) == 0, "full window is emitted and reset");
        check(profiler.recordGpuTimeNanos(GpuPassProfiler.Pass.RESTIR_GI, 42_000L), "independent pass accepts sample");
        check(profiler.pendingSamples(GpuPassProfiler.Pass.RESTIR_GI) == 1, "independent pass keeps its own window");
        System.out.println("GPU pass profiler reference tests passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
