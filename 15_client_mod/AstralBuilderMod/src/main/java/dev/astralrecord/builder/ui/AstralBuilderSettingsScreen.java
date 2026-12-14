package dev.astralrecord.builder.ui;

import dev.astralrecord.builder.config.AstralBuilderConfig;
import dev.astralrecord.builder.selection.BuildSelectionOverlay;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** ModMenu および B キーメニュー内の「設定」から開ける AstralBuilderMod 設定画面。 */
public final class AstralBuilderSettingsScreen extends Screen {
    private final Screen parent;
    private AstralBuilderConfig config;
    private String statusMessage;

    public AstralBuilderSettingsScreen(Screen parent) {
        super(Component.literal("AstralBuilderMod 設定"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearWidgets();
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        Path configDir = mc.gameDirectory.toPath().resolve("config");
        if (config == null) {
            try {
                config = AstralBuilderConfig.loadOrCreate(configDir);
            } catch (IOException ex) {
                config = new AstralBuilderConfig();
                statusMessage = "設定の読込エラー: " + ex.getMessage();
            }
        }

        int panelW = Math.min(340, this.width - 32);
        int x = (this.width - panelW) / 2;
        int y = Math.max(76, this.height / 2 - 44);

        addRenderableWidget(Button.builder(
                Component.literal("Pos1 / Pos2 選択範囲の表示: " + (config.showPosSelectionEnabled() ? "ON" : "OFF")),
                b -> {
                    config.showPosSelection = !config.showPosSelectionEnabled();
                    saveConfig(configDir);
                    init();
                }).bounds(x, y, panelW, 22).build());

        addRenderableWidget(Button.builder(
                Component.literal("他チケットの範囲を常に表示: " + (config.showOtherTicketsEnabled() ? "ON" : "OFF")),
                b -> {
                    config.showOtherTickets = !config.showOtherTicketsEnabled();
                    saveConfig(configDir);
                    if (config.showOtherTicketsEnabled()) {
                        BuildSelectionOverlay.refreshWorldTicketsAsync(mc);
                    }
                    init();
                }).bounds(x, y + 28, panelW, 22).build());

        addRenderableWidget(Button.builder(
                Component.literal("他チケットの範囲を今すぐ再取得"),
                b -> {
                    BuildSelectionOverlay.refreshWorldTicketsAsync(mc);
                    statusMessage = "他チケットの範囲を再取得しました。";
                }).bounds(x, y + 58, panelW, 20).build());

        addRenderableWidget(Button.builder(Component.literal("完了"), b -> onClose())
                .bounds(x, y + 88, panelW, 20).build());
    }

    private void saveConfig(Path configDir) {
        try {
            config.save(configDir);
            statusMessage = "設定を保存しました。";
        } catch (IOException ex) {
            statusMessage = "保存エラー: " + ex.getMessage();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xB813151A);
        int panelW = Math.min(380, this.width - 20);
        int left = (this.width - panelW) / 2;
        int top = Math.max(24, this.height / 2 - 86);
        int bottom = Math.max(top + 196, this.height / 2 + 88);

        graphics.fill(left, top, left + panelW, bottom, 0xEE1E222A);
        graphics.fill(left, top, left + panelW, top + 2, 0xFFE6C67C);
        graphics.fill(left, bottom - 1, left + panelW, bottom, 0xFF4E5769);

        int cx = this.width / 2;
        graphics.centeredText(this.font, "AstralBuilderMod 表示設定", cx, top + 14, 0xFFFAEBC2);
        graphics.centeredText(this.font, "キー割り当てはバニラの「操作設定 → キー割り当て」で変更できます。", cx, top + 28, 0xFFB0B5C0);

        if (statusMessage != null) {
            graphics.centeredText(this.font, statusMessage, cx, bottom - 16, 0xFFFAEBC2);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        mc.gui.setScreen(parent);
    }
}
