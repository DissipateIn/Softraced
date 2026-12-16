package dev.softraced.client;

import dev.softraced.core.BlockData;
import dev.softraced.core.TextureColors;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class BlockTextures {
    private BlockTextures() {}
    private static final Map<String, Object[]> CACHE = new HashMap<>();

    private static final TextureColors.Source SOURCE = new TextureColors.Source() {
        @Override
        public String loadText(String namespace, String path) {
            try {
                var result = Minecraft.getInstance().getResourceManager()
                    .getResource(Identifier.fromNamespaceAndPath(namespace, path));
                if (result.isEmpty()) return null;
                try (InputStream in = result.get().open()) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (Exception | LinkageError e) { return null; }
        }

        @Override
        public TextureColors.Tex load(String namespace, String path) {
            try {
                var result = Minecraft.getInstance().getResourceManager()
                    .getResource(Identifier.fromNamespaceAndPath(namespace, "textures/" + path + ".png"));
                if (result.isEmpty()) return null;
                try (InputStream in = result.get().open()) {
                    BufferedImage image = ImageIO.read(in);
                    if (image == null) return null;
                    int width = image.getWidth();
                    int height = image.getHeight();
                    int[] pixels = new int[width * height];
                    image.getRGB(0, 0, width, height, pixels, 0, width);
                    return new TextureColors.Tex(width, height, pixels);
                }
            } catch (Exception | LinkageError e) { return null; }
        }
    };

    static void clear() { CACHE.clear(); }

    static BlockData apply(BlockData data) {
        if (data.air()) return data;
        Object[] texture = CACHE.computeIfAbsent(data.key(), key ->
            new Object[]{TextureColors.faces(SOURCE, key), TextureColors.material(SOURCE, key)});
        return texture[0] == null && texture[1] == null
            ? data
            : data.withTextures((int[]) texture[0], (float[]) texture[1]);
    }
}
