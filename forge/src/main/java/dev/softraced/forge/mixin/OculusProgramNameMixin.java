package dev.softraced.forge.mixin;

import dev.softraced.forge.OculusGpuProfiler;
import net.irisshaders.iris.gl.shader.ProgramCreator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures Iris' logical shader-program name at link time, independent of GL debug labels. */
@Mixin(value = ProgramCreator.class, remap = false)
abstract class OculusProgramNameMixin {
    @Inject(method = "create(Ljava/lang/String;[Lnet/irisshaders/iris/gl/shader/GlShader;)I", at = @At("RETURN"), remap = false)
    private static void softraced$registerProgram(String name, net.irisshaders.iris.gl.shader.GlShader[] shaders,
                                                   CallbackInfoReturnable<Integer> cir) {
        OculusGpuProfiler.registerProgram(name, cir.getReturnValueI());
    }
}
