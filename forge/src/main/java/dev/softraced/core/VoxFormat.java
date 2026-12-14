package dev.softraced.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Reader/writer for the public MagicaVoxel .vox format (version 150): MAIN > SIZE, XYZI, RGBA. Own implementation from the format spec. */
public final class VoxFormat {
    private VoxFormat() {}

    public static VoxModel read(byte[] data) {
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (data.length < 20 || b.getInt() != 0x20584F56) throw new IllegalArgumentException("not a .vox file");   // "VOX "
        b.getInt();                                                                                                  // version
        VoxModel m = new VoxModel();
        boolean gotSize = false, gotVoxels = false;
        // MAIN chunk header, then children
        readHeader(b);
        while (b.remaining() >= 12) {
            int id = b.getInt(), content = b.getInt(), children = b.getInt();
            int end = b.position() + content;
            if (end > data.length) break;
            String name = new String(new byte[]{(byte) id, (byte) (id >> 8), (byte) (id >> 16), (byte) (id >> 24)}, StandardCharsets.US_ASCII);
            switch (name) {
                case "SIZE" -> { if (!gotSize) { m.sizeX = b.getInt(); m.sizeY = b.getInt(); m.sizeZ = b.getInt(); gotSize = true; } }
                case "XYZI" -> {
                    if (!gotVoxels) {                       // first model only
                        int n = b.getInt();
                        for (int i = 0; i < n && b.remaining() >= 4; i++) m.voxels.add(new int[]{b.get() & 255, b.get() & 255, b.get() & 255, b.get() & 255});
                        gotVoxels = true;
                    }
                }
                case "RGBA" -> { int[] p = new int[256]; for (int i = 0; i < 256 && b.remaining() >= 4; i++) p[i] = b.getInt(); m.palette = p; }
                default -> { }
            }
            b.position(end + 0);                           // skip unknown content (children of MAIN are parsed flat)
            if (children > 0 && !"MAIN".equals(name)) b.position(Math.min(b.limit(), b.position() + children));
        }
        if (!gotSize || !gotVoxels) throw new IllegalArgumentException(".vox has no SIZE/XYZI chunk");
        return m;
    }

    private static void readHeader(ByteBuffer b) { b.getInt(); b.getInt(); b.getInt(); }        // MAIN id, content=0, children size

    public static byte[] write(VoxModel m) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        chunk(body, "SIZE", le(m.sizeX, m.sizeY, m.sizeZ));
        ByteBuffer xyzi = ByteBuffer.allocate(4 + 4 * m.voxels.size()).order(ByteOrder.LITTLE_ENDIAN);
        xyzi.putInt(m.voxels.size());
        for (int[] v : m.voxels) { xyzi.put((byte) v[0]).put((byte) v[1]).put((byte) v[2]).put((byte) v[3]); }
        chunk(body, "XYZI", xyzi.array());
        ByteBuffer rgba = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 256; i++) rgba.putInt(m.palette[i]);
        chunk(body, "RGBA", rgba.array());
        ByteBuffer out = ByteBuffer.allocate(20 + body.size()).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x20584F56).putInt(150);
        out.put("MAIN".getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(body.size());
        out.put(body.toByteArray());
        return out.array();
    }

    private static byte[] le(int... v) { ByteBuffer b = ByteBuffer.allocate(4 * v.length).order(ByteOrder.LITTLE_ENDIAN); for (int x : v) b.putInt(x); return b.array(); }

    private static void chunk(ByteArrayOutputStream o, String id, byte[] content) {
        ByteBuffer h = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        h.put(id.getBytes(StandardCharsets.US_ASCII)).putInt(content.length).putInt(0);
        o.writeBytes(h.array()); o.writeBytes(content);
    }
}
