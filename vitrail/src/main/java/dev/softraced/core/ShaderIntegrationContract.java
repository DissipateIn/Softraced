package dev.softraced.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Runtime reader for the versioned shader-pack integration manifest. */
public final class ShaderIntegrationContract {
    public static final String CONTRACT_ID = "org.softraced.shader-integration";
    public static final int SUPPORTED_MAJOR = 1;
    private static final String ABI_MAGIC = "0x53520001";
    private static final Map<String, String> KNOWN_FALLBACKS = Map.of(
        "translucent_transmittance", "opaque shadow visibility",
        "restir_direct", "SIMPLE direct-light sampling",
        "restir_gi", "direct lighting without ReSTIR indirect bounce",
        "svgf", "unfiltered lighting output",
        "handheld_shadow_controls", "handheld lights remain unshadowed",
        "enchantment_glint_lighting", "vanilla enchantment glint"
    );

    private ShaderIntegrationContract() {}

    public static final class Assessment {
        private final boolean compatible;
        private final boolean legacy;
        private final String reason;
        private final String version;
        private final Set<String> enabled;
        private final Map<String, String> fallbacks;

        private Assessment(boolean compatible, boolean legacy, String reason, String version,
                           Set<String> enabled, Map<String, String> fallbacks) {
            this.compatible = compatible;
            this.legacy = legacy;
            this.reason = reason;
            this.version = version;
            this.enabled = Set.copyOf(enabled);
            this.fallbacks = Map.copyOf(fallbacks);
        }
        public boolean compatible() { return compatible; }
        public boolean legacy() { return legacy; }
        public String reason() { return reason; }
        public String version() { return version; }
        public Set<String> enabledOptionalCapabilities() { return enabled; }
        public Map<String, String> missingOptionalCapabilities() {
            Map<String, String> missing = new LinkedHashMap<>();
            KNOWN_FALLBACKS.forEach((key, fallback) -> {
                if (!enabled.contains(key)) missing.put(key, fallbacks.getOrDefault(key, fallback));
            });
            return Map.copyOf(missing);
        }
    }

    /** A missing manifest is treated as a legacy pack; existing SSBO-size and scene-magic gates still apply. */
    public static Assessment parse(String json) {
        if (json == null || json.isBlank())
            return new Assessment(true, true, "manifest absent; using legacy SSBO/scene-magic validation",
                    "legacy", Set.of(), Map.of());
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("contract") || !CONTRACT_ID.equals(root.get("contract").getAsString()))
                return incompatible("unknown or missing contract identifier");
            if (!root.has("version")) return incompatible("contract version is missing");
            String version = root.get("version").getAsString();
            String[] parts = version.split("\\.", -1);
            if (parts.length != 3 || !parts[0].matches("[0-9]+") || !parts[1].matches("[0-9]+")
                    || !parts[2].matches("[0-9]+") || Integer.parseInt(parts[0]) != SUPPORTED_MAJOR)
                return incompatible("unsupported contract version " + version + " (supported major " + SUPPORTED_MAJOR + ")");
            JsonObject abi = root.getAsJsonObject("abi");
            if (abi == null || !abi.has("magic") || !ABI_MAGIC.equals(abi.get("magic").getAsString()))
                return incompatible("ABI magic is missing or incompatible");
            JsonObject bindings = abi.getAsJsonObject("ssboBindings");
            Map<String, Integer> expectedBindings = Map.of("faces", 2, "shapes", 3, "brickIndex", 4,
                    "occupancy", 5, "blockIds", 6, "scene", 7, "palette", 8);
            if (bindings == null || bindings.entrySet().size() != expectedBindings.size())
                return incompatible("SSBO binding map is missing or incomplete");
            for (Map.Entry<String, Integer> binding : expectedBindings.entrySet()) {
                JsonElement actual = bindings.get(binding.getKey());
                if (actual == null || !actual.isJsonPrimitive() || !actual.getAsJsonPrimitive().isNumber()
                        || actual.getAsInt() != binding.getValue())
                    return incompatible("SSBO binding mismatch for " + binding.getKey());
            }
            Set<String> required = new LinkedHashSet<>();
            if (root.has("requiredCapabilities")) {
                for (JsonElement value : root.getAsJsonArray("requiredCapabilities"))
                    required.add(value.getAsString());
            }
            Set<String> expected = Set.of("voxel_lighting", "scene_header_validation",
                    "ssbo_size_validation", "render_thread_gpu_upload");
            if (!required.containsAll(expected))
                return incompatible("one or more required capabilities are missing");
            JsonObject optional = root.has("optionalCapabilities") && root.get("optionalCapabilities").isJsonObject()
                    ? root.getAsJsonObject("optionalCapabilities") : new JsonObject();
            Set<String> enabled = new LinkedHashSet<>();
            Map<String, String> fallbacks = new LinkedHashMap<>();
            for (String key : KNOWN_FALLBACKS.keySet()) {
                JsonElement value = optional.get(key);
                if (value == null || !value.isJsonObject()) continue;
                JsonObject declaration = value.getAsJsonObject();
                if (declaration.has("enabled") && declaration.get("enabled").isJsonPrimitive()
                        && declaration.get("enabled").getAsBoolean()) enabled.add(key);
                if (declaration.has("fallback") && declaration.get("fallback").isJsonPrimitive())
                    fallbacks.put(key, declaration.get("fallback").getAsString());
            }
            return new Assessment(true, false, "", version, enabled, fallbacks);
        } catch (RuntimeException ex) {
            return incompatible("malformed integration manifest: " + ex.getMessage());
        }
    }

    private static Assessment incompatible(String reason) {
        return new Assessment(false, false, reason, "", Set.of(), Map.of());
    }
}
