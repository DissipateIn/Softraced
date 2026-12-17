package dev.softraced.forge.mixin;

import dev.softraced.forge.OculusGpuProfiler;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Brackets Oculus' actual compute dispatch method with asynchronous GL timestamp queries. */
@Mixin(value = ComputeProgram.class, remap = false)
abstract class OculusComputeDispatchMixin {
    @Shadow(remap = false) public abstract int getProgramId();

    @Inject(method = "dispatch(FF)V", at = @At("HEAD"), remap = false)
    private void softraced$beforeDispatch(float width, float height, CallbackInfo ci) {
        OculusGpuProfiler.beforeDispatch(getProgramId());
    }

    @Inject(method = "dispatch(FF)V", at = @At("RETURN"), remap = false)
    private void softraced$afterDispatch(float width, float height, CallbackInfo ci) {
        OculusGpuProfiler.afterDispatch();
    }

    @Inject(method = "destroyInternal()V", at = @At("HEAD"), remap = false)
    private void softraced$unregister(CallbackInfo ci) {
        OculusGpuProfiler.unregisterProgram(getProgramId());
    }
}
