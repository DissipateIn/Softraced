package dev.softraced.mixin;

import dev.softraced.iris.IrisRenderPearlGpuProfiler263;
import net.irisshaders.iris.pipeline.programs.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Hooks Iris 1.12.3's compute dispatch for Minecraft 26.3. */
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class GpuDispatchMixin263 {
    @Redirect(
        method = "renderAll()V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/irisshaders/iris/pipeline/programs/ComputeProgram;dispatch(FF)V",
            remap = false
        ),
        remap = false,
        require = 0
    )
    private void softraced$profileDispatch(ComputeProgram program, float width, float height) {
        IrisRenderPearlGpuProfiler263.dispatch(program, width, height);
    }
}
