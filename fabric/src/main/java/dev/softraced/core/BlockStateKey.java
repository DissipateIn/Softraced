package dev.softraced.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;

public final class BlockStateKey {
    private BlockStateKey() {}

    public static String format(String blockKey, Collection<String> properties) {
        if (properties.isEmpty()) return null;
        var sorted = new ArrayList<>(properties);
        Collections.sort(sorted);
        return blockKey + "[" + String.join(",", sorted) + "]";
    }
}
