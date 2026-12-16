package dev.softraced.core;

import com.google.gson.*;
import java.io.Reader;
import java.util.*;

/**
 * Reads Softraced light definitions:
 *   { "format":"softraced", "lights": { "minecraft:torch": { "color":"#rrggbb", "intensity":n,
 *     "radius":n, "traced":true } } }
 */
public final class LightDefinitions {
    public record Light(float r, float g, float b, float intensity, float radius, boolean traced) {}

    private final Map<String, Light> byBlock = new HashMap<>();       // key: "ns:block" (all states)
    private final Map<String, Light> byState = new HashMap<>();       // key: "ns:block[props]" (specific states)

    public static LightDefinitions parse(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        if (!root.has("format") || !"softraced".equals(root.get("format").getAsString())) {
            throw new JsonParseException("Light definitions must declare format \"softraced\"");
        }
        JsonElement lightsElement = root.get("lights");
        if (lightsElement == null || !lightsElement.isJsonObject()) {
            throw new JsonParseException("Light definitions must contain a \"lights\" object");
        }
        LightDefinitions out = new LightDefinitions();
        for (var entry : lightsElement.getAsJsonObject().entrySet()) {
            JsonObject light = entry.getValue().getAsJsonObject();
            float[] rgb = resolveColor(light.get("color"));
            float intensity = resolveNumber(light.get("intensity"), 100f);
            float radius = resolveNumber(light.get("radius"), 15f);
            boolean traced = !light.has("traced") || light.get("traced").getAsBoolean();
            Light value = new Light(rgb[0], rgb[1], rgb[2], intensity, radius, traced);
            String id = entry.getKey();
            if (id.contains("[")) out.byState.put(id, value);
            else out.byBlock.put(id, value);
        }
        return out;
    }

    /** @param stateKey e.g. "minecraft:campfire[lit=true]" or null if unknown; @param blockKey "minecraft:campfire" */
    public Light lookup(String blockKey, String stateKey) {
        if (stateKey != null) { Light l = byState.get(stateKey); if (l != null) return l; }
        return byBlock.get(blockKey);
    }

    /** Entries of {@code other} replace entries of this definition set (user overrides). */
    public void putAll(LightDefinitions other) {
        for (String blockKey : other.byBlock.keySet()) byState.keySet().removeIf(k -> k.startsWith(blockKey + "["));   // block-wide override wins over old per-state entries
        byBlock.putAll(other.byBlock); byState.putAll(other.byState);
    }

    public int size() { return byBlock.size() + byState.size(); }
    public Collection<String> stateKeys() { return byState.keySet(); }

    private static float resolveNumber(JsonElement e, float fallback) {
        if (e == null || e.isJsonNull()) return fallback;
        if (e.getAsJsonPrimitive().isNumber()) return e.getAsFloat();
        return Float.parseFloat(e.getAsString());
    }

    private static float[] resolveColor(JsonElement e) {
        if (e == null || e.isJsonNull()) return new float[]{1, 1, 1};
        String s = e.getAsString();
        if (s.startsWith("#") && s.length() == 7) {
            int v = Integer.parseInt(s.substring(1), 16);
            return new float[]{((v >> 16) & 255) / 255f, ((v >> 8) & 255) / 255f, (v & 255) / 255f};
        }
        return new float[]{1, 1, 1};
    }
}
