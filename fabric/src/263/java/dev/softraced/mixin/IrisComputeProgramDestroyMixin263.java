package dev.softraced.mixin;

import dev.softraced.iris.IrisOpenGlGpuProfiler263;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Releases the logical program-name registration before Iris destroys the GL program. */
@Mixin(targets = "net.irisshaders.iris.gl.program.ComputeProgram", remap = false)
abstract class IrisComputeProgramDestroyMixin263 {
    @Inject(method = "destroyInternal()V", at = @At("HEAD"), remap = false)
    private void softraced$unregisterProgram(CallbackInfo ci) {
        IrisOpenGlGpuProfiler263.unregisterProgram(((ComputeProgram) (Object) this).getProgramId());
    }
}
