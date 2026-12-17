package dev.softraced.neoforge.mixin;

import dev.softraced.neoforge.NeoForgeGpuPassProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures Iris' logical name for compute programs without linking against Iris at compile time. */
@Mixin(targets = "net.irisshaders.iris.gl.shader.ProgramCreator", remap = false)
abstract class IrisProgramNameMixin {
    @Inject(
        method = "create(Ljava/lang/String;[Lnet/irisshaders/iris/gl/shader/GlShader;)I",
        at = @At("RETURN"),
        remap = false
    )
    private static void softraced$registerComputeProgram(
            String name, Object[] shaders, CallbackInfoReturnable<Integer> cir) {
        if (shaders == null) return;
        for (Object shader : shaders) {
            if (shader == null) continue;
            try {
                Object value = shader.getClass().getMethod("getName").invoke(shader);
                if (value instanceof String shaderName
                        && (shaderName.endsWith(".csh") || shaderName.endsWith(".comp"))) {
                    NeoForgeGpuPassProfiler.registerProgram(name, cir.getReturnValueI());
                    return;
                }
            } catch (ReflectiveOperationException ignored) {
                // An unexpected Iris shader wrapper simply leaves profiling unavailable for that program.
            }
        }
    }
}
