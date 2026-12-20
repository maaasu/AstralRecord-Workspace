package dev.astralrecord.builder.ui;

import dev.astralrecord.builder.AstralBuilderClientMod;
import dev.astralrecord.builder.api.BuilderWebClient;
import dev.astralrecord.builder.selection.BuildSelectionOverlay;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.awt.Desktop;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * MCEF ブラウザを使わない超軽量ネイティブ Minecraft GUI。
 * マルチプレイではチケット一覧・ワンクリック作業ワールド移動、
 * チケット作業ワールド（シングルプレイ）では提出・自動反映付きサーバー帰還を提供する。
 */
public final class AstralTicketScreen extends Screen {
    private static final int PAGE_SIZE = 6;

    private final String focusedShortId;
    private final TicketWorldMeta singleplayerTicket;
    private final List<BuilderWebClient.TicketItem> tickets = new ArrayList<>();
    private int page;
    private boolean loading;
    private boolean busy;
    private String statusMessage;

    public AstralTicketScreen(String focusedShortId, TicketWorldMeta singleplayerTicket) {
        super(Component.literal("AstralRecord 建築チケット"));
        this.focusedShortId = focusedShortId;
        this.singleplayerTicket = singleplayerTicket;
        if (focusedShortId != null && !focusedShortId.isBlank()) {
            BuildSelectionOverlay.setFocusedTicket(focusedShortId);
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        if (singleplayerTicket != null) {
            initSingleplayerWorkspace();
        } else {
            initMultiplayerTicketList();
        }
    }

    private void initSingleplayerWorkspace() {
        int panelW = Math.min(360, this.width - 32);
        int x = (this.width - panelW) / 2;
        int y = Math.max(96, this.height / 2 - 20);

        Button submitAndReturn = addRenderableWidget(Button.builder(
                Component.literal("提出してサーバーへ戻る（自動反映）"), b -> {
                    if (busy) return;
                    busy = true;
                    init();
                    WorldSwitchHelper.submitAndOptionallyReturn(
                            minecraft, null, true, this::setStatus, this::onActionError);
                }).bounds(x, y, panelW, 24).build());
        submitAndReturn.active = !busy;

        Button submitOnly = addRenderableWidget(Button.builder(
                Component.literal("提出のみ（このまま編集を続ける）"), b -> {
                    if (busy) return;
                    busy = true;
                    init();
                    WorldSwitchHelper.submitAndOptionallyReturn(
                            minecraft, null, false, msg -> {
                                busy = false;
                                setStatus(msg);
                                init();
                            }, this::onActionError);
                }).bounds(x, y + 30, panelW, 20).build());
        submitOnly.active = !busy;

        Button returnOnly = addRenderableWidget(Button.builder(
                Component.literal("サーバーへ戻る（提出せず）"), b -> {
                    if (busy) return;
                    busy = true;
                    setStatus("サーバーへ再接続しています...");
                    WorldSwitchHelper.returnToServer(minecraft, singleplayerTicket);
                }).bounds(x, y + 56, panelW / 2 - 4, 20).build());
        returnOnly.active = !busy;

        addRenderableWidget(Button.builder(Component.literal("設定"), b ->
                minecraft.gui.setScreen(new AstralBuilderSettingsScreen(this)))
                .bounds(x + panelW / 2 + 4, y + 56, panelW / 4 - 4, 20).build());

        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(x + (panelW * 3) / 4 + 4, y + 56, panelW / 4 - 4, 20).build());
    }

