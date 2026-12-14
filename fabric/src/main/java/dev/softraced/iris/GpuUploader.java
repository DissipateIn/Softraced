package dev.softraced.iris;

import dev.softraced.core.*;
import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Keeps the pack's six SSBOs in sync with the CPU voxel grid. Call {@link #tick} once per client tick. */
public final class GpuUploader {
    private static final Logger LOG = LoggerFactory.getLogger("Softraced/upload");

    private ShaderStorageBufferHolder lastHolder;
    private long uploadedVersion = -1;
    private int ticksSinceFull = 1000;
    private boolean everUploaded, disabled;
    private int originX, originY, originZ;
    private int frame;

    /** True once data has been uploaded to the current pipeline (i.e. the pack can see Softraced). */
    public boolean isLive() { return everUploaded && !disabled; }

    public void tick(SrEngine engine) {
        VoxelGrid grid = engine.grid; BlockPalette palette = engine.palette; SceneState scene = engine.scene;
        ShaderStorageBufferHolder h;
        try { h = IrisBridge.holder(); } catch (Throwable t) { disableOnce("Iris API unavailable: " + t); return; }
        if (h == null) { lastHolder = null; everUploaded = false; return; }   // no shader pack / not our pack
        if (h != lastHolder) {                                                 // new pipeline (pack reload, dimension change)
            lastHolder = h; uploadedVersion = -1; everUploaded = false; disabled = false; ticksSinceFull = 1000;
            if (!sizesMatch(h)) { disabled = true; return; }
        }
        if (disabled) return;
        try {
            ticksSinceFull++;
            if (grid.dataVersion() != uploadedVersion && ticksSinceFull >= engine.config.uploadMinTicks(SrLayout.wide())) {
                IrisBridge.write(h, SrLayout.BUF_FACES, GpuPacker.faces(palette));
                IrisBridge.write(h, SrLayout.BUF_SHAPES, GpuPacker.shapes(grid.shapes));
                IrisBridge.write(h, SrLayout.BUF_BRICK_INDEX, GpuPacker.brickIndex(grid));
                IrisBridge.write(h, SrLayout.BUF_OCCUPANCY, GpuPacker.occupancy(grid));
                IrisBridge.write(h, SrLayout.BUF_BLOCK_IDS, GpuPacker.blockIds(grid));
                IrisBridge.write(h, SrLayout.BUF_PALETTE, GpuPacker.palette(palette));   // palette grows as new block types are seen
                originX = grid.originX(); originY = grid.originY(); originZ = grid.originZ();
                uploadedVersion = grid.dataVersion(); ticksSinceFull = 0; everUploaded = true;
            }
            if (everUploaded) {                                                // lights + camera every tick (handheld light)
                scene.originX = originX; scene.originY = originY; scene.originZ = originZ; scene.frame = frame++;
                IrisBridge.write(h, SrLayout.BUF_SCENE, GpuPacker.scene(scene));
            }
        } catch (Throwable t) {
            disableOnce("upload failed: " + t);
        }
    }

    /** Re-upload the palette (e.g. after a resource reload). */
    public void invalidate() { everUploaded = false; uploadedVersion = -1; }

    private boolean sizesMatch(ShaderStorageBufferHolder h) {
        int[] idx = {SrLayout.BUF_FACES, SrLayout.BUF_SHAPES, SrLayout.BUF_BRICK_INDEX, SrLayout.BUF_OCCUPANCY, SrLayout.BUF_BLOCK_IDS, SrLayout.BUF_SCENE, SrLayout.BUF_PALETTE};
        long[] want = {SrLayout.SIZE_FACES, SrLayout.SIZE_SHAPES, SrLayout.SIZE_BRICK_INDEX, SrLayout.SIZE_OCCUPANCY, SrLayout.SIZE_BLOCK_IDS, SrLayout.SIZE_SCENE, SrLayout.SIZE_PALETTE};
        for (int i = 0; i < idx.length; i++) {
            long got = IrisBridge.sizeOf(h, idx[i]);
            if (got < 0) { LOG.info("Active shader pack does not declare SSBO {} - Softraced idle (pack is not Softraced-enabled).", idx[i]); return false; }
            if (got != want[i]) { LOG.warn("SSBO {} is {} bytes in the pack, Softraced needs {} - pack/mod version mismatch (check that the pack option \"Wide Voxel Window\" matches wideWindow in config/softraced.json), Softraced idle.", idx[i], got, want[i]); return false; }
        }
        LOG.info("Softraced-enabled shader pack detected; uploading voxel data.");
        return true;
    }

    private void disableOnce(String why) { if (!disabled) LOG.error("Softraced disabled: {}", why); disabled = true; }
}
