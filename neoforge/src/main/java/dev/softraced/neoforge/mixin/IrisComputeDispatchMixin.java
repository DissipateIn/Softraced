package dev.softraced.neoforge.mixin;

import dev.softraced.neoforge.NeoForgeGpuPassProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Brackets Iris' actual OpenGL compute dispatch with asynchronous timestamp queries. */
@Mixin(targets = "net.irisshaders.iris.gl.program.ComputeProgram", remap = false)
abstract class IrisComputeDispatchMixin {
    @Shadow
    public abstract int getProgramId();

    @Inject(method = "dispatch(FF)V", at = @At("HEAD"), remap = false)
    private void softraced$beforeDispatch(float width, float height, CallbackInfo ci) {
        NeoForgeGpuPassProfiler.beforeDispatch(getProgramId());
    }

    @Inject(method = "dispatch(FF)V", at = @At("RETURN"), remap = false)
    private void softraced$afterDispatch(float width, float height, CallbackInfo ci) {
        NeoForgeGpuPassProfiler.afterDispatch();
    }

    @Inject(method = "destroyInternal()V", at = @At("HEAD"), remap = false)
    private void softraced$unregisterProgram(CallbackInfo ci) {
        NeoForgeGpuPassProfiler.unregisterProgram(getProgramId());
    }
}
