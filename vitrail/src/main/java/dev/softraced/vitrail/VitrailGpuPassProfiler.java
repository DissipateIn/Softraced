package dev.softraced.vitrail;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.GpuQueryPool;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.softraced.core.GpuPassProfiler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.OptionalLong;

/** Vitrail 26.2 native-Vulkan compute dispatch timing. */
public final class VitrailGpuPassProfiler {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final int QUERIES_PER_ENTRY = 2;
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();
    private static final Entry[] RING = new Entry[RING_SIZE];

    private static GpuDevice owner;
    private static GpuQueryPool queryPool;
    private static float nanosPerTick;
    private static Entry active;
    private static CommandEncoder activeEncoder;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry(i * QUERIES_PER_ENTRY);
    }

    private VitrailGpuPassProfiler() {}

    /** Called immediately before Vitrail records vkCmdDispatch. */
    public static void beforeDispatch(String path) {
        active = null;
        activeEncoder = null;
        if (disabled || !ensureQueryPool()) return;
        pollCompleted();
        GpuPassProfiler.Pass pass = classify(path);
        if (pass == null) return;
        Entry entry = acquire();
        if (entry == null) return;
        try {
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            encoder.writeTimestamp(queryPool, entry.firstQuery);
            activeEncoder = encoder;
            active = entry;
            entry.pass = pass;
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    /** Called immediately after Vitrail records vkCmdDispatch. */
    public static void afterDispatch() {
        Entry entry = active;
        CommandEncoder encoder = activeEncoder;
        active = null;
        activeEncoder = null;
        if (entry == null || encoder == null || disabled) return;
        try {
            encoder.writeTimestamp(queryPool, entry.firstQuery + 1);
            entry.pending = true;
        } catch (Throwable failure) {
            entry.pending = false;
            entry.pass = null;
            disable(failure);
        }
    }

    private static boolean ensureQueryPool() {
        try {
            GpuDevice device = RenderSystem.getDevice();
            if (queryPool != null && owner == device) return true;
            closeQueryPool();
            owner = device;
            queryPool = device.createTimestampQueryPool(RING_SIZE * QUERIES_PER_ENTRY);
            nanosPerTick = device.getDeviceInfo().timestampPeriod();
            if (queryPool == null || queryPool.size() < RING_SIZE * QUERIES_PER_ENTRY) {
                disableUnavailable("Vitrail returned an undersized Vulkan timestamp query pool");
                closeQueryPool();
                return false;
            }
            if (!Float.isFinite(nanosPerTick) || nanosPerTick <= 0.0f) {
                disableUnavailable("Vitrail reported an invalid GPU timestamp period: " + nanosPerTick);
                closeQueryPool();
                return false;
            }
            for (Entry entry : RING) {
                entry.pending = false;
                entry.pass = null;
            }
            cursor = 0;
            return true;
        } catch (Throwable failure) {
            disable(failure);
            return false;
        }
    }

    private static void closeQueryPool() {
        if (queryPool != null) {
            try { queryPool.close(); }
            catch (Throwable failure) { LOG.debug("Could not close the previous Vitrail GPU query pool", failure); }
        }
        queryPool = null;
        owner = null;
    }

    private static GpuPassProfiler.Pass classify(String path) {
        if (path == null || path.isBlank()) return null;
        String name = path.toLowerCase(Locale.ROOT);
        if (name.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (name.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (name.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (name.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
        if (name.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
        return null;
    }

    private static Entry acquire() {
        for (int i = 0; i < RING.length; i++) {
            int index = (cursor + i) % RING.length;
            Entry entry = RING[index];
            if (!entry.pending) {
                cursor = (index + 1) % RING.length;
                return entry;
            }
        }
        return null;
    }

    private static void pollCompleted() {
        try {
            for (Entry entry : RING) {
                if (!entry.pending) continue;
                OptionalLong[] values = queryPool.getValues(entry.firstQuery, QUERIES_PER_ENTRY);
                if (values == null || values.length < QUERIES_PER_ENTRY
                    || values[0] == null || values[1] == null
                    || values[0].isEmpty() || values[1].isEmpty()) continue;
                long begin = values[0].getAsLong();
                long end = values[1].getAsLong();
                if (end >= begin) {
                    PROFILER.recordGpuTimeNanos(entry.pass,
                        Math.round((end - begin) * (double) nanosPerTick));
                }
                entry.pending = false;
                entry.pass = null;
            }
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    private static void disableUnavailable(String reason) {
        disabled = true;
        if (!warned) {
            warned = true;
            LOG.info("Vitrail Vulkan GPU pass profiling unavailable: {}", reason);
        }
    }

    private static void disable(Throwable failure) {
        disabled = true;
        active = null;
        activeEncoder = null;
        if (!warned) {
            warned = true;
            LOG.warn("Vitrail Vulkan GPU pass profiling disabled; rendering continues without GPU timings", failure);
        }
    }

    private static final class Entry {
        final int firstQuery;
        GpuPassProfiler.Pass pass;
        boolean pending;
        Entry(int firstQuery) { this.firstQuery = firstQuery; }
    }
}
