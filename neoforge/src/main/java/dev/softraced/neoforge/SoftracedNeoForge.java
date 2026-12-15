package dev.softraced.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/** NeoForge 1.21.1 entry point. Client only: on a dedicated server the mod is not loaded. */
@Mod(value = SoftracedNeoForge.MOD_ID, dist = Dist.CLIENT)
public final class SoftracedNeoForge {
    public static final String MOD_ID = "softraced";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SoftracedNeoForge(ModContainer container) {
        SoftracedClient.init(container);
    }
}
