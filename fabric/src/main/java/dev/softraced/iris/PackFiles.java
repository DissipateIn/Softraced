package dev.softraced.iris;

import net.irisshaders.iris.Iris;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;
import java.util.Optional;

/** Reads small text files from the active shader pack (folder or .zip). */
public final class PackFiles {
    private PackFiles() {}

    public static String currentPackName() { return Iris.getCurrentPackName(); }

    public static Optional<String> read(String relativePath) {
        String name = Iris.getCurrentPackName();
        if (name == null) return bundled(relativePath);
        Path pack = Iris.getShaderpacksDirectory().resolve(name);
        try {
            if (Files.isDirectory(pack)) {
                Path f = pack.resolve(relativePath);
                return Files.isRegularFile(f) ? Optional.of(Files.readString(f, StandardCharsets.UTF_8)) : bundled(relativePath);
            }
            if (Files.isRegularFile(pack)) {
                try (FileSystem fs = FileSystems.newFileSystem(pack, Map.<String, Object>of())) {
                    Path f = fs.getPath(relativePath);
                    if (Files.isRegularFile(f)) return Optional.of(Files.readString(f, StandardCharsets.UTF_8));
                    // many zips wrap everything in one top-level folder
                    try (var top = Files.list(fs.getPath("/"))) {
                        for (Path d : (Iterable<Path>) top::iterator) {
                            Path g = d.resolve(relativePath);
                            if (Files.isDirectory(d) && Files.isRegularFile(g)) return Optional.of(Files.readString(g, StandardCharsets.UTF_8));
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) { /* fall through: treated as "no file" */ }
        return bundled(relativePath);
    }

    /** Use the bundled native emitter table when the active shaderpack omits its optional copy. */
    private static Optional<String> bundled(String relativePath) {
        if (!"shaders/softraced_lights.json".equals(relativePath)) return Optional.empty();
        try (InputStream in = PackFiles.class.getResourceAsStream("/softraced_lights.json")) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) { return Optional.empty(); }
    }

    /** Iris/Oculus store the player's option choices for a pack in shaderpacks/&lt;pack name&gt;.txt. Null if unknown. */
    public static Path optionsFile() {
        String name = Iris.getCurrentPackName();
        Path dir = Iris.getShaderpacksDirectory();
        return name == null || dir == null ? null : dir.resolve(name + ".txt");
    }
    /** Loads MagicaVoxel models from shaders/softraced_models/<namespace>/<block>.vox in the active pack. */
    public static java.util.Map<String, byte[]> readVoxModels() {
        String name = currentPackName();
        Path directory = Iris.getShaderpacksDirectory();
        if (name == null || directory == null) return new java.util.LinkedHashMap<>();
        return dev.softraced.core.VoxPackReader.read(directory.resolve(name));
    }

}
