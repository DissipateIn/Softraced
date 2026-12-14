package dev.softraced.iris;

import net.irisshaders.iris.Iris;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;
import java.util.Optional;

/** Reads small text files (ph_lights.json, shaders.properties) from the active shader pack (folder or .zip). */
public final class PackFiles {
    private PackFiles() {}

    public static String currentPackName() { return Iris.getCurrentPackName(); }

    public static Optional<String> read(String relativePath) {
        String name = Iris.getCurrentPackName();
        if (name == null) return Optional.empty();
        Path pack = Iris.getShaderpacksDirectory().resolve(name);
        try {
            if (Files.isDirectory(pack)) {
                Path f = pack.resolve(relativePath);
                return Files.isRegularFile(f) ? Optional.of(Files.readString(f, StandardCharsets.UTF_8)) : Optional.empty();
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
        return Optional.empty();
    }

    /** Iris/Oculus store the player's option choices for a pack in shaderpacks/&lt;pack name&gt;.txt. Null if unknown. */
    public static Path optionsFile() {
        String name = Iris.getCurrentPackName();
        Path dir = Iris.getShaderpacksDirectory();
        return name == null || dir == null ? null : dir.resolve(name + ".txt");
    }
}
