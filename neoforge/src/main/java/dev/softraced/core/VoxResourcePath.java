package dev.softraced.core;

/** Maps native resource-pack paths to block ids for custom MagicaVoxel models. */
public final class VoxResourcePath {
    private static final String PREFIX = "softraced_models/";
    private VoxResourcePath() {}

    /**
     * Native resource-pack convention:
     * assets/<namespace>/softraced_models/<block path>.vox
     * Example: assets/example/softraced_models/machines/coil.vox -> example:machines/coil.
     */
    public static String key(String namespace, String resourcePath) {
        if (namespace == null || !namespace.matches("[a-z0-9_.-]+")
                || resourcePath == null || !resourcePath.startsWith(PREFIX)
                || !resourcePath.endsWith(".vox")) return null;
        String block = resourcePath.substring(PREFIX.length(), resourcePath.length() - 4);
        if (block.isEmpty() || block.startsWith("/") || block.endsWith("/")
                || block.contains("//") || block.contains("..") || block.indexOf('\\') >= 0
                || !block.matches("[a-z0-9_.-/]+")) return null;
        return namespace + ":" + block;
    }
}
