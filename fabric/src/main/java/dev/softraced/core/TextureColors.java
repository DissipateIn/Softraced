package dev.softraced.core;

import java.util.*;

/**
 * Per-face colours and PBR-style material data taken from the block textures of the active resource pack.
 * Minecraft-independent: the loader glue supplies a {@link Source} that decodes block textures (textures/block/NAME.png).
 * <ul>
 *   <li>faces: average colour of NAME_top / _side / _bottom (or NAME, NAME_end ...) textures, in sRGB 0xRRGGBB.</li>
 *   <li>material: roughness and metalness averaged from the LabPBR "_s" texture when the resource pack has one
 *       (R = perceptual smoothness, roughness = (1 - R)^2; G >= 230 = metal).</li>
 * </ul>
 */
public final class TextureColors {
    private TextureColors() {}

    /** Decoded texture: ARGB pixels, row-major. Animated textures are vertical strips; only the first square frame is used. */
    public record Tex(int w, int h, int[] argb) {}

    public interface Source {
        Tex load(String namespace, String texturePath);
        /** Text of a resource file below assets/<namespace>/ (e.g. "blockstates/oak_log.json", "models/block/cube_all.json"), or null. */
        default String loadText(String namespace, String path) { return null; }
    }   // texturePath like "block/stone" (no extension)

    private static final Map<String, String> BOTTOM_ALIAS = Map.of("grass_block", "dirt", "podzol", "dirt", "mycelium", "dirt", "dirt_path", "dirt");

    /** Average sRGB colour of the first square frame (alpha-weighted), or -1 if the texture is (nearly) transparent. */
    static int average(Tex t) {
        if (t == null || t.w() <= 0 || t.h() <= 0) return -1;
        int n = Math.min(t.w(), t.h());
        double r = 0, g = 0, b = 0, a = 0;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int p = t.argb()[y * t.w() + x];
            double al = ((p >>> 24) & 255) / 255.0;
            r += ((p >> 16) & 255) * al; g += ((p >> 8) & 255) * al; b += (p & 255) * al; a += al;
        }
        if (a < n * n * 0.2) return -1;
        return (Math.round((float) (r / a)) << 16) | (Math.round((float) (g / a)) << 8) | Math.round((float) (b / a));
    }

    private static int first(Source s, String ns, String... names) {
        for (String nm : names) { int c = average(s.load(ns, "block/" + nm)); if (c >= 0) return c; }
        return -1;
    }

    /** {+X,-X,+Y,-Y,+Z,-Z} sRGB colours, or null if no texture was found for this block. */
    public static int[] faces(Source s, String key) {
        int[] v = ModelVariants.faces(s, key);       // real blockstate/model JSON incl. random variants
        if (v != null) return v;
        int i = key.indexOf(':');
        String ns = i < 0 ? "minecraft" : key.substring(0, i), p = key.substring(i + 1);
        int top = first(s, ns, p + "_top", p + "_end", p + "_up", p);
        int side = first(s, ns, p + "_side", p + "_front", p);
        String alias = BOTTOM_ALIAS.get(p);
        int bottom = first(s, ns, alias != null ? new String[]{alias} : new String[]{p + "_bottom", p + "_end", p + "_down", p + "_top", p});
        if (top < 0 && side < 0 && bottom < 0) return null;
        if (side < 0) side = top >= 0 ? top : bottom;
        if (top < 0) top = side;
        if (bottom < 0) bottom = side;
        return new int[]{side, side, top, bottom, side, side};
    }

    /** {roughness, metallic} from the LabPBR _s texture of this block, or null if the resource pack has none. */
    public static float[] material(Source s, String key) {
        int i = key.indexOf(':');
        String ns = i < 0 ? "minecraft" : key.substring(0, i), p = key.substring(i + 1);
        for (String nm : new String[]{p + "_side_s", p + "_s", p + "_top_s"}) {
            Tex t = s.load(ns, "block/" + nm);
            if (t == null || t.w() <= 0 || t.h() <= 0) continue;
            int n = Math.min(t.w(), t.h());
            double smooth = 0, metal = 0;
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
                int px = t.argb()[y * t.w() + x];
                smooth += ((px >> 16) & 255) / 255.0;
                if (((px >> 8) & 255) >= 230) metal += 1;
            }
            double cnt = (double) n * n, sm = smooth / cnt;
            return new float[]{(float) Math.max(0.02, Math.min(1.0, (1 - sm) * (1 - sm))), (float) (metal / cnt)};
        }
        return null;
    }
}
