package dev.softraced.neoforge;

import dev.softraced.core.GpuPassProfiler;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Iris / NeoForge 1.21.1 OpenGL timestamp adapter.
 *
 * Hooks Iris' real ComputeProgram.dispatch method. Results are polled on later
 * dispatches and only completed GPU timestamp deltas reach the shared collector.
 * The bounded ring drops samples rather than waiting for the GPU.
 */
public final class NeoForgeGpuPassProfiler {
    private static final int RING_SIZE = 96;
    private static final System.Logger LOG = System.getLogger("Softraced/neoforge-gpu");
    private static final GpuPassProfiler COLLECTOR = new GpuPassProfiler();
    private static final ConcurrentMap<Integer, String> PROGRAM_NAMES = new ConcurrentHashMap<>();
    private static final Slot[] SLOTS = new Slot[RING_SIZE];
    private static final ThreadLocal<Integer> ACTIVE_SLOT = ThreadLocal.withInitial(() -> -1);

    private static boolean initialized;
    private static boolean disabled;

    private NeoForgeGpuPassProfiler() {}

    private static final class Slot {
        int startQuery;
        int endQuery;
        boolean inUse;
        boolean submitted;
        GpuPassProfiler.Pass pass;
    }

    /** Called after Iris links a program. Non-Softraced programs are ignored at dispatch time. */
    public static void registerProgram(String name, int programId) {
        if (name != null && !name.isBlank() && programId > 0) {
            PROGRAM_NAMES.put(programId, name);
        }
    }

    /** Called when Iris destroys a compute program. */
    public static void unregisterProgram(int programId) {
        if (programId > 0) PROGRAM_NAMES.remove(programId);
    }

    /** Called at HEAD of Iris ComputeProgram.dispatch(float,float). */
    public static void beforeDispatch(int programId) {
        if (disabled || ACTIVE_SLOT.get() != -1) return;
        GpuPassProfiler.Pass pass = classify(PROGRAM_NAMES.get(programId));
        if (pass == null) return;

        try {
            initialize();
            pollCompleted();

            int index = acquireSlot();
            if (index < 0) return;
            Slot slot = SLOTS[index];
            slot.inUse = true;
            slot.submitted = false;
            slot.pass = pass;
            ACTIVE_SLOT.set(index);
            GL33C.glQueryCounter(slot.startQuery, GL33C.GL_TIMESTAMP);
        } catch (Throwable failure) {
            ACTIVE_SLOT.set(-1);
            disable(failure);
        }
    }

    /** Called at RETURN of Iris ComputeProgram.dispatch(float,float). */
    public static void afterDispatch() {
        int index = ACTIVE_SLOT.get();
        ACTIVE_SLOT.set(-1);
        if (index < 0 || disabled) return;

        Slot slot = SLOTS[index];
        try {
            GL33C.glQueryCounter(slot.endQuery, GL33C.GL_TIMESTAMP);
            slot.submitted = true;
        } catch (Throwable failure) {
            slot.inUse = false;
            slot.pass = null;
            disable(failure);
        }
    }

    private static void initialize() {
        if (initialized) return;

        // Translation layers can advertise a desktop GL version while using GLES.
        // Reject both canonical OpenGL ES strings and backend markers such as
        // "4.6.0 MobileGL ... Direct (GLES) Backend" before allocating queries.
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        var capabilities = GL.getCapabilities();
        if (!supportsDesktopTimerQueries(version, renderer, vendor, capabilities.OpenGL33, capabilities.GL_ARB_timer_query)) {
            throw new UnsupportedOperationException(
                    "Desktop OpenGL 3.3 or ARB_timer_query is required; active context: version=" + version + ", renderer=" + renderer + ", vendor=" + vendor);
        }

        int created = 0;
        try {
            for (int i = 0; i < SLOTS.length; i++) {
                Slot slot = new Slot();
                slot.startQuery = GL15C.glGenQueries();
                slot.endQuery = GL15C.glGenQueries();
                if (slot.startQuery == 0 || slot.endQuery == 0) {
                    throw new IllegalStateException("OpenGL timestamp query allocation returned id 0");
                }
                SLOTS[i] = slot;
                created++;
            }
            initialized = true;
        } catch (Throwable failure) {
            for (int i = 0; i < created; i++) {
                Slot slot = SLOTS[i];
                if (slot != null) {
                    if (slot.startQuery != 0) GL15C.glDeleteQueries(slot.startQuery);
                    if (slot.endQuery != 0) GL15C.glDeleteQueries(slot.endQuery);
                    SLOTS[i] = null;
                }
            }
            throw failure;
        }
    }

    static boolean supportsDesktopTimerQueries(String version, String renderer, String vendor,
                                               boolean openGl33, boolean arbTimerQuery) {
        if (version == null || version.isBlank()) return false;
        if (isGlesTranslation(version) || isGlesTranslation(renderer) || isGlesTranslation(vendor)) return false;
        return openGl33 || arbTimerQuery;
    }

    private static boolean isGlesTranslation(String value) {
        if (value == null || value.isBlank()) return false;
        String normalized = value.toUpperCase(Locale.ROOT);
        return normalized.contains("OPENGL ES") || normalized.contains("GLES")
                || normalized.contains("ANGLE") || normalized.contains("MOBILEGL")
                || normalized.contains("MOBILE GL");
    }

    private static int acquireSlot() {
        for (int i = 0; i < SLOTS.length; i++) {
            if (!SLOTS[i].inUse) return i;
        }
        return -1;
    }

    private static void pollCompleted() {
        for (Slot slot : SLOTS) {
            if (slot == null || !slot.inUse || !slot.submitted) continue;
            if (GL15C.glGetQueryObjecti(slot.startQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0
                    || GL15C.glGetQueryObjecti(slot.endQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) {
                continue;
            }

            long start = GL33C.glGetQueryObjecti64(slot.startQuery, GL15C.GL_QUERY_RESULT);
            long end = GL33C.glGetQueryObjecti64(slot.endQuery, GL15C.GL_QUERY_RESULT);
            if (end >= start) {
                COLLECTOR.recordGpuTimeNanos(slot.pass, end - start);
            }
            slot.inUse = false;
            slot.submitted = false;
            slot.pass = null;
        }
    }

    private static GpuPassProfiler.Pass classify(String name) {
        if (name == null || name.isBlank()) return null;
        String normalized = name.toLowerCase(Locale.ROOT);
        if (normalized.contains("softraced_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (normalized.contains("softraced_restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
        if (normalized.contains("softraced_restir_b")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (normalized.contains("softraced_restir_a")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (normalized.contains("softraced_atrous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
        return null;
    }

    private static void disable(Throwable failure) {
        if (disabled) return;
        disabled = true;
        LOG.log(System.Logger.Level.WARNING,
                "NeoForge/Iris GPU timestamp profiling disabled; rendering continues without CPU-time fallback",
                failure);
    }
}
