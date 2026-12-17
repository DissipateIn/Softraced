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
        var result = new java.util.LinkedHashMap<String, byte[]>();
        String name = currentPackName();
        Path directory = Iris.getShaderpacksDirectory();
        if (name == null || directory == null) return result;
        Path pack = directory.resolve(name);
        try {
            if (Files.isDirectory(pack)) {
                collectVoxModels(pack.resolve("shaders/softraced_models"), result);
            } else if (Files.isRegularFile(pack)) {
                try (FileSystem fs = FileSystems.newFileSystem(pack, Map.<String, Object>of())) {
                    Path root = fs.getPath("shaders/softraced_models");
                    if (Files.isDirectory(root)) collectVoxModels(root, result);
                    else try (var top = Files.list(fs.getPath("/"))) {
                        for (Path d : (Iterable<Path>) top::iterator)
                            if (Files.isDirectory(d)) collectVoxModels(d.resolve("shaders/softraced_models"), result);
                    }
                }
            }
        } catch (IOException | RuntimeException e) { /* invalid or unreadable pack models are skipped */ }
        return result;
    }

    private static void collectVoxModels(Path root, java.util.Map<String, byte[]> out) {
        if (!Files.isDirectory(root)) return;
        try (var files = Files.walk(root)) {
            files.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".vox")).forEach(p -> {
                Path relative = root.relativize(p);
                if (relative.getNameCount() != 2) return;
                String namespace = relative.getName(0).toString();
                String file = relative.getName(1).toString();
                String block = file.substring(0, file.length() - 4);
                if (!namespace.matches("[a-z0-9_.-]+") || !block.matches("[a-z0-9_.-]+")) return;
                try { out.put(namespace + ":" + block, Files.readAllBytes(p)); }
                catch (IOException ignored) { }
            });
        } catch (IOException | RuntimeException ignored) { }
    }

}
