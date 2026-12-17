package dev.softraced.mixin;

import dev.softraced.iris.IrisOpenGlGpuProfiler;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Hooks Iris 1.10.8's real compute-dispatch boundary on Minecraft 1.21.11. */
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class GpuDispatchMixin {
    @Redirect(
        method = "renderAll()V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/irisshaders/iris/gl/program/ComputeProgram;dispatch(FF)V",
            remap = false
        ),
        remap = false,
        require = 0
    )
    private void softraced$profileDispatch(ComputeProgram program, float width, float height) {
        IrisOpenGlGpuProfiler.dispatch(program, width, height);
    }
}
