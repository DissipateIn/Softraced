package dev.softraced.forge;

import dev.softraced.core.GpuPassProfiler;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.util.Locale;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Oculus 1.8.x / Minecraft 1.20.1 OpenGL timestamp adapter.
 *
 * Called only from Oculus' render-thread ComputeProgram.dispatch hooks.
 * Uses a bounded query ring, polls availability without waiting, and submits
 * only completed GPU timestamp deltas to the backend-neutral collector.
 */
public final class OculusGpuProfiler {
    private static final int RING_SIZE = 96;
    private static final System.Logger LOG = System.getLogger("Softraced/oculus-gpu");
    private static final GpuPassProfiler COLLECTOR = new GpuPassProfiler();
    private static final ConcurrentMap<Integer, String> PROGRAM_NAMES = new ConcurrentHashMap<>();
    private static final Slot[] SLOTS = new Slot[RING_SIZE];
    private static final ThreadLocal<Integer> ACTIVE = ThreadLocal.withInitial(() -> -1);
    private static boolean initialized;
    private static boolean disabled;

    private OculusGpuProfiler() {}

    private static final class Slot {
        int beginQuery;
        int endQuery;
        boolean inUse;
        boolean submitted;
        GpuPassProfiler.Pass pass;
    }

    /** Called after Iris links a program. Unknown/non-Softraced programs are harmless. */
    public static void registerProgram(String name, int programId) {
        if (name != null && programId > 0) PROGRAM_NAMES.put(programId, name);
    }

    /** Called when Iris destroys a compute program. */
    public static void unregisterProgram(int programId) {
        if (programId > 0) PROGRAM_NAMES.remove(programId);
    }

    /** Brackets the actual dispatch method, not CPU frame or render-pass time. */
    public static void beforeDispatch(int programId) {
        if (disabled || ACTIVE.get() != -1) return;
        GpuPassProfiler.Pass pass = classify(PROGRAM_NAMES.get(programId));
        if (pass == null) return;
        try {
            initialize();
            pollCompleted();
            Slot slot = null;
            int index = -1;
            for (int i = 0; i < SLOTS.length; i++) {
                if (!SLOTS[i].inUse) { slot = SLOTS[i]; index = i; break; }
            }
            if (slot == null) return; // bounded: drop rather than wait or allocate
            slot.inUse = true;
            slot.submitted = false;
            slot.pass = pass;
            ACTIVE.set(index);
            GL33C.glQueryCounter(slot.beginQuery, GL33C.GL_TIMESTAMP);
        } catch (Throwable t) {
            disable(t);
            ACTIVE.set(-1);
        }
    }

    /** Called on normal return from ComputeProgram.dispatch. */
    public static void afterDispatch() {
        int index = ACTIVE.get();
        ACTIVE.set(-1);
        if (index < 0 || disabled) return;
        try {
            Slot slot = SLOTS[index];
            GL33C.glQueryCounter(slot.endQuery, GL33C.GL_TIMESTAMP);
            slot.submitted = true;
        } catch (Throwable t) {
            SLOTS[index].inUse = false;
            disable(t);
        }
    }

    private static void initialize() {
        if (initialized) return;
        // MobileGL and other Android translation layers can advertise a desktop
        // GL version while the active context is actually OpenGL ES. GL_TIMESTAMP
        // is not part of core OpenGL ES 3.2, so do not issue desktop timer queries
        // against that context.
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        var capabilities = GL.getCapabilities();
        if (!supportsDesktopTimerQueries(version, renderer, vendor, capabilities.OpenGL33, capabilities.GL_ARB_timer_query)) {
            throw new UnsupportedOperationException(
                    "Oculus GPU timestamp profiling requires desktop OpenGL 3.3 / ARB_timer_query; active context: version=" + version + ", renderer=" + renderer + ", vendor=" + vendor);
        }
        try {
            for (int i = 0; i < SLOTS.length; i++) {
                int[] queryPair = allocateQueryPair(GL15C::glGenQueries, GL15C::glDeleteQueries);
                Slot slot = new Slot();
                slot.beginQuery = queryPair[0];
                slot.endQuery = queryPair[1];
                SLOTS[i] = slot;
            }
            initialized = true;
        } catch (RuntimeException | Error failure) {
            // Initialization is all-or-nothing. A failed allocation must not
            // strand the query IDs from earlier ring slots in the GL context.
            releaseQueryRing(failure);
            throw failure;
        }
    }

    private static void releaseQueryRing(Throwable cause) {
        for (Slot slot : SLOTS) {
            if (slot == null) continue;
            deleteQuery(slot.beginQuery, cause);
            deleteQuery(slot.endQuery, cause);
            slot.beginQuery = 0;
            slot.endQuery = 0;
            slot.inUse = false;
            slot.submitted = false;
            slot.pass = null;
        }
        Arrays.fill(SLOTS, null);
    }

    /** Allocates one begin/end pair and rolls back the first ID if the second fails. */
    static int[] allocateQueryPair(IntSupplier create, IntConsumer delete) {
        int begin = 0;
        try {
            begin = create.getAsInt();
            if (begin == 0) throw new IllegalStateException("OpenGL timestamp query allocation returned id 0");
            int end = create.getAsInt();
            if (end == 0) throw new IllegalStateException("OpenGL timestamp query allocation returned id 0");
            return new int[]{begin, end};
        } catch (RuntimeException | Error failure) {
            deleteQuery(begin, delete, failure);
            throw failure;
        }
    }

    private static void deleteQuery(int query, Throwable failure) {
        deleteQuery(query, GL15C::glDeleteQueries, failure);
    }

    private static void deleteQuery(int query, IntConsumer delete, Throwable failure) {
        if (query == 0) return;
        try {
            delete.accept(query);
        } catch (RuntimeException | Error cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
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

    private static void pollCompleted() {
        for (Slot slot : SLOTS) {
            if (!slot.inUse || !slot.submitted) continue;
            if (GL15C.glGetQueryObjecti(slot.beginQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0
                    || GL15C.glGetQueryObjecti(slot.endQuery, GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) continue;
            long start = GL33C.glGetQueryObjecti64(slot.beginQuery, GL15C.GL_QUERY_RESULT);
            long end = GL33C.glGetQueryObjecti64(slot.endQuery, GL15C.GL_QUERY_RESULT);
            if (end >= start) COLLECTOR.recordGpuTimeNanos(slot.pass, end - start);
            slot.inUse = false;
            slot.submitted = false;
            slot.pass = null;
        }
    }

    private static GpuPassProfiler.Pass classify(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("voxel") || n.contains("trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (n.contains("restir") && (n.contains("spatial") || n.contains("reuse"))) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (n.contains("restir") && (n.contains("_gi") || n.contains("gi_"))) return GpuPassProfiler.Pass.RESTIR_GI;
        if (n.contains("restir") || n.contains("lighting")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (n.contains("svgf") || n.contains("atrous") || n.contains("a_trous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
        return null;
    }

    private static void disable(Throwable cause) {
        if (disabled) return;
        disabled = true;
        ACTIVE.set(-1);
        // A runtime query failure also tears down the optional query ring. If
        // the context is already lost, cleanup failures are attached to cause
        // and never escape into the shader-dispatch path.
        releaseQueryRing(cause);
        initialized = false;
        LOG.log(System.Logger.Level.WARNING,
                "Oculus GPU timestamp profiling disabled; rendering continues without CPU-time fallback", cause);
    }
}