    private void initMultiplayerTicketList() {
        int panelW = Math.min(520, this.width - 28);
        int left = (this.width - panelW) / 2;
        int top = 24;

        int rowY = top + 34;
        if (minecraft != null && !minecraft.hasSingleplayerServer() && minecraft.getCurrentServer() != null) {
            Button newWorldBtn = addRenderableWidget(Button.builder(
                    Component.literal("＋ 新規テンポラリワールド作成（サーバー上）"), b -> {
                        if (busy) return;
                        minecraft.gui.setScreen(new CreateTempWorldScreen(this));
                    }).bounds(left + 10, rowY, panelW - 20, 20).build());
            newWorldBtn.active = !busy;
            rowY += 26;
        }
        if (focusedShortId != null && !focusedShortId.isBlank()) {
            Button quickEnter = addRenderableWidget(Button.builder(
                    Component.literal(focusedShortId + " の作業ワールドへ移動（1クリック）"), b -> {
                        if (busy) return;
                        busy = true;
                        init();
                        WorldSwitchHelper.stageAndEnterTicketWorld(
                                minecraft, focusedShortId, this::setStatus, this::onActionError);
                    }).bounds(left + 10, rowY, panelW - 20, 22).build());
            quickEnter.active = !busy;
            rowY += 30;
        }

        int totalPages = Math.max(1, (tickets.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= totalPages) page = totalPages - 1;
        int start = page * PAGE_SIZE;
        int end = Math.min(tickets.size(), start + PAGE_SIZE);
        int btnW = 122;
        for (int i = start; i < end; i++) {
            BuilderWebClient.TicketItem item = tickets.get(i);
            int y = rowY + (i - start) * 26;
            Button enterBtn = addRenderableWidget(Button.builder(
                    Component.literal("作業ワールドへ移動"), b -> {
                        if (busy) return;
                        busy = true;
                        init();
                        WorldSwitchHelper.stageAndEnterTicketWorld(
                                minecraft, item.shortId(), this::setStatus, this::onActionError);
                    }).bounds(left + panelW - btnW - 10, y, btnW, 20).build());
            enterBtn.active = !busy;
        }

        int footerY = this.height - 34;
        Button prevBtn = addRenderableWidget(Button.builder(Component.literal("◀ 前へ"), b -> {
            if (page > 0) {
                page--;
                init();
            }
        }).bounds(left, footerY, 64, 20).build());
        prevBtn.active = page > 0 && !busy;

        Button nextBtn = addRenderableWidget(Button.builder(Component.literal("次へ ▶"), b -> {
            if (page + 1 < totalPages) {
                page++;
                init();
            }
        }).bounds(left + 68, footerY, 64, 20).build());
        nextBtn.active = page + 1 < totalPages && !busy;

        Button refreshBtn = addRenderableWidget(Button.builder(Component.literal("↻ 更新"), b -> {
            loadTickets();
            BuildSelectionOverlay.refreshWorldTicketsAsync(minecraft);
        }).bounds(left + 136, footerY, 58, 20).build());
        refreshBtn.active = !loading && !busy;

        addRenderableWidget(Button.builder(Component.literal("設定"), b ->
                minecraft.gui.setScreen(new AstralBuilderSettingsScreen(this)))
                .bounds(left + 198, footerY, 52, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Webで開く"), b -> {
            String url = AstralBuilderClientMod.webBaseUrl(minecraft) + "/Builder/Tickets"
                    + (focusedShortId != null && !focusedShortId.isBlank() ? "/" + focusedShortId : "");
            openExternal(url);
        }).bounds(left + panelW - 140, footerY, 74, 20).build());

        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(left + panelW - 62, footerY, 62, 20).build());

