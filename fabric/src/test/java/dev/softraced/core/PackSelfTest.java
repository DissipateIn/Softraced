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

        // Bounded folder/ZIP model discovery: valid VOX files load; malformed and oversized files are skipped.
        java.nio.file.Path voxFolder = java.nio.file.Files.createTempDirectory("softraced-vox-folder");
        java.nio.file.Path voxRoot = voxFolder.resolve("shaders/softraced_models");
        java.nio.file.Files.createDirectories(voxRoot.resolve("example/machines"));
        java.nio.file.Files.createDirectories(voxRoot.resolve("other"));
        var voxFixture = new dev.softraced.core.VoxModel();
        voxFixture.sizeX = voxFixture.sizeY = voxFixture.sizeZ = 1;
        voxFixture.voxels.add(new int[]{0,0,0,1});
        byte[] voxHeader = dev.softraced.core.VoxFormat.write(voxFixture);
        java.nio.file.Files.write(voxRoot.resolve("example/machines/coil.vox"), voxHeader);
        java.nio.file.Files.write(voxRoot.resolve("other/coil.vox"), voxHeader);
        java.nio.file.Files.write(voxRoot.resolve("example/broken.vox"), new byte[]{1,2,3,4,5,6,7,8});
        java.nio.file.Files.write(voxRoot.resolve("example/oversized.vox"),
                new byte[(int)dev.softraced.core.VoxPackReader.MAX_MODEL_BYTES + 1]);
        var folderModels = dev.softraced.core.VoxPackReader.read(voxFolder);
        if (folderModels.size() != 2 || !folderModels.containsKey("example:machines/coil")
                || !folderModels.containsKey("other:coil")) throw new AssertionError("folder VOX discovery/namespace handling");
        java.nio.file.Path voxZip = java.nio.file.Files.createTempFile("softraced-vox-pack", ".zip");
        java.nio.file.Files.delete(voxZip);
        try (var zipFs = java.nio.file.FileSystems.newFileSystem(
                java.net.URI.create("jar:" + voxZip.toUri()), java.util.Map.of("create", "true"))) {
            var zipModel = zipFs.getPath("/wrapped/shaders/softraced_models/example/coil.vox");
            java.nio.file.Files.createDirectories(zipModel.getParent());
            java.nio.file.Files.write(zipModel, voxHeader);
        }
        var zipModels = dev.softraced.core.VoxPackReader.read(voxZip);
        if (zipModels.size() != 1 || !zipModels.containsKey("example:coil"))
            throw new AssertionError("wrapped ZIP VOX discovery");
        java.nio.file.Path voxCap = java.nio.file.Files.createTempDirectory("softraced-vox-cap");
        java.nio.file.Path capRoot = voxCap.resolve("shaders/softraced_models/example");
        java.nio.file.Files.createDirectories(capRoot);
        for (int i = 0; i < dev.softraced.core.VoxPackReader.MAX_MODELS + 1; i++)
            java.nio.file.Files.write(capRoot.resolve(String.format(java.util.Locale.ROOT, "m%03d.vox", i)), voxHeader);
        if (dev.softraced.core.VoxPackReader.read(voxCap).size() != dev.softraced.core.VoxPackReader.MAX_MODELS)
            throw new AssertionError("VOX model-count bound");
        System.out.println("bounded folder/ZIP VOX discovery: ok");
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
