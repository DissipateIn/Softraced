package dev.softraced.client;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Reflection shims for Minecraft 26.x members whose exact names/signatures could not be verified when this was written
 * (only members seen in Iris 1.12.3's bytecode are called directly elsewhere). Each helper tries several candidate names,
 * caches the result and returns a harmless fallback instead of throwing, so a renamed method degrades features, not the game.
 */
final class Compat {
    private Compat() {}
    private static final Map<String, Optional<Method>> CACHE = new HashMap<>();

    private static Method find(Class<?> c, String... names) { return find(c, -1, names); }

    private static Method find(Class<?> c, int params, String... names) {
        String key = c.getName() + "#" + params + "#" + String.join("|", names);
        return CACHE.computeIfAbsent(key, k -> {
            for (String n : names)
                for (Class<?> t = c; t != null; t = t.getSuperclass())
                    for (Method m : t.getDeclaredMethods())
                        if (m.getName().equals(n) && (params < 0 || m.getParameterCount() == params)) { m.setAccessible(true); return Optional.of(m); }
            return Optional.empty();
        }).orElse(null);
    }

    private static Object call(Object target, Method m, Object... args) {
        try { return m == null ? null : m.invoke(target, args); } catch (Throwable t) { return null; }
    }

    /** GLFW window handle (Window.handle() in newer versions, getWindow() in older ones). 0 if unknown. */
    static long windowHandle(Object mc) {
        Object w = call(mc, find(mc.getClass(), 0, "getWindow", "window"));
        if (w == null) return 0;
        Object h = call(w, find(w.getClass(), 0, "handle", "getWindow"));
        return h instanceof Long l ? l : 0;
    }

    static boolean isOpaqueCube(Object state) {
        Method m = find(state.getClass(), 0, "isSolidRender", "isFullOpaque", "canOcclude");
        return m != null && Boolean.TRUE.equals(call(state, m));
    }

    static boolean hasFluid(Object state) {
        Object fs = call(state, find(state.getClass(), 0, "getFluidState"));
        if (fs == null) return false;
        return Boolean.FALSE.equals(call(fs, find(fs.getClass(), 0, "isEmpty")));
    }

    /** sRGB 0xRRGGBB map colour of the block, or -1. */
    static int mapColor(Object state, Object level, Object pos) {
        Method m = find(state.getClass(), 2, "getMapColor");
        Object mc = call(state, m, level, pos);
        if (mc == null) mc = call(state, find(state.getClass(), 0, "defaultMapColor"));
        if (mc == null) return -1;
        try { var f = mc.getClass().getField("col"); return f.getInt(mc); } catch (Throwable t) { return -1; }
    }

    @SuppressWarnings("unchecked")
    static Map<Object, Object> stateValues(Object state) {
        Object v = call(state, find(state.getClass(), 0, "getValues"));
        return v instanceof Map ? (Map<Object, Object>) v : Map.of();
    }

    static String propertyName(Object property) { Object n = call(property, find(property.getClass(), 0, "getName")); return String.valueOf(n); }

    static String propertyValueName(Object property, Object value) {
        Object n = call(property, find(property.getClass(), 1, "getName"), value);
        return n == null ? String.valueOf(value) : n.toString();
    }

    static int minY(Object level) {
        Object r = call(level, find(level.getClass(), 0, "getMinY", "getMinBuildHeight"));
        return r instanceof Integer i ? i : -64;
    }

    static int maxY(Object level) {                                   // inclusive top block
        Object r = call(level, find(level.getClass(), 0, "getMaxY", "getMaxBuildHeight"));
        if (r instanceof Integer i) return find(level.getClass(), 0, "getMaxY") != null ? i : i - 1;
        return 319;
    }

    static Object mainHand(Object player) { return call(player, find(player.getClass(), 0, "getMainHandItem")); }
    static Object offHand(Object player) { return call(player, find(player.getClass(), 0, "getOffhandItem")); }
    static boolean isEmptyStack(Object stack) { return stack == null || Boolean.TRUE.equals(call(stack, find(stack.getClass(), 0, "isEmpty"))); }

    /** Enchantment glint flag across Minecraft mapping/version naming differences. */
    static boolean hasEnchantmentGlint(Object stack) {
        if (isEmptyStack(stack)) return false;
        Object result = call(stack, find(stack.getClass(), 0, "hasFoil", "hasGlint", "hasEnchantmentGlint"));
        return Boolean.TRUE.equals(result);
    }

    /** Collision outline of a non-cube block as block-local boxes (x0,y0,z0,x1,y1,z1), or null if it has none. */
    static List<double[]> collisionBoxes(Object state, boolean outlineFallback) {
        try {
            Class<?> bg = Class.forName("net.minecraft.world.level.EmptyBlockGetter");
            Object getter = bg.getField("INSTANCE").get(null);
            Class<?> posCls = Class.forName("net.minecraft.core.BlockPos");
            Object zero = posCls.getField("ZERO").get(null);
            Method m = find(state.getClass(), 2, "getCollisionShape");
            Object shape = call(state, m, getter, zero);
            boolean empty = shape == null || Boolean.TRUE.equals(call(shape, find(shape.getClass(), 0, "isEmpty")));
            if (empty && outlineFallback) {
                shape = call(state, find(state.getClass(), 2, "getShape"), getter, zero);
                empty = shape == null || Boolean.TRUE.equals(call(shape, find(shape.getClass(), 0, "isEmpty")));
            }
            if (empty) return null;
            Object aabbs = call(shape, find(shape.getClass(), 0, "toAabbs", "toAabbList"));
            if (!(aabbs instanceof List<?> list)) return null;
            List<double[]> out = new ArrayList<>();
            for (Object bb : list) {
                Class<?> c = bb.getClass();
                out.add(new double[]{c.getField("minX").getDouble(bb), c.getField("minY").getDouble(bb), c.getField("minZ").getDouble(bb),
                        c.getField("maxX").getDouble(bb), c.getField("maxY").getDouble(bb), c.getField("maxZ").getDouble(bb)});
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable t) { return null; }
    }
}
