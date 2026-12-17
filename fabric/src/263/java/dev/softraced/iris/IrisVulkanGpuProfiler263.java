package dev.softraced.iris;

import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanQueryPool;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.softraced.core.GpuPassProfiler;
import dev.softraced.mixin.VulkanQueryPoolInvoker263;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.OptionalLong;

/** Iris 1.12.3 Vulkan timestamps written into Iris' own dispatch command buffer. */
public final class IrisVulkanGpuProfiler263 {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final int QUERIES_PER_ENTRY = 2;
    private static final Entry[] RING = new Entry[RING_SIZE];
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();

    private static GpuDevice owner;
    private static GpuQueryPool queryPool;
    private static long nativeQueryPool;
    private static float nanosPerTick;
    private static Entry active;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry(i * QUERIES_PER_ENTRY);
    }

    private IrisVulkanGpuProfiler263() {}

    public static void beforeDispatch(String name, VkCommandBuffer command) {
        active = null;
        if (disabled || command == null || !ensureQueryPool()) return;
        pollCompleted();
        GpuPassProfiler.Pass pass = classify(name);
        if (pass == null) return;
        Entry entry = acquire();
        if (entry == null) return;
        try {
            VK10.vkCmdResetQueryPool(command, nativeQueryPool, entry.firstQuery, QUERIES_PER_ENTRY);
            VK10.vkCmdWriteTimestamp(command, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                nativeQueryPool, entry.firstQuery);
            active = entry;
            entry.pass = pass;
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    public static void afterDispatch(VkCommandBuffer command) {
        Entry entry = active;
        active = null;
        if (entry == null || command == null || disabled) return;
        try {
            VK10.vkCmdWriteTimestamp(command, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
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
            GpuQueryPool created = device.createTimestampQueryPool(RING_SIZE * QUERIES_PER_ENTRY);
            if (!(created instanceof VulkanQueryPool vulkanPool)) {
                if (created != null) created.close();
                disableUnavailable("active Iris backend did not create a Vulkan query pool");
                return false;
            }
            if (created.size() < RING_SIZE * QUERIES_PER_ENTRY) {
                created.close();
                disableUnavailable("Vulkan returned an undersized timestamp query pool");
                return false;
            }
            queryPool = created;
            nativeQueryPool = ((VulkanQueryPoolInvoker263) (Object) vulkanPool).softraced$getVkQueryPool();
            nanosPerTick = device.getDeviceInfo().timestampPeriod();
            if (nativeQueryPool == 0L || !Float.isFinite(nanosPerTick) || nanosPerTick <= 0.0f) {
                disableUnavailable("Vulkan query handle or timestamp period is invalid");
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
            catch (Throwable failure) { LOG.debug("Could not close the Iris Vulkan query pool", failure); }
        }
        queryPool = null;
        nativeQueryPool = 0L;
        owner = null;
    }

    private static GpuPassProfiler.Pass classify(String name) {
        if (name == null || name.isBlank()) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (lower.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (lower.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (lower.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
        if (lower.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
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
                if (end >= begin) PROFILER.recordGpuTimeNanos(entry.pass,
                    Math.round((end - begin) * (double) nanosPerTick));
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
            LOG.info("Iris 26.3 Vulkan GPU pass profiling unavailable: {}", reason);
        }
    }

    private static void disable(Throwable failure) {
        disabled = true;
        active = null;
        if (!warned) {
            warned = true;
            LOG.warn("Iris 26.3 Vulkan GPU pass profiling disabled; rendering continues", failure);
        }
    }

    private static final class Entry {
        final int firstQuery;
        GpuPassProfiler.Pass pass;
        boolean pending;
        Entry(int firstQuery) { this.firstQuery = firstQuery; }
    }
}
