package dev.softraced.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves per-face textures through the real blockstate/model JSON files of the active resource pack, including random
 * variants ("variants": {"": [ {model a}, {model b, weight 2} ]}) and multipart blocks. The colours of all variants are averaged
 * (weighted), so a block with several random models gets the mean colour of all of them instead of the first guess by name.
 * Pure core: everything is read through {@link TextureColors.Source#loadText}.
 */
public final class ModelVariants {
    private ModelVariants() {}

    // order of the 6 faces: +X east, -X west, +Y up, -Y down, +Z south, -Z north
    private static final String[] DIRS = {"east", "west", "up", "down", "south", "north"};

    private record Weighted(String model, double weight) {}
    private record Resolved(String[] faceTex) {}   // per face texture id ("ns:block/x") or null

    /** Average colour per face over all variants, or null if there is no blockstate/model info (caller falls back to name guessing). */
    public static int[] faces(TextureColors.Source s, String key) {
        try {
            int i = key.indexOf(':');
            String ns = i < 0 ? "minecraft" : key.substring(0, i), p = key.substring(i + 1);
            String txt = s.loadText(ns, "blockstates/" + p + ".json");
            if (txt == null) return null;
            List<Weighted> models = blockstateModels(JsonParser.parseString(txt).getAsJsonObject(), ns);
            if (models.isEmpty()) return null;
            double[][] sum = new double[6][3];
            double[] wsum = new double[6];
            Map<String, Resolved> cache = new HashMap<>();
            for (Weighted w : models) {
                Resolved r = cache.computeIfAbsent(w.model, m -> resolve(s, m));
                if (r == null) continue;
                for (int f = 0; f < 6; f++) {
                    if (r.faceTex[f] == null) continue;
                    int c = colour(s, r.faceTex[f]);
                    if (c < 0) continue;
                    sum[f][0] += ((c >> 16) & 255) * w.weight; sum[f][1] += ((c >> 8) & 255) * w.weight; sum[f][2] += (c & 255) * w.weight;
                    wsum[f] += w.weight;
                }
            }
            int[] out = new int[6];
            int found = 0, any = -1;
            for (int f = 0; f < 6; f++) {
                if (wsum[f] <= 0) { out[f] = -1; continue; }
                out[f] = (Math.round((float) (sum[f][0] / wsum[f])) << 16) | (Math.round((float) (sum[f][1] / wsum[f])) << 8) | Math.round((float) (sum[f][2] / wsum[f]));
                found++; any = out[f];
            }
            if (found == 0) return null;
            // faces never covered by an element (partial models): use the first covered face
            for (int f = 0; f < 6; f++) if (out[f] < 0) out[f] = out[f ^ 1] >= 0 ? out[f ^ 1] : any;
            return out;
        } catch (Exception e) { return null; }
    }

    private static int colour(TextureColors.Source s, String tex) {
        int i = tex.indexOf(':');
        String ns = i < 0 ? "minecraft" : tex.substring(0, i), path = i < 0 ? tex : tex.substring(i + 1);
        return TextureColors.average(s.load(ns, path));
    }

    private static String ns(String id, String defNs) { return id.indexOf(':') < 0 ? defNs + ":" + id : id; }

    /** All models referenced by a blockstate file with their selection weights. Multipart: unconditional parts only (conditional parts are details like fence arms). */
    static List<Weighted> blockstateModels(JsonObject bs, String defNs) {
        List<Weighted> out = new ArrayList<>();
        if (bs.has("variants") && bs.get("variants").isJsonObject()) {
            List<Weighted> all = new ArrayList<>();
            for (var e : bs.getAsJsonObject("variants").entrySet()) {
                List<Weighted> one = entry(e.getValue(), defNs);
                // each property combination counts the same; scale so that the weights inside one combination are relative
                double tot = 0;
                for (Weighted w : one) tot += w.weight;
                for (Weighted w : one) all.add(new Weighted(w.model, tot > 0 ? w.weight / tot : 0));
            }
            out.addAll(all);
        } else if (bs.has("multipart") && bs.get("multipart").isJsonArray()) {
            List<Weighted> base = new ArrayList<>(), cond = new ArrayList<>();
            for (JsonElement part : bs.getAsJsonArray("multipart")) {
                JsonObject po = part.getAsJsonObject();
                if (!po.has("apply")) continue;
                List<Weighted> one = entry(po.get("apply"), defNs);
                double tot = 0;
                for (Weighted w : one) tot += w.weight;
                for (Weighted w : one) (po.has("when") ? cond : base).add(new Weighted(w.model, tot > 0 ? w.weight / tot : 0));
            }
            out.addAll(base.isEmpty() ? cond : base);
        }
        return out;
    }

    private static List<Weighted> entry(JsonElement e, String defNs) {
        List<Weighted> r = new ArrayList<>();
        if (e.isJsonArray()) { for (JsonElement x : e.getAsJsonArray()) r.addAll(entry(x, defNs)); return r; }
        if (!e.isJsonObject()) return r;
        JsonObject o = e.getAsJsonObject();
        if (!o.has("model")) return r;
        double w = o.has("weight") ? Math.max(1, o.get("weight").getAsDouble()) : 1;
        r.add(new Weighted(ns(o.get("model").getAsString(), defNs), w));
        return r;
    }

    /** Parent chain + texture variables + element faces of one model. */
    private static Resolved resolve(TextureColors.Source s, String modelId) {
        Map<String, String> tex = new HashMap<>();
        JsonArray elements = null;
        String cur = modelId;
        for (int depth = 0; depth < 12 && cur != null; depth++) {
            int i = cur.indexOf(':');
            String ns = i < 0 ? "minecraft" : cur.substring(0, i), path = i < 0 ? cur : cur.substring(i + 1);
            String txt = s.loadText(ns, "models/" + path + ".json");
            if (txt == null) break;
            JsonObject m;
            try { m = JsonParser.parseString(txt).getAsJsonObject(); } catch (Exception e) { break; }
            if (m.has("textures") && m.get("textures").isJsonObject())
                for (var e : m.getAsJsonObject("textures").entrySet()) tex.putIfAbsent(e.getKey(), e.getValue().getAsString());   // child wins
            if (elements == null && m.has("elements") && m.get("elements").isJsonArray()) elements = m.getAsJsonArray("elements");
            cur = m.has("parent") ? ns(m.get("parent").getAsString(), ns) : null;
        }
        if (elements == null) return null;
        String[] faceTex = new String[6];
        double[] bestArea = new double[6];
        for (JsonElement el : elements) {
            JsonObject eo = el.getAsJsonObject();
            if (!eo.has("faces")) continue;
            double[] from = arr(eo, "from"), to = arr(eo, "to");
            JsonObject faces = eo.getAsJsonObject("faces");
            for (int f = 0; f < 6; f++) {
                if (!faces.has(DIRS[f])) continue;
                JsonObject fo = faces.getAsJsonObject(DIRS[f]);
                if (!fo.has("texture")) continue;
                String t = deref(fo.get("texture").getAsString(), tex);
                if (t == null) continue;
                double area = area(from, to, f);
                if (area > bestArea[f]) { bestArea[f] = area; faceTex[f] = ns(t, "minecraft"); }
            }
        }
        return new Resolved(faceTex);
    }

    private static double[] arr(JsonObject o, String k) {
        double[] r = {0, 0, 0, 16, 16, 16};
        if (!o.has(k)) return k.equals("from") ? new double[]{0, 0, 0} : new double[]{16, 16, 16};
        JsonArray a = o.getAsJsonArray(k);
        return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
    }

    private static double area(double[] a, double[] b, int face) {
        double dx = Math.abs(b[0] - a[0]), dy = Math.abs(b[1] - a[1]), dz = Math.abs(b[2] - a[2]);
        return switch (face / 2) { case 0 -> dy * dz; case 1 -> dx * dz; default -> dx * dy; };
    }

    private static String deref(String t, Map<String, String> tex) {
        for (int i = 0; i < 12 && t != null && t.startsWith("#"); i++) t = tex.get(t.substring(1));
        return t != null && t.startsWith("#") ? null : t;
    }
}
