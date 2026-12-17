package dev.softraced.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import dev.softraced.core.GpuPassProfiler;
import dev.softraced.mixin.FrontendGpuDeviceAccessorMixin;
import net.irisshaders.iris.gl.program.ComputeProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Iris 1.12.3 / Minecraft 26.3 OpenGL dispatch profiler.
 *
 * Minecraft 26.3 supports multiple RenderPearl backends. This adapter explicitly
 * checks the selected backend and never issues LWJGL OpenGL queries on Vulkan
 * (or any other non-OpenGL backend).
 */
public final class IrisOpenGlGpuProfiler263 {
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

    private IrisOpenGlGpuProfiler263() {}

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
            GpuDevice device = RenderSystem.getDevice();
            if (!(device instanceof FrontendGpuDevice frontend)) {
                disableUnavailable("RenderPearl device is not a FrontendGpuDevice");
                return false;
            }
            GpuDeviceBackend backend = ((FrontendGpuDeviceAccessorMixin) frontend).softraced$getBackend();
            String backendName = backend.getClass().getName();
            if (!backendName.contains(".backend.opengl.")) {
                disableUnavailable("GPU pass profiling is unavailable on RenderPearl backend " + backendName
                    + "; no OpenGL query calls will be issued");
                return false;
            }

            GLCapabilities caps = GL.getCapabilities();
            if (!(caps.OpenGL33 || caps.GL_ARB_timer_query)) {
                disableUnavailable("OpenGL timer queries are unavailable");
                return false;
            }
            return true;
        } catch (Throwable failure) {
            disable(failure);
            return false;
        }
    }

    /** Called when Iris links a shader program; independent of optional GL debug labels. */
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
    }

    private static void pollCompleted() {
        try {
            for (Entry entry : RING) {
                if (!entry.pending) continue;
                if (GL15C.glGetQueryObjecti(entry.endQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) continue;

                long begin = GL33C.glGetQueryObjectui64(entry.beginQuery, GL33C.GL_QUERY_RESULT);
                long end = GL33C.glGetQueryObjectui64(entry.endQuery, GL33C.GL_QUERY_RESULT);
                if (end >= begin) PROFILER.recordGpuTimeNanos(entry.pass, end - begin);
                entry.pending = false;
                entry.pass = null;
            }
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    private static void disableUnavailable(String reason) {
        disabled = true;
        if (!warned) {
            warned = true;
            LOG.info("Iris OpenGL GPU pass profiling unavailable: {}", reason);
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
