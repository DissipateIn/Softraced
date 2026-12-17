package dev.softraced.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes Minecraft 26.2's native Vulkan timestamp query-pool handle. */
@Mixin(targets = "com.mojang.blaze3d.vulkan.VulkanQueryPool", remap = false)
public interface VulkanQueryPoolInvoker {
    @Invoker("vkQueryPool")
    long softraced$getVkQueryPool();
}
