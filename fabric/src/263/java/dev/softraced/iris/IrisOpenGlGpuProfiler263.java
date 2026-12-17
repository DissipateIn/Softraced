package dev.softraced.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.softraced.core.GpuPassProfiler;
import dev.softraced.mixin.IrisProgramNameMixin263;
import net.irisshaders.iris.pipeline.programs.ComputeProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/** Iris 1.12.3 OpenGL pass timer for Minecraft 26.3. */
public final class IrisOpenGlGpuProfiler263 {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final Entry[] RING = new Entry[RING_SIZE];
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();
    private static boolean initialized;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry();
    }

    private IrisOpenGlGpuProfiler263() {}

    public static void dispatch(ComputeProgram program, float width, float height) {
        if (disabled || !supportsOpenGlQueries()) {
            program.dispatch(width, height);
            return;
        }
        pollCompleted();
        GpuPassProfiler.Pass pass = classify(program);
        if (pass == null) {
            program.dispatch(width, height);
            return;
        }
        Entry entry = acquire();
        if (entry == null) {
            program.dispatch(width, height);
            return;
        }
        try {
            ensureQueries(entry);
            GL33C.glQueryCounter(entry.beginQuery, GL33C.GL_TIMESTAMP);
        } catch (Throwable failure) {
            disable(failure);
            program.dispatch(width, height);
            return;
        }
        try {
            program.dispatch(width, height);
        } finally {
            try {
                GL33C.glQueryCounter(entry.endQuery, GL33C.GL_TIMESTAMP);
                entry.pass = pass;
                entry.pending = true;
            } catch (Throwable failure) {
                entry.pending = false;
                disable(failure);
            }
        }
    }

    private static boolean supportsOpenGlQueries() {
        if (initialized) return !disabled;
        initialized = true;
        try {
            String backend = RenderSystem.getDevice().getDeviceInfo().backendName();
            if (backend == null || !backend.equalsIgnoreCase("OpenGL")) {
                disabled = true;
                return false;
            }
            GLCapabilities caps = GL.getCapabilities();
            String version = GL11C.glGetString(GL11C.GL_VERSION);
            String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
            String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
            if (!GraphicsBackendSupport.supportsDesktopTimerQueries(
                    version, renderer, vendor, backend, caps.OpenGL33, caps.GL_ARB_timer_query)) {
                disable(new IllegalStateException("Desktop OpenGL timestamp queries are unavailable or the renderer is GLES-backed"
                        + GraphicsBackendSupport.describe(version, renderer, vendor, backend)));
                return false;
            }
            return true;
        } catch (Throwable failure) {
            disable(failure);
            return false;
        }
    }

    private static GpuPassProfiler.Pass classify(ComputeProgram program) {
        try {
            String name = ((IrisProgramNameMixin263) (Object) program).softraced$getName();
            if (name == null || name.isBlank()) return null;
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
            if (lower.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
            if (lower.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
            if (lower.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
            if (lower.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
            return null;
        } catch (Throwable failure) {
            disable(failure);
            return null;
        }
    }

    private static Entry acquire() {
        for (int i = 0; i < RING.length; i++) {
            Entry entry = RING[(cursor + i) % RING.length];
            if (!entry.pending) {
                cursor = (cursor + i + 1) % RING.length;
                return entry;
            }
        }
        return null;
    }

    private static void ensureQueries(Entry entry) {
        if (entry.beginQuery == 0) entry.beginQuery = GL15C.glGenQueries();
        if (entry.endQuery == 0) entry.endQuery = GL15C.glGenQueries();
        if (entry.beginQuery == 0 || entry.endQuery == 0) {
            if (entry.beginQuery != 0) GL15C.glDeleteQueries(entry.beginQuery);
            if (entry.endQuery != 0) GL15C.glDeleteQueries(entry.endQuery);
            entry.beginQuery = 0;
            entry.endQuery = 0;
            throw new IllegalStateException("OpenGL timestamp query allocation returned id 0");
        }
    }

    private static void pollCompleted() {
        try {
            for (Entry entry : RING) {
                if (!entry.pending || GL15C.glGetQueryObjecti(entry.endQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) continue;
                long begin = GL33C.glGetQueryObjectui64(entry.beginQuery, GL15C.GL_QUERY_RESULT);
                long end = GL33C.glGetQueryObjectui64(entry.endQuery, GL15C.GL_QUERY_RESULT);
                if (end >= begin) PROFILER.recordGpuTimeNanos(entry.pass, end - begin);
                entry.pending = false;
                entry.pass = null;
            }
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    private static void disable(Throwable failure) {
        disabled = true;
        if (!warned) {
            warned = true;
            LOG.warn("Iris 26.3 OpenGL GPU pass profiling disabled; rendering continues", failure);
        }
    }

    private static final class Entry {
        int beginQuery;
        int endQuery;
        GpuPassProfiler.Pass pass;
        boolean pending;
    }
}
