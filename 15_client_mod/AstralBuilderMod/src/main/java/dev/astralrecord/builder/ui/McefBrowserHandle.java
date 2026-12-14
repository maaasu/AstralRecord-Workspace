package dev.astralrecord.builder.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.dimaskama.mcef.api.MCEFApi;
import net.dimaskama.mcef.api.MCEFBrowser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** MCEF Modern（任意導入）を安全にラップするゲーム内 Chromium ブラウザハンドル。 */
public final class McefBrowserHandle implements AutoCloseable {
    private final MCEFBrowser browser;

    private McefBrowserHandle(MCEFBrowser browser) {
        this.browser = browser;
    }

    public static boolean isMcefInstalled() {
        return FabricLoader.getInstance().isModLoaded("mcef-modern")
                || FabricLoader.getInstance().isModLoaded("mcef");
    }

    public static McefBrowserHandle tryCreate(String url, int width, int height) {
        if (!isMcefInstalled()) return null;
        try {
            return Inner.create(url, Math.max(64, width), Math.max(64, height));
        } catch (Throwable ex) {
            System.err.println("[AstralBuilder] MCEF browser initialization failed: " + ex.getMessage());
            return null;
        }
    }

    private static final class Inner {
        static McefBrowserHandle create(String url, int width, int height) {
            MCEFApi api = MCEFApi.getInstance();
            if (api == null) return null;
            MCEFBrowser b = api.createBrowser(url, false);
            if (b == null) return null;
            b.resize(width, height);
            b.setFocus(true);
            return new McefBrowserHandle(b);
        }
    }

    public void resize(int width, int height) {
        browser.resize(Math.max(64, width), Math.max(64, height));
    }

    public void render(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2) {
        GpuTextureView view = browser.getTextureView();
        if (view != null) {
            graphics.blit(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR),
                    x1, y1, x2, y2, 0.0f, 1.0f, 0.0f, 1.0f);
        }
    }

    public void loadUrl(String url) {
        invokeCef("loadURL", new Class<?>[] { String.class }, url);
    }

    public void reload() {
        invokeCef("reload", new Class<?>[0]);
    }

    public void goBack() {
        Object can = invokeCef("canGoBack", new Class<?>[0]);
        if (Boolean.TRUE.equals(can)) {
            invokeCef("goBack", new Class<?>[0]);
        }
    }

    public String currentUrl() {
        Object url = invokeCef("getURL", new Class<?>[0]);
        return url instanceof String s ? s : null;
    }

    private Object invokeCef(String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            Object cef = browser.getClass().getMethod("getCefBrowser").invoke(browser);
            if (cef == null) return null;
            return cef.getClass().getMethod(methodName, paramTypes).invoke(cef, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        browser.setFocus(true);
        browser.onMouseClicked(event, doubleClick);
    }

    public void mouseReleased(MouseButtonEvent event) {
        browser.onMouseReleased(event);
    }

    public void mouseMoved(int x, int y) {
        browser.onMouseMoved(x, y);
    }

    public void mouseScrolled(int x, int y, double deltaY) {
        browser.onMouseScrolled(x, y, deltaY);
    }

    public void keyPressed(KeyEvent event) {
        browser.onKeyPressed(event);
    }

    public void keyReleased(KeyEvent event) {
        browser.onKeyReleased(event);
    }

    public void charTyped(CharacterEvent event) {
        browser.onCharTyped(event);
    }

    @Override
    public void close() {
        try {
            browser.close();
        } catch (Throwable ignored) {
            // Ignore shutdown errors.
        }
    }
}
