package dev.astralrecord.builder.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** MCEF Modern（任意導入）をリフレクション経由で安全にラップするゲーム内 Chromium ブラウザハンドル。 */
public final class McefBrowserHandle implements AutoCloseable {
    private final Object browser;
    private final Method mResize;
    private final Method mSetFocus;
    private final Method mGetTextureView;
    private final Method mMouseClicked;
    private final Method mMouseReleased;
    private final Method mMouseMoved;
    private final Method mMouseScrolled;
    private final Method mKeyPressed;
    private final Method mKeyReleased;
    private final Method mCharTyped;
    private final Method mGetCefBrowser;
    private final Method mClose;

    private McefBrowserHandle(Object browser) throws ReflectiveOperationException {
        this.browser = browser;
        Class<?> iface = Class.forName("net.dimaskama.mcef.api.MCEFBrowser");
        this.mResize = iface.getMethod("resize", int.class, int.class);
        this.mSetFocus = iface.getMethod("setFocus", boolean.class);
        this.mGetTextureView = iface.getMethod("getTextureView");
        this.mMouseClicked = iface.getMethod("onMouseClicked", MouseButtonEvent.class, boolean.class);
        this.mMouseReleased = iface.getMethod("onMouseReleased", MouseButtonEvent.class);
        this.mMouseMoved = iface.getMethod("onMouseMoved", int.class, int.class);
        this.mMouseScrolled = iface.getMethod("onMouseScrolled", int.class, int.class, double.class);
        this.mKeyPressed = iface.getMethod("onKeyPressed", KeyEvent.class);
        this.mKeyReleased = iface.getMethod("onKeyReleased", KeyEvent.class);
        this.mCharTyped = iface.getMethod("onCharTyped", CharacterEvent.class);
        this.mGetCefBrowser = iface.getMethod("getCefBrowser");
        this.mClose = iface.getMethod("close");
    }

    public static boolean isMcefInstalled() {
        return FabricLoader.getInstance().isModLoaded("mcef-modern")
                || FabricLoader.getInstance().isModLoaded("mcef");
    }

    public static McefBrowserHandle tryCreate(String url, int width, int height) {
        if (!isMcefInstalled()) return null;
        try {
            Class<?> apiClass = Class.forName("net.dimaskama.mcef.api.MCEFApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            if (api == null) return null;
            Object b = apiClass.getMethod("createBrowser", String.class, boolean.class).invoke(api, url, false);
            if (b == null) return null;
            McefBrowserHandle handle = new McefBrowserHandle(b);
            handle.resize(Math.max(64, width), Math.max(64, height));
            handle.setFocus(true);
            return handle;
        } catch (Throwable ex) {
            System.err.println("[AstralBuilder] MCEF browser initialization failed: " + ex.getMessage());
            return null;
        }
    }

    public void resize(int width, int height) {
        invokeQuietly(mResize, Math.max(64, width), Math.max(64, height));
    }

    public void setFocus(boolean focused) {
        invokeQuietly(mSetFocus, focused);
    }

    public void render(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2) {
        Object view = invokeQuietly(mGetTextureView);
        if (view instanceof GpuTextureView gpuView) {
            graphics.blit(gpuView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR),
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

    public void mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        setFocus(true);
        invokeQuietly(mMouseClicked, event, doubleClick);
    }

    public void mouseReleased(MouseButtonEvent event) {
        invokeQuietly(mMouseReleased, event);
    }

    public void mouseMoved(int x, int y) {
        invokeQuietly(mMouseMoved, x, y);
    }

    public void mouseScrolled(int x, int y, double deltaY) {
        invokeQuietly(mMouseScrolled, x, y, deltaY);
    }

    public void keyPressed(KeyEvent event) {
        invokeQuietly(mKeyPressed, event);
    }

    public void keyReleased(KeyEvent event) {
        invokeQuietly(mKeyReleased, event);
    }

    public void charTyped(CharacterEvent event) {
        invokeQuietly(mCharTyped, event);
    }

    @Override
    public void close() {
        invokeQuietly(mClose);
    }

    private Object invokeQuietly(Method method, Object... args) {
        try {
            return method.invoke(browser, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Object invokeCef(String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            Object cef = mGetCefBrowser.invoke(browser);
            if (cef == null) return null;
            return cef.getClass().getMethod(methodName, paramTypes).invoke(cef, args);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
