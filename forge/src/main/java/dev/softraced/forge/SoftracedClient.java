package dev.softraced.forge;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.softraced.core.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Forge 1.20.1 + Oculus glue. All logic (scanning, 3D block shapes, lights, per-chunk limit, handheld lights, .vox models and
 * export) lives in dev.softraced.core.SrEngine; this class only supplies the world, the player, files, and the GL upload.
 * Minecraft calls use the 1.20.1 official (Mojang) names; ForgeGradle's reobfJar maps them for production.
 * STATUS: not compiled against Minecraft here (no Forge/MC jars offline) - the first Gradle build is the first compile.
 */
final class SoftracedClient {
    private static SoftracedClient INSTANCE;

    static void init() {
        INSTANCE = new SoftracedClient();
        MinecraftForge.EVENT_BUS.register(INSTANCE);
        // "Config" button of this mod in Forge's Mods menu
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> INSTANCE.settingsScreen(parent)));
        SoftracedForge.LOGGER.info("Softraced (Forge 1.20.1) initialised");
    }

    private final SrEngine engine = new SrEngine();
    private final GlUploader uploader = new GlUploader();
    private final Path configDir = FMLPaths.CONFIGDIR.get();
    private String lastPackName;
    private int nativeVoxFingerprint = 1;
    private Object lastLevel;
    private volatile int failures;
    private boolean configLoaded;

    // ---------------------------------------------------------------- world / player adapters
    private static final class Level implements WorldView {
        final ClientLevel level; final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Level(ClientLevel l) { level = l; }
        public int minY() { return level.getMinBuildHeight(); }
        public int maxYExclusive() { return level.getMaxBuildHeight(); }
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
        var rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String key = rl.toString();
        boolean opaque = state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        List<double[]> boxes = null;
        if (!opaque) {
            VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (shape.isEmpty() && SrEngine.wantsOutline(key)) shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);   // signs, heads, lanterns...
            if (!shape.isEmpty()) {
                boxes = new ArrayList<>();
                for (var bb : shape.toAabbs()) boxes.add(new double[]{bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ});
            }
        }
        BlockData d = new BlockData(key, stateKey(key, state), state.getLightEmission(), false, opaque, !state.getFluidState().isEmpty(),
                state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col, boxes);
        return texturesOn ? BlockTextures.apply(d) : d;
    }

    private static BlockData heldBlock(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem bi)) return null;
        return describe(bi.getBlock().defaultBlockState());
    }

    // ---------------------------------------------------------------- tick
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        pollSettingsKey(Minecraft.getInstance());
        if (failures >= 5) return;
        try { tick(Minecraft.getInstance()); }
        catch (Throwable t) {
            if (++failures == 1 || failures == 5) SoftracedForge.LOGGER.error("Softraced tick failed ({}/5){}", failures, failures == 5 ? " - disabled until restart" : "", t);
        }
    }

    private void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null || !OculusBridge.available()) {
            worker.start(() -> {});
            if (level == null || player == null) {
                if (lastLevel != null) { lastLevel = null; uploader.invalidate(); }
            }
            return;
        }
        ensureConfig();
        engine.setAsyncSnapshotProcessing(true);
        worker.start(() -> { engine.scene.enabled = !guiActive; engine.processPendingSnapshots(); uploader.publish(uploader.prepare(engine)); });
        // Menus still render the 3D world behind their UI. Stop Softraced's compute passes
        // explicitly; skipping scans/uploads alone leaves the previous scene SSBO active.
        if (mc.screen != null) {
            guiActive = true;
            if (worker.tryLock()) {
                try { engine.scene.enabled = false; } finally { worker.unlock(); }
            }
            uploader.tick(engine); // publish the inactive flag in the scene SSBO
            return;
        }
        guiActive = false;
        texturesOn = engine.config.textureColors();
        Vec3 look = player.getViewVector(1.0F);
        PlayerView view = new PlayerView(player.getX(), player.getEyeY(), player.getZ(), look.x, look.y, look.z,
                heldBlock(player.getMainHandItem()), heldBlock(player.getOffhandItem()),
                player.getMainHandItem().hasFoil(), player.getOffhandItem().hasFoil());
        if (!worker.tryLock()) {
            uploader.tick(engine); // keep render-thread uploads flowing; skip this scan tick instead of blocking the frame
            return;
        }
        try {
            engine.scene.enabled = true;
            if (level != lastLevel) { lastLevel = level; engine.onWorldChanged(); uploader.invalidate(); }
            String pack = OculusBridge.currentPackName();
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


    // ---------------------------------------------------------------- settings screen (K key, /softraced settings, Mods menu -> Config)
    private boolean keyWasDown, openSettingsNext;

    private void ensureConfig() { if (!configLoaded) { configLoaded = true; loadConfig(); } }

    private void pollSettingsKey(Minecraft mc) {
        try {
            if (openSettingsNext && mc.screen == null) { openSettingsNext = false; mc.setScreen(settingsScreen(null)); return; }
            int key = engine.config.settingsKey;
            if (key <= 0 || mc.screen != null || mc.getWindow() == null) { keyWasDown = false; return; }
            boolean down = GLFW.glfwGetKey(mc.getWindow().getWindow(), key) == GLFW.GLFW_PRESS;
            if (down && !keyWasDown) mc.setScreen(settingsScreen(null));
            keyWasDown = down;
        } catch (Throwable t) { keyWasDown = false; }
    }

    private Screen settingsScreen(Screen parent) {
        ensureConfig();
        return new SettingsScreen(parent, new SettingsModel(engine.config, SrLayout.wide(), engine.packControlled()), this::saveSettings, packStatus());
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
            var ov = st != 0 ? new HashMap<>(PackOptions.parseOverrides(Files.readString(f, StandardCharsets.UTF_8))) : new HashMap<String, String>();
            // Shaderpack defaults must not override the user's migrated Softraced performance settings.
            ov.keySet().retainAll(defs.keySet());
            int n = engine.applyPackOptions(ov);
            if (force && n > 0) SoftracedForge.LOGGER.info("Shader pack controls {} Softraced settings in its own menu", n);
        } catch (IOException | RuntimeException e) { /* keep the previous values */ }
    }

    private void saveSettings(SettingsModel m) {
        boolean restart;
        worker.lock();
        try { restart = m.apply(engine); } finally { worker.unlock(); }
        try { Files.writeString(configDir.resolve("softraced.json"), m.json()); }
        catch (IOException ex) { SoftracedForge.LOGGER.warn("Could not save softraced.json: {}", ex.toString()); }
        if (restart) say("Window size changes after you restart Minecraft (and enable \"Wide Voxel Window\" in the shader pack).");
    }

    // ---------------------------------------------------------------- config files (config/softraced.json, softraced_lights.json, softraced_models/*.vox)
    private String readConfigFile(String name) {
        try { Path p = configDir.resolve(name); return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : null; }
        catch (IOException e) { return null; }
    }

    private void loadConfig() {
        Path cfg = configDir.resolve("softraced.json");
        try {
            if (Files.isRegularFile(cfg)) { try (Reader r = Files.newBufferedReader(cfg)) { engine.setConfig(r); } }
            else Files.writeString(cfg, engine.config.toJson());          // first start: write the defaults so users can edit them
        } catch (IOException | RuntimeException e) { SoftracedForge.LOGGER.warn("Could not read softraced.json: {}", e.toString()); }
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
            catch (RuntimeException ex) { SoftracedForge.LOGGER.warn("Resource-pack model {} failed: {}", entry.getKey(), ex.toString()); }
        }
        nativeVoxFingerprint = nativeVoxFingerprint(nativeModels);
        for (var entry : PackFiles.readVoxModels().entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(entry.getValue())); }
            catch (RuntimeException ex) { SoftracedForge.LOGGER.warn("Shader-pack model {} failed: {}", entry.getKey(), ex.toString()); }
        }
        Path models = configDir.resolve("softraced_models");
        for (var entry : engine.config.blockModels.entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(Files.readAllBytes(models.resolve(entry.getValue())))); }
            catch (IOException | RuntimeException ex) { SoftracedForge.LOGGER.warn("Custom model {} -> {} failed: {}", entry.getKey(), entry.getValue(), ex.toString()); }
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
        SoftracedForge.LOGGER.info("Reloaded {} native resource-pack voxel models", models.size());
    }

    // ---------------------------------------------------------------- /softraced export [radius]
    @SubscribeEvent
    public void onCommands(RegisterClientCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("softraced")
                .then(Commands.literal("settings").executes(c -> { openSettingsNext = true; return 1; }))
                .then(Commands.literal("reload").executes(c -> { ensureConfig(); worker.lock(); try { loadConfig(); BlockTextures.clear(); engine.resetWorld(); uploader.invalidate(); } finally { worker.unlock(); } say("Softraced config and resource-pack textures reloaded"); return 1; }))
                .then(Commands.literal("export")
                        .executes(c -> export(engine.config.exportRadius))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 127)).executes(c -> export(IntegerArgumentType.getInteger(c, "radius"))))));
    }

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

    private static void say(String s) { var p = Minecraft.getInstance().player; if (p != null) p.sendSystemMessage(Component.literal("[Softraced] " + s)); }

    /** "minecraft:campfire[facing=north,lit=true]" - properties alphabetical. */
    private static String stateKey(String blockKey, BlockState state) {
        var values = state.getValues();
        if (values.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        for (Map.Entry<Property<?>, Comparable<?>> e : values.entrySet()) parts.add(e.getKey().getName() + "=" + valueName(e.getKey(), e.getValue()));
        Collections.sort(parts);
        return blockKey + "[" + String.join(",", parts) + "]";
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String valueName(Property<T> p, Comparable<?> v) { return p.getName((T) v); }
}
