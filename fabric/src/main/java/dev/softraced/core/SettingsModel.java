package dev.softraced.core;

/**
 * Logic of the in-game settings screen, independent of Minecraft: a list of cycle-buttons editing a copy of the config.
 * The screen classes (Forge / Fabric) only create one button per entry and call {@link #cycle}/{@link #label}.
 */
public final class SettingsModel {
    public static final int PERF = 0, TRACE = 1, LIGHTS_PER_CHUNK = 2, HANDHELD = 3, SCAN = 4, WIDE = 5, TINT = 6, TEXTURES = 7, MAX_LIGHTS = 8, MULTI = 9, COUNT = 9; // Multi-thread toggle stays hidden until world snapshots are thread-safe.
    private static final int[] LIGHT_STEPS = {5, 10, 20, 40, 60, 100};
    private static final int[] GLOBAL_LIGHT_STEPS = {32, 64, 128, 256, 384, 508};
    private static final int[] TRACE_STEPS = {16, 32, 48, 64, 96, 128, 192, 256};
    private static final int[] SCAN_STEPS = {6, 12, 24, 48, 96};

    public final SrConfig edited;
    private final boolean runningWide;

    private final java.util.Set<Integer> packControlled;

    public SettingsModel(SrConfig current, boolean runningWide) { this(current, runningWide, java.util.Set.of()); }

    /** packControlled: entries whose value comes from the active shader pack's own settings menu (shown disabled). */
    public SettingsModel(SrConfig current, boolean runningWide, java.util.Set<Integer> packControlled) {
        this.edited = current.copy(); this.runningWide = runningWide; this.packControlled = packControlled;
    }

    public boolean isPackControlled(int entry) { return packControlled.contains(entry); }

    private static int next(int[] steps, int v) {
        for (int s : steps) if (s > v) return s;
        return steps[0];
    }

    private int traceCap() { return edited.wideWindow ? 256 : 128; }

    public void cycle(int entry) {
        switch (entry) {
            case PERF -> edited.perfMode = (edited.perfMode + 1) % 3;
            case TRACE -> { int cap = traceCap(), cur = Math.min(edited.traceRadius, cap), n = next(TRACE_STEPS, cur); edited.traceRadius = n > cap ? TRACE_STEPS[0] : n; }
            case LIGHTS_PER_CHUNK -> edited.maxLightsPerChunk = next(LIGHT_STEPS, edited.maxLightsPerChunk);
            case MAX_LIGHTS -> edited.maxLights = next(GLOBAL_LIGHT_STEPS, edited.maxLights);
            case HANDHELD -> edited.handheldLights = !edited.handheldLights;
            case SCAN -> edited.scanColumnsPerTick = next(SCAN_STEPS, edited.scanColumnsPerTick);
            case WIDE -> edited.wideWindow = !edited.wideWindow;
            case TINT -> edited.tintFoliage = !edited.tintFoliage;
            case TEXTURES -> edited.textureColors = !edited.textureColors;
            case MULTI -> edited.multiThread = !edited.multiThread;
            default -> { }
        }
        edited.clamp();
    }

    public String label(int entry) {
        String l = rawLabel(entry);
        return isPackControlled(entry) ? l + " [shader pack]" : l;
    }

    private String rawLabel(int entry) {
        return switch (entry) {
            case PERF -> "Performance mode: " + SrConfig.PERF_NAMES[edited.perfMode];
            case TRACE -> "Lighting trace area: " + Math.min(edited.traceRadius, traceCap()) + " blocks" + (Math.min(edited.traceRadius, traceCap()) == traceCap() ? " (max)" : "");
            case LIGHTS_PER_CHUNK -> "Lights per chunk: " + edited.maxLightsPerChunk;
            case MAX_LIGHTS -> "Global light limit: " + edited.maxLights;
            case HANDHELD -> "Handheld lights: " + (edited.handheldLights ? "ON" : "OFF");
            case SCAN -> "Block update speed: " + edited.scanColumnsPerTick;
            case TINT -> "Grass/leaf tint: " + (edited.tintFoliage ? "ON" : "OFF");
            case TEXTURES -> "Texture colours/PBR: " + (edited.textureColors ? "ON" : "OFF");
            case MULTI -> "Multi-threading: disabled";
            case WIDE -> "Wide window (512): " + (edited.wideWindow ? "ON" : "OFF") + (edited.wideWindow != runningWide ? " (restart)" : "");
            default -> "";
        };
    }

    public String hint(int entry) {
        return (isPackControlled(entry) ? "Set in the shader pack's own settings menu (Softraced page) while this pack is active. " : "") + rawHint(entry);
    }

    private String rawHint(int entry) {
        return switch (entry) {
            case PERF -> "Less CPU/GPU-upload work per tick: fewer rescans, fewer lights, rarer uploads. Lower stutter and latency, changes appear later.";
            case TRACE -> "Radius around you where lighting is traced, independent of render distance. Smaller = less CPU and quicker block updates; blocks/lights beyond it are not traced. More than 128 needs Wide window.";
            case LIGHTS_PER_CHUNK -> "Traced lights kept per 16x16 chunk (higher = more light sources, slower).";
            case MAX_LIGHTS -> "Maximum block lights uploaded per frame. Four slots remain reserved for main-hand, offhand, and their independent enchantment-glint contributions; higher limits increase GPU work and buffer use.";
            case HANDHELD -> "Light from torches/lanterns held in your hands.";
            case SCAN -> "Brick columns rescanned per tick. Higher = block changes show sooner.";
            case MULTI -> "Disabled until Softraced can provide immutable world snapshots; Minecraft world and texture APIs must remain on the client thread.";
            case TINT -> "Green tint on grass and leaves in bounced light (fixed plains-like colour, not the real biome colour).";
            case TEXTURES -> "Per-face colours and roughness/metal data read from the block textures of your resource pack (LabPBR _s textures). Run /softraced reload after changing resource packs.";
            case WIDE -> "512x128x512 voxel window. Also enable \"Wide Voxel Window\" in the shader pack, then restart Minecraft.";
            default -> "";
        };
    }

    public void reset() {
        SrConfig d = new SrConfig();
        edited.copySettingsFrom(d);
    }

    /** Applies to the running engine and returns true if a restart is needed for the window size. */
    public boolean apply(SrEngine engine) { return engine.applySettings(edited); }

    /** Writes the config JSON (all settings incl. the new window size). */
    public String json() { return edited.toJson(); }
}
