package dev.softraced.iris;

import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL43C;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

final class IrisBridge {
    private static Class<?> irisClass, pipelineClass, holderClass;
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
            holderClass = Class.forName("net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder");
            getBufferIndex = holderClass.getMethod("getBufferIndex", int.class);
            getCurrentPackName = irisClass.getMethod("getCurrentPackName");
            getShaderpacksDirectory = irisClass.getMethod("getShaderpacksDirectory");
            available = true;
        } catch (Throwable t) {
            dev.softraced.client.SoftracedClient.LOG.warn("Iris API not compatible with this build", t);
        }
    }

    static boolean available() { resolve(); return available; }

    static Object holder() {
        resolve();
        if (!available) return null;
        try {
            Object pipeline = getPipelineNullable.invoke(getPipelineManager.invoke(null));
            return pipeline != null && pipelineClass.isInstance(pipeline) ? holderField.get(pipeline) : null;
        } catch (Throwable t) { return null; }
    }

    static long sizeOf(Object holder, int index) {
        int id = bufferId(holder, index);
        if (id < 0) return -1;
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        long size = GL15C.glGetBufferParameteri(GL43C.GL_SHADER_STORAGE_BUFFER, GL15C.GL_BUFFER_SIZE);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
        return size;
    }

    static int bufferId(Object holder, int index) {
        try { return (Integer) getBufferIndex.invoke(holder, index); } catch (Throwable t) { return -1; }
    }

    static void write(Object holder, int index, ByteBuffer data) { writeRange(holder, index, 0L, data); }

    static void writeRange(Object holder, int index, long offset, ByteBuffer data) {
        int id = bufferId(holder, index);
        if (id < 0) throw new IllegalStateException("SSBO " + index + " not declared");
        long length = data.remaining();
        if (offset < 0L || length <= 0L || offset > Long.MAX_VALUE - length)
            throw new IllegalArgumentException("invalid SSBO " + index + " range");
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, offset, data);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
    }
}
