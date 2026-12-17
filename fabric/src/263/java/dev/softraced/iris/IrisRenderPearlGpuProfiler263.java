package dev.softraced.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.device.GpuDevice;
import dev.softraced.core.GpuPassProfiler;
import dev.softraced.mixin.IrisProgramNameMixin263;
import net.irisshaders.iris.pipeline.programs.ComputeProgram;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.OptionalLong;

/**
 * Backend-native Iris 1.12.3 / Minecraft 26.3 GPU pass profiler.
 *
 * Uses RenderPearl timestamp query pools and command-encoder writes. The active
 * backend (OpenGL or Vulkan) owns query creation, submission, and availability.
 * Query reads are polled and never wait for GPU completion.
 */
public final class IrisRenderPearlGpuProfiler263 {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final int QUERIES_PER_ENTRY = 2;
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();
    private static final Entry[] RING = new Entry[RING_SIZE];

    private static GpuDevice owner;
    private static GpuQueryPool queryPool;
    private static float nanosPerTick;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry(i * QUERIES_PER_ENTRY);
    }

    private IrisRenderPearlGpuProfiler263() {}

    /** Called instead of ComputeProgram.dispatch directly by the Iris mixin. */
    public static void dispatch(ComputeProgram program, float width, float height) {
        if (disabled || !ensureQueryPool()) {
            program.dispatch(width, height);
            return;
        }

        pollCompleted();
        GpuPassProfiler.Pass pass = classify(program);
        if (pass == null) {
            program.dispatch(width, height);
            return;
        }

        Entry entry = acquire();
        if (entry == null) {
            // Keep a fixed-size ring; never stall or allocate to catch up.
            program.dispatch(width, height);
            return;
        }

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try {
            encoder.writeTimestamp(queryPool, entry.firstQuery);
        } catch (Throwable failure) {
            disable(failure);
            program.dispatch(width, height);
            return;
        }

        try {
            program.dispatch(width, height);
        } finally {
            try {
                encoder.writeTimestamp(queryPool, entry.firstQuery + 1);
                entry.pass = pass;
                entry.pending = true;
            } catch (Throwable failure) {
                entry.pending = false;
                disable(failure);
            }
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
            if (!Float.isFinite(nanosPerTick) || nanosPerTick <= 0.0f) {
                disableUnavailable("RenderPearl reported an invalid GPU timestamp period: " + nanosPerTick);
                closeQueryPool();
                return false;
            }
            if (queryPool == null || queryPool.size() < RING_SIZE * QUERIES_PER_ENTRY) {
                disableUnavailable("RenderPearl returned an undersized timestamp query pool");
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
            try {
                queryPool.close();
            } catch (Throwable failure) {
                LOG.debug("Could not close the previous Softraced GPU query pool", failure);
            }
        }
        queryPool = null;
        owner = null;
    }

    private static GpuPassProfiler.Pass classify(ComputeProgram program) {
        try {
            String programName = ((IrisProgramNameMixin263) (Object) program).softraced$getName();
            if (programName == null || programName.isBlank()) return null;
            String name = programName.toLowerCase(Locale.ROOT);
            if (name.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
            if (name.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
            if (name.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
            if (name.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
            if (name.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
            return null;
        } catch (Throwable failure) {
            disable(failure);
            return null;
        }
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
                    || values[0].isEmpty() || values[1].isEmpty()) {
                    continue;
                }

                long begin = values[0].getAsLong();
                long end = values[1].getAsLong();
                if (end >= begin) {
                    long gpuNanos = Math.round((end - begin) * (double) nanosPerTick);
                    PROFILER.recordGpuTimeNanos(entry.pass, gpuNanos);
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
            LOG.info("Iris RenderPearl GPU pass profiling unavailable: {}", reason);
        }
    }

    private static void disable(Throwable failure) {
        disabled = true;
        if (!warned) {
            warned = true;
            LOG.warn("Iris RenderPearl GPU pass profiling disabled; rendering continues without GPU timings", failure);
        }
    }

    private static final class Entry {
        final int firstQuery;
        GpuPassProfiler.Pass pass;
        boolean pending;

        Entry(int firstQuery) {
            this.firstQuery = firstQuery;
        }
    }
}
