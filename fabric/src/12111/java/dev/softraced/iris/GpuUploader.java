package dev.softraced.iris;

import dev.softraced.core.*;
import dev.softraced.client.SoftracedClient;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

public final class GpuUploader {
    public static final class Packed { final ByteBuffer[] data = new ByteBuffer[9]; }

    private Object lastHolder;
    private final AtomicReference<Packed> pending = new AtomicReference<>();
    private volatile boolean ready, disabled, everUploaded;
    private volatile int epoch;
    private int seenEpoch = -1, ticksSinceFull = 1000, frame;
    private long uploadedVersion = -1;
    private boolean sentFull;
    private int originX, originY, originZ;

    public boolean isLive() { return everUploaded && !disabled; }
    public void invalidate() { pending.set(null); everUploaded = false; epoch++; }

    public boolean syncHolder() {
        Object holder = IrisBridge.holder();
        if (holder == null) { lastHolder = null; ready = false; everUploaded = false; return false; }
        if (holder != lastHolder) {
            lastHolder = holder;
            disabled = false;
            everUploaded = false;
            pending.set(null);
            epoch++;
            ready = sizesMatch(holder);
        }
        return ready && !disabled;
    }

    public void tick(SrEngine engine) {
        if (!syncHolder()) return;
        upload(prepare(engine));
    }

    public Packed prepare(SrEngine engine) {
        if (!ready || disabled) return null;
        VoxelGrid grid = engine.grid;
        BlockPalette palette = engine.palette;
        SceneState scene = engine.scene;
        if (seenEpoch != epoch) { seenEpoch = epoch; uploadedVersion = -1; ticksSinceFull = 1000; sentFull = false; }
        ticksSinceFull++;
        Packed packed = null;
        if (grid.dataVersion() != uploadedVersion && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
            packed = new Packed();
            packed.data[SrLayout.BUF_FACES] = GpuPacker.faces(palette);
            packed.data[SrLayout.BUF_SHAPES] = GpuPacker.shapes(grid.shapes);
            packed.data[SrLayout.BUF_BRICK_INDEX] = GpuPacker.brickIndex(grid);
            packed.data[SrLayout.BUF_OCCUPANCY] = GpuPacker.occupancy(grid);
            packed.data[SrLayout.BUF_BLOCK_IDS] = GpuPacker.blockIds(grid);
            packed.data[SrLayout.BUF_PALETTE] = GpuPacker.palette(palette);
            originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
            uploadedVersion = grid.dataVersion(); ticksSinceFull = 0; sentFull = true;
        }
        if (sentFull) {
            if (packed == null) packed = new Packed();
            scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
            packed.data[SrLayout.BUF_SCENE] = GpuPacker.scene(scene);
        }
        return packed;
    }

    public void publish(Packed packed) {
        if (packed == null) return;
        pending.updateAndGet(old -> {
            if (old == null) return packed;
            for (int i = 0; i < packed.data.length; i++)
                if (packed.data[i] == null) packed.data[i] = old.data[i];
            return packed;
        });
    }

    public void uploadPending() {
        Packed packed = pending.getAndSet(null);
        if (packed != null && ready && !disabled) upload(packed);
    }

    private void upload(Packed packed) {
        if (packed == null) return;
        try {
            for (int i = 0; i < packed.data.length; i++)
                if (packed.data[i] != null) IrisBridge.write(lastHolder, i, packed.data[i]);
            everUploaded = true;
        } catch (Throwable t) {
            if (!disabled) SoftracedClient.LOG.error("Softraced upload failed", t);
            disabled = true;
        }
    }

    private boolean sizesMatch(Object holder) {
        int[] indices = {SrLayout.BUF_FACES, SrLayout.BUF_SHAPES, SrLayout.BUF_BRICK_INDEX,
            SrLayout.BUF_OCCUPANCY, SrLayout.BUF_BLOCK_IDS, SrLayout.BUF_SCENE, SrLayout.BUF_PALETTE};
        long[] wanted = {SrLayout.SIZE_FACES, SrLayout.SIZE_SHAPES, SrLayout.SIZE_BRICK_INDEX,
            SrLayout.SIZE_OCCUPANCY, SrLayout.SIZE_BLOCK_IDS, SrLayout.SIZE_SCENE, SrLayout.SIZE_PALETTE};
        for (int i = 0; i < indices.length; i++) {
            long got = IrisBridge.sizeOf(holder, indices[i]);
            if (got < 0) return false;
            if (got != wanted[i]) return false;
        }
        return true;
    }
}
