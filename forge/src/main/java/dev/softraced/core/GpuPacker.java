package dev.softraced.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Serialises core data into the exact byte layouts of the five SSBOs (little-endian, std430). */
public final class GpuPacker {
    private GpuPacker() {}

    public static ByteBuffer alloc(int bytes) { return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN); }

    public static ByteBuffer brickIndex(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_BRICK_INDEX);
        b.asIntBuffer().put(g.brickIndexData(), 0, SrLayout.BRICK_CELLS);
        return b;
    }

    public static ByteBuffer occupancy(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_OCCUPANCY);
        b.asIntBuffer().put(g.occupancyData(), 0, SrLayout.MAX_SLOTS * SrLayout.OCC_UINTS_PER_SLOT);
        return b;
    }

    /** Two u16 ids per uint: low half = even voxel index. */
    public static ByteBuffer blockIds(VoxelGrid g) {
        ByteBuffer b = alloc(SrLayout.SIZE_BLOCK_IDS);
        short[] ids = g.blockIdData();
        b.asShortBuffer().put(ids, 0, SrLayout.MAX_SLOTS * VoxelGrid.BRICK_VOXELS);   // LE shorts == packed pairs
        return b;
    }

    public static ByteBuffer shapes(ShapeTable t) {
        ByteBuffer b = alloc(SrLayout.SIZE_SHAPES);
        b.asIntBuffer().put(t.raw(), 0, ShapeTable.MAX_SHAPES * ShapeTable.STRIDE);
        return b;
    }

    public static ByteBuffer faces(BlockPalette p) {
        ByteBuffer b = alloc(SrLayout.SIZE_FACES);
        b.asFloatBuffer().put(p.faceColor, 0, SrLayout.MAX_PALETTE * SrLayout.FACE_COUNT * 4);
        return b;
    }

    public static ByteBuffer palette(BlockPalette p) {
        ByteBuffer b = alloc(SrLayout.SIZE_PALETTE);
        for (int i = 0; i < SrLayout.MAX_PALETTE; i++) {
            for (int c = 0; c < 4; c++) b.putFloat(p.colorOpacity[i * 4 + c]);
            for (int c = 0; c < 3; c++) b.putFloat(p.emission[i * 4 + c]);
            b.putFloat(p.materialWord(i));
        }
        b.flip();
        return b;
    }

    /** header: uvec4(magic, slotCount, frame, 0), ivec4(origin, 0), vec4(eye, 0), then light slots (positions grid-local). */
    public static ByteBuffer scene(SceneState s) {
        ByteBuffer b = alloc(SrLayout.SIZE_SCENE);
        b.putInt(SrLayout.SCENE_MAGIC).putInt(s.slotCount).putInt(s.frame).putInt(0);
        b.putInt(s.originX).putInt(s.originY).putInt(s.originZ).putInt(0);
        b.putFloat(s.eyeX - s.originX).putFloat(s.eyeY - s.originY).putFloat(s.eyeZ - s.originZ).putFloat(0f);
        for (int i = 0; i < SrLayout.MAX_LIGHTS; i++) {
            var l = s.slots[i];
            if (l == null) { for (int k = 0; k < 12; k++) b.putFloat(0f); continue; }
            b.putFloat(l.x() - s.originX).putFloat(l.y() - s.originY).putFloat(l.z() - s.originZ).putFloat(l.radius());
            b.putFloat(l.r()).putFloat(l.g()).putFloat(l.b()).putFloat(l.intensity());
            b.putFloat(l.handheld() ? 1f : 0f).putFloat(l.traced() ? 1f : 0f).putFloat(0f).putFloat(0f);
        }
        b.clear();
        return b;
    }
}
