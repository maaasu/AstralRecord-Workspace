package dev.astralrecord.builder.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.astralrecord.builder.api.BuilderWebClient;
import dev.astralrecord.builder.config.AstralBuilderConfig;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.awt.Desktop;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * ゲーム内ブラウザ（MCEF Modern）＋ワンクリック移動／提出・サーバー帰還バーを備えた建築チケット画面。
 * MCEF Modern 未導入時はフォールバック操作画面として動作しクラッシュしない。
 */
public final class AstralBuilderBrowserScreen extends Screen {
    private static final int TOOLBAR_H = 32;
    private static final int MARGIN = 10;
    private static final Pattern TICKET_URL_PATTERN = Pattern.compile("/Builder/Tickets/(B-[A-Za-z0-9]+)", Pattern.CASE_INSENSITIVE);
    private static final String MCEF_MODRINTH_URL = "https://modrinth.com/mod/mcef-modern";
    private static final BuilderWebClient WEB_CLIENT = new BuilderWebClient();

    private final String initialUrl;
    private String activeShortId;
    private final TicketWorldMeta singleplayerTicket;
    private McefBrowserHandle browser;
    private boolean autoLoginRequested;
    private Button enterWorldButton;
    private String statusMessage;

    public AstralBuilderBrowserScreen(String initialUrl, String shortId, TicketWorldMeta singleplayerTicket) {
        super(Component.literal("AstralRecord 建築チケット"));
        this.initialUrl = initialUrl;
        this.activeShortId = shortId;
        this.singleplayerTicket = singleplayerTicket;
    }

