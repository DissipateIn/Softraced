package dev.softraced.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Accesses the native Vulkan query-pool handle for timestamps in Iris' command buffer. */
@Mixin(targets = "com.mojang.renderpearl.backend.vulkan.VulkanQueryPool", remap = false)
public interface VulkanQueryPoolInvoker263 {
    @Invoker("vkQueryPool")
    long softraced$getVkQueryPool();
}
