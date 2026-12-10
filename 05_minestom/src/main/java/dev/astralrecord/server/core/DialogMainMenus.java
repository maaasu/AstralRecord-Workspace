package dev.astralrecord.server.core;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.LANGUAGE;
import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.MENU_STYLE;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogInput;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;

/**
 * Java 版のメインメニュー・プレイヤー設定・言語選択をネイティブ Dialog で提供する。
 * 統合版やチェスト形式選択時は既存のチェスト画面へ、キー操作メニュー選択時は {@link KeyMenus} へ委譲する。
 */
public final class DialogMainMenus {
    public static final String STYLE_DIALOG = "DIALOG";
    public static final String STYLE_CHEST = "CHEST";
    private static final TextColor GOLD_TITLE = TextColor.color(0xFFE9A0);
    private static final TextColor ACCENT = TextColor.color(0x7FD4DC);
    private static final TextColor MUTED = TextColor.color(0xC8BEAA);
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    /** メインメニューに表示する役割順（2列グリッドで見やすいペア配置）。 */
    private static final List<String> MAIN_ROLES = List.of(
            "status", "equipment",
            "skill", "currency",
            "quest", "guide",
            "party", "players",
            "mail", "settings",
            "trash");

    /** 押下後に Dialog のまま遷移する役割（画面のちらつきを防ぐ）。 */
    private static final List<String> DIALOG_DESTINATIONS = List.of(
            "status", "party", "players", "mail", "settings");

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final PlayerMenus navigation;
    private final InventoryMenus inventories;
    private final Worlds worlds;

    public DialogMainMenus(AstralApi api, PlayerSessions sessions, PlayerMenus navigation,
                           InventoryMenus inventories, Worlds worlds) {
        this.api = api;
        this.sessions = sessions;
        this.navigation = navigation;
        this.inventories = inventories;
        this.worlds = worlds;
    }

    /** メインメニュー／設定を Dialog 形式で開く設定になっているか。 */
    public boolean isDialogStyle(Player player, Session session) {
        return usable(player, session) && STYLE_DIALOG.equals(session.settings.value(MENU_STYLE));
    }

    /** メール・パーティーなど Dialog 向きの個別画面で Dialog を使うか（チェスト明示選択と統合版以外）。 */
    public static boolean prefersSubDialogs(Player player, Session session) {
        if (!DialogMenus.canUse(player) || session == null || session.settings == null) return false;
        return !STYLE_CHEST.equals(session.settings.value(MENU_STYLE));
    }

    /** @return Dialog でメインメニューを開いた場合 true */
    public boolean openMain(Player player) {
        Session session = sessions.gameplay(player);
        if (!isDialogStyle(player, session)) return false;
        showMain(player, session, !DialogMenus.isOpen(player));
        return true;
    }

    /** @return Dialog でプレイヤー設定を開いた場合 true */
    public boolean openSettings(Player player, boolean hud, boolean backToMenu) {
        Session session = sessions.gameplay(player);
        if (!isDialogStyle(player, session)) return false;
        showSettings(player, session, hud, backToMenu, !DialogMenus.isOpen(player));
        return true;
    }

    /** @return Dialog で言語選択を開いた場合 true */
    public boolean openLanguage(Player player, Runnable back) {
        Session session = sessions.get(player);
        if (session == null || session.transferring || !prefersSubDialogs(player, session)) return false;
        showLanguage(player, session, back);
        return true;
    }

    private boolean usable(Player player, Session session) {
        return DialogMenus.canUse(player) && session != null && session.settings != null
                && session.character != null && session.character.gameplay()
                && sessions.isCurrent(player, session) && !session.joining
                && !session.reloading && !session.transferring && !session.departed
                && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR;
    }

