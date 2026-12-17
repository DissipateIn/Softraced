package dev.softraced.mixin;

import net.irisshaders.iris.pipeline.programs.ComputeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the logical compute-program name for pass classification. */
@Mixin(value = ComputeProgram.class, remap = false)
public interface IrisProgramNameMixin263 {
    @Accessor("name")
    String softraced$getName();
}
