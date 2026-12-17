package dev.softraced.iris;

import net.irisshaders.iris.Iris;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;
import java.util.Optional;

public final class PackFiles {
    private PackFiles() {}

    public static String currentPackName() {
        try { return Iris.getCurrentPackName(); } catch (Throwable t) { return null; }
    }

    public static Optional<String> read(String relativePath) {
        try {
            String name = Iris.getCurrentPackName();
            if (name == null) return bundled(relativePath);
            Path pack = Iris.getShaderpacksDirectory().resolve(name);
            if (Files.isDirectory(pack)) {
                Path file = pack.resolve(relativePath);
                return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : bundled(relativePath);
            }
            if (Files.isRegularFile(pack)) {
                try (FileSystem fs = FileSystems.newFileSystem(pack, Map.of())) {
                    Path file = fs.getPath(relativePath);
                    if (Files.isRegularFile(file)) return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
                }
            }
        } catch (IOException | RuntimeException t) { /* no pack file */ }
        return bundled(relativePath);
    }

    /** Use the bundled native emitter table when the active shaderpack omits its optional copy. */
    private static Optional<String> bundled(String relativePath) {
        if (!"shaders/softraced_lights.json".equals(relativePath)) return Optional.empty();
        try (InputStream in = PackFiles.class.getResourceAsStream("/softraced_lights.json")) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) { return Optional.empty(); }
    }

    public static Path optionsFile() {
        try {
            String name = Iris.getCurrentPackName();
            Path dir = Iris.getShaderpacksDirectory();
            return name == null || dir == null ? null : dir.resolve(name + ".txt");
        } catch (Throwable t) { return null; }
    }
    /** Loads MagicaVoxel models from shaders/softraced_models/<namespace>/<block>.vox in the active pack. */
    public static java.util.Map<String, byte[]> readVoxModels() {
        String name = currentPackName();
        Path directory = Iris.getShaderpacksDirectory();
        if (name == null || directory == null) return new java.util.LinkedHashMap<>();
        return dev.softraced.core.VoxPackReader.read(directory.resolve(name));
    }

}
