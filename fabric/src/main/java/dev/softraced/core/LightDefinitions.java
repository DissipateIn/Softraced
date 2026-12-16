package dev.softraced.core;

import com.google.gson.*;
import java.io.Reader;
import java.util.*;

/**
 * Reads Softraced native light definitions:
 *   { "format":"softraced", "lights": { "minecraft:torch": { "color":"#rrggbb", "intensity":n,
 *     "radius":n, "traced":true } } }
 *
 * Legacy-compatible Photonics-style ph_lights.json remains supported:
 *   { "defines": { "colors":{name:"#rrggbb"}, "intensities":{name:n}, "radii":{...}, "falloffs":{...} },
 *     "lights": { "<namespace>": { radius, falloff, is_traced, overrides: { name: { color, intensity, blocks:[...] } } } } }
 * Values written as "*name" refer to an entry in "defines". Block entries are "namespace:block" or
 * "namespace:block[prop=value,...]" strings, or objects {"value": "...", "priority": n}.
 * Entries marked "disabled" style overrides are skipped (not light sources).
 */
public final class LightDefinitions {
    public record Light(float r, float g, float b, float intensity, float radius, boolean traced) {}

    private final Map<String, Light> byBlock = new HashMap<>();       // key: "ns:block" (all states)
    private final Map<String, Light> byState = new HashMap<>();       // key: "ns:block[props]" (specific states)

    public static LightDefinitions parse(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        JsonObject defines = root.has("defines") ? root.getAsJsonObject("defines") : new JsonObject();
        LightDefinitions out = new LightDefinitions();
        JsonObject lights = root.getAsJsonObject("lights");
        if ("softraced".equals(root.has("format") ? root.get("format").getAsString() : null)) {
            return parseNative(out, lights);
        }
        for (var nsEntry : lights.entrySet()) {
            JsonObject ns = nsEntry.getValue().getAsJsonObject();
            float defRadius = resolveNumber(defines, "radii", ns.get("radius"), 15f);
            boolean traced = !ns.has("is_traced") || ns.get("is_traced").getAsBoolean();
            if (!ns.has("overrides")) continue;
            for (var ov : ns.getAsJsonObject("overrides").entrySet()) {
                String name = ov.getKey();
                if (name.toLowerCase(Locale.ROOT).contains("disabled")) continue;
                JsonObject o = ov.getValue().getAsJsonObject();
                if (!o.has("blocks")) continue;
                float[] rgb = resolveColor(defines, o.get("color"));
                float intensity = resolveNumber(defines, "intensities", o.get("intensity"), 100f);
                float radius = o.has("radius") ? resolveNumber(defines, "radii", o.get("radius"), defRadius) : defRadius;
                Light light = new Light(rgb[0], rgb[1], rgb[2], intensity, radius, traced);
                for (JsonElement b : o.getAsJsonArray("blocks")) {
                    String id = b.isJsonObject() ? b.getAsJsonObject().get("value").getAsString() : b.getAsString();
                    if (id.contains("[")) out.byState.put(id, light);
                    else out.byBlock.put(id, light);
                }
            }
        }
        return out;
    }

    private static LightDefinitions parseNative(LightDefinitions out, JsonObject lights) {
        for (var entry : lights.entrySet()) {
            JsonObject light = entry.getValue().getAsJsonObject();
            float[] rgb = resolveColor(null, light.has("color") ? light.get("color") : null);
            float intensity = light.has("intensity") ? light.get("intensity").getAsFloat() : 100f;
            float radius = light.has("radius") ? light.get("radius").getAsFloat() : 15f;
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

    private static float resolveNumber(JsonObject defines, String table, JsonElement e, float fallback) {
        if (e == null || e.isJsonNull()) return fallback;
        if (e.getAsJsonPrimitive().isNumber()) return e.getAsFloat();
        String s = e.getAsString();
        if (s.startsWith("*")) {
            JsonObject t = defines.has(table) ? defines.getAsJsonObject(table) : null;
            if (t != null && t.has(s.substring(1))) return t.get(s.substring(1)).getAsFloat();
            return fallback;                         // "*default" etc. -> caller's default
        }
        try { return Float.parseFloat(s); } catch (NumberFormatException ex) { return fallback; }
    }

    private static float[] resolveColor(JsonObject defines, JsonElement e) {
        if (e == null || e.isJsonNull()) return new float[]{1, 1, 1};
        String s = e.getAsString();
        if (s.startsWith("*")) {
            JsonObject t = defines != null && defines.has("colors") ? defines.getAsJsonObject("colors") : null;
            if (t == null || !t.has(s.substring(1))) return new float[]{1, 1, 1};
            s = t.get(s.substring(1)).getAsString();
        }
        if (s.startsWith("#") && s.length() == 7) {
            int v = Integer.parseInt(s.substring(1), 16);
            return new float[]{((v >> 16) & 255) / 255f, ((v >> 8) & 255) / 255f, (v & 255) / 255f};
        }
        return new float[]{1, 1, 1};
    }
}
