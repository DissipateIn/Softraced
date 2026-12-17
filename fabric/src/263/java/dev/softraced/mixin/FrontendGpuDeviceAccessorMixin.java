package dev.softraced.mixin;

import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the selected RenderPearl backend so OpenGL queries are never issued on Vulkan. */
@Mixin(FrontendGpuDevice.class)
public interface FrontendGpuDeviceAccessorMixin {
    @Accessor("backend")
    GpuDeviceBackend softraced$getBackend();
}
