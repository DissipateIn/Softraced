package dev.softraced.client;

import dev.softraced.core.*;
import dev.softraced.iris.GpuUploader;
import dev.softraced.iris.PackFiles;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Softraced client entrypoint (Iris 1.12.3+ / Minecraft 26.3, OpenGL or Vulkan backend). All logic lives in
 * dev.softraced.core.SrEngine (3D block shapes, lights + per-chunk limit, handheld lights, .vox models/export); this class only
 * adapts the world/player and uploads through Iris.
 *
 * STATUS: the Minecraft-facing calls below are written from memory of the 26.x Mojang-named API and were NOT compiled
 * (no Minecraft jar available). Version-fragile members go through Compat (reflection). The Iris-facing part (iris/*) was
 * compile-checked against the real Iris 1.12.3 class files. Expect small signature fixes on the first real build.
 */
public final class SoftracedClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Softraced");

    private final SrEngine engine = new SrEngine();
    private final GpuUploader uploader = new GpuUploader();
    private String lastPackName;
    private Object lastLevel;
    private int failures;
    private boolean configLoaded;
    private Path configDir;

    @Override
    public void onInitializeClient() {
        try {
            configDir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        } catch (Throwable t) { LOG.error("Softraced could not register its tick hook - disabled", t); return; }
        LOG.info("Softraced initialised (voxel window {}x{}x{}, {} pool bricks)", SrLayout.WINDOW_X, SrLayout.WINDOW_Y, SrLayout.WINDOW_Z, SrLayout.MAX_SLOTS);
    }

    private final class Level implements WorldView {
        final ClientLevel level; final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Level(ClientLevel l) { level = l; }
        public int minY() { return Compat.minY(level); }
        public int maxYExclusive() { return Compat.maxY(level) + 1; }
        public Object stateAt(int x, int y, int z) { return level.getBlockState(pos.set(x, y, z)); }
        public BlockData describe(Object s) { return SoftracedClient.describe((BlockState) s); }
    }

    static BlockData describe(BlockState state) {
        if (state.isAir()) return BlockData.airBlock();
        String key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        boolean opaque = Compat.isOpaqueCube(state);
        List<double[]> boxes = opaque ? null : Compat.collisionBoxes(state, SrEngine.wantsOutline(key));
        return new BlockData(key, stateKey(key, state), state.getLightEmission(), false, opaque, Compat.hasFluid(state), Compat.mapColor(state, null, BlockPos.ZERO), boxes);
    }

    private static BlockData held(Object o) {
        if (Compat.isEmptyStack(o) || !(o instanceof net.minecraft.world.item.ItemStack stack) || !(stack.getItem() instanceof BlockItem bi)) return null;
        return describe(bi.getBlock().defaultBlockState());
    }

    private void tick(Minecraft mc) {
        pollSettingsKey(mc);
        if (failures >= 5) return;
        try { tickImpl(mc); }
        catch (Throwable t) {
            if (++failures == 1 || failures == 5) LOG.error("Softraced tick failed ({}/5){}", failures, failures == 5 ? " - disabled until restart" : "", t);
        }
    }

    private void tickImpl(Minecraft mc) {
        ClientLevel level = mc.level;
        var player = mc.player;
        if (level == null || player == null) return;
        ensureConfig();
        if (level != lastLevel) { lastLevel = level; engine.onWorldChanged(); }   // dimension change (also custom/modded dimensions)

        String pack = PackFiles.currentPackName();
        if (!Objects.equals(pack, lastPackName)) {
            lastPackName = pack;
            engine.loadPack(PackFiles.read("shaders/ph_lights.json").orElse(null), readConfigFile("softraced_lights.json"), PackFiles.read("shaders/shaders.properties").orElse(null));
            uploader.invalidate();
            refreshPackOptions(true);
        } else if (++optsTimer % 40 == 0) refreshPackOptions(false);   // picks up changes made in the pack's menu (Iris writes shaderpacks/<pack>.txt on Apply)
        Vec3 look = player.getViewVector(1.0f);
        engine.tick(new Level(level), new PlayerView(player.getX(), player.getEyeY(), player.getZ(), look.x(), look.y(), look.z(),
                held(Compat.mainHand(player)), held(Compat.offHand(player))));
        uploader.tick(engine);
    }

    // ---------------------------------------------------------------- settings screen (K key by default; "settingsKey" in softraced.json)
    private boolean keyWasDown;

    private void ensureConfig() { if (!configLoaded) { configLoaded = true; loadConfig(); } }

    private void pollSettingsKey(Minecraft mc) {
        try {
            int key = engine.config.settingsKey;
            // Minecraft 26.x: the current screen is mc.gui.screen(), screens are opened with setScreenAndShow, keys polled with InputConstants.isKeyDown
            if (key <= 0 || mc.gui.screen() != null) { keyWasDown = false; return; }
            boolean down = com.mojang.blaze3d.platform.InputConstants.isKeyDown(key);
            if (down && !keyWasDown) { ensureConfig(); mc.setScreenAndShow(new SettingsScreen(null, new SettingsModel(engine.config, SrLayout.wide(), engine.packControlled()), this::saveSettings, packStatus())); }
            keyWasDown = down;
        } catch (Throwable t) { keyWasDown = false; }
    }

    private String packStatus() {
        if (lastPackName == null) return "Shader pack: none active (Softraced idle)";
        return "Shader pack: " + lastPackName + (uploader.isLive() ? " - Softraced active" : " - no Softraced support detected")
                + (engine.packControlled().isEmpty() ? "" : " (" + engine.packControlled().size() + " settings from pack menu)");
    }

    // ---- settings that the shader pack shows in its own menu (SR_MOD_* options) ----
    private long optsStamp = -1;
    private int optsTimer;

    private void refreshPackOptions(boolean force) {
        try {
            Path f = PackFiles.optionsFile();
            long st = f != null && Files.isRegularFile(f) ? Files.getLastModifiedTime(f).toMillis() : 0;
            if (!force && st == optsStamp) return;
            optsStamp = st;
            var defs = PackOptions.parseDefaults(PackFiles.read("shaders/Settings.glsl").orElse(null));
            var ov = st != 0 ? PackOptions.parseOverrides(Files.readString(f, StandardCharsets.UTF_8)) : Map.<String, String>of();
            int n = engine.applyPackOptions(PackOptions.merge(defs, ov));
            if (force && n > 0) LOG.info("Shader pack controls {} Softraced settings in its own menu", n);
        } catch (IOException | RuntimeException e) { /* keep the previous values */ }
    }

    private void saveSettings(SettingsModel m) {
        boolean restart = m.apply(engine);
        try { Files.writeString(configDir.resolve("softraced.json"), m.json()); }
        catch (IOException | RuntimeException ex) { LOG.warn("Could not save softraced.json: {}", ex.toString()); }
        if (restart) LOG.info("Wide window changed in settings: restart Minecraft and enable \"Wide Voxel Window\" in the shader pack.");
    }

    private String readConfigFile(String name) {
        try { Path p = configDir.resolve(name); return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : null; }
        catch (IOException | RuntimeException e) { return null; }
    }

    /** config/softraced.json, config/softraced_lights.json (user light overrides), config/softraced_models/*.vox (custom 3D blocks). */
    private void loadConfig() {
        Path cfg = configDir.resolve("softraced.json");
        try {
            if (Files.isRegularFile(cfg)) { try (Reader r = Files.newBufferedReader(cfg)) { engine.setConfig(r); } }
            else Files.writeString(cfg, engine.config.toJson());
        } catch (IOException | RuntimeException e) { LOG.warn("Could not read softraced.json: {}", e.toString()); }
        for (var e : engine.config.blockModels.entrySet()) {
            try { engine.setModel(e.getKey(), VoxFormat.read(Files.readAllBytes(configDir.resolve("softraced_models").resolve(e.getValue())))); }
            catch (IOException | RuntimeException ex) { LOG.warn("Custom model {} -> {} failed: {}", e.getKey(), e.getValue(), ex.toString()); }
        }
    }

    /** "minecraft:campfire[facing=north,lit=true]" - properties alphabetical, as in Photonics-style light files. */
    private static String stateKey(String blockKey, BlockState state) {
        var values = Compat.stateValues(state);
        if (values.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        for (var e : values.entrySet()) parts.add(Compat.propertyName(e.getKey()) + "=" + Compat.propertyValueName(e.getKey(), e.getValue()));
        Collections.sort(parts);
        return blockKey + "[" + String.join(",", parts) + "]";
    }
}
