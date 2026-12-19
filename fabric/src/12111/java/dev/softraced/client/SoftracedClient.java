package dev.softraced.client;

import dev.softraced.core.*;
import dev.softraced.iris.GpuUploader;
import dev.softraced.iris.PackFiles;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class SoftracedClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Softraced");
    private final SrEngine engine = new SrEngine();
    private final GpuUploader uploader = new GpuUploader();
    private volatile boolean guiActive;
    private final SrWorker worker = new SrWorker(50);
    private String lastPackName;
    private Object lastLevel;
    private boolean configLoaded;
    private Path configDir;
    private boolean keyWasDown, openSettingsNext;
    private long optsStamp = -1;
    private int optsTimer;
    private int failures;
    private static volatile boolean texturesOn = true;

    @Override
    public void onInitializeClient() {
        configDir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
            ClientCommandManager.literal("softraced")
                .then(ClientCommandManager.literal("settings").executes(source -> { openSettingsNext = true; return 1; }))
                .then(ClientCommandManager.literal("reload").executes(source -> {
                    ensureConfig();
                    worker.lock();
                    try { loadConfig(); BlockTextures.clear(); engine.resetWorld(); uploader.invalidate(); }
                    finally { worker.unlock(); }
                    say("Softraced config and resource-pack textures reloaded");
                    return 1;
                }))
                .then(ClientCommandManager.literal("export")
                    .executes(source -> export(engine.config.exportRadius))
                    .then(ClientCommandManager.argument("radius", IntegerArgumentType.integer(1, 127))
                        .executes(source -> export(IntegerArgumentType.getInteger(source, "radius")))))));
        LOG.info("Softraced Minecraft 1.21.11 foundation initialized");
    }

    private final class Level implements WorldView {
        final ClientLevel level;
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Level(ClientLevel level) { this.level = level; }
        public int minY() { return level.getMinY(); }
        public int maxYExclusive() { return level.getMinY() + level.getHeight(); }
        public Object stateAt(int x, int y, int z) { return level.getBlockState(pos.set(x, y, z)); }
        public BlockData describe(Object state) { return SoftracedClient.describe((BlockState) state); }
    }

    static BlockData describe(BlockState state) {
        if (state.isAir()) return BlockData.airBlock();
        String key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        boolean opaque = state.isSolidRender();
        List<double[]> boxes = null;
        if (!opaque) {
            VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (shape.isEmpty()) shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (!shape.isEmpty()) {
                boxes = shape.toAabbs().stream()
                    .map(bb -> new double[]{bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ})
                    .toList();
            }
        }
        BlockData data = new BlockData(key, stateKey(key, state), state.getLightEmission(), false, opaque,
            !state.getFluidState().isEmpty(), state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col, boxes);
        return texturesOn ? BlockTextures.apply(data) : data;
    }

    private static String stateKey(String key, BlockState state) {
        List<String> properties = new ArrayList<>();
        state.getValues().forEach((property, value) ->
            properties.add(property.getName() + "=" + propertyValueName(property, value)));
        return BlockStateKey.format(key, properties);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String propertyValueName(net.minecraft.world.level.block.state.properties.Property property, Comparable value) {
        return property.getName(value);
    }

    private static BlockData held(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) return null;
        return describe(blockItem.getBlock().defaultBlockState());
    }

    private void tick(Minecraft mc) {
        pollSettingsKey(mc);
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
        Vec3 look = player.getViewVector(1.0f);
        PlayerView view = new PlayerView(player.getX(), player.getEyeY(), player.getZ(), look.x, look.y, look.z,
                held(player.getMainHandItem()), held(player.getOffhandItem()),
                player.getMainHandItem().hasFoil(), player.getOffhandItem().hasFoil());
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
            } else if (++optsTimer % 40 == 0) refreshPackOptions(false);
            engine.tick(new Level(level), view);
        } finally {
            worker.unlock();
        }
        uploader.tick(engine);
    }

    private void ensureConfig() {
        if (configLoaded) return;
        configLoaded = true;
        loadConfig();
    }

    private String readConfigFile(String name) {
        try {
            Path file = configDir.resolve(name);
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            LOG.warn("Could not read {}", name, e);
            return null;
        }
    }

    private void loadConfig() {
        Path file = configDir.resolve("softraced.json");
        try {
            if (Files.isRegularFile(file)) {
                try (Reader reader = Files.newBufferedReader(file)) { engine.setConfig(reader); }
            } else {
                Files.writeString(file, engine.config.toJson());
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read softraced.json", e);
        }
        engine.loadMaterials(readConfigFile("softraced_materials.json"));
        loadAllModels();
    }

    private void loadAllModels() {
        engine.clearModels();
        for (var entry : PackFiles.readVoxModels().entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(entry.getValue())); }
            catch (RuntimeException ex) { LOG.warn("Shader-pack model {} failed", entry.getKey(), ex); }
        }
        Path models = configDir.resolve("softraced_models");
        for (var entry : engine.config.blockModels.entrySet()) {
            try { engine.setModel(entry.getKey(), VoxFormat.read(Files.readAllBytes(models.resolve(entry.getValue())))); }
            catch (IOException | RuntimeException ex) { LOG.warn("Custom model {} -> {} failed", entry.getKey(), entry.getValue(), ex); }
        }
    }

    private void pollSettingsKey(Minecraft mc) {
        try {
            if (openSettingsNext && mc.screen == null) {
                openSettingsNext = false;
                mc.setScreen(settingsScreen(null));
                return;
            }
            int key = engine.config.settingsKey;
            if (key <= 0 || mc.screen != null) { keyWasDown = false; return; }
            boolean down = GLFW.glfwGetKey(mc.getWindow().handle(), key) == GLFW.GLFW_PRESS;
            if (down && !keyWasDown) mc.setScreen(settingsScreen(null));
            keyWasDown = down;
        } catch (Throwable t) { keyWasDown = false; }
    }

    private Screen settingsScreen(Screen parent) {
        ensureConfig();
        return new SettingsScreen(parent, new SettingsModel(engine.config, SrLayout.wide(), engine.packControlled()),
            this::saveSettings, packStatus());
    }

    private void refreshPackOptions(boolean force) {
        try {
            Path file = PackFiles.optionsFile();
            long stamp = file != null && Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : 0;
            if (!force && stamp == optsStamp) return;
            optsStamp = stamp;
            var defaults = PackOptions.parseDefaults(PackFiles.read("shaders/Settings.glsl").orElse(null));
            var overrides = stamp != 0 ? new HashMap<>(PackOptions.parseOverrides(Files.readString(file, StandardCharsets.UTF_8))) : new HashMap<String, String>();
            // Shaderpack defaults must not override the user's migrated Softraced performance settings.
            overrides.keySet().retainAll(defaults.keySet());
            engine.applyPackOptions(overrides);
        } catch (IOException | RuntimeException ignored) { }
    }

    private void saveSettings(SettingsModel model) {
        worker.lock();
        boolean restart;
        try { restart = model.apply(engine); }
        finally { worker.unlock(); }
        try { Files.writeString(configDir.resolve("softraced.json"), model.json()); }
        catch (IOException e) { LOG.warn("Could not save softraced.json", e); }
        if (restart) say("Window size changes after restart");
    }

    private String packStatus() {
        return lastPackName == null
            ? "Shader pack: none active"
            : "Shader pack: " + lastPackName;
    }

    private int export(int radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return 0;
        try {
            BlockPos pos = mc.player.blockPosition();
            byte[] vox;
            worker.lock();
            try { vox = engine.exportVox(new Level(mc.level), pos.getX(), pos.getY(), pos.getZ(), radius); }
            finally { worker.unlock(); }
            Path dir = configDir.resolve("softraced_exports");
            Files.createDirectories(dir);
            Path file = dir.resolve("export_" + System.currentTimeMillis() + ".vox");
            Files.write(file, vox);
            say("Exported " + (vox.length / 1024) + " KB to " + file);
            return 1;
        } catch (IOException | RuntimeException e) {
            say("Export failed: " + e);
            return 0;
        }
    }

    private static void say(String message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal("[Softraced] " + message), false);
    }
}
