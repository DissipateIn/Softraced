package dev.softraced.mixin;

import dev.softraced.iris.IrisVulkanGpuProfiler263;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Brackets direct and indirect Iris Vulkan dispatches in their actual command buffer. */
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanComputePipeline", remap = false)
abstract class IrisVulkanComputeDispatchMixin263 {
    @Shadow @Final private String name;

    @Redirect(method = "dispatch", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/vulkan/VK10;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
        remap = false), remap = false, require = 0)
    private void softraced$dispatch(VkCommandBuffer command, int x, int y, int z) {
        IrisVulkanGpuProfiler263.beforeDispatch(this.name, command);
        VK10.vkCmdDispatch(command, x, y, z);
        IrisVulkanGpuProfiler263.afterDispatch(command);
    }

    @Redirect(method = "dispatch", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/vulkan/VK10;vkCmdDispatchIndirect(Lorg/lwjgl/vulkan/VkCommandBuffer;JJ)V",
        remap = false), remap = false, require = 0)
    private void softraced$dispatchIndirect(VkCommandBuffer command, long buffer, long offset) {
        IrisVulkanGpuProfiler263.beforeDispatch(this.name, command);
        VK10.vkCmdDispatchIndirect(command, buffer, offset);
        IrisVulkanGpuProfiler263.afterDispatch(command);
    }
}
