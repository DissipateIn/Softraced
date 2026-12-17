package dev.softraced.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

/**
 * Collects completed GPU timestamp-query results by logical Softraced pass.
 *
 * Backend adapters must call recordGpuTimeNanos only after a non-blocking query poll
 * reports the result ready. CPU submission durations must never be passed here.
 */
public final class GpuPassProfiler {
    public enum Pass {
        VOXEL_TRACE,
        RESTIR_DIRECT,
        RESTIR_SPATIAL,
        RESTIR_GI,
        SVGF_ATROUS,
        OTHER
    }

    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int WINDOW_SIZE = 120;
    private final Window[] windows = new Window[Pass.values().length];

    public GpuPassProfiler() {
        for (int i = 0; i < windows.length; i++) windows[i] = new Window();
    }

    /**
     * Adds one completed GPU duration in nanoseconds. Returns false for invalid input.
     * This method does not wait for the GPU and performs no graphics API calls.
     */
    public synchronized boolean recordGpuTimeNanos(Pass pass, long gpuNanos) {
        if (pass == null || gpuNanos < 0L) return false;
        Window window = windows[pass.ordinal()];
        window.samples[window.size++] = gpuNanos;
        if (window.size == WINDOW_SIZE) {
            long[] sorted = Arrays.copyOf(window.samples, window.size);
            Arrays.sort(sorted);
            LOG.info("GPU pass {} over {} samples: p50={} us, p95={} us, p99={} us, mean={} us, min={} us, max={} us",
                    pass, WINDOW_SIZE,
                    percentile(sorted, 0.50) / 1000L,
                    percentile(sorted, 0.95) / 1000L,
                    percentile(sorted, 0.99) / 1000L,
                    mean(sorted) / 1000L,
                    sorted[0] / 1000L,
                    sorted[sorted.length - 1] / 1000L);
            window.size = 0;
        }
        return true;
    }

    /** Returns the number of unreported samples currently buffered for a pass. */
    public synchronized int pendingSamples(Pass pass) {
        return pass == null ? 0 : windows[pass.ordinal()].size;
    }

    private static long percentile(long[] sorted, double percentile) {
        int index = Math.max(0, (int) Math.ceil(percentile * sorted.length) - 1);
        return sorted[Math.min(index, sorted.length - 1)];
    }

    private static long mean(long[] sorted) {
        double total = 0.0;
        for (long sample : sorted) total += sample;
        return Math.round(total / sorted.length);
    }

    private static final class Window {
        final long[] samples = new long[WINDOW_SIZE];
        int size;
    }
}
