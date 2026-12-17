package dev.softraced.forge.mixin;

import dev.softraced.forge.OculusGpuProfiler;
import net.irisshaders.iris.gl.shader.GlShader;
import net.irisshaders.iris.gl.shader.ProgramCreator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures only compute programs using Iris' logical source name. */
@Mixin(value = ProgramCreator.class, remap = false)
abstract class OculusProgramNameMixin {
    @Inject(method = "create(Ljava/lang/String;[Lnet/irisshaders/iris/gl/shader/GlShader;)I", at = @At("RETURN"), remap = false)
    private static void softraced$registerProgram(String name, GlShader[] shaders, CallbackInfoReturnable<Integer> cir) {
        if (shaders == null) return;
        for (GlShader shader : shaders) {
            if (shader != null && shader.getName() != null && shader.getName().endsWith(".csh")) {
                OculusGpuProfiler.registerProgram(name, cir.getReturnValueI());
                return;
            }
        }
    }
}
