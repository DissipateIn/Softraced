package dev.softraced.mixin;

import dev.softraced.iris.IrisOpenGlGpuProfiler;
import net.irisshaders.iris.gl.shader.GlShader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures Iris' logical program name at link time; GL debug labels are optional in Iris. */
@Mixin(targets = "net.irisshaders.iris.gl.shader.ProgramCreator", remap = false)
abstract class IrisProgramNameMixin {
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
        IrisOpenGlGpuProfiler.registerProgram(cir.getReturnValue(), name);
    }
}
