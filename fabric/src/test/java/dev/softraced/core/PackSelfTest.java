package dev.softraced.core;
import java.io.*;
import com.google.gson.JsonParseException;
public final class PackSelfTest {
    public static void main(String[] a) throws Exception {
        var l = LightDefinitions.parse(new FileReader(a[0]));
        System.out.println("light entries: " + l.size());
        var t = l.lookup("minecraft:torch", null);
        System.out.println("torch: " + t);
        String campfireState = BlockStateKey.format("minecraft:campfire", java.util.List.of("lit=true"));
        if (!"minecraft:campfire[lit=true]".equals(campfireState)) System.exit(1);
        var campfire = l.lookup("minecraft:campfire", campfireState);
        System.out.println("campfire lit: " + campfire);
        if (l.size() < 100 || t == null || campfire == null || t.intensity() != 171f || t.radius() != 1.1f) System.exit(1);
        String orderedState = BlockStateKey.format("minecraft:campfire", java.util.List.of("lit=true", "facing=north"));
        if (!"minecraft:campfire[facing=north,lit=true]".equals(orderedState)) System.exit(1);

        var nativeLights = LightDefinitions.parse(new StringReader(
            "{\"format\":\"softraced\",\"lights\":{\"minecraft:test_lamp\":{\"color\":\"#ff8040\",\"intensity\":200,\"radius\":12,\"traced\":true}}}"));
        var lamp = nativeLights.lookup("minecraft:test_lamp", null);
        if (lamp == null || lamp.radius() != 12f || lamp.intensity() != 200f || !lamp.traced()
            || lamp.r() != 1f || lamp.g() != 128 / 255f || lamp.b() != 64 / 255f) System.exit(1);
        System.out.println("native light format: ok");
        if (!"example:machines/coil".equals(VoxResourcePath.key("example", "softraced_models/machines/coil.vox"))) System.exit(1);
        if (!"example:machines/coil-1".equals(VoxResourcePath.key("example", "softraced_models/machines/coil-1.vox"))) System.exit(1);
        if (VoxResourcePath.key("example", "softraced_models/../coil.vox") != null
                || VoxResourcePath.key("bad namespace", "softraced_models/coil.vox") != null
                || VoxResourcePath.key("example", "textures/coil.vox") != null
                || VoxResourcePath.key("example", "softraced_models/coil.VOX") != null) System.exit(1);
        System.out.println("native resource-pack .vox path mapping: ok");
        boolean legacyRejected = false;
        try {
            LightDefinitions.parse(new StringReader("{\"lights\":{\"minecraft\":{\"overrides\":{}}}}"));
        } catch (JsonParseException expected) {
            legacyRejected = true;
        }
        if (!legacyRejected) System.exit(1);
        System.out.println("legacy light format rejected: ok");
    }
}
