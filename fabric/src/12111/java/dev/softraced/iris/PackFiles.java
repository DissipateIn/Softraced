package dev.softraced.iris;

import net.irisshaders.iris.Iris;
import java.io.IOException;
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
            if (name == null) return Optional.empty();
            Path pack = Iris.getShaderpacksDirectory().resolve(name);
            if (Files.isDirectory(pack)) {
                Path file = pack.resolve(relativePath);
                return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
            }
            if (Files.isRegularFile(pack)) {
                try (FileSystem fs = FileSystems.newFileSystem(pack, Map.of())) {
                    Path file = fs.getPath(relativePath);
                    if (Files.isRegularFile(file)) return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
                }
            }
        } catch (IOException | RuntimeException t) { /* no pack file */ }
        return Optional.empty();
    }

    public static Path optionsFile() {
        try {
            String name = Iris.getCurrentPackName();
            Path dir = Iris.getShaderpacksDirectory();
            return name == null || dir == null ? null : dir.resolve(name + ".txt");
        } catch (Throwable t) { return null; }
    }
}
