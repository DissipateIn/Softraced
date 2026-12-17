package dev.softraced.core;

import java.util.Collection;

/**
 * Everything in the "scene" SSBO: header + light slots. Light slots are STABLE (a light keeps its slot while it stays selected),
 * which the ReSTIR pass relies on to reuse reservoirs between frames. Unused slots have intensity 0.
 */
public final class SceneState {
    /** key: stable identity (block position or handheld marker). Positions are world coordinates. */
    public record LightRec(long key, float x, float y, float z, float radius, float r, float g, float b,
                           float intensity, boolean handheld, boolean traced) {}

    public int originX, originY, originZ;            // window origin the uploaded voxel data belongs to
    public float eyeX, eyeY, eyeZ;
    /** False while a GUI screen is open; tells the shader to skip Softraced compute work. */
    public volatile boolean enabled = true;
    /** False while a GUI screen is open; tells the shader to skip Softraced compute work. */
    public volatile boolean enabled = true;
    public int frame;
    public int lightEpoch = 1;
    public final LightRec[] slots = new LightRec[SrLayout.MAX_LIGHTS];
    public int slotCount;                            // highest used slot + 1

    public static final int HANDHELD_SLOTS = 2;       // slots 0 and 1 are reserved for main/off hand

    public void setHandheld(int hand, LightRec l) {
        if (!sameSource(slots[hand], l)) advanceLightEpoch();
        slots[hand] = l;
        recount();
    }

    /** Keeps lights that stay selected in their old slot, frees dropped ones, puts new ones in free slots. */
    public void assign(Collection<LightRec> selected) {
        LightRec[] before = slots.clone();
        java.util.HashMap<Long, LightRec> want = new java.util.HashMap<>();
        for (LightRec l : selected) want.put(l.key(), l);
        for (int i = HANDHELD_SLOTS; i < slots.length; i++) {
            LightRec cur = slots[i];
            if (cur == null) continue;
            LightRec upd = want.remove(cur.key());
            slots[i] = upd;                          // null if no longer selected (frees the slot)
        }
        int free = HANDHELD_SLOTS;
        for (LightRec l : want.values()) {
            while (free < slots.length && slots[free] != null) free++;
            if (free >= slots.length) break;
            slots[free] = l;
        }
        for (int i = HANDHELD_SLOTS; i < slots.length; i++) {
            if (!sameSource(before[i], slots[i])) {
                advanceLightEpoch();
                break;
            }
        }
        recount();
    }

    public void clearLights() {
        boolean changed = false;
        for (int i = 0; i < slots.length; i++) {
            changed |= slots[i] != null;
            slots[i] = null;
        }
        if (changed) advanceLightEpoch();
        recount();
    }

    private void advanceLightEpoch() {
        lightEpoch = (lightEpoch + 1) & 0x7FFF;
        if (lightEpoch == 0) lightEpoch = 1;
    }

    private static boolean sameSource(LightRec a, LightRec b) {
        return a == b || a != null && b != null && a.key() == b.key()
                && Float.compare(a.radius(), b.radius()) == 0
                && Float.compare(a.r(), b.r()) == 0 && Float.compare(a.g(), b.g()) == 0
                && Float.compare(a.b(), b.b()) == 0 && Float.compare(a.intensity(), b.intensity()) == 0
                && a.handheld() == b.handheld() && a.traced() == b.traced();
    }

    private void recount() {
        int n = 0;
        for (int i = 0; i < slots.length; i++) if (slots[i] != null) n = i + 1;
        slotCount = n;
    }

    public int slotOfKey(long key) { for (int i = 0; i < slots.length; i++) if (slots[i] != null && slots[i].key() == key) return i; return -1; }
    public int activeLights() { int n = 0; for (LightRec l : slots) if (l != null) n++; return n; }
}
