package dev.softraced.mixin;

import dev.softraced.forge.OculusOpenGlGpuProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.irisshaders.iris.gl.program.ComputeProgram", remap = false)
abstract class OculusComputeProgramMixin {
    @Inject(method = "dispatch", at = @At("HEAD"), remap = false)
    private void softraced$beginGpuPass(float width, float height, CallbackInfo ci) {
        OculusOpenGlGpuProfiler.begin(this);
    }

    @Inject(method = "dispatch", at = @At("RETURN"), remap = false)
    private void softraced$endGpuPass(float width, float height, CallbackInfo ci) {
        OculusOpenGlGpuProfiler.end();
    }

    @Inject(method = "destroyInternal", at = @At("HEAD"), remap = false)
    private void softraced$unregisterProgram(CallbackInfo ci) {
        OculusOpenGlGpuProfiler.unregisterComputeProgram(this);
    }
}
