package dev.softraced.mixin;

import dev.softraced.vitrail.VitrailGpuPassProfiler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Instruments the native Vulkan dispatch boundary in Vitrail's compute pass. */
@Mixin(targets = "dev.vitrail.render.PackCompute$Pass", remap = false)
abstract class VitrailComputeDispatchMixin {
    @Shadow @Final private String path;

    @Inject(
        method = "dispatch",
        at = @At(
            value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
            shift = At.Shift.BEFORE
        ),
        remap = false,
        require = 0
    )
    private void softraced$beforeDispatch(CallbackInfo ci) {
        VitrailGpuPassProfiler.beforeDispatch(this.path);
    }

    @Inject(
        method = "dispatch",
        at = @At(
            value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
            shift = At.Shift.AFTER
        ),
        remap = false,
        require = 0
    )
    private void softraced$afterDispatch(CallbackInfo ci) {
        VitrailGpuPassProfiler.afterDispatch();
    }
}
