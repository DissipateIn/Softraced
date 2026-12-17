package dev.softraced.forge;

import dev.softraced.core.GpuPassProfiler;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * Oculus 1.8.0 / Minecraft 1.20.1 OpenGL timestamp adapter.
 *
 * Oculus' ComputeProgram dispatches through IrisRenderSystem and does not expose
 * its shader-pack program name. ProgramBuilder.buildCompute is therefore used
 * to associate the GL program id with the logical name. Dispatch timestamps are
 * polled on later render-thread calls and never synchronously waited on.
 */
public final class OculusOpenGlGpuProfiler {
    private static final int RING_SIZE = 96;
    private static final int[] START = new int[RING_SIZE];
    private static final int[] END = new int[RING_SIZE];
    private static final boolean[] PENDING = new boolean[RING_SIZE];
    private static final boolean[] RESERVED = new boolean[RING_SIZE];
    private static final GpuPassProfiler COLLECTOR = new GpuPassProfiler();
    private static final Map<Integer, String> PROGRAM_NAMES = new HashMap<>();
    private static final ThreadLocal<Integer> ACTIVE_SLOT = new ThreadLocal<>();
    private static int cursor;
    private static boolean initialized;
    private static boolean disabled;

    private OculusOpenGlGpuProfiler() {}

    public static synchronized void registerComputeProgram(Object builder) {
        try {
            int id = readIntField(builder, "program");
            String name = readStringField(builder, "name");
            if (id > 0 && name != null) PROGRAM_NAMES.put(id, name);
        } catch (Throwable ignored) {
            // Profiling is optional. A reflection mismatch must never break shader compilation.
        }
    }

    public static synchronized void unregisterComputeProgram(Object program) {
        try { PROGRAM_NAMES.remove(readProgramId(program)); } catch (Throwable ignored) { }
    }

    public static void begin(Object program) {
        if (disabled || ACTIVE_SLOT.get() != null) return;
        try {
            RenderSystem.assertOnRenderThread();
            int id = readProgramId(program);
            String name;
            synchronized (OculusOpenGlGpuProfiler.class) { name = PROGRAM_NAMES.get(id); }
            GpuPassProfiler.Pass pass = classify(name);
            if (pass == null) return; // Do not allocate queries or sample unrelated shader-pack programs.
            if (!initialize()) return;
            pollCompleted();

            int slot = reserveSlot(pass);
            if (slot < 0) return; // Bounded ring: drop rather than wait or allocate.
            ACTIVE_SLOT.set(slot);
            GL33C.glQueryCounter(START[slot], GL33C.GL_TIMESTAMP);
            
        } catch (Throwable failure) {
            disable(failure);
        }
    }

    

    public static void end() {
        Integer slot = ACTIVE_SLOT.get();
        if (slot == null) return;
        try {
            GL33C.glQueryCounter(END[slot], GL33C.GL_TIMESTAMP);
            synchronized (OculusOpenGlGpuProfiler.class) {
                PENDING[slot] = true;
                RESERVED[slot] = false;
            }
        } catch (Throwable failure) {
            synchronized (OculusOpenGlGpuProfiler.class) { RESERVED[slot] = false; }
            disable(failure);
        } finally {
            ACTIVE_SLOT.remove();
            
        }
    }

    private static boolean initialize() {
        if (initialized) return !disabled;
        initialized = true;
        if (!(GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_timer_query)) {
            disabled = true;
            return false;
        }
        for (int i = 0; i < RING_SIZE; i++) {
            START[i] = GL15C.glGenQueries();
            END[i] = GL15C.glGenQueries();
            if (START[i] == 0 || END[i] == 0) {
                disabled = true;
                return false;
            }
        }
        return true;
    }

    private static void pollCompleted() {
        for (int i = 0; i < RING_SIZE; i++) {
            boolean pending;
            synchronized (OculusOpenGlGpuProfiler.class) { pending = PENDING[i]; }
            if (!pending) continue;
            if (GL15C.glGetQueryObjecti(START[i], GL15C.GL_QUERY_RESULT_AVAILABLE) == 0
                    || GL15C.glGetQueryObjecti(END[i], GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) continue;
            long start = GL33C.glGetQueryObjectui64(START[i], GL15C.GL_QUERY_RESULT);
            long end = GL33C.glGetQueryObjectui64(END[i], GL15C.GL_QUERY_RESULT);
            GpuPassProfiler.Pass pass = SLOT_PASS[i];
            if (pass != null && end >= start) COLLECTOR.recordGpuTimeNanos(pass, end - start);
            synchronized (OculusOpenGlGpuProfiler.class) {
                PENDING[i] = false;
                SLOT_PASS[i] = null;
            }
        }
    }

    private static final GpuPassProfiler.Pass[] SLOT_PASS = new GpuPassProfiler.Pass[RING_SIZE];

    private static synchronized int reserveSlot(GpuPassProfiler.Pass pass) {
        for (int n = 0; n < RING_SIZE; n++) {
            int slot = (cursor + n) % RING_SIZE;
            if (!PENDING[slot] && !RESERVED[slot]) {
                RESERVED[slot] = true;
                SLOT_PASS[slot] = pass;
                cursor = (slot + 1) % RING_SIZE;
                return slot;
            }
        }
        return -1;
    }

    private static GpuPassProfiler.Pass classify(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("softraced_trace") || n.contains("voxel_trace")) return GpuPassProfiler.Pass.VOXEL_TRACE;
        if (n.contains("softraced_restir_a") || n.contains("restir_direct")) return GpuPassProfiler.Pass.RESTIR_DIRECT;
        if (n.contains("softraced_restir_b") || n.contains("restir_spatial")) return GpuPassProfiler.Pass.RESTIR_SPATIAL;
        if (n.contains("restir_gi")) return GpuPassProfiler.Pass.RESTIR_GI;
        if (n.contains("softraced_filter") || n.contains("softraced_atrous") || n.contains("svgf") || n.contains("atrous") || n.contains("a_trous")) return GpuPassProfiler.Pass.SVGF_ATROUS;
        return null;
    }

    private static int readProgramId(Object program) throws Exception {
        for (Class<?> type = program.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod("getGlId");
                method.setAccessible(true);
                return ((Number) method.invoke(program)).intValue();
            } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException("Oculus GlResource.getGlId");
    }

    private static int readIntField(Object target, String name) throws Exception {
        return ((Number) readField(target, name)).intValue();
    }

    private static String readStringField(Object target, String name) throws Exception {
        Object value = readField(target, name);
        return value instanceof String ? (String) value : null;
    }

    private static Object readField(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    private static void disable(Throwable failure) {
        if (!disabled) {
            disabled = true;
            SoftracedForge.LOGGER.warn("Softraced Oculus GPU timestamp profiling disabled; rendering will continue", failure);
        }
        Integer slot = ACTIVE_SLOT.get();
        if (slot != null) {
            synchronized (OculusOpenGlGpuProfiler.class) { RESERVED[slot] = false; }
        }
        ACTIVE_SLOT.remove();
    }
}
