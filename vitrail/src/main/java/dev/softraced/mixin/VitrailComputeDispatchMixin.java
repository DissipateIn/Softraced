package dev.softraced.mixin;

import dev.softraced.vitrail.VitrailGpuPassProfiler;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Brackets Vitrail's actual vkCmdDispatch call without depending on Vitrail's private parameter types. */
@Mixin(targets = "dev.vitrail.render.PackCompute$Pass", remap = false)
abstract class VitrailComputeDispatchMixin {
    @Shadow @Final private String path;

    @Redirect(method = "dispatch", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/vulkan/VK12;vkCmdDispatch(Lorg/lwjgl/vulkan/VkCommandBuffer;III)V",
        remap = false), remap = false, require = 0)
    private void softraced$dispatch(VkCommandBuffer commands, int x, int y, int z) {
        VitrailGpuPassProfiler.beforeDispatch(this.path, commands);
        VK12.vkCmdDispatch(commands, x, y, z);
        VitrailGpuPassProfiler.afterDispatch(commands);
    }
}
