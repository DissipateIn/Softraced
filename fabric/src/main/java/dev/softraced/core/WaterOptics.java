package dev.softraced.core;

/** Beer-Lambert water attenuation encoded in the existing palette RGBA slot. */
public final class WaterOptics {
    /** colorOpacity.a encodes this sentinel plus fluid height; RGB stores per-channel absorption coefficients. */
    public static final float PALETTE_MARKER = 2.0f;
    private static final float MAP_COLOR_WEIGHT = 0.55f;

    private WaterOptics() {}

    /** Converts Minecraft's sRGB map colour to per-channel linear absorption coefficients. */
    public static float[] absorptionFromMapColor(int mapColor) {
        if (mapColor < 0) mapColor = 0x3f76e4;
        float r = linear((mapColor >>> 16 & 255) / 255f);
        float g = linear((mapColor >>> 8 & 255) / 255f);
        float b = linear((mapColor & 255) / 255f);
        return new float[] { absorption(r), absorption(g), absorption(b) };
    }

    private static float absorption(float tint) {
        float oneBlockTransmission = 1f - MAP_COLOR_WEIGHT + MAP_COLOR_WEIGHT * tint;
        return (float) -Math.log(Math.max(oneBlockTransmission, 1e-4f));
    }

    private static float linear(float c) {
        return (float) Math.pow(c, 2.2);
    }

    /** Schlick Fresnel reflectance for an air-to-water interface (IOR 1.333). */
    public static float fresnelReflectance(float cosine) {
        float c = Math.max(0f, Math.min(1f, cosine));
        float f0 = 0.02037319f;
        return f0 + (1f - f0) * (float) Math.pow(1f - c, 5.0);
    }

    /** Encodes the fluid surface height in the fractional part of the existing palette alpha marker. */
    public static float paletteAlpha(float fluidHeight) {
        if (!Float.isFinite(fluidHeight)) fluidHeight = 1f;
        return PALETTE_MARKER + Math.max(0f, Math.min(1f, fluidHeight));
    }

    public static boolean isWaterMarker(float alpha) {
        return Float.isFinite(alpha) && alpha > 1.5f;
    }

    public static float fluidHeightFromPaletteAlpha(float alpha) {
        return isWaterMarker(alpha) ? Math.max(0f, Math.min(1f, alpha - PALETTE_MARKER)) : 1f;
    }

    /** Recognizes fluid blocks without reclassifying waterlogged solid blocks as full water voxels. */
    public static boolean isWaterBlock(String key, boolean hasFluid) {
        if (!hasFluid || key == null) return false;
        int separator = key.indexOf(':');
        String path = separator >= 0 ? key.substring(separator + 1) : key;
        return path.equals("water") || path.equals("flowing_water") || path.endsWith("_water");
    }

    /** Vanilla flowing-fluid levels 0..7 map to descending heights; falling levels remain full-height. */
    public static float fluidHeightFromStateKey(String stateKey) {
        if (stateKey == null) return 1f;
        int marker = stateKey.indexOf("level=");
        if (marker < 0) return 1f;
        int start = marker + 6, end = start;
        while (end < stateKey.length() && Character.isDigit(stateKey.charAt(end))) end++;
        if (end == start) return 1f;
        try {
            int level = Integer.parseInt(stateKey.substring(start, end));
            if (level >= 8) return 1f;
            return Math.max(0.125f, Math.min(1f, (8f - Math.max(0, level)) / 8f));
        } catch (NumberFormatException ignored) {
            return 1f;
        }
    }

    /** Exact ray distance inside a block-local fluid volume [0,1] x [0,height] x [0,1]. */
    public static float fluidDistance(double ox, double oy, double oz, double dx, double dy, double dz,
                                      int vx, int vy, int vz, double tEnter, double tExit, float height) {
        if (!(tExit > tEnter)) return 0f;
        height = Math.max(0f, Math.min(1f, height));
        if (Math.abs(dy) < 1e-7)
            return oy + dy * tEnter - vy < height - 1e-6 ? (float) (tExit - tEnter) : 0f;
        double a = (vy - oy) / dy;
        double b = (vy + height - oy) / dy;
        double fluidEnter = Math.min(a, b), fluidExit = Math.max(a, b);
        return (float) Math.max(0.0, Math.min(tExit, fluidExit) - Math.max(tEnter, fluidEnter));
    }

    public static float transmittance(float absorption, float distance) {
        if (!Float.isFinite(absorption) || !Float.isFinite(distance)) return 1f;
        return (float) Math.exp(-Math.max(0f, absorption) * Math.max(0f, distance));
    }
}
