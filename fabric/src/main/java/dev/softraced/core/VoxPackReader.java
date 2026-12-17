package dev.softraced.core;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** Bounded, deterministic reader for custom MagicaVoxel models in a shader-pack folder or ZIP. */
public final class VoxPackReader {
    public static final int MAX_MODELS = 256;
    public static final int MAX_SCANNED_FILES = 4096;
    public static final long MAX_MODEL_BYTES = 2L * 1024L * 1024L;
    public static final long MAX_TOTAL_BYTES = 16L * 1024L * 1024L;

    private VoxPackReader() {}

    /** Reads shaders/softraced_models/<namespace>/<block path>.vox from a directory or ZIP pack. */
    public static Map<String, byte[]> read(Path pack) {
        var result = new LinkedHashMap<String, byte[]>();
        if (pack == null || !Files.exists(pack)) return result;
        try {
            if (Files.isDirectory(pack)) {
                collect(pack.resolve("shaders/softraced_models"), result, new long[]{0});
            } else if (Files.isRegularFile(pack)) {
                try (FileSystem fs = FileSystems.newFileSystem(pack, Map.<String, Object>of())) {
                    Path root = fs.getPath("shaders/softraced_models");
                    long[] total = {0};
                    if (Files.isDirectory(root)) {
                        collect(root, result, total);
                    } else {
                        try (Stream<Path> children = Files.list(fs.getPath("/"))) {
                            for (Path child : children.filter(Files::isDirectory).sorted().toList()) {
                                collect(child.resolve("shaders/softraced_models"), result, total);
                                if (result.size() >= MAX_MODELS || total[0] >= MAX_TOTAL_BYTES) break;
                            }
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // A broken optional pack/model must not prevent normal rendering or other model loads.
        }
        return result;
    }

    private static void collect(Path root, Map<String, byte[]> out, long[] total) {
        if (!Files.isDirectory(root) || out.size() >= MAX_MODELS || total[0] >= MAX_TOTAL_BYTES) return;
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path file : stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> p.getFileName().toString().endsWith(".vox"))
                    .limit(MAX_SCANNED_FILES)
                    .sorted(Comparator.comparing(p -> root.relativize(p).toString()))
                    .toList()) {
                if (out.size() >= MAX_MODELS || total[0] >= MAX_TOTAL_BYTES) break;
                Path relative = root.relativize(file);
                if (relative.getNameCount() < 2) continue;
                String namespace = relative.getName(0).toString();
                if (!namespace.matches("[a-z0-9_.-]+")) continue;
                StringBuilder block = new StringBuilder();
                for (int i = 1; i < relative.getNameCount(); i++) {
                    if (i > 1) block.append('/');
                    block.append(relative.getName(i));
                }
                String blockPath = block.toString();
                if (!blockPath.endsWith(".vox")) continue;
                blockPath = blockPath.substring(0, blockPath.length() - 4);
                if (blockPath.isEmpty() || blockPath.startsWith("/") || blockPath.endsWith("/")
                        || blockPath.contains("//") || blockPath.contains("..")
                        || !blockPath.matches("[a-z0-9_./-]+")) continue;
                String key = namespace + ":" + blockPath;
                if (out.containsKey(key)) continue; // first sorted source wins deterministically
                try {
                    long size = Files.size(file);
                    if (size < 8 || size > MAX_MODEL_BYTES || size > MAX_TOTAL_BYTES - total[0]) continue;
                    byte[] bytes = Files.readAllBytes(file);
                    if (!validVoxHeader(bytes)) continue;
                    out.put(key, bytes);
                    total[0] += bytes.length;
                } catch (IOException ignored) {
                    // Skip an unreadable model and continue with its siblings.
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Ignore an unreadable subtree.
        }
    }

    private static boolean validVoxHeader(byte[] bytes) {
        if (bytes.length < 20 || bytes[0] != 'V' || bytes[1] != 'O'
                || bytes[2] != 'X' || bytes[3] != ' ') return false;
        if (readInt(bytes, 4) <= 0 || readInt(bytes, 8) != 0x4E49414D || readInt(bytes, 12) != 0)
            return false; // positive version, MAIN id, zero MAIN content bytes
        int mainChildren = readInt(bytes, 16);
        long mainEnd = 20L + mainChildren;
        if (mainChildren < 0 || mainEnd > bytes.length) return false;
        int position = 20;
        boolean gotSize = false, gotVoxels = false;
        while (position + 12L <= mainEnd) {
            int id = readInt(bytes, position);
            int content = readInt(bytes, position + 4);
            int children = readInt(bytes, position + 8);
            long contentStart = position + 12L;
            long chunkEnd = contentStart + content + children;
            if (content < 0 || children < 0 || chunkEnd > mainEnd) return false;
            if (id == 0x455A4953 && !gotSize) { // SIZE
                if (content < 12) return false;
                int x = readInt(bytes, (int)contentStart);
                int y = readInt(bytes, (int)contentStart + 4);
                int z = readInt(bytes, (int)contentStart + 8);
                if (x < 1 || y < 1 || z < 1 || x > VoxModel.MAX_SIZE
                        || y > VoxModel.MAX_SIZE || z > VoxModel.MAX_SIZE) return false;
                gotSize = true;
            } else if (id == 0x495A5958 && !gotVoxels) { // XYZI
                if (content < 4) return false;
                int count = readInt(bytes, (int)contentStart);
                if (count < 0 || 4L + 4L * count > content) return false;
                gotVoxels = true;
            }
            position = (int)chunkEnd;
        }
        return gotSize && gotVoxels && position == mainEnd;
    }

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8)
                | ((bytes[offset + 2] & 255) << 16) | ((bytes[offset + 3] & 255) << 24);
    }
}