    @Override
    protected void init() {
        int x = MARGIN;
        int y = 6;
        int h = 20;

        if (singleplayerTicket != null) {
            // 対応しているチケット作業ワールド（シングルプレイ）専用ボタン
            addRenderableWidget(Button.builder(Component.literal("提出する"), b ->
                    WorldSwitchHelper.submitAndOptionallyReturn(minecraft, null, false, this::setStatus, this::setStatus))
                    .bounds(x, y, 74, h).build());
            x += 78;
            addRenderableWidget(Button.builder(Component.literal("提出してサーバーへ戻る"), b ->
                    WorldSwitchHelper.submitAndOptionallyReturn(minecraft, null, true, this::setStatus, this::setStatus))
                    .bounds(x, y, 142, h).build());
            x += 146;
            addRenderableWidget(Button.builder(Component.literal("サーバーへ戻る"), b ->
                    WorldSwitchHelper.returnToServer(minecraft, singleplayerTicket))
                    .bounds(x, y, 96, h).build());
            x += 100;
        } else {
            // マルチプレイ側ボタン（ワンクリックで作業ワールドへ移動）
            enterWorldButton = addRenderableWidget(Button.builder(enterWorldLabel(), b -> {
                String id = resolveShortId();
                if (id == null || id.isBlank()) {
                    setStatus("ブラウザ内で対象チケットの詳細ページを開いてから押してください。");
                    return;
                }
                WorldSwitchHelper.stageAndEnterTicketWorld(minecraft, id, this::setStatus, this::setStatus);
            }).bounds(x, y, 168, h).build());
            x += 172;
            addRenderableWidget(Button.builder(Component.literal("チケット一覧"), b -> {
                if (browser != null) browser.loadUrl("https://astralrecord.com/Builder/Tickets");
            }).bounds(x, y, 86, h).build());
            x += 90;
        }

        addRenderableWidget(Button.builder(Component.literal("◀"), b -> {
            if (browser != null) browser.goBack();
        }).bounds(x, y, 22, h).build());
        x += 26;
        addRenderableWidget(Button.builder(Component.literal("↻"), b -> {
            if (browser != null) browser.reload();
        }).bounds(x, y, 22, h).build());

        int right = this.width - MARGIN;
        addRenderableWidget(Button.builder(Component.literal("✕"), b -> onClose())
                .bounds(right - 22, y, 22, h).build());
        addRenderableWidget(Button.builder(Component.literal("外部ブラウザ"), b ->
                openExternal(browser != null && browser.currentUrl() != null ? browser.currentUrl() : initialUrl))
                .bounds(right - 102, y, 76, h).build());

        int viewW = browserPixelWidth();
        int viewH = browserPixelHeight();
        if (browser == null) {
            browser = McefBrowserHandle.tryCreate("about:blank", viewW, viewH);
            if (browser != null && !autoLoginRequested) {
                autoLoginRequested = true;
                loadWithAutoLogin();
            }
        } else {
            browser.resize(viewW, viewH);
            browser.setFocus(true);
        }
        this.setFocused(null);

        if (browser == null) {
            int cx = this.width / 2;
            int cy = this.height / 2 + 24;
            addRenderableWidget(Button.builder(Component.literal("MCEF Modern をダウンロード（Modrinth）"), b ->
                    openExternal(MCEF_MODRINTH_URL)).bounds(cx - 125, cy, 250, 20).build());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xCC13151A);
        graphics.fill(0, 0, this.width, TOOLBAR_H, 0xF01E222A);
        graphics.fill(0, TOOLBAR_H - 1, this.width, TOOLBAR_H, 0xFF8C6B3F);

        int bx1 = MARGIN;
        int by1 = TOOLBAR_H + MARGIN;
        int bx2 = this.width - MARGIN;
        int by2 = this.height - MARGIN - (statusMessage != null ? 16 : 0);

        if (browser != null) {
            refreshShortIdFromBrowser();
            browser.render(graphics, bx1, by1, bx2, by2);
        } else {
            graphics.fill(bx1, by1, bx2, by2, 0xEE181B21);
            int cx = this.width / 2;
            int cy = this.height / 2 - 28;
            graphics.centeredText(this.font, "ゲーム内ブラウザを表示するには MCEF Modern (MC 26.3) を mods/ へ導入してください。", cx, cy, 0xFFFAEBC2);
            graphics.centeredText(this.font, "上のボタン（作業ワールド移動・提出・サーバー帰還・外部ブラウザ）はそのまま使えます。", cx, cy + 16, 0xFFB0B5C0);
        }

        if (statusMessage != null) {
            graphics.text(this.font, statusMessage, MARGIN, this.height - 14, 0xFFFAEBC2);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (browser != null && isInsideBrowser(event.x(), event.y())) {
            this.setFocused(null);
            browser.mouseClicked(translateMouse(event), doubleClick);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (browser != null && isInsideBrowser(event.x(), event.y())) {
            browser.mouseReleased(translateMouse(event));
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (browser != null && isInsideBrowser(event.x(), event.y())) {
            browser.mouseMoved(toBrowserX(event.x()), toBrowserY(event.y()));
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (browser != null && isInsideBrowser(mouseX, mouseY)) {
            browser.mouseMoved(toBrowserX(mouseX), toBrowserY(mouseY));
        }
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (browser != null && isInsideBrowser(mouseX, mouseY)) {
            browser.mouseScrolled(toBrowserX(mouseX), toBrowserY(mouseY), scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            return super.keyPressed(event);
        }
        if (browser != null) {
            this.setFocused(null);
            browser.setFocus(true);
            browser.keyPressed(event);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (browser != null && event.key() != InputConstants.KEY_ESCAPE) {
            browser.keyReleased(event);
            return true;
        }
        return super.keyReleased(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (browser != null) {
            this.setFocused(null);
            browser.setFocus(true);
            browser.charTyped(event);
            return true;
        }
        return super.charTyped(event);
    }

    private void loadWithAutoLogin() {
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        String returnPath = extractPath(initialUrl);
        Thread.startVirtualThread(() -> {
            String target = initialUrl;
            try {
                AstralBuilderConfig cfg = AstralBuilderConfig.loadOrCreate(mc.gameDirectory.toPath().resolve("config"));
                if (cfg.isConfigured()) {
                    target = WEB_CLIENT.requestBrowserLoginUrl(cfg, returnPath);
                }
            } catch (Exception ignored) {
                // 未設定または通信失敗時はそのまま通常 URL を開く
            }
            String finalUrl = target;
            mc.execute(() -> {
                if (browser != null) {
                    browser.loadUrl(finalUrl);
                    browser.setFocus(true);
                }
            });
        });
    }

    private static String extractPath(String url) {
        try {
            URI uri = URI.create(url);
            String path = uri.getRawPath();
            if (path != null && path.startsWith("/Builder/")) {
                return path;
            }
        } catch (Exception ignored) {
            // Fallback.
        }
        return "/Builder/Tickets";
    }

    @Override
    public void onClose() {
        if (browser != null) {
            browser.close();
            browser = null;
        }
        super.onClose();
    }

    private void setStatus(String message) {
        this.statusMessage = message;
    }

    private void refreshShortIdFromBrowser() {
        if (browser == null) return;
        String url = browser.currentUrl();
        if (url == null) return;
        Matcher m = TICKET_URL_PATTERN.matcher(url);
        if (m.find()) {
            String found = m.group(1);
            if (!found.equals(activeShortId)) {
                activeShortId = found;
                if (enterWorldButton != null) {
                    enterWorldButton.setMessage(enterWorldLabel());
                }
            }
        }
    }

    private String resolveShortId() {
        refreshShortIdFromBrowser();
        return activeShortId;
    }

    private Component enterWorldLabel() {
        return activeShortId != null && !activeShortId.isBlank()
                ? Component.literal(activeShortId + " の作業ワールドへ移動")
                : Component.literal("選択中チケットの作業ワールドへ");
    }

    private boolean isInsideBrowser(double mx, double my) {
        return mx >= MARGIN && mx <= this.width - MARGIN && my >= TOOLBAR_H + MARGIN && my <= this.height - MARGIN;
    }

    private int guiScale() {
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        return Math.max(1, mc.getWindow().getGuiScale());
    }

    private int browserPixelWidth() {
        return Math.max(64, (this.width - MARGIN * 2) * guiScale());
    }

    private int browserPixelHeight() {
        return Math.max(64, (this.height - TOOLBAR_H - MARGIN * 2) * guiScale());
    }

    private int toBrowserX(double mx) {
        return (int) Math.round((mx - MARGIN) * guiScale());
    }

    private int toBrowserY(double my) {
        return (int) Math.round((my - (TOOLBAR_H + MARGIN)) * guiScale());
    }

    private MouseButtonEvent translateMouse(MouseButtonEvent event) {
        return new MouseButtonEvent(toBrowserX(event.x()), toBrowserY(event.y()), event.buttonInfo());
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
            // Ignore malformed URL or headless environment.
        }
    }
}
