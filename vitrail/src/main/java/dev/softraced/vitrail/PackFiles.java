package dev.softraced.vitrail;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads small text files from the active shader pack (folder or .zip).
 * Vitrail records the chosen pack in {@code <game dir>/vitrail/pack.txt} ({@code pack=<file name>}, {@code enabled=<bool>}, or one bare word)
 * and keeps each pack's options in {@code shaderpacks/<pack file name>.txt}, the same file Iris uses.
 */
public final class PackFiles {
    private PackFiles() {}

    private static String cachedName;
    private static long cachedAt = Long.MIN_VALUE;

    private static Path gameDir() { return FabricLoader.getInstance().getGameDir(); }
    private static Path packsDir() { return gameDir().resolve("shaderpacks"); }

    /** The active pack's file name, or null when shaders are off / no pack is chosen. Re-read at most once a second. */
    public static synchronized String currentPackName() {
        long now = System.nanoTime();
        if (cachedAt != Long.MIN_VALUE && now - cachedAt < 1_000_000_000L) return cachedName;
        cachedAt = now;
        cachedName = readPackName();
        return cachedName;
    }

    private static String readPackName() {
        Path f = gameDir().resolve("vitrail").resolve("pack.txt");
        try {
            if (!Files.isRegularFile(f)) return null;
            String name = null;
            boolean enabled = true;
            for (String raw : Files.readString(f, StandardCharsets.UTF_8).replace("﻿", "").split("\\R")) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq < 0) { name = line; continue; }                     // old one-word spelling
                String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT), val = line.substring(eq + 1).trim();
                if (key.equals("pack")) name = val;
                else if (key.equals("enabled")) enabled = !val.equalsIgnoreCase("false");
            }
            return enabled && name != null && !name.isEmpty() && !name.equalsIgnoreCase("none") ? name : null;
        } catch (IOException | RuntimeException e) { return null; }
    }

    public static Optional<String> read(String relativePath) {
        String name = currentPackName();
        if (name == null) return bundled(relativePath);
        Path pack = packsDir().resolve(name);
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

    /** The player's option choices for the active pack: shaderpacks/&lt;pack file name&gt;.txt. Null if unknown. */
    public static Path optionsFile() {
        String name = currentPackName();
        return name == null ? null : packsDir().resolve(name + ".txt");
    }
    /** Loads MagicaVoxel models from shaders/softraced_models/<namespace>/<block>.vox in the active pack. */
    public static java.util.Map<String, byte[]> readVoxModels() {
        String name = currentPackName();
        Path directory = Iris.getShaderpacksDirectory();
        if (name == null || directory == null) return new java.util.LinkedHashMap<>();
        return dev.softraced.core.VoxPackReader.read(directory.resolve(name));
    }

}
