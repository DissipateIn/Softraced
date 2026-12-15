package dev.softraced.core;

import com.google.gson.*;
import java.io.StringReader;
import java.util.*;

/** Roughness/metalness per block: user file (softraced_materials.json) > resource pack _s texture > built-in guesses. */
public final class MaterialTable {
    private final Map<String, float[]> user = new HashMap<>();

    /** {"minecraft:gold_block": {"roughness": 0.15, "metallic": 1.0}, ...} */
    public void loadUser(String json) {
        user.clear();
        if (json == null) return;
        try {
            for (var e : JsonParser.parseReader(new StringReader(json)).getAsJsonObject().entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                float r = o.has("roughness") ? o.get("roughness").getAsFloat() : 0.9f, m = o.has("metallic") ? o.get("metallic").getAsFloat() : 0f;
                user.put(e.getKey(), new float[]{clamp(r), clamp(m)});
            }
        } catch (RuntimeException ignored) { user.clear(); }
    }
    public int userCount() { return user.size(); }
    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

    /** @param textured material from the resource pack's _s texture, or null */
    public float[] lookup(String key, String path, boolean translucent, float[] textured) {
        float[] u = user.get(key);
        if (u != null) return u;
        if (textured != null) return textured;
        return guess(path, translucent);
    }

    static float[] guess(String path, boolean translucent) {
        if (translucent) return new float[]{0.05f, 0f};
        boolean metalBlock = path.endsWith("_block") && (path.startsWith("iron") || path.startsWith("gold") || path.startsWith("copper") || path.startsWith("netherite"));
        if (metalBlock || path.contains("copper") && !path.contains("ore") || path.equals("anvil") || path.equals("chipped_anvil") || path.equals("damaged_anvil")
                || path.equals("iron_bars") || path.equals("chain") || path.equals("cauldron") || path.equals("hopper") || path.equals("iron_door") || path.equals("iron_trapdoor"))
            return new float[]{0.3f, 1f};
        if (path.equals("diamond_block") || path.equals("emerald_block") || path.equals("lapis_block")) return new float[]{0.3f, 0f};
        if (path.contains("polished") || path.equals("obsidian") || path.equals("crying_obsidian") || path.equals("ice") || path.equals("packed_ice") || path.equals("blue_ice")) return new float[]{0.4f, 0f};
        return new float[]{0.9f, 0f};
    }
}
