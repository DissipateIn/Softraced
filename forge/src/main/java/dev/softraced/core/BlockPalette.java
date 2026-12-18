package dev.softraced.core;

/** Per block-id data used for GI hit shading and tinted shadows. 2 vec4 per id (see SrLayout.PALETTE_VEC4). */
public final class BlockPalette {
    private long paletteVersion;
    private long faceVersion;
    public long paletteVersion() { return paletteVersion; }
    public long faceVersion() { return faceVersion; }
    /** [r,g,b,opacity] per id; negative opacity marks water and rgb stores Beer-Lambert absorption per block. */
    public final float[] colorOpacity = new float[SrLayout.MAX_PALETTE * 4];
    /** [r,g,b,0] emitted radiance per id. */
    public final float[] emission = new float[SrLayout.MAX_PALETTE * 4];

    /** [r,g,b,0] colour per block id and face (+X,-X,+Y,-Y,+Z,-Z). */
    public final float[] faceColor = new float[SrLayout.MAX_PALETTE * SrLayout.FACE_COUNT * 4];
    /** Roughness 0..1 per id (see materialWord). */
    public final float[] roughness = new float[SrLayout.MAX_PALETTE];
    /** Metalness 0..1 per id. Uploaded together with roughness in emission.w as round(metallic*255) + roughness (roughness < 1). */
    public final float[] metallic = new float[SrLayout.MAX_PALETTE];

    public BlockPalette() {
        java.util.Arrays.fill(roughness, 1f); java.util.Arrays.fill(faceColor, 0.5f); for (int i = 0; i < SrLayout.MAX_PALETTE; i++) { colorOpacity[i*4] = colorOpacity[i*4+1] = colorOpacity[i*4+2] = 0.5f; } }

    public void set(int id, float r, float g, float b, float opacity, float er, float eg, float eb) {
        if (id < 0 || id >= SrLayout.MAX_PALETTE) return;
        colorOpacity[id*4] = r; colorOpacity[id*4+1] = g; colorOpacity[id*4+2] = b; colorOpacity[id*4+3] = opacity;
        emission[id*4] = er; emission[id*4+1] = eg; emission[id*4+2] = eb;
        for (int f = 0; f < SrLayout.FACE_COUNT; f++) setFace(id, f, r, g, b);
        paletteVersion++;          // default: every face has the block colour
    }

    public void setFace(int id, int face, float r, float g, float b) {
        int o = (id * SrLayout.FACE_COUNT + face) * 4;
        faceColor[o] = r; faceColor[o + 1] = g; faceColor[o + 2] = b; faceColor[o + 3] = 1f;
        faceVersion++;
    }
    /** Convenience: top (+Y), bottom (-Y) and the four side faces. */
    public void setFaces(int id, float[] top, float[] bottom, float[] side) {
        setFace(id, 2, top[0], top[1], top[2]); setFace(id, 3, bottom[0], bottom[1], bottom[2]);
        for (int f : new int[]{0, 1, 4, 5}) setFace(id, f, side[0], side[1], side[2]);
    }
    /** Applies biome tint while keeping the incremental palette/face upload versions coherent. */
    public void applyTint(int id, float[] tint, boolean topOnly, boolean multiplyFaces) {
        if (id < 0 || id >= SrLayout.MAX_PALETTE || tint == null || tint.length < 3) return;
        if (!topOnly) {
            colorOpacity[id * 4] = tint[0];
            colorOpacity[id * 4 + 1] = tint[1];
            colorOpacity[id * 4 + 2] = tint[2];
            paletteVersion++;
        }
        for (int face = 0; face < SrLayout.FACE_COUNT; face++) {
            if (topOnly && face != 2) continue;
            int offset = (id * SrLayout.FACE_COUNT + face) * 4;
            if (multiplyFaces) {
                faceColor[offset] *= tint[0] * 1.6f;
                faceColor[offset + 1] *= tint[1] * 1.6f;
                faceColor[offset + 2] *= tint[2] * 1.6f;
            } else {
                faceColor[offset] = tint[0];
                faceColor[offset + 1] = tint[1];
                faceColor[offset + 2] = tint[2];
            }
        }
        faceVersion++;
    }

    public void setRoughness(int id, float v) { if (id >= 0 && id < SrLayout.MAX_PALETTE) { roughness[id] = v; paletteVersion++; } }
    public void setMaterial(int id, float rough, float metal) {
        if (id < 0 || id >= SrLayout.MAX_PALETTE) return;
        roughness[id] = Math.max(0f, Math.min(0.999f, rough)); metallic[id] = Math.max(0f, Math.min(1f, metal)); paletteVersion++;
    }
    /** emission.w as seen by the shaders. */
    public float materialWord(int id) { return Math.round(metallic[id] * 255f) + Math.min(0.999f, roughness[id]); }
}
