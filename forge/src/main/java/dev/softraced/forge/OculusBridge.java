package dev.softraced.forge;

import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL43C;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * The only code that touches Oculus (Iris for Forge). Everything is reflective, so Softraced has no compile-time dependency
 * on Oculus and Iris' own (un-obfuscated) class names keep working in the production Forge environment. Member names were read
 * from the real oculus-mc1.20.1-1.8.0.jar:
 *   net.irisshaders.iris.Iris.getPipelineManager()               static -> PipelineManager
 *   PipelineManager.getPipelineNullable()                         -> WorldRenderingPipeline
 *   IrisRenderingPipeline.shaderStorageBufferHolder               private field (no getter in 1.8.0)
 *   ShaderStorageBufferHolder.getBufferIndex(int)                 -> GL buffer id (throws if the pack did not declare it)
 *   Iris.getCurrentPackName() / Iris.getShaderpacksDirectory()    static
 * Uploads use plain OpenGL (GL15 bind + glBufferSubData on GL_SHADER_STORAGE_BUFFER) on the render thread.
 */
final class OculusBridge {
    private OculusBridge() {}

    private static Class<?> irisClass, pipelineClass;
    private static Method getPipelineManager, getPipelineNullable, getBufferIndex, getCurrentPackName, getShaderpacksDirectory;
    private static Field holderField;
    private static boolean resolved, available;

    private static synchronized void resolve() {
        if (resolved) return;
        resolved = true;
        try {
            irisClass = Class.forName("net.irisshaders.iris.Iris");
            getPipelineManager = irisClass.getMethod("getPipelineManager");
            getPipelineNullable = Class.forName("net.irisshaders.iris.pipeline.PipelineManager").getMethod("getPipelineNullable");
            pipelineClass = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline");
            holderField = pipelineClass.getDeclaredField("shaderStorageBufferHolder");
            holderField.setAccessible(true);
            getBufferIndex = Class.forName("net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder").getMethod("getBufferIndex", int.class);
            getCurrentPackName = irisClass.getMethod("getCurrentPackName");
            getShaderpacksDirectory = irisClass.getMethod("getShaderpacksDirectory");
            available = true;
        } catch (Throwable t) {
            SoftracedForge.LOGGER.error("Softraced: Oculus/Iris API not as expected - disabled", t);
        }
    }

    static boolean available() { resolve(); return available; }

    /** The pack's SSBO holder object, or null (no shader pack active / pack declares no bufferObjects). */
    static Object holder() {
        resolve();
        if (!available) return null;
        try {
            Object pipeline = getPipelineNullable.invoke(getPipelineManager.invoke(null));
            return pipeline != null && pipelineClass.isInstance(pipeline) ? holderField.get(pipeline) : null;
        } catch (Throwable t) { return null; }
    }

    /** GL buffer id of pack SSBO {@code index}, or -1 if the pack does not declare it. */
    static int bufferId(Object holder, int index) {
        try { return (Integer) getBufferIndex.invoke(holder, index); } catch (Throwable t) { return -1; }
    }

    static long bufferSize(int id) {
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        long size = GL15C.glGetBufferParameteri(GL43C.GL_SHADER_STORAGE_BUFFER, GL15C.GL_BUFFER_SIZE);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
        return size;
    }

    static void write(int id, ByteBuffer data) { writeRange(id, 0L, data); }

    static void writeRange(int id, long offset, ByteBuffer data) {
        if (id <= 0 || offset < 0L || data.remaining() <= 0)
            throw new IllegalArgumentException("invalid SSBO range");
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, offset, data);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
    }

    static String currentPackName() {
        resolve();
        try { return available ? (String) getCurrentPackName.invoke(null) : null; } catch (Throwable t) { return null; }
    }

    static Path shaderpacksDirectory() {
        resolve();
        try { return available ? (Path) getShaderpacksDirectory.invoke(null) : null; } catch (Throwable t) { return null; }
    }
}
