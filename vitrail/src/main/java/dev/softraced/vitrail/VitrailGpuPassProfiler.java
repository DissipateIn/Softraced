package dev.softraced.vitrail;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.profiling.TimestampQueryPool;
import com.mojang.blaze3d.vulkan.VulkanQueryPool;
import dev.softraced.core.GpuPassProfiler;
import dev.softraced.mixin.VulkanQueryPoolInvoker;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.OptionalLong;

/** Records Vitrail timestamps in the same native Vulkan command buffer as its compute dispatch. */
public final class VitrailGpuPassProfiler {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final int QUERIES_PER_ENTRY = 2;
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();
    private static final Entry[] RING = new Entry[RING_SIZE];

    private static GpuDevice owner;
    private static TimestampQueryPool queryPool;
    private static long nativeQueryPool;
    private static float nanosPerTick;
    private static Entry active;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry(i * QUERIES_PER_ENTRY);
    }

    private VitrailGpuPassProfiler() {}

    public static void beforeDispatch(String path, VkCommandBuffer commands) {
        active = null;
        if (disabled || commands == null || !ensureQueryPool()) return;
        pollCompleted();
        GpuPassProfiler.Pass pass = classify(path);
        if (pass == null) return;
        Entry entry = acquire();
        if (entry == null) return;
        try {
            VK10.vkCmdResetQueryPool(commands, nativeQueryPool, entry.firstQuery, QUERIES_PER_ENTRY);
            VK10.vkCmdWriteTimestamp(commands, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                nativeQueryPool, entry.firstQuery);
            active = entry;
            entry.pass = pass;
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    public static void afterDispatch(VkCommandBuffer commands) {
        Entry entry = active;
        active = null;
        if (entry == null || commands == null || disabled) return;
        try {
            VK10.vkCmdWriteTimestamp(commands, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                nativeQueryPool, entry.firstQuery + 1);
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
            TimestampQueryPool created = device.createTimestampQueryPool(RING_SIZE * QUERIES_PER_ENTRY);
            if (!(created instanceof VulkanQueryPool vulkanPool)) {
                if (created != null) created.close();
                disableUnavailable("active device did not create a Vulkan timestamp query pool");
                return false;
            }
            if (created.size() < RING_SIZE * QUERIES_PER_ENTRY) {
                created.close();
                disableUnavailable("Minecraft returned an undersized Vulkan timestamp query pool");
                return false;
            }
            queryPool = created;
            nativeQueryPool = ((VulkanQueryPoolInvoker) (Object) vulkanPool).softraced$getVkQueryPool();
            nanosPerTick = device.getDeviceInfo().timestampPeriod();
            if (nativeQueryPool == 0L || !Float.isFinite(nanosPerTick) || nanosPerTick <= 0.0f) {
                disableUnavailable("Vulkan timestamp query handle or timestamp period is invalid");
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
            catch (Throwable failure) { LOG.debug("Could not close previous Vitrail query pool", failure); }
        }
        queryPool = null;
        nativeQueryPool = 0L;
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