    private void showMain(Player player, Session session, boolean playOpenSound) {
        if (!usable(player, session)) return;
        String language = session.language;
        var character = session.character;
        String worldRaw = worlds.displayName(worlds.worldId(player.getInstance()));
        Component worldName = worldRaw == null || worldRaw.isBlank()
                ? Component.text("-", MUTED)
                : parseLegacy(worldRaw);
        Component className = parseLegacy(character.className());

        Component headerInfo = Component.text(player.getUsername(), NamedTextColor.WHITE, TextDecoration.BOLD)
                .append(Component.text("  ・  ", NamedTextColor.DARK_GRAY))
                .append(className)
                .append(Component.text(" Lv." + character.level(), NamedTextColor.GOLD))
                .append(Component.newline())
                .append(Component.text("現在地: ", MUTED))
                .append(worldName);

        var builder = DialogMenus.builder(Component.text("AstralRecord メニュー", GOLD_TITLE, TextDecoration.BOLD))
                .category("main")
                .afterAction(DialogAfterAction.NONE)
                .onRefresh(() -> {
                    Session current = sessions.gameplay(player);
                    if (isDialogStyle(player, current)) showMain(player, current, false);
                })
                .bodyItem(DialogMenus.playerHead(player), headerInfo)
                .bodyText(Component.text("開きたい項目をクリックしてください。カーソルを合わせると説明を確認できます。", MUTED));

        for (String role : MAIN_ROLES) {
            boolean available = InventoryMenus.mainAvailable(role);
            Component rawLabel = parseLegacy(inventories.mainText(language, "main_" + role));
            Component help = parseLegacy(inventories.mainText(language, "main_" + role + "_help"));
            Component label = DialogMenus.iconLabel(player, role,
                    available ? rawLabel : rawLabel.color(NamedTextColor.DARK_GRAY));
            Component tooltip = available ? help
                    : help.append(Component.newline())
                            .append(Component.text(text(language, "menu_panel_unavailable"), NamedTextColor.RED));
            if (!available) {
                builder.button(label, tooltip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> GuiSound.DENY.play(player));
            } else if (DIALOG_DESTINATIONS.contains(role)) {
                builder.button(label, tooltip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> {
                    if (!usable(player, session)) {
                        DialogMenus.close(player);
                        return;
                    }
                    GuiSound.SELECT.play(player);
                    navigation.navigateMenu(player, role);
                });
            } else {
                builder.buttonAndClose(label, tooltip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> {
                    if (!usable(player, session)) return;
                    GuiSound.SELECT.play(player);
                    navigation.navigateMenu(player, role);
                });
            }
        }

        // 従来のチェストメニューを直接開けるショートカット（スクリーンショットの導線に対応）
        Component chestLabel = DialogMenus.iconLabel(player, "menu",
                Component.text(text(language, "dialog_open_chest_menu"), NamedTextColor.GRAY));
        Component chestTip = parseLegacy(text(language, "dialog_open_chest_menu_help"));
        builder.buttonAndClose(chestLabel, chestTip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> {
            if (!usable(player, session)) return;
            GuiSound.SELECT.play(player);
            inventories.openMainChest(player);
        });

        Component closeLabel = DialogMenus.iconLabel(player, "close",
                Component.text(text(language, "menu_panel_key_close"), NamedTextColor.RED, TextDecoration.BOLD));
        builder.exitAndClose(closeLabel, Component.text("メニューを閉じます", NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH, () -> GuiSound.CLOSE.play(player));

        if (builder.showMultiAction(player, 2) != 0L && playOpenSound) {
            navigation.mainOpened(player);
        }
    }

    private void showSettings(Player player, Session session, boolean hud, boolean backToMenu, boolean playOpenSound) {
        if (!usable(player, session)) return;
        String language = session.language;
        long generation = session.characterGeneration;
        String tabName = text(language, hud ? "setting_tab_hud" : "setting_tab_general");
        Component title = Component.text(text(language, "setting_title") + " ─ " + tabName,
                GOLD_TITLE, TextDecoration.BOLD);

        var builder = DialogMenus.builder(title)
                .category("settings")
                .afterAction(DialogAfterAction.NONE)
                .onRefresh(() -> {
                    Session current = sessions.gameplay(player);
                    if (isDialogStyle(player, current) && current.characterGeneration == generation) {
                        showSettings(player, current, hud, backToMenu, false);
                    }
                });

        Component tabHelp = parseLegacy(text(language, hud ? "P_6811" : "setting_general_help"));
        builder.bodyText(tabHelp.colorIfAbsent(ACCENT)
                .append(Component.newline())
                .append(Component.text("項目を変更した後、「設定を保存」を押すと反映されます。", MUTED)));

        var entries = PlayerSettingMenu.entries(hud);
        var activeKeys = new ArrayList<PlayerSettingKey>();
        var unavailableNames = new ArrayList<String>();
        for (var entry : entries) {
            PlayerSettingKey key = entry.key();
            if (!PlayerSettingActions.available(player, key)) {
                unavailableNames.add(plainLegacy(text(language, key.messageKey())));
                continue;
            }
            activeKeys.add(key);
            String currentValue = session.settings.value(key);
            Component label = Component.text(plainLegacy(text(language, key.messageKey())), NamedTextColor.WHITE);
            if (key.onOff()) {
                builder.input(new DialogInput.Boolean(inputKey(key), label, "ON".equals(currentValue), "ON", "OFF"));
            } else {
                var options = new ArrayList<DialogInput.SingleOption.Option>();
                for (String choice : key.choices()) {
                    options.add(new DialogInput.SingleOption.Option(
                            choice,
                            Component.text(key.label(choice)),
                            choice.equals(currentValue)));
                }
                builder.input(new DialogInput.SingleOption(inputKey(key), 240, options, label, true));
            }
        }

        boolean includeLanguage = !hud;
        if (includeLanguage) {
            var langOptions = new ArrayList<DialogInput.SingleOption.Option>();
            langOptions.add(new DialogInput.SingleOption.Option(
                    "ja", Component.text(LANGUAGE.label("ja")), "ja".equals(language)));
            if (api.englishAvailable()) {
                langOptions.add(new DialogInput.SingleOption.Option(
                        "en", Component.text(LANGUAGE.label("en")), "en".equals(language)));
            }
            builder.input(new DialogInput.SingleOption("lang", 240, langOptions,
                    Component.text(text(language, "language_title"), NamedTextColor.WHITE), true));
        }

        if (!unavailableNames.isEmpty()) {
            builder.bodyText(Component.text("現在利用できない項目: " + String.join(" / ", unavailableNames),
                    NamedTextColor.DARK_GRAY));
        }

        Component saveLabel = DialogMenus.iconLabel(player, "settings",
                Component.text("設定を保存", NamedTextColor.GREEN, TextDecoration.BOLD));
        builder.submitButton(saveLabel, Component.text("変更した内容を保存して反映します", NamedTextColor.GRAY),
                DialogMenus.DEFAULT_BUTTON_WIDTH, payload -> {
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    boolean changed = applyForm(player, session, generation, activeKeys, includeLanguage, payload);
                    (changed ? GuiSound.SUCCESS : GuiSound.SELECT).play(player);
                    String style = session.settings.value(MENU_STYLE);
                    if (STYLE_DIALOG.equals(style)) {
                        showSettings(player, session, hud, backToMenu, false);
                    } else {
                        DialogMenus.close(player);
                        navigation.showSettings(player, hud, backToMenu);
                    }
                });

        String otherTabRole = hud ? "settings" : "setting_screen_hud";
        String otherTabLabelText = text(language, hud ? "setting_tab_general" : "setting_tab_hud") + "へ切替";
        Component switchLabel = DialogMenus.iconLabel(player, otherTabRole,
                Component.text(otherTabLabelText, NamedTextColor.AQUA));
        builder.submitButton(switchLabel, Component.text("現在の変更を保存してタブを切り替えます", NamedTextColor.GRAY),
                DialogMenus.DEFAULT_BUTTON_WIDTH, payload -> {
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    applyForm(player, session, generation, activeKeys, includeLanguage, payload);
                    GuiSound.PAGE.play(player);
                    String style = session.settings.value(MENU_STYLE);
                    if (STYLE_DIALOG.equals(style)) {
                        showSettings(player, session, !hud, backToMenu, false);
                    } else {
                        DialogMenus.close(player);
                        navigation.showSettings(player, !hud, backToMenu);
                    }
                });

        if (backToMenu) {
            Component backLabel = DialogMenus.iconLabel(player, "back",
                    Component.text(text(language, "setting_back_menu"), NamedTextColor.WHITE));
            builder.exitAction(backLabel, Component.text("変更せずにメインメニューへ戻ります", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> {
                        GuiSound.SELECT.play(player);
                        if (!validSettingsSession(player, session, generation)) {
                            DialogMenus.close(player);
                            return;
                        }
                        if (isDialogStyle(player, session)) showMain(player, session, false);
                        else {
                            DialogMenus.close(player);
                            inventories.openMain(player);
                        }
                    });
        } else {
            Component closeLabel = DialogMenus.iconLabel(player, "close",
                    Component.text(text(language, "setting_close"), NamedTextColor.RED));
            builder.exitAndClose(closeLabel, Component.text("設定画面を閉じます", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> GuiSound.CLOSE.play(player));
        }

        if (builder.showMultiAction(player, 2) != 0L && playOpenSound) {
            GuiSound.OPEN.play(player);
        }
    }

    private void showLanguage(Player player, Session session, Runnable back) {
        String language = session.language;
        var builder = DialogMenus.builder(Component.text(text(language, "language_title"), GOLD_TITLE, TextDecoration.BOLD))
                .category("language")
                .afterAction(DialogAfterAction.NONE)
                .bodyText(Component.text("使用する表示言語を選択してください。", MUTED));

        for (String option : List.of("ja", "en")) {
            boolean unavailable = "en".equals(option) && !api.englishAvailable();
            boolean selected = !unavailable && option.equals(language);
            String titleKey = unavailable ? "option_en_unavailable" : "option_" + option;
            String stateKey = unavailable ? "option_unavailable" : selected ? "option_current" : "option_select";
            Component label = DialogMenus.iconLabel(player, "settings",
                    Component.text(text(language, titleKey) + (selected ? "（現在）" : ""),
                            unavailable ? NamedTextColor.DARK_GRAY : selected ? NamedTextColor.GOLD : NamedTextColor.WHITE));
            Component tip = Component.text(text(language, stateKey), unavailable ? NamedTextColor.RED : NamedTextColor.GRAY);
            if (unavailable) {
                builder.button(label, tip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> GuiSound.DENY.play(player));
            } else {
                builder.button(label, tip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> {
                    if (!sessions.isCurrent(player, session) || session.transferring) {
                        DialogMenus.close(player);
                        return;
                    }
                    GuiSound.TOGGLE.play(player);
                    navigation.changeLanguage(player, option, () -> showLanguage(player, session, back));
                });
            }
        }

        if (back != null) {
            builder.exitAndClose(DialogMenus.iconLabel(player, "back",
                    Component.text(text(language, "language_back"), NamedTextColor.WHITE)),
                    Component.text(text(language, "gui_back_help"), NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> {
                        GuiSound.SELECT.play(player);
                        back.run();
                    });
        } else {
            builder.exitAndClose(DialogMenus.iconLabel(player, "close",
                    Component.text(text(language, "gui_close"), NamedTextColor.RED)),
                    Component.text(text(language, "gui_close_help"), NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> GuiSound.CLOSE.play(player));
        }
        builder.showMultiAction(player, 2);
    }

    private boolean validSettingsSession(Player player, Session session, long generation) {
        return sessions.isCurrent(player, session) && session.characterGeneration == generation
                && session.settings != null && session.character != null
                && !session.joining && !session.reloading && !session.transferring && !session.departed;
    }

    private boolean applyForm(Player player, Session session, long generation,
                              List<PlayerSettingKey> keys, boolean includeLanguage, CompoundBinaryTag payload) {
        var changes = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        String nextLanguage = null;
        synchronized (session) {
            if (!validSettingsSession(player, session, generation)) return false;
            for (PlayerSettingKey key : keys) {
                String saved = session.settings.value(key);
                String chosen;
                if (key.onOff()) {
                    boolean enabled = DialogMenus.readBoolean(payload, inputKey(key), "ON".equals(saved));
                    chosen = enabled ? "ON" : "OFF";
                } else {
                    String raw = DialogMenus.readString(payload, inputKey(key), saved);
                    String parsed = key.parse(raw);
                    chosen = parsed == null ? saved : parsed;
                }
                if (!saved.equals(chosen)) changes.put(key, chosen);
            }
            if (includeLanguage) {
                String requested = DialogMenus.readString(payload, "lang", session.language);
                if (("ja".equals(requested) || ("en".equals(requested) && api.englishAvailable()))
                        && !requested.equals(session.language)) {
                    nextLanguage = requested;
                }
            }
            if (!changes.isEmpty()) {
                session.settings.edit(changes);
                navigation.settings.publish(player, session, changes, true);
            }
        }
        if (nextLanguage != null) {
            navigation.changeLanguage(player, nextLanguage, () -> {});
        }
        return !changes.isEmpty() || nextLanguage != null;
    }

    private static String inputKey(PlayerSettingKey key) {
        return "s_" + key.name().toLowerCase(Locale.ROOT);
    }

    private String text(String language, String key) {
        return api.messages().text(language, key);
    }

    private static Component parseLegacy(String raw) {
        return LEGACY.deserialize(raw.replace('§', '&')).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static String plainLegacy(String raw) {
        var out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < raw.length()) {
                char code = Character.toLowerCase(raw.charAt(i + 1));
                if ("0123456789abcdefklmnor".indexOf(code) >= 0) {
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