        if (tickets.isEmpty() && !loading && statusMessage == null) {
            loadTickets();
        }
    }

    private void loadTickets() {
        loading = true;
        statusMessage = "チケット一覧を取得中...";
        init();
        Thread.startVirtualThread(() -> {
            try {
                List<BuilderWebClient.TicketItem> fetched = AstralBuilderClientMod.fetchTickets(minecraft);
                minecraft.execute(() -> {
                    tickets.clear();
                    tickets.addAll(fetched);
                    loading = false;
                    statusMessage = fetched.isEmpty() ? "オープン中のチケットはありません。" : null;
                    init();
                });
            } catch (Exception ex) {
                minecraft.execute(() -> {
                    loading = false;
                    statusMessage = "取得エラー: " + ex.getMessage();
                    init();
                });
            }
        });
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xB813151A);
        if (singleplayerTicket != null) {
            renderSingleplayerPanel(graphics);
        } else {
            renderMultiplayerPanel(graphics);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void renderSingleplayerPanel(GuiGraphicsExtractor graphics) {
        int panelW = Math.min(390, this.width - 20);
        int left = (this.width - panelW) / 2;
        int top = Math.max(24, this.height / 2 - 102);
        int bottom = Math.max(top + 196, this.height / 2 + 88);

        graphics.fill(left, top, left + panelW, bottom, 0xEE1E222A);
        graphics.fill(left, top, left + panelW, top + 2, 0xFFE6C67C);
        graphics.fill(left, bottom - 1, left + panelW, bottom, 0xFF4E5769);

        int cx = this.width / 2;
        String title = singleplayerTicket.title() == null || singleplayerTicket.title().isBlank()
                ? "（名称未設定）" : singleplayerTicket.title();
        graphics.centeredText(this.font, "建築チケット作業ワールド", cx, top + 12, 0xFFFAEBC2);
        graphics.centeredText(this.font, singleplayerTicket.shortId() + "  " + title, cx, top + 28, 0xFFF1EFE9);
        String sizeInfo = singleplayerTicket.worldId() + "  "
                + singleplayerTicket.sizeX() + "×" + singleplayerTicket.sizeY() + "×" + singleplayerTicket.sizeZ()
                + "  (" + singleplayerTicket.minX() + "," + singleplayerTicket.minY() + "," + singleplayerTicket.minZ() + ")";
        graphics.centeredText(this.font, sizeInfo, cx, top + 44, 0xFFB0B5C0);

        if (statusMessage != null) {
            graphics.centeredText(this.font, statusMessage, cx, bottom - 18, 0xFFFAEBC2);
        }
    }

    private void renderMultiplayerPanel(GuiGraphicsExtractor graphics) {
        int panelW = Math.min(520, this.width - 28);
        int left = (this.width - panelW) / 2;
        int top = 24;
        int bottom = this.height - 44;

        graphics.fill(left, top, left + panelW, bottom, 0xEE1E222A);
        graphics.fill(left, top, left + panelW, top + 2, 0xFFE6C67C);
        graphics.fill(left, top + 26, left + panelW, top + 27, 0xFF4E5769);

        graphics.text(this.font, "AstralRecord 建築チケット一覧", left + 12, top + 10, 0xFFFAEBC2);
        int totalPages = Math.max(1, (tickets.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        String countText = tickets.size() + " 件 (" + (page + 1) + "/" + totalPages + ")";
        graphics.text(this.font, countText, left + panelW - this.font.width(countText) - 12, top + 10, 0xFFB0B5C0);

        int rowY = top + 34
                + (minecraft != null && !minecraft.hasSingleplayerServer() && minecraft.getCurrentServer() != null ? 26 : 0)
                + (focusedShortId != null && !focusedShortId.isBlank() ? 30 : 0);
        int start = page * PAGE_SIZE;
        int end = Math.min(tickets.size(), start + PAGE_SIZE);
        int textMaxW = panelW - 148;
        for (int i = start; i < end; i++) {
            BuilderWebClient.TicketItem item = tickets.get(i);
            int y = rowY + (i - start) * 26;
            graphics.fill(left + 10, y - 2, left + panelW - 10, y + 22, (i & 1) == 0 ? 0x66262B35 : 0x44181B21);
            String title = item.title() == null || item.title().isBlank() ? "（名称未設定）" : item.title();
            int sx = item.maxX() - item.minX() + 1;
            int sy = item.maxY() - item.minY() + 1;
            int sz = item.maxZ() - item.minZ() + 1;
            String line1 = item.shortId() + " " + title;
            if (this.font.width(line1) > textMaxW) {
                line1 = this.font.plainSubstrByWidth(line1, Math.max(40, textMaxW - 10)) + "...";
            }
            String line2 = item.worldId() + " | " + sx + "×" + sy + "×" + sz + " | v" + item.latestRevision() + " [" + item.status() + "]";
            graphics.text(this.font, line1, left + 16, y, 0xFFF1EFE9);
            graphics.text(this.font, line2, left + 16, y + 10, 0xFFB0B5C0);
        }

        if (statusMessage != null) {
            graphics.text(this.font, statusMessage, left + 12, bottom - 14, 0xFFFAEBC2);
        }
    }

    private void setStatus(String message) {
        this.statusMessage = message;
    }

    private void onActionError(String message) {
        this.busy = false;
        this.statusMessage = message;
        init();
    }

    private static void openExternal(String url) {
        try {
            URI uri = URI.create(url);
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri);
                return;
            }
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else {
                new ProcessBuilder("xdg-open", url).start();
            }
        } catch (Exception ignored) {
            // Ignore headless or malformed URL.
        }
    }
}
