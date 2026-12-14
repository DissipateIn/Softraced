package dev.softraced.core;

/** Player data the engine needs. Hand items are the BlockData of held block items (null = nothing / not a block). */
public record PlayerView(double x, double eyeY, double z, double lookX, double lookY, double lookZ, BlockData mainHand, BlockData offHand) {}
