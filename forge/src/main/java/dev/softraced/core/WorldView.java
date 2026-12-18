package dev.softraced.core;

/** Minimal world access for the engine (implemented by the Minecraft glue; faked in tests). */
public interface WorldView {
    int minY();
    /** Exclusive top. */
    int maxYExclusive();
    /** Opaque, identity-comparable handle for the block state at the position (the engine caches per handle). */
    Object stateAt(int x, int y, int z);
    BlockData describe(Object state);

    /**
     * Fluid surface height in block-local coordinates. The default implementation
     * handles vanilla level/amount state properties and stacked same-fluid cells;
     * loader adapters may override this for native fluid-state geometry.
     */
    default float fluidHeight(Object state, int x, int y, int z) {
        return fluidHeight(state, describe(state), x, y, z);
    }

    /** State handle plus its cached description lets loader adapters query native fluid geometry without re-describing it. */
    default float fluidHeight(Object state, BlockData data, int x, int y, int z) {
        return fluidHeight(data, x, y, z);
    }

    default float fluidHeight(BlockData data, int x, int y, int z) {
        if (data == null || !data.fluid()) return 0f;
        BlockData above = describe(stateAt(x, y + 1, z));
        if (above != null && above.fluid() && data.key().equals(above.key())) return 1f;
        String key = data.stateKey();
        if (key == null) return 1f;
        int explicit = stateNumber(key, "height");
        if (explicit >= 0) return Math.max(1f / 15f, Math.min(1f, explicit / 1000f));
        int amount = stateNumber(key, "amount");
        if (amount >= 1 && amount <= 8) return amount / 9f;
        int level = stateNumber(key, "level");
        if (level == 0) return 1f;
        if (level >= 1 && level <= 7) return (8 - level) / 9f;
        return 1f;
    }

    default float fluidHeightAt(int x, int y, int z) {
        return fluidHeight(stateAt(x, y, z), x, y, z);
    }

    private static int stateNumber(String stateKey, String property) {
        int at = stateKey.indexOf(property + "=");
        if (at < 0) return -1;
        at += property.length() + 1;
        int end = at;
        while (end < stateKey.length() && (Character.isDigit(stateKey.charAt(end)) || stateKey.charAt(end) == '.')) end++;
        if (end == at) return -1;
        try {
            String value = stateKey.substring(at, end);
            return property.equals("height") ? (int)Math.round(Double.parseDouble(value) * 1000.0) : Integer.parseInt(value);
        } catch (RuntimeException ignored) { return -1; }
    }
    /** Uses the native FluidState height API when available, retaining the state-key fallback on renamed runtimes. */
    static float nativeFluidHeight(Object state, Object world, Object pos, float fallback) {
        try {
            java.lang.reflect.Method getter = null;
            for (java.lang.reflect.Method method : state.getClass().getMethods())
                if (method.getName().equals("getFluidState") && method.getParameterCount() == 0) { getter = method; break; }
            if (getter == null) return fallback;
            Object fluid = getter.invoke(state);
            if (fluid == null) return fallback;
            for (java.lang.reflect.Method method : fluid.getClass().getMethods()) {
                if (method.getName().equals("isEmpty") && method.getParameterCount() == 0
                        && Boolean.TRUE.equals(method.invoke(fluid))) return 0f;
                if (!method.getName().equals("getHeight") || method.getParameterCount() != 2) continue;
                Class<?>[] types = method.getParameterTypes();
                if (!types[0].isInstance(world) || !types[1].isInstance(pos)) continue;
                Object value = method.invoke(fluid, world, pos);
                if (value instanceof Number number) {
                    float height = number.floatValue();
                    if (Float.isFinite(height)) return Math.max(0f, Math.min(1f, height));
                }
            }
            for (java.lang.reflect.Method method : fluid.getClass().getMethods()) {
                if (method.getName().equals("getOwnHeight") && method.getParameterCount() == 0) {
                    Object value = method.invoke(fluid);
                    if (value instanceof Number number) {
                        float height = number.floatValue();
                        if (Float.isFinite(height)) return Math.max(0f, Math.min(1f, height));
                    }
                }
            }
        } catch (Throwable ignored) { }
        return Math.max(0f, Math.min(1f, fallback));
    }

}

