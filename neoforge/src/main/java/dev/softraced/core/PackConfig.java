package dev.softraced.core;

import java.io.*;
import java.util.*;

/**
 * Reads the photonics.* keys of a pack's shaders.properties. Only plain "key = value" lines are
 * understood; preprocessor lines (#if/#define) and option macros (e.g. "= PHOTONICS_MAX_LIGHTS")
 * must be resolved by the pack loader first (Vitrail already does this when it reads the pack) -
 * unresolved identifiers are ignored and the defaults below are used.
 */
public final class PackConfig {
    public boolean enabled = true;
    public String lightingMode = "SIMPLE";   // SIMPLE | RESTIR
    public String alphaMode = "BLOCK";       // NONE | BLOCK | VOXEL
    public int maxLights = 1000;
    public boolean handheldLight = true;
    public boolean separateHandheldRays = true;
    public int maxSamples = 20;

    public static PackConfig parse(Reader reader) throws IOException {
        PackConfig c = new PackConfig();
        BufferedReader br = new BufferedReader(reader);
        String line, pending = "";
        while ((line = br.readLine()) != null) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            if (t.endsWith("\\")) { pending += t.substring(0, t.length() - 1) + " "; continue; }
            t = pending + t; pending = "";
            int eq = t.indexOf('=');
            if (eq < 0) continue;
            String key = t.substring(0, eq).trim(), val = t.substring(eq + 1).trim();
            switch (key) {
                case "photonics.enabled" -> c.enabled = parseBool(val, c.enabled);
                case "photonics.lightingMode" -> { if (val.equalsIgnoreCase("SIMPLE") || val.equalsIgnoreCase("RESTIR")) c.lightingMode = val.toUpperCase(Locale.ROOT); }
                case "photonics.alphaMode" -> { if (val.matches("(?i)NONE|BLOCK|VOXEL")) c.alphaMode = val.toUpperCase(Locale.ROOT); }
                case "photonics.maxLights" -> c.maxLights = parseInt(val, c.maxLights);
                case "photonics.enableHandheldLight" -> c.handheldLight = parseBool(val, c.handheldLight);
                case "photonics.useSeparateHandheldRays" -> c.separateHandheldRays = parseBool(val, c.separateHandheldRays);
                case "photonics.maxSamples" -> c.maxSamples = parseInt(val, c.maxSamples);
                default -> {}
            }
        }
        return c;
    }

    private static boolean parseBool(String v, boolean d) {
        return switch (v.toLowerCase(Locale.ROOT)) { case "true" -> true; case "false" -> false; default -> d; };
    }
    private static int parseInt(String v, int d) { try { return Integer.parseInt(v); } catch (NumberFormatException e) { return d; } }
}
