package dev.softraced.core;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Cached reflection bridge for native Minecraft FluidState height APIs across loader mappings. */
public final class FluidGeometry {
    private record HeightKey(Class<?> fluid, Class<?> world, Class<?> position) {}

    private static final ConcurrentMap<Class<?>, Optional<Method>> FLUID_GETTERS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<Class<?>, Optional<Method>> EMPTY_CHECKS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<Class<?>, Optional<Method>> OWN_HEIGHTS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<HeightKey, Optional<Method>> HEIGHT_METHODS = new ConcurrentHashMap<>();

    private FluidGeometry() {}

    /** Returns NaN when the runtime exposes no compatible native method, allowing a state-key fallback. */
    public static float nativeHeight(Object state, Object world, Object position) {
        if (state == null || world == null || position == null) return Float.NaN;
        Method getter = FLUID_GETTERS.computeIfAbsent(state.getClass(),
                type -> Optional.ofNullable(findNoArgs(type, "getFluidState"))).orElse(null);
        if (getter == null) return Float.NaN;
        Object fluid = invoke(getter, state);
        if (fluid == null) return Float.NaN;

        Method empty = EMPTY_CHECKS.computeIfAbsent(fluid.getClass(),
                type -> Optional.ofNullable(findNoArgs(type, "isEmpty"))).orElse(null);
        if (empty != null && Boolean.TRUE.equals(invoke(empty, fluid))) return 0f;

        HeightKey key = new HeightKey(fluid.getClass(), world.getClass(), position.getClass());
        Method height = HEIGHT_METHODS.computeIfAbsent(key,
                ignored -> Optional.ofNullable(findHeight(fluid.getClass(), world.getClass(), position.getClass()))).orElse(null);
        if (height != null) {
            Object value = invoke(height, fluid, world, position);
            if (value instanceof Number number) {
                float result = number.floatValue();
                if (Float.isFinite(result)) return clamp(result);
            }
        }

        Method own = OWN_HEIGHTS.computeIfAbsent(fluid.getClass(),
                type -> Optional.ofNullable(findNoArgs(type, "getOwnHeight"))).orElse(null);
        if (own != null) {
            Object value = invoke(own, fluid);
            if (value instanceof Number number) {
                float result = number.floatValue();
                if (Float.isFinite(result)) return clamp(result);
            }
        }
        return Float.NaN;
    }

    private static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }

    private static Method findNoArgs(Class<?> type, String name) {
        for (Method method : type.getMethods())
            if (method.getName().equals(name) && method.getParameterCount() == 0) return accessible(method);
        for (Class<?> current = type; current != null; current = current.getSuperclass())
            for (Method method : current.getDeclaredMethods())
                if (method.getName().equals(name) && method.getParameterCount() == 0) return accessible(method);
        return null;
    }

    private static Method findHeight(Class<?> type, Class<?> world, Class<?> position) {
        for (Method method : type.getMethods()) {
            if (!method.getName().equals("getHeight") || method.getParameterCount() != 2) continue;
            Class<?>[] params = method.getParameterTypes();
            if (params[0].isAssignableFrom(world) && params[1].isAssignableFrom(position)) return accessible(method);
        }
        for (Class<?> current = type; current != null; current = current.getSuperclass())
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals("getHeight") || method.getParameterCount() != 2) continue;
                Class<?>[] params = method.getParameterTypes();
                if (params[0].isAssignableFrom(world) && params[1].isAssignableFrom(position)) return accessible(method);
            }
        return null;
    }

    private static Method accessible(Method method) {
        try { method.setAccessible(true); } catch (Throwable ignored) { }
        return method;
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try { return method.invoke(target, args); } catch (Throwable ignored) { return null; }
    }
}
