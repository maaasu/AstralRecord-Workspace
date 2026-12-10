package dev.astralrecord.server.core;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.LANGUAGE;
import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.MENU_STYLE;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.player.menu.KeyMenuArt;
import dev.astralrecord.server.feature.player.menu.KeyMenuArt.Detail;
import dev.astralrecord.server.feature.player.menu.KeyMenuArt.Hint;
import dev.astralrecord.server.feature.player.menu.KeyMenuArt.Span;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.hud.panel.PanelGlyphs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityTeleportEvent;
import net.minestom.server.event.inventory.InventoryOpenEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;

/**
 * Java 版のメインメニューとプレイヤー設定を、目の前のパネル（タイトル表示）として開き、
 * W A S D・スペース・スニークで操作する。メニューの形式の設定がチェスト画面のとき、
 * パックの新メニューを適用していないとき、統合版では従来のチェスト画面を使う。
 */
public final class KeyMenus {
    private static final Tag<Overlay> OPEN = Tag.Transient("astralrecord.key_menu");
    private static final Title.Times TIMES = Title.Times.times(Duration.ZERO, Duration.ofSeconds(30), Duration.ZERO);
    private static final String PANEL = "PANEL";
    private static final int TICK = 2;
    private static final int RESEND_TICKS = 200;
    private static final int REPEAT_DELAY_TICKS = 8;
    private static final int REPEAT_TICKS = 4;
    private static final int MOUNT_GRACE_TICKS = 20;
    private static final int[] LEGACY = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    // 羊皮紙の説明欄では明るい表示色が読みにくいため、同じ意味の濃い色を使う。
    private static final int INK_ON = 0x1E6B1E;
    private static final int INK_OFF = 0x9A2020;
    private static final int INK_CHOICE = 0x1F4F86;
    private static final int INK_CHANGED = 0x8A5A00;

    private enum Page { MAIN, SETTINGS }

    /** 設定一覧の 1 行。entry が null の行は表示言語。 */
    private record Line(PlayerSettingMenu.Entry entry) {}

    private record Styled(String text, Integer color) {}

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final PlayerMenus navigation;
    private final InventoryMenus inventories;
    private final Worlds worlds;
    private final Predicate<Player> packReady;
    private final Consumer<Player> closeActionRing;
    private final KeyMenuArt art;

