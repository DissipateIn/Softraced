package dev.softraced.client;

import dev.softraced.core.*;
import dev.softraced.vitrail.GpuUploader;
import dev.softraced.vitrail.PackFiles;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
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
 * Softraced client entrypoint (this copy: Vitrail 0.13+ / Minecraft 26.2, Vulkan backend; the fabric/ copy is Iris / 26.3). All logic lives in
 * dev.softraced.core.SrEngine (3D block shapes, lights + per-chunk limit, handheld lights, .vox models/export); this class only
 * adapts the world/player and uploads through Iris.
 *
 * STATUS: the Minecraft-facing calls below are written from memory of the 26.x Mojang-named API and were NOT compiled
 * (no Minecraft jar available). Version-fragile members go through Compat (reflection). The Vitrail-facing part (vitrail/*) is
 * written from Vitrail 0.13.0 source and not yet run in-game.
 */
public final class SoftracedClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Softraced");

    private static SoftracedClient INSTANCE;
    private final SrEngine engine = new SrEngine();
    private final GpuUploader uploader = new GpuUploader();
    private String lastPackName;
    private int nativeVoxFingerprint = 1;
    private Object lastLevel;
    private volatile int failures;
    private boolean configLoaded;
    private Path configDir;

    @Override
    public void onInitializeClient() {
        try {
            configDir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
            INSTANCE = this;
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
            ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> dispatcher.register(
                    ClientCommands.literal("softraced")
                            .then(ClientCommands.literal("settings").executes(c -> { openSettingsNext = true; return 1; }))
                            .then(ClientCommands.literal("reload").executes(c -> { ensureConfig(); worker.lock(); try { loadConfig(); BlockTextures.clear(); engine.resetWorld(); uploader.invalidate(); } finally { worker.unlock(); } say("Softraced config and resource-pack textures reloaded"); return 1; }))
                            .then(ClientCommands.literal("export")
                                    .executes(c -> export(engine.config.exportRadius))
                                    .then(ClientCommands.argument("radius", IntegerArgumentType.integer(1, 127)).executes(c -> export(IntegerArgumentType.getInteger(c, "radius")))))));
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
        public float fluidHeight(Object s, BlockData data, int x, int y, int z) {
            if (data == null || !data.fluid()) return 0f;
            float nativeHeight = FluidGeometry.nativeHeight(s, level, pos.set(x, y, z));
            return Float.isFinite(nativeHeight) ? nativeHeight : WorldView.super.fluidHeight(data, x, y, z);
        }
    }

    /** Mirrors config textureColors (read by the static describe). */
    private static volatile boolean texturesOn = true;

    static BlockData describe(BlockState state) {
        if (state.isAir()) return BlockData.airBlock();
        String key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        boolean opaque = Compat.isOpaqueCube(state);
        List<double[]> boxes = opaque ? null : Compat.collisionBoxes(state, SrEngine.wantsOutline(key));
        BlockData d = new BlockData(key, stateKey(key, state), state.getLightEmission(), false, opaque, Compat.hasFluid(state), Compat.mapColor(state, null, BlockPos.ZERO), boxes);
        return texturesOn ? BlockTextures.apply(d) : d;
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
        if (level == null || player == null) {
            worker.start(() -> {});
            if (lastLevel != null) { lastLevel = null; uploader.invalidate(); }
            return;
        }
        ensureConfig();
        engine.setAsyncSnapshotProcessing(true);
        worker.start(() -> { engine.scene.enabled = !guiActive; engine.processPendingSnapshots(); uploader.publish(uploader.prepare(engine)); });
        // Menus still render the 3D world behind their UI. Stop the shader's full-screen
        // Softraced passes explicitly; skipping scans/uploads alone leaves the old active
        // scene SSBO in place and keeps all ray-tracing compute passes running.
        if (mc.gui.screen() != null) {
            guiActive = true;
            if (worker.tryLock()) {
                try { engine.scene.enabled = false; } finally { worker.unlock(); }
            }
            uploader.tick(engine); // publish the inactive flag in the scene SSBO
            return;
        }
        guiActive = false;
        texturesOn = engine.config.textureColors();
        Vec3 look = player.getViewVector(1.0f);
        PlayerView view = new PlayerView(player.getX(), player.getEyeY(), player.getZ(), look.x(), look.y(), look.z(),
                held(Compat.mainHand(player)), held(Compat.offHand(player)),
                Compat.hasEnchantmentGlint(Compat.mainHand(player)), Compat.hasEnchantmentGlint(Compat.offHand(player)));
        if (!worker.tryLock()) {
            uploader.tick(engine); // keep render-thread uploads flowing; skip this scan tick instead of blocking the frame
            return;
        }
        try {
            engine.scene.enabled = true;
            if (level != lastLevel) { lastLevel = level; engine.onWorldChanged(); uploader.invalidate(); }
            String pack = PackFiles.currentPackName();
            if (!Objects.equals(pack, lastPackName)) {
                lastPackName = pack;
                engine.loadPack(PackFiles.read("shaders/softraced_lights.json").orElse(null), readConfigFile("softraced_lights.json"));
                loadAllModels();
                uploader.invalidate();
                refreshPackOptions(true);
            } else if (++optsTimer % 40 == 0) { refreshPackOptions(false); refreshNativeVoxModels(); }
            engine.tick(new Level(level), view);
        } finally {
            worker.unlock();
        }
        uploader.tick(engine);
    }

    // Serializes engine mutations with commands and settings; never runs world access on a worker.
    private volatile boolean guiActive;
    private final SrWorker worker = new SrWorker(50);


    // ---------------------------------------------------------------- settings screen (K key by default; "settingsKey" in softraced.json)
    private boolean keyWasDown, openSettingsNext;

    private void ensureConfig() { if (!configLoaded) { configLoaded = true; loadConfig(); } }

    private void pollSettingsKey(Minecraft mc) {
        try {
            if (openSettingsNext && mc.gui.screen() == null) { openSettingsNext = false; mc.setScreenAndShow(settingsScreen(null)); return; }
            int key = engine.config.settingsKey;
            // Minecraft 26.x: the current screen is mc.gui.screen(), screens are opened with setScreenAndShow, keys polled with InputConstants.isKeyDown
            if (key <= 0 || mc.gui.screen() != null) { keyWasDown = false; return; }
            long wnd = Compat.windowHandle(mc);
            boolean down = wnd != 0 && org.lwjgl.glfw.GLFW.glfwGetKey(wnd, key) == org.lwjgl.glfw.GLFW.GLFW_PRESS;   // 26.2: InputConstants.isKeyDown takes a Window, so poll GLFW directly
            if (down && !keyWasDown) mc.setScreenAndShow(settingsScreen(null));
            keyWasDown = down;
        } catch (Throwable t) { keyWasDown = false; }
    }

    private Screen settingsScreen(Screen parent) {
        ensureConfig();
        return new SettingsScreen(parent, new SettingsModel(engine.config, SrLayout.wide(), engine.packControlled()), this::saveSettings, packStatus());
    }

    /** Used by the Mod Menu integration ("Configure" button). */
    static Screen openSettings(Screen parent) { return INSTANCE == null ? parent : INSTANCE.settingsScreen(parent); }

    private int export(int radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return 0;
        try {
            BlockPos p = mc.player.blockPosition();
            byte[] vox;
            worker.lock();
            try { vox = engine.exportVox(new Level(mc.level), p.getX(), p.getY(), p.getZ(), radius); } finally { worker.unlock(); }
            Path dir = configDir.resolve("softraced_exports"); Files.createDirectories(dir);
            Path f = dir.resolve("export_" + System.currentTimeMillis() + ".vox");
            Files.write(f, vox);
            say("Exported " + vox.length / 1024 + " KB to " + f);
            return 1;
        } catch (IOException | RuntimeException ex) { say("Export failed: " + ex); return 0; }
    }

    private static void say(String msg) { var p = Minecraft.getInstance().player; if (p != null) p.sendSystemMessage(Component.literal("[Softraced] " + msg)); }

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
            var ov = st != 0 ? new HashMap<>(PackOptions.parseOverrides(Files.readString(f, StandardCharsets.UTF_8))) : new HashMap<String, String>();
            // Shaderpack defaults must not override the user's migrated Softraced performance settings.
            ov.keySet().retainAll(defs.keySet());
            int n = engine.applyPackOptions(ov);
            if (force && n > 0) LOG.info("Shader pack controls {} Softraced settings in its own menu", n);
        } catch (IOException | RuntimeException e) { /* keep the previous values */ }
    }

    private void saveSettings(SettingsModel m) {
        boolean restart;
        worker.lock();
        try { restart = m.apply(engine); } finally { worker.unlock(); }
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
        engine.loadMaterials(readConfigFile("softraced_materials.json"));
        loadAllModels();
    }

    private void loadAllModels() {
        loadAllModels(BlockTextures.readNativeVoxModels());
    }

    /** Native resource-pack models are lower priority than the active shaderpack, and user config wins over both. */
    private void loadAllModels(Map<String, byte[]> nativeModels) {
        engine.clearModels();
        for (var entry : nativeModels.entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(entry.getValue())); }
            catch (RuntimeException ex) { LOG.warn("Resource-pack model {} failed: {}", entry.getKey(), ex.toString()); }
        }
        nativeVoxFingerprint = nativeVoxFingerprint(nativeModels);
        for (var entry : PackFiles.readVoxModels().entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(entry.getValue())); }
            catch (RuntimeException ex) { LOG.warn("Shader-pack model {} failed: {}", entry.getKey(), ex.toString()); }
        }
        Path models = configDir.resolve("softraced_models");
        for (var entry : engine.config.blockModels.entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(Files.readAllBytes(models.resolve(entry.getValue())))); }
            catch (IOException | RuntimeException ex) { LOG.warn("Custom model {} -> {} failed: {}", entry.getKey(), entry.getValue(), ex.toString()); }
        }
    }

    private static int nativeVoxFingerprint(Map<String, byte[]> models) {
        int hash = 1;
        var keys = new ArrayList<>(models.keySet());
        Collections.sort(keys);
        for (String key : keys) {
            hash = 31 * hash + key.hashCode();
            hash = 31 * hash + Arrays.hashCode(models.get(key));
        }
        return hash;
    }

    /** Detect resource-pack reloads and on-disk model changes without rescanning the world every tick. */
    private void refreshNativeVoxModels() {
        var models = BlockTextures.readNativeVoxModels();
        int fingerprint = nativeVoxFingerprint(models);
        if (fingerprint == nativeVoxFingerprint) return;
        loadAllModels(models);
        engine.resetWorld();
        uploader.invalidate();
        LOG.info("Reloaded {} native resource-pack voxel models", models.size());
    }

    /** "minecraft:campfire[facing=north,lit=true]" - properties are sorted alphabetically. */
    private static String stateKey(String blockKey, BlockState state) {
        var values = Compat.stateValues(state);
        if (values.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        for (var e : values.entrySet()) parts.add(Compat.propertyName(e.getKey()) + "=" + Compat.propertyValueName(e.getKey(), e.getValue()));
        Collections.sort(parts);
        return blockKey + "[" + String.join(",", parts) + "]";
    }
}
