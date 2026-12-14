package dev.softraced.forge;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/** Forge entry point. Client only: on a dedicated server the mod does nothing. */
@Mod(SoftracedForge.MOD_ID)
public final class SoftracedForge {
    public static final String MOD_ID = "softraced";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SoftracedForge() {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> SoftracedClient::init);
    }
}