    public KeyMenus(AstralApi api, PlayerSessions sessions, PlayerMenus navigation, InventoryMenus inventories, Worlds worlds,
             Predicate<Player> packReady, Consumer<Player> closeActionRing) {
        this.api = api;
        this.sessions = sessions;
        this.navigation = navigation;
        this.inventories = inventories;
        this.worlds = worlds;
        this.packReady = packReady;
        this.closeActionRing = closeActionRing;
        var glyphs = PanelGlyphs.menu();
        art = glyphs == null ? null : new KeyMenuArt(glyphs);
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerInputEvent.class, this::input);
        events.addListener(PlayerDisconnectEvent.class, event -> {
            // 退出の回収（collect）より先に呼ばれても、下書きを通知なしで設定へ反映してから閉じる。
            var overlay = event.getPlayer().getTag(OPEN);
            if (overlay == null) return;
            commit(overlay, false);
            close(overlay, false);
        });
        // 攻撃を受けたら、盾・回避・無敵などで防いで取り消された場合も閉じる。
        events.addListener(EventListener.builder(EntityDamageEvent.class).ignoreCancelled(false).handler(event -> {
            if (event.getEntity() instanceof Player player && player.getTag(OPEN) instanceof Overlay overlay)
                close(overlay, true);
        }).build());
        // 他の機能に移動させられたら閉じる。移動は通知の後に反映されるため、先に降ろし、開いた位置へは戻さない。
        events.addListener(EntityTeleportEvent.class, event -> {
            if (event.getEntity() instanceof Player player && player.getTag(OPEN) instanceof Overlay overlay)
                close(overlay, true, false);
        });
        // パネルの上で開いた自分の所持品画面を操作したら閉じる（その画面はサーバーに通知されず、関門を通らないため）。
        // 閉じるかどうかはクリックが反映されるかと関係ないため、取り消されたクリックでも判定する。
        // 2×2 欄のメニューボタンは閉じずに、続くクリックの処理でパネルを描き直す（開いた直後に届く連打で閉じないようにする）。
        events.addListener(EventListener.builder(InventoryPreClickEvent.class).ignoreCancelled(false).handler(event -> {
            var player = event.getPlayer();
            if (event.getInventory() == player.getInventory() && event.getSlot() != PlayerInventoryUtils.CRAFT_RESULT
                    && player.getTag(OPEN) instanceof Overlay overlay)
                close(overlay, true);
        }).build());
        events.addListener(InventoryOpenEvent.class, event -> {
            var overlay = event.getPlayer().getTag(OPEN);
            if (overlay != null) close(overlay, true);
        });
    }

    /** @return パネルでメインメニューを開いた場合 true。false ならチェスト画面で開く */
    public boolean openMain(Player player) {
        var overlay = player.getTag(OPEN);
        if (overlay != null) {
            if (!usable(player, overlay.session)) {
                close(overlay, true);
                return false;
            }
            if (overlay.page == Page.SETTINGS) commit(overlay, true);
            if (!usable(player, overlay.session)) {
                close(overlay, false);
                return false;
            }
            dismissInventory(player);
            overlay.page = Page.MAIN;
            draw(overlay);
            return true;
        }
        overlay = begin(player);
        if (overlay == null) return false;
        draw(overlay);
        navigation.mainOpened(player);
        return true;
    }

    /** @return パネルでプレイヤー設定を開いた場合 true。false ならチェスト画面で開く */
    public boolean openSettings(Player player, boolean hud, boolean backToMenu) {
        var overlay = player.getTag(OPEN);
        if (overlay == null) {
            overlay = begin(player);
            if (overlay == null) return false;
            GuiSound.OPEN.play(player);
            overlay.settingsReturn = backToMenu;
        } else {
            if (!usable(player, overlay.session)) {
                close(overlay, true);
                return false;
            }
            if (overlay.page == Page.SETTINGS) commit(overlay, true);
            else overlay.settingsReturn = true;
            if (!usable(player, overlay.session)) {
                close(overlay, false);
                return false;
            }
            dismissInventory(player);
        }
        settingsPage(overlay, hud);
        return true;
    }

    /** 設定やキャラクターの読み込み後に描き直す。 */
    public static void refresh(Player player) {
        var overlay = player.getTag(OPEN);
        if (overlay == null) return;
        var owner = overlay.owner();
        if (owner.valid(overlay)) owner.draw(overlay);
        else owner.close(overlay, true);
    }

    /** キャラクターの読み直しや移動の前に、未保存の変更を保存して閉じる。 */
    public static void finish(Player player) {
        var overlay = player.getTag(OPEN);
        if (overlay != null) overlay.owner().close(overlay, true);
    }

    /** 退出時に、未保存の変更を通知せずに設定へ反映して閉じる。 */
    public static void collect(Player player) {
        var overlay = player.getTag(OPEN);
        if (overlay == null) return;
        overlay.owner().commit(overlay, false);
        overlay.owner().close(overlay, false);
    }

    private Overlay begin(Player player) {
        var session = sessions.gameplay(player);
        if (!usable(player, session) || !player.getInventory().getCursorItem().isAir()) return null;
        dismissInventory(player);
        if (player.getOpenInventory() != null || player.hasTag(OPEN)) return null;
        var seat = InputSeat.take(player);
        if (seat == null) return null;
        // パネルは InventoryOpenEvent を通らない。タイトルを描く前にリングの表示と選択を片付ける。
        closeActionRing.accept(player);
        var overlay = new Overlay(player, session, seat);
        player.setTag(OPEN, overlay);
        // 他の機能がタイトルを出すときは、その表示を優先して閉じる（閉じるときの消去で相手のタイトルを消さない）。
        overlay.closeForTitle = () -> close(overlay, true);
        TitleYield.hold(player, overlay.closeForTitle);
        overlay.task = player.scheduler().buildTask(() -> tick(overlay)).repeat(TaskSchedule.tick(TICK)).schedule();
        return overlay;
    }

    /**
     * 開いている画面を閉じる。所持品画面はクライアントが自分で開くため、サーバーの画面がないときは閉じる指示だけを送る
     * （2×2 欄のメニューボタンから開いた場合に、パネルが所持品画面の背後に隠れないようにする）。
     */
    private static void dismissInventory(Player player) {
        if (DialogMenus.isOpen(player)) DialogMenus.close(player);
        if (player.getOpenInventory() != null) player.closeInventory();
        else player.sendPacket(new CloseWindowPacket(0));
    }

    private boolean usable(Player player, Session session) {
        return art != null && session != null && session.settings != null && session.character != null
                && session.character.gameplay() && sessions.isCurrent(player, session) && !session.joining
                && !session.reloading && !session.transferring && !session.departed
                && PANEL.equals(session.settings.value(MENU_STYLE)) && packReady.test(player)
                && player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                && !TitleYield.busy(player)
                && (player.getVehicle() == null || player.hasTag(OPEN));
    }

    private boolean valid(Overlay overlay) {
        var player = overlay.player;
        var session = overlay.session;
        return !overlay.closed && player.getTag(OPEN) == overlay && overlay.seat.intact() && !player.isDead()
                && sessions.isCurrent(player, session) && !session.joining && !session.reloading
                && !session.transferring && !session.departed && session.characterGeneration == overlay.generation
                && session.settings != null && session.character != null && player.getOpenInventory() == null
                // 挑戦中の死亡は被弾を取り消して観戦モードにするため、被弾ではなくここで閉じる。
                && player.getGameMode() != GameMode.SPECTATOR
                && (overlay.age < MOUNT_GRACE_TICKS || overlay.seat.riding());
    }

    private void tick(Overlay overlay) {
        if (overlay.closed) {
            overlay.task.cancel();
            return;
        }
        if (!valid(overlay)) {
            close(overlay, true);
            return;
        }
        overlay.age += TICK;
        var inputs = overlay.player.inputs();
        int vertical = (inputs.backward() ? 1 : 0) - (inputs.forward() ? 1 : 0);
        // パネルで押した向きだけを押し続けとして数え、開く前から押していたキーでは動かさない。
        if (vertical == 0 || vertical != overlay.heldDirection) {
            overlay.held = 0;
            if (vertical == 0) overlay.heldDirection = 0;
        } else {
            overlay.held += TICK;
            if (overlay.held >= REPEAT_DELAY_TICKS && (overlay.held - REPEAT_DELAY_TICKS) % REPEAT_TICKS == 0)
                vertical(overlay, vertical);
        }
        if (overlay.age % RESEND_TICKS == 0) show(overlay);
    }

    private void input(PlayerInputEvent event) {
        var overlay = event.getPlayer().getTag(OPEN);
        if (overlay == null) return;
        if (!valid(overlay)) {
            close(overlay, true);
            return;
        }
        if (event.hasPressedShiftKey()) {
            back(overlay);
            return;
        }
        if (event.hasPressedJumpKey()) {
            confirm(overlay);
            return;
        }
        int vertical = (event.hasPressedBackwardKey() ? 1 : 0) - (event.hasPressedForwardKey() ? 1 : 0);
        int horizontal = (event.hasPressedRightKey() ? 1 : 0) - (event.hasPressedLeftKey() ? 1 : 0);
        if (vertical != 0) {
            overlay.held = 0;
            overlay.heldDirection = vertical;
            vertical(overlay, vertical);
        }
        if (horizontal != 0 && !overlay.closed) horizontal(overlay, horizontal);
    }

    private void vertical(Overlay overlay, int step) {
        if (overlay.page == Page.MAIN) {
            int count = art.roles().size();
            int next;
            if (overlay.selected == count) next = step < 0 ? count - 2 + overlay.column : count;
            else {
                overlay.column = overlay.selected % 2;
                next = overlay.selected + step * 2;
                if (next >= count) next = count;
                if (next < 0) next = overlay.selected;
            }
            moveTo(overlay, next);
            return;
        }
        int size = lines(overlay.hud).size();
        int next = Math.max(-1, Math.min(size - 1, overlay.row + step));
        if (next == overlay.row) return;
        overlay.row = next;
        int visible = art.rows();
        if (next >= overlay.offset + visible) overlay.offset = next - visible + 1;
        if (next >= 0 && next < overlay.offset) overlay.offset = next;
        GuiSound.CURSOR.play(overlay.player);
        draw(overlay);
    }

    private void horizontal(Overlay overlay, int step) {
        if (overlay.page == Page.MAIN) {
            if (overlay.selected >= art.roles().size()) return;
            int column = overlay.selected % 2 + step;
            if (column < 0 || column > 1) return;
            moveTo(overlay, overlay.selected + step);
            return;
        }
        if (overlay.row < 0) {
            boolean hud = step > 0;
            if (hud == overlay.hud) return;
            GuiSound.PAGE.play(overlay.player);
            overlay.hud = hud;
            overlay.offset = 0;
            draw(overlay);
            return;
        }
        change(overlay, lines(overlay.hud).get(overlay.row), step);
    }

    private void moveTo(Overlay overlay, int next) {
        if (next == overlay.selected) return;
        overlay.selected = next;
        GuiSound.CURSOR.play(overlay.player);
        draw(overlay);
    }

    private void confirm(Overlay overlay) {
        var player = overlay.player;
        if (overlay.page == Page.SETTINGS) {
            horizontal(overlay, overlay.row < 0 ? (overlay.hud ? -1 : 1) : 1);
            return;
        }
        var roles = art.roles();
        String role = overlay.selected < roles.size() ? roles.get(overlay.selected) : "close";
        if ("close".equals(role)) {
            GuiSound.CLOSE.play(player);
            close(overlay, false);
            return;
        }
        if (!InventoryMenus.mainAvailable(role)) {
            GuiSound.DENY.play(player);
            return;
        }
        GuiSound.SELECT.play(player);
        if ("settings".equals(role)) {
            overlay.settingsReturn = true;
            settingsPage(overlay, false);
            return;
        }
        close(overlay, false);
        navigation.navigateMenu(player, role);
    }

    private void back(Overlay overlay) {
        var player = overlay.player;
        if (overlay.page == Page.MAIN || !overlay.settingsReturn) {
            GuiSound.CLOSE.play(player);
            close(overlay, true);
            return;
        }
        commit(overlay, true);
        GuiSound.SELECT.play(player);
        if (!usable(player, overlay.session)) {
            // メニューの形式をチェスト画面に切り替えた直後は、戻り先もチェスト画面で開く。
            close(overlay, false);
            inventories.openMain(player);
            return;
        }
        overlay.page = Page.MAIN;
        overlay.selected = Math.max(0, art.roles().indexOf("settings"));
        draw(overlay);
    }

    private void settingsPage(Overlay overlay, boolean hud) {
        overlay.page = Page.SETTINGS;
        overlay.hud = hud;
        overlay.row = 0;
        overlay.offset = 0;
        draw(overlay);
    }

    private void change(Overlay overlay, Line line, int step) {
        var player = overlay.player;
        var session = overlay.session;
        if (line.entry() == null) {
            String next = session.language.equals("ja") ? "en" : "ja";
            if ("en".equals(next) && !api.englishAvailable()) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.TOGGLE.play(player);
            navigation.changeLanguage(player, next, () -> {
                if (player.getTag(OPEN) == overlay && valid(overlay)) draw(overlay);
            });
            return;
        }
        var key = line.entry().key();
        if (!PlayerSettingActions.available(player, key)) {
            GuiSound.DENY.play(player);
            return;
        }
        synchronized (session) {
            if (session.settings == null) return;
            String saved = session.settings.value(key);
            String chosen = overlay.draft.getOrDefault(key, saved);
            String next = step > 0 ? key.next(chosen) : key.previous(chosen);
            if (saved.equals(next)) overlay.draft.remove(key);
            else overlay.draft.put(key, next);
        }
        GuiSound.TOGGLE.play(player);
        draw(overlay);
    }

    private void commit(Overlay overlay, boolean notify) {
        var player = overlay.player;
        var session = overlay.session;
        synchronized (session) {
            if (session.characterGeneration != overlay.generation) {
                overlay.draft.clear();
                return;
            }
            if (overlay.draft.isEmpty() || session.settings == null) return;
            var changes = new EnumMap<>(overlay.draft);
            session.settings.edit(changes);
            overlay.draft.clear();
            if (notify && !session.transferring && player.isOnline() && sessions.isCurrent(player, session))
                navigation.settings.publish(player, session, changes, true);
        }
    }

    private void close(Overlay overlay, boolean commit) {
        close(overlay, commit, true);
    }

    /** @param restore 開いた位置へ戻す場合 true。他の機能が移動させる直前に閉じる場合は false */
    private void close(Overlay overlay, boolean commit, boolean restore) {
        if (overlay.closed) return;
        if (commit && overlay.page == Page.SETTINGS) commit(overlay, true);
        overlay.closed = true;
        var player = overlay.player;
        if (player.getTag(OPEN) == overlay) player.removeTag(OPEN);
        TitleYield.release(player, overlay.closeForTitle);
        if (overlay.task != null) overlay.task.cancel();
        if (player.isOnline()) player.clearTitle();
        overlay.seat.release(restore);
    }

    private void draw(Overlay overlay) {
        if (overlay.closed) return;
        overlay.frame = overlay.page == Page.MAIN ? mainFrame(overlay) : settingsFrame(overlay);
        show(overlay);
    }

    private void show(Overlay overlay) {
        if (overlay.frame != null && overlay.player.isOnline())
            overlay.player.showTitle(Title.title(overlay.frame, Component.empty(), TIMES));
    }

    private Component mainFrame(Overlay overlay) {
        var session = overlay.session;
        String language = session.language;
        var roles = art.roles();
        var buttons = new ArrayList<KeyMenuArt.Button>();
        for (String role : roles) {
            var label = legacy(inventories.mainText(language, "main_" + role));
            buttons.add(new KeyMenuArt.Button(label.text(), color(label, KeyMenuArt.WHITE), InventoryMenus.mainAvailable(role)));
        }
        var closeLabel = legacy(inventories.mainText(language, "main_close"));
        var close = new KeyMenuArt.Button(closeLabel.text(), color(closeLabel, KeyMenuArt.OFF), true);
        String role = overlay.selected < roles.size() ? roles.get(overlay.selected) : "close";
        var name = legacy(inventories.mainText(language, "main_" + role)).text();
        var help = List.of(new Span(legacy(inventories.mainText(language, "main_" + role + "_help")).text(),
                KeyMenuArt.INK));
        String icon = "status".equals(role) ? "profile" : role;
        Detail detail = InventoryMenus.mainAvailable(role)
                ? new Detail(icon, name, help, new Hint(List.of("Space"), text(language,
                        "close".equals(role) ? "menu_panel_key_close" : "menu_panel_key_open")), null)
                : new Detail(icon, name, help, null, text(language, "menu_panel_unavailable"));
        var character = session.character;
        var strip = List.of(new Span(overlay.player.getUsername(), KeyMenuArt.WHITE),
                new Span("  " + api.messages().format(language, "menu_panel_level", "level", character.level(),
                        "class", legacy(character.className()).text()), KeyMenuArt.MUTED));
        String world = worlds.displayName(worlds.worldId(overlay.player.getInstance()));
        var keys = List.of(new Hint(List.of("W", "A", "S", "D"), text(language, "menu_panel_key_select")),
                new Hint(List.of("Space"), text(language, "menu_panel_key_open")),
                new Hint(List.of("Shift"), text(language, "menu_panel_key_close")));
        return art.main(text(language, "menu_panel_title"), strip, world == null ? "" : legacy(world).text(), buttons,
                close, overlay.selected, detail, keys);
    }

    private Component settingsFrame(Overlay overlay) {
        var player = overlay.player;
        var session = overlay.session;
        String language = session.language;
        var lines = lines(overlay.hud);
        overlay.row = Math.min(overlay.row, lines.size() - 1);
        int visible = art.rows();
        overlay.offset = Math.max(0, Math.min(overlay.offset, lines.size() - visible));
        var rows = new ArrayList<KeyMenuArt.Row>();
        for (int i = overlay.offset; i < Math.min(lines.size(), overlay.offset + visible); i++)
            rows.add(row(player, session, overlay, lines.get(i)));
        var tabs = List.of(text(language, "setting_tab_general"), text(language, "setting_tab_hud"));
        Detail detail = overlay.row < 0 ? tabDetail(language, overlay.hud)
                : lineDetail(player, session, overlay, lines.get(overlay.row));
        var keys = List.of(new Hint(List.of("W", "S"), text(language, "menu_panel_key_select")),
                new Hint(List.of("A", "D"), text(language, "menu_panel_key_change")),
                new Hint(List.of("Shift"), text(language,
                        overlay.settingsReturn ? "menu_panel_key_back" : "menu_panel_key_close")));
        return art.settings(text(language, "setting_title"), tabs, overlay.hud ? 1 : 0, rows,
                overlay.row < 0 ? -1 : overlay.row - overlay.offset, overlay.offset, lines.size(), detail, keys);
    }

    /** チェスト画面と同じ並びに、チェスト画面で別ボタンにしている表示言語を同じ位置で加える。 */
    private static List<Line> lines(boolean hud) {
        var lines = new ArrayList<Line>();
        boolean language = !hud;
        for (var entry : PlayerSettingMenu.entries(hud)) {
            if (language && entry.slot() > PlayerSettingMenu.LANGUAGE_SLOT) {
                lines.add(new Line(null));
                language = false;
            }
            lines.add(new Line(entry));
        }
        if (language) lines.add(new Line(null));
        return lines;
    }

    private KeyMenuArt.Row row(Player player, Session session, Overlay overlay, Line line) {
        if (line.entry() == null) {
            return new KeyMenuArt.Row(text(session.language, "language_title"), LANGUAGE.label(session.language),
                    KeyMenuArt.CHOICE, true);
        }
        var key = line.entry().key();
        String label = settingName(session.language, key);
        if (!PlayerSettingActions.available(player, key))
            return new KeyMenuArt.Row(label, "-", KeyMenuArt.DISABLED, false);
        String saved = session.settings.value(key);
        String chosen = overlay.draft.getOrDefault(key, saved);
        int color = !chosen.equals(saved) ? KeyMenuArt.CHANGED : key.onOff()
                ? ("ON".equals(chosen) ? KeyMenuArt.ON : KeyMenuArt.OFF) : KeyMenuArt.CHOICE;
        return new KeyMenuArt.Row(label, key.label(chosen), color, true);
    }

    private Detail lineDetail(Player player, Session session, Overlay overlay, Line line) {
        String language = session.language;
        var change = new Hint(List.of("A", "D"), text(language, "menu_panel_key_change"));
        if (line.entry() == null) {
            var current = List.of(new Span(text(language, "P_5396").replace("{0}", LANGUAGE.label(session.language)),
                    INK_CHOICE));
            boolean locked = "ja".equals(session.language) && !api.englishAvailable();
            return new Detail("settings", text(language, "language_title"), current, locked ? null : change,
                    locked ? legacy(text(language, "option_unavailable")).text() : null);
        }
        var entry = line.entry();
        var key = entry.key();
        String name = settingName(language, key);
        if (!PlayerSettingActions.available(player, key)) {
            var notice = legacy(text(language, "P_6812").replace("{0}", name)).text();
            return new Detail(entry.role(), name, List.of(new Span(notice, INK_OFF)), null,
                    text(language, "menu_panel_unavailable"));
        }
        var lines = new ArrayList<Span>();
        String saved = session.settings.value(key);
        String chosen = overlay.draft.getOrDefault(key, saved);
        if (!chosen.equals(saved)) {
            lines.add(new Span(legacy(text(language, "P_5329").replace("{0}", key.label(saved))
                    .replace("{1}", key.label(chosen))).text(), INK_CHANGED));
        } else {
            int color = key.onOff() ? ("ON".equals(chosen) ? INK_ON : INK_OFF) : INK_CHOICE;
            lines.add(new Span(text(language, "P_5396").replace("{0}", key.label(chosen)), color));
        }
        for (String note : entry.notes()) {
            var styled = legacy(text(language, note));
            lines.add(new Span(styled.text(), Integer.valueOf(LEGACY[12]).equals(styled.color()) ? INK_OFF : KeyMenuArt.INK));
        }
        return new Detail(entry.role(), name, lines, change, null);
    }

    private Detail tabDetail(String language, boolean hud) {
        var lines = List.of(
                new Span(legacy(text(language, hud ? "P_6811" : "setting_general_help")).text(), KeyMenuArt.INK),
                new Span(legacy(text(language, "P_5328")).text(), INK_CHANGED));
        return new Detail(hud ? "setting_screen_hud" : "settings",
                text(language, hud ? "setting_tab_hud" : "setting_tab_general"), lines,
                new Hint(List.of("A", "D"), text(language, "menu_panel_key_switch")), null);
    }

    private String settingName(String language, PlayerSettingKey key) {
        return legacy(text(language, key.messageKey())).text();
    }

    private String text(String language, String key) {
        return api.messages().text(language, key);
    }

    private static int color(Styled styled, int fallback) {
        return styled.color() == null ? fallback : styled.color();
    }

    /** &amp; と § の書式記号を外し、最初の色だけを返す。 */
    private static Styled legacy(String raw) {
        var text = new StringBuilder();
        Integer color = null;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < raw.length()) {
                char code = Character.toLowerCase(raw.charAt(i + 1));
                int index = "0123456789abcdef".indexOf(code);
                if (index >= 0 || "klmnor".indexOf(code) >= 0) {
                    if (index >= 0 && color == null) color = LEGACY[index];
                    i++;
                    continue;
                }
            }
            text.append(c);
        }
        return new Styled(text.toString(), color);
    }

    private final class Overlay {
        public final Player player;
        public final Session session;
        public final long generation;
        public final InputSeat seat;
        public final Map<PlayerSettingKey, String> draft = new EnumMap<>(PlayerSettingKey.class);
        public Page page = Page.MAIN;
        public int selected;
        public int column;
        public boolean hud;
        public int row;
        public int offset;
        public boolean settingsReturn;
        public Component frame;
        public Task task;
        public int age;
        public Runnable closeForTitle;
        public int held;
        public int heldDirection;
        public boolean closed;

        public Overlay(Player player, Session session, InputSeat seat) {
            this.player = player;
            this.session = session;
            this.generation = session.characterGeneration;
            this.seat = seat;
        }

        public KeyMenus owner() {
            return KeyMenus.this;
        }
    }
}
