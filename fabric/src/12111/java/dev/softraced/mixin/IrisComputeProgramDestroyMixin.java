package dev.softraced.mixin;

import dev.softraced.iris.IrisOpenGlGpuProfiler;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Removes stale program-id mappings when Iris destroys a compute program. */
@Mixin(targets = "net.irisshaders.iris.gl.program.ComputeProgram", remap = false)
abstract class IrisComputeProgramDestroyMixin {
    @Inject(method = "destroyInternal()V", at = @At("HEAD"), remap = false)
    private void softraced$unregisterProgram(CallbackInfo ci) {
        IrisOpenGlGpuProfiler.unregisterProgram(((ComputeProgram) (Object) this).getProgramId());
    }
}
