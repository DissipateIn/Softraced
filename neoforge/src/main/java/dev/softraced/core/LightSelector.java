package dev.softraced.core;

import java.util.*;

/** Photonics-style light limit: at most N lights per chunk column, then the best lights overall. */
public final class LightSelector {
    private LightSelector() {}

    public static List<SceneState.LightRec> select(Collection<SceneState.LightRec> all, SrConfig cfg, double eyeX, double eyeY, double eyeZ) {
        Map<Long, List<SceneState.LightRec>> byChunk = new HashMap<>();
        for (var l : all) {
            long ck = (((long) Math.floorDiv((int) Math.floor(l.x()), 16)) << 32) ^ (Math.floorDiv((int) Math.floor(l.z()), 16) & 0xFFFFFFFFL);
            byChunk.computeIfAbsent(ck, k -> new ArrayList<>()).add(l);
        }
        List<SceneState.LightRec> kept = new ArrayList<>();
        for (var list : byChunk.values()) {
            list.sort(Comparator.comparingDouble((SceneState.LightRec l) -> -score(l, eyeX, eyeY, eyeZ)));
            kept.addAll(list.subList(0, Math.min(list.size(), cfg.effMaxLightsPerChunk())));
        }
        kept.sort(Comparator.comparingDouble((SceneState.LightRec l) -> -score(l, eyeX, eyeY, eyeZ)));
        return kept.size() > cfg.effMaxLights() ? new ArrayList<>(kept.subList(0, cfg.effMaxLights())) : kept;
    }

    /** Brighter and closer = better. */
    static double score(SceneState.LightRec l, double ex, double ey, double ez) {
        double dx = l.x() - ex, dy = l.y() - ey, dz = l.z() - ez;
        return l.intensity() / (dx * dx + dy * dy + dz * dz + 1.0);
    }
}
