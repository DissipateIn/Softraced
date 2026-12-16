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
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public final class SoftracedClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Softraced");
    private final SrEngine engine = new SrEngine();
    private final GpuUploader uploader = new GpuUploader();
    private final SrWorker worker = new SrWorker(50);
    private String lastPackName;
    private Object lastLevel;
    private boolean configLoaded;
    private Path configDir;
    private volatile Object mtLevelRef;
    private volatile PlayerView mtView;

    @Override
    public void onInitializeClient() {
        configDir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        LOG.info("Softraced Minecraft 1.21.11 foundation initialized");
    }

    private final class Level implements WorldView {
        final ClientLevel level;
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Level(ClientLevel level) { this.level = level; }
        public int minY() { return level.getMinBuildHeight(); }
        public int maxYExclusive() { return level.getMaxBuildHeight(); }
        public Object stateAt(int x, int y, int z) { return level.getBlockState(pos.set(x, y, z)); }
        public BlockData describe(Object state) { return SoftracedClient.describe((BlockState) state); }
    }

    static BlockData describe(BlockState state) {
        if (state.isAir()) return BlockData.airBlock();
        String key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        boolean opaque = state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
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
        return new BlockData(key, stateKey(key, state), state.getLightEmission(), false, opaque,
            !state.getFluidState().isEmpty(), state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col, boxes);
    }

    private static String stateKey(String key, BlockState state) {
        StringBuilder out = new StringBuilder(key);
        state.getValues().forEach((property, value) ->
            out.append('|').append(property.getName()).append('=').append(property.getName(value)));
        return out.toString();
    }

    private static BlockData held(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) return null;
        return describe(blockItem.getBlock().defaultBlockState());
    }

    private void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        var player = mc.player;
        if (level == null || player == null) { mtLevelRef = null; return; }
        ensureConfig();
        boolean mt = engine.config.multiThread;
        Vec3 look = player.getViewVector(1.0f);
        PlayerView view = new PlayerView(player.getX(), player.getEyeY(), player.getZ(),
            look.x, look.y, look.z,
            held(player.getMainHandItem()), held(player.getOffhandItem()));

        boolean locked;
        if (mt) {
            locked = worker.tryLock();
        } else {
            if (worker.isRunning()) worker.stop();
            worker.lock();
            locked = true;
        }
        if (locked) {
            try {
                mtLevelRef = level;
                if (level != lastLevel) { lastLevel = level; engine.onWorldChanged(); }
                String pack = PackFiles.currentPackName();
                if (!Objects.equals(pack, lastPackName)) {
                    lastPackName = pack;
                    engine.loadPack(PackFiles.read("shaders/ph_lights.json").orElse(null),
                        readConfig("softraced_lights.json"),
                        PackFiles.read("shaders/shaders.properties").orElse(null));
                    uploader.invalidate();
                }
                if (!mt) engine.tick(new Level(level), view);
            } finally {
                worker.unlock();
            }
        }
        if (mt) {
            mtView = view;
            worker.start(this::workerStep);
            if (uploader.syncHolder()) uploader.uploadPending();
        } else {
            uploader.tick(engine);
        }
    }

    private void workerStep() {
        Object level = mtLevelRef;
        PlayerView view = mtView;
        if (level == null || view == null) return;
        engine.tick(new Level((ClientLevel) level), view);
        uploader.publish(uploader.prepare(engine));
    }

    private void ensureConfig() {
        if (configLoaded) return;
        configLoaded = true;
        readConfig("softraced.json");
    }

    private String readConfig(String name) {
        try {
            Path file = configDir.resolve(name);
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            LOG.warn("Could not read {}", name, e);
            return null;
        }
    }

    private static void say(String message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.literal("[Softraced] " + message));
    }
}
