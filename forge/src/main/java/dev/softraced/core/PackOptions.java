package dev.softraced.core;

import java.util.*;
import java.util.regex.*;

/**
 * Softraced settings that a shader pack exposes in ITS OWN settings menu. A Softraced-compatible pack declares options named SR_MOD_*
 * (in its Settings.glsl and a screen in shaders.properties); the mod reads their values - defaults from the pack's Settings.glsl, the player's
 * choices from Iris's options file shaderpacks/&lt;pack&gt;.txt - and applies them. No mixins into the shader menu are needed.
 */
public final class PackOptions {
    private PackOptions() {}
    public static final String PERF = "SR_MOD_PERF_MODE", TRACE = "SR_MOD_TRACE_RADIUS", LIGHTS = "SR_MOD_LIGHTS_PER_CHUNK",
            HANDHELD = "SR_MOD_HANDHELD_LIGHTS", SCAN = "SR_MOD_BLOCK_UPDATE_SPEED", TINT = "SR_MOD_FOLIAGE_TINT", TEXTURES = "SR_MOD_TEXTURE_COLORS";

    private static final Pattern DEFINE = Pattern.compile("^\\s*(//)?\\s*#define\\s+(SR_MOD_[A-Z_]+)\\s*([^\\s/]*)");

    /** Default values declared in the pack's Settings.glsl ("#define X" = true, "//#define X" = false, "#define X 3" = 3). */
    public static Map<String, String> parseDefaults(String glsl) {
        Map<String, String> m = new LinkedHashMap<>();
        if (glsl == null) return m;
        for (String line : glsl.split("\\R")) {
            Matcher x = DEFINE.matcher(line);
            if (!x.find()) continue;
            boolean commented = x.group(1) != null;
            String val = x.group(3);
            m.put(x.group(2), commented ? "false" : (val == null || val.isEmpty() ? "true" : val));
        }
        return m;
    }

    /** The player's choices from Iris's options file (KEY=value lines). Only SR_MOD_ keys are kept. */
    public static Map<String, String> parseOverrides(String txt) {
        Map<String, String> m = new LinkedHashMap<>();
        if (txt == null) return m;
        for (String line : txt.split("\\R")) {
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i).trim();
            if (k.startsWith("SR_MOD_")) m.put(k, line.substring(i + 1).trim());
        }
        return m;
    }

    public static Map<String, String> merge(Map<String, String> defaults, Map<String, String> overrides) {
        Map<String, String> m = new LinkedHashMap<>(defaults);
        m.putAll(overrides);
        return m;
    }

    static Integer asInt(String v) {
        if (v == null) return null;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return null; }
    }
    static Integer asBool(String v) {
        if (v == null) return null;
        String t = v.trim().toLowerCase(Locale.ROOT);
        if (t.equals("true") || t.equals("1")) return 1;
        if (t.equals("false") || t.equals("0")) return 0;
        return null;
    }
}
