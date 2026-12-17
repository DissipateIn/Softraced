package dev.softraced.iris;

import dev.softraced.core.GpuPassProfiler;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Iris 1.10.8 / Minecraft 1.21.11 OpenGL dispatch timer.
 *
 * Query results are consumed only after GL_QUERY_RESULT_AVAILABLE reports ready.
 * No query-result readback waits for the GPU. This adapter is deliberately not
 * used by the 26.3/Vulkan profile.
 */
public final class IrisOpenGlGpuProfiler {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/gpu");
    private static final int RING_SIZE = 96;
    private static final Entry[] RING = new Entry[RING_SIZE];
    private static final GpuPassProfiler PROFILER = new GpuPassProfiler();
    private static final ConcurrentMap<Integer, GpuPassProfiler.Pass> PROGRAM_PASSES = new ConcurrentHashMap<>();

    private static boolean initialized;
    private static boolean disabled;
    private static boolean warned;
    private static int cursor;

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = new Entry();
    }

    private IrisOpenGlGpuProfiler() {}

    /** Called by the Iris mixin instead of ComputeProgram.dispatch directly. */
    public static void dispatch(ComputeProgram program, float width, float height) {
        if (disabled || !supportsTimerQueries()) {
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
            // Never block or grow the pool to keep up with a slow GPU.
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

    private static boolean supportsTimerQueries() {
        if (initialized) return !disabled;
        initialized = true;
        try {
            GLCapabilities caps = GL.getCapabilities();
            String version = GL11C.glGetString(GL11C.GL_VERSION);
            String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
            String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
            if (!GraphicsBackendSupport.supportsDesktopTimerQueries(
                    version, renderer, vendor, null, caps.OpenGL33, caps.GL_ARB_timer_query)) {
                disable(new IllegalStateException("Desktop OpenGL timestamp queries are unavailable or the renderer is GLES-backed"
                        + GraphicsBackendSupport.describe(version, renderer, vendor, null)));
                return false;
            }
            return true;
        } catch (Throwable failure) {
            disable(failure);
            return false;
        }
    }

    /** Called when Iris links a shader program; unlike GL object labels this works with Iris debug options disabled. */
    public static void registerProgram(int programId, String programName) {
        GpuPassProfiler.Pass pass = classifyName(programName);
        if (pass != null) PROGRAM_PASSES.put(programId, pass);
    }

    /** Called when Iris destroys a compute program, preventing stale GL-id reuse. */
    public static void unregisterProgram(int programId) {
        PROGRAM_PASSES.remove(programId);
    }

    private static GpuPassProfiler.Pass classify(ComputeProgram program) {
        try {
            @SuppressWarnings("deprecation")
            int id = program.getProgramId();
            return PROGRAM_PASSES.get(id);
        } catch (Throwable failure) {
            disable(failure);
            return null;
        }
    }

    private static GpuPassProfiler.Pass classifyName(String programName) {
        if (programName == null || programName.isBlank()) return null;
        String name = programName.toLowerCase(Locale.ROOT);
        if (name.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (name.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (name.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (name.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
        if (name.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
        return null;
    }

    private static Entry acquire() {
        for (int i = 0; i < RING.length; i++) {
            int index = (cursor + i) % RING.length;
            Entry entry = RING[index];
            if (!entry.pending) {
                cursor = (index + 1) % RING.length;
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
                if (!entry.pending) continue;
                if (GL15C.glGetQueryObjecti(entry.endQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) continue;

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
            LOG.warn("Iris OpenGL GPU pass profiling disabled; rendering continues without GPU timings", failure);
        }
    }

    private static final class Entry {
        int beginQuery;
        int endQuery;
        GpuPassProfiler.Pass pass;
        boolean pending;
    }
}
