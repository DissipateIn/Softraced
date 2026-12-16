package dev.softraced.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Mod Menu (optional): adds the "Configure" button for Softraced, which opens the Softraced settings screen. */
public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() { return SoftracedClient::openSettings; }
}
