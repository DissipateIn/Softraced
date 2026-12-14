package dev.softraced.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.buffer.ShaderStorageBuffer;
import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;

import java.nio.ByteBuffer;

/**
 * The only class that touches Iris. Uses nothing but Iris 1.12.3 (MC 26.3) public classes, whose signatures were
 * read from the real jar's bytecode:
 *   Iris.getPipelineManager().getPipelineNullable()  -> WorldRenderingPipeline
 *   IrisRenderingPipeline.getStorageBuffers()        -> ShaderStorageBufferHolder (the pack's bufferObject.N SSBOs)
 *   ShaderStorageBufferHolder.getBuffer(int)         -> ShaderStorageBuffer
 *   ShaderStorageBuffer.buffer()/slice()/getSize()   -> renderpearl GpuBuffer
 *   RenderSystem.getDevice().createCommandEncoder().writeToBuffer(slice, bytes)   (same call Iris uses for its uniforms)
 * No mixins, so it keeps working on both the OpenGL and the Vulkan backend.
 */
public final class IrisBridge {
    private IrisBridge() {}

    /** The pack's SSBO holder, or null when no shader pack (or no pack with bufferObjects) is active. */
    public static ShaderStorageBufferHolder holder() {
        var pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline instanceof IrisRenderingPipeline irp ? irp.getStorageBuffers() : null;
    }

    /** Size in bytes of SSBO {@code index}, or -1 if the pack does not declare it. */
    public static long sizeOf(ShaderStorageBufferHolder h, int index) {
        ShaderStorageBuffer b = h.getBuffer(index);
        return b == null ? -1 : b.getSize();
    }

    /** Writes {@code data} (must be exactly the buffer's size) into SSBO {@code index}. */
    public static void write(ShaderStorageBufferHolder h, int index, ByteBuffer data) {
        ShaderStorageBuffer b = h.getBuffer(index);
        if (b == null) throw new IllegalStateException("SSBO " + index + " not declared by the pack");
        GpuBuffer gb = b.buffer();
        if (gb.size() != data.remaining())
            throw new IllegalStateException("SSBO " + index + " is " + gb.size() + " bytes in the pack but Softraced has " + data.remaining());
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(b.slice(), data);
    }
}
