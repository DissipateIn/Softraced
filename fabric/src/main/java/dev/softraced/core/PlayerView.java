package dev.softraced.core;

/** Player data the engine needs. Enchantment flags are snapshotted on the client thread. */
public record PlayerView(double x, double eyeY, double z, double lookX, double lookY, double lookZ,
                         BlockData mainHand, BlockData offHand, boolean mainHandEnchanted, boolean offHandEnchanted) {
    /** Source-compatible constructor for tests and adapters without enchantment metadata. */
    public PlayerView(double x, double eyeY, double z, double lookX, double lookY, double lookZ,
                      BlockData mainHand, BlockData offHand) {
        this(x, eyeY, z, lookX, lookY, lookZ, mainHand, offHand, false, false);
    }
}
