package dev.vitrail.render;

import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.softraced.vitrail.VitrailGpuPassProfiler;
import dev.vitrail.pack.target.TargetSchedule;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Brackets the native dispatch in Vitrail's submitted Vulkan command buffer. */
@Mixin(targets = "dev.vitrail.render.PackCompute$Pass", remap = false)
abstract class VitrailComputeDispatchMixin {
    @Shadow @Final private String path;

    @Inject(method = "dispatch", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/vulkan/VK12;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
        shift = At.Shift.BEFORE), remap = false, require = 0)
    private void softraced$beforeDispatch(
        VulkanDevice vulkan, VulkanCommandEncoder recorder, VkCommandBuffer commands,
        PackValues values, ColorTargets targets, int width, int height,
        TargetSchedule.Bound step, GpuTextureView depth, GpuTextureView distant,
        CallbackInfo ci
    ) {
        VitrailGpuPassProfiler.beforeDispatch(this.path, commands);
    }

    @Inject(method = "dispatch", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/vulkan/VK12;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
        shift = At.Shift.AFTER), remap = false, require = 0)
    private void softraced$afterDispatch(
        VulkanDevice vulkan, VulkanCommandEncoder recorder, VkCommandBuffer commands,
        PackValues values, ColorTargets targets, int width, int height,
        TargetSchedule.Bound step, GpuTextureView depth, GpuTextureView distant,
        CallbackInfo ci
    ) {
        VitrailGpuPassProfiler.afterDispatch(commands);
    }
}
