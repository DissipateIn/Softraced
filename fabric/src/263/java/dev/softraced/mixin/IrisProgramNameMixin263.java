package dev.softraced.mixin;

import dev.softraced.iris.IrisOpenGlGpuProfiler263;
import net.irisshaders.iris.gl.shader.GlShader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures Iris logical shader names without depending on optional GL debug labels. */
@Mixin(targets = "net.irisshaders.iris.gl.shader.ProgramCreator", remap = false)
abstract class IrisProgramNameMixin263 {
    @Inject(
        method = "create(Ljava/lang/String;[Lnet/irisshaders/iris/gl/shader/GlShader;)I",
        at = @At("RETURN"),
        remap = false
    )
    private static void softraced$registerProgram(
        String name,
        GlShader[] shaders,
        CallbackInfoReturnable<Integer> cir
    ) {
        IrisOpenGlGpuProfiler263.registerProgram(cir.getReturnValue(), name);
    }
}
