package dev.softraced.core;

/** Minimal world access for the engine (implemented by the Minecraft glue; faked in tests). */
public interface WorldView {
    int minY();
    /** Exclusive top. */
    int maxYExclusive();
    /** Opaque, identity-comparable handle for the block state at the position (the engine caches per handle). */
    Object stateAt(int x, int y, int z);
    BlockData describe(Object state);
}
