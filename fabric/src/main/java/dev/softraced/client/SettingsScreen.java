package dev.softraced.client;

import dev.softraced.core.SettingsModel;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Softraced settings screen: one cycle-button per setting (see {@link SettingsModel}). Deliberately uses only the most stable widget API
 * (Screen.init, Button.builder, StringWidget, Tooltip) and no custom rendering, so it should survive Minecraft's GUI render rewrites.
 * "Done" applies + saves, "Cancel"/Esc discards.
 */
public final class SettingsScreen extends Screen {
    private final Screen parent;
    private final SettingsModel model;
    private final Consumer<SettingsModel> onDone;
    private final String status;

    public SettingsScreen(Screen parent, SettingsModel model, Consumer<SettingsModel> onDone, String status) {
        super(Component.literal("Softraced settings"));
        this.parent = parent; this.model = model; this.onDone = onDone; this.status = status;
    }

    @Override
    protected void init() {
        int w = 310, x = (this.width - w) / 2, cw = w / 2 - 2, rows = (SettingsModel.COUNT + 1) / 2, y = Math.max(34, this.height / 2 - (rows * 24 + 80) / 2);
        this.addRenderableWidget(new StringWidget(x, y - 22, w, 12, this.title, this.font));
        for (int i = 0; i < SettingsModel.COUNT; i++) {
            final int idx = i;
            Button b = Button.builder(Component.literal(model.label(idx)), btn -> {
                        model.cycle(idx);
                        btn.setMessage(Component.literal(model.label(idx)));
                    })
                    .bounds(x + (i % 2) * (cw + 4), y + (i / 2) * 24, cw, 20)
                    .tooltip(Tooltip.create(Component.literal(model.hint(idx))))
                    .build();
            if (model.isPackControlled(idx)) b.active = false;
            this.addRenderableWidget(b);
        }
        int by = y + rows * 24 + 8;
        this.addRenderableWidget(Button.builder(Component.literal("Reset to defaults"), btn -> {
            model.reset(); this.rebuildWidgets();
        }).bounds(x, by, w, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Done"), btn -> { onDone.accept(model); this.onClose(); })
                .bounds(x, by + 24, w / 2 - 2, 20).build());
        this.addRenderableWidget(new StringWidget(x, by + 52, w, 12, Component.literal(status), this.font));
        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), btn -> this.onClose())
                .bounds(x + w / 2 + 2, by + 24, w / 2 - 2, 20).build());
    }

    @Override
    public void onClose() { this.minecraft.setScreenAndShow(parent); }
}
