package dev.softraced.core;

import java.util.*;

/** Keeps the strongest lights per chunk column, then selects the best lights overall. */
public final class LightSelector {
    private LightSelector() {}

    public record Selection(List<SceneState.LightRec> selected, int candidates, int perChunkDropped, int globalDropped, int invalidCandidates) {}

    public static List<SceneState.LightRec> select(Collection<SceneState.LightRec> all, SrConfig cfg, double eyeX, double eyeY, double eyeZ) {
        return selectDetailed(all, cfg, eyeX, eyeY, eyeZ).selected();
    }

    public static Selection selectDetailed(Collection<SceneState.LightRec> all, SrConfig cfg, double eyeX, double eyeY, double eyeZ) {
        Map<Long, List<SceneState.LightRec>> byChunk = new HashMap<>();
        int invalid = 0;
        for (var l : all) if (score(l, eyeX, eyeY, eyeZ) <= 0.0) invalid++;
        for (var l : all) {
            long ck = (((long) Math.floorDiv((int) Math.floor(l.x()), 16)) << 32) ^ (Math.floorDiv((int) Math.floor(l.z()), 16) & 0xFFFFFFFFL);
            byChunk.computeIfAbsent(ck, k -> new ArrayList<>()).add(l);
        }
        List<SceneState.LightRec> kept = new ArrayList<>();
        int perChunkDropped = 0;
        for (var list : byChunk.values()) {
            list.sort((a, b) -> compare(a, b, eyeX, eyeY, eyeZ));
            int limit = Math.min(list.size(), cfg.effMaxLightsPerChunk());
            perChunkDropped += list.size() - limit;
            kept.addAll(list.subList(0, limit));
        }
        kept.sort((a, b) -> compare(a, b, eyeX, eyeY, eyeZ));
        int globalDropped = Math.max(0, kept.size() - cfg.effMaxLights());
        List<SceneState.LightRec> selected = globalDropped > 0
                ? new ArrayList<>(kept.subList(0, cfg.effMaxLights())) : kept;
        return new Selection(selected, all.size(), perChunkDropped, globalDropped, invalid);
    }

    private static int compare(SceneState.LightRec a, SceneState.LightRec b, double ex, double ey, double ez) {
        int scoreOrder = Double.compare(score(b, ex, ey, ez), score(a, ex, ey, ez));
        return scoreOrder != 0 ? scoreOrder : Long.compare(a.key(), b.key());
    }

    /** Approximates the pack's unshadowed irradiance for stable, useful light selection. */
    static double score(SceneState.LightRec l, double ex, double ey, double ez) {
        double dx = l.x() - ex, dy = l.y() - ey, dz = l.z() - ez;
        double intensity = l.intensity();
        double radius = l.radius();
        double colorEnergy = l.r() + l.g() + l.b();
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || !Double.isFinite(intensity) || !Double.isFinite(radius) || !Double.isFinite(colorEnergy)
                || intensity <= 0 || colorEnergy <= 0) return 0;

        double distanceSquared = dx * dx + dy * dy + dz * dz;
        double range = Math.max(4.0, Math.min(48.0, Math.sqrt(intensity)));
        double rangeRatio = distanceSquared / (range * range);
        double rangeWindow = rangeRatio < 1.0
                ? 1.0 - rangeRatio * rangeRatio
                : Math.exp(-4.0 * (rangeRatio - 1.0));
        double emitterRadius = Math.max(radius, 0.3);
        return intensity * colorEnergy * rangeWindow * rangeWindow
                / (distanceSquared + emitterRadius * emitterRadius);
    }
}
