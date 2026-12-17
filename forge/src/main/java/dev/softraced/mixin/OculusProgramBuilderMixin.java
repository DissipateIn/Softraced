package dev.softraced.mixin;

import dev.softraced.forge.OculusOpenGlGpuProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.irisshaders.iris.gl.program.ProgramBuilder", remap = false)
abstract class OculusProgramBuilderMixin {
    @Inject(method = "buildCompute", at = @At("RETURN"), remap = false)
    private void softraced$registerComputeProgram(CallbackInfoReturnable<?> cir) {
        OculusOpenGlGpuProfiler.registerComputeProgram(this);
    }
}
