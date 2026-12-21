package dev.astralrecord.server.core;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.*;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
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
 * Java 版のプレイヤー設定をネイティブ Dialog で提供する。
 * Minecraft の設定画面に倣い、トップ画面からカテゴリ別ページへ遷移し、
 * 各項目は同一幅のサイクルボタンで揃えて表示する。統合版は従来のチェスト画面へ委譲する。
 */
public final class DialogMainMenus {
    private static final int OPTION_WIDTH = 240;
    private static final TextColor GOLD_TITLE = TextColor.color(0xFFE9A0);
    private static final TextColor ACCENT = TextColor.color(0x7FD4DC);
    private static final TextColor MUTED = TextColor.color(0xC8BEAA);
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private enum Category {
        DAMAGE("damage", "ダメージ設定", "ダメージ数値・ログ・DPSの表示を設定します", "settings", false, List.of(
                DAMAGE_LOG_DISPLAY,
                DAMAGE_NUMBER_SIZE,
                DAMAGE_LOG_MESSAGE,
                COMBAT_DPS_DISPLAY)),
        HUD("hud", "画面UI・HUD設定", "クエスト・エリア名・バフ・回避チャージなどの画面表示を設定します", "setting_screen_hud", false, List.of(
                QUEST_HUD_DISPLAY,
                GUIDE_DISPLAY,
                WORLD_NAME_DISPLAY,
                AREA_NAME_DISPLAY,
                BUFF_SIDEBAR_DISPLAY,
                DODGE_CHARGE_DISPLAY)),
        SKILL("skill", "スキル・操作設定", "アクションリングや詠唱・発動表示の透明度、スキルCT・スキルツリー表示を設定します", "skill", false, List.of(
                ACTION_RING_HOLD_SELECT,
                ACTION_RING_OPACITY,
                SKILL_CAST_TIME_OPACITY,
                SKILL_ACTIVATION_NAME_OPACITY,
                ACTION_RING_COOLDOWN_DISPLAY,
                EQUIPPED_SKILL_COOLDOWN_DISPLAY,
                SKILL_TREE_COMPACT_DISPLAY)),
        VISUAL("visual", "描画・演出設定", "攻撃範囲・当たり判定表示、パーティクル密度、防具表示、暗視、装備詳細表示を設定します", "equipment", false, List.of(
                ATTACK_TELEGRAPH_DISPLAY,
                PARTICLE_DENSITY,
                ARMOR_DISPLAY,
                NIGHT_VISION,
                RANDOM_STATUS_RANGE_DISPLAY)),
        NOTIFY("notify", "通知・ログ設定", "ドロップログや討伐ログ・オートセーブ通知・ガイド通知を設定します", "mail", false, List.of(
                DROP_LOG_DISPLAY,
                DEFEAT_LOG_DISPLAY,
                AUTO_SAVE_MESSAGE,
                GUIDE_REMINDER)),
        SYSTEM("system", "システム・言語設定", "表示言語やパフォーマンス情報（MSPT / Ping）を設定します", "guide", true, List.of(
                MSPT_DISPLAY,
                PING_DISPLAY));

        final String id;
        final String label;
        final String description;
        final String iconRole;
        final boolean includeLanguage;
        final List<PlayerSettingKey> keys;

        Category(String id, String label, String description, String iconRole, boolean includeLanguage,
                 List<PlayerSettingKey> keys) {
            this.id = id;
            this.label = label;
            this.description = description;
            this.iconRole = iconRole;
            this.includeLanguage = includeLanguage;
            this.keys = keys;
        }
    }

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final PlayerMenus navigation;
    private final InventoryMenus inventories;

    public DialogMainMenus(AstralApi api, PlayerSessions sessions, PlayerMenus navigation,
                           InventoryMenus inventories) {
        this.api = api;
        this.sessions = sessions;
        this.navigation = navigation;
        this.inventories = inventories;
    }

    /** @return Dialog でプレイヤー設定を開いた場合 true */
    public boolean openSettings(Player player, boolean hud, boolean backToMenu) {
        Session session = sessions.gameplay(player);
        if (!usable(player, session)) return false;
        boolean playOpenSound = !DialogMenus.isOpen(player);
        if (hud) {
            showCategory(player, session, Category.HUD, backToMenu, playOpenSound);
        } else {
            showSettingsHub(player, session, backToMenu, playOpenSound);
        }
        return true;
    }

    private boolean usable(Player player, Session session) {
        return DialogMenus.canUse(player) && session != null && session.settings != null
                && session.character != null && session.character.gameplay()
                && sessions.isCurrent(player, session) && !session.joining
                && !session.reloading && !session.transferring && !session.departed
                && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR;
    }

    private void showSettingsHub(Player player, Session session, boolean backToMenu, boolean playOpenSound) {
        if (!usable(player, session)) return;
        String language = session.language;
        long generation = session.characterGeneration;
        Component title = Component.text(plainLegacy(text(language, "setting_title")), GOLD_TITLE, TextDecoration.BOLD);

        var builder = DialogMenus.builder(title)
                .category("settings")
                .afterAction(DialogAfterAction.NONE)
                .onRefresh(() -> {
                    Session current = sessions.gameplay(player);
                    if (validSettingsSession(player, current, generation)) {
                        showSettingsHub(player, current, backToMenu, false);
                    }
                })
                .bodyText(Component.text("変更したい設定カテゴリを選択してください。", MUTED));

        for (Category category : Category.values()) {
            Component label = DialogMenus.iconLabel(player, category.iconRole,
                    Component.text(category.label, NamedTextColor.WHITE));
            Component tip = Component.text(category.description, NamedTextColor.GRAY);
            if (category.includeLanguage) {
                tip = tip.append(Component.newline()).append(languageNotice(language));
            }
            builder.button(label, tip, DialogMenus.DEFAULT_BUTTON_WIDTH, () -> {
                if (!validSettingsSession(player, session, generation)) {
                    DialogMenus.close(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                showCategory(player, session, category, backToMenu, false);
            });
        }

        if (backToMenu) {
            Component backLabel = DialogMenus.iconLabel(player, "back",
                    Component.text(plainLegacy(text(language, "setting_back_menu")), NamedTextColor.WHITE));
            // チェストGUIへ戻るため ClearDialogPacket を挟まずに遷移し、カーソル位置を維持する。
            builder.exitAction(backLabel, Component.text("メインメニューへ戻ります", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> {
                        GuiSound.SELECT.play(player);
                        if (validSettingsSession(player, session, generation)) {
                            inventories.openMain(player);
                        } else {
                            DialogMenus.close(player);
                        }
                    });
        } else {
            Component closeLabel = DialogMenus.iconLabel(player, "close",
                    Component.text(plainLegacy(text(language, "setting_close")), NamedTextColor.RED));
            builder.exitAndClose(closeLabel, Component.text("設定画面を閉じます", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH, () -> GuiSound.CLOSE.play(player));
        }

        if (builder.showMultiAction(player, 2) != 0L && playOpenSound) {
            GuiSound.OPEN.play(player);
        }
    }

    private void showCategory(Player player, Session session, Category category, boolean backToMenu,
                              boolean playOpenSound) {
        showCategory(player, session, category, backToMenu, playOpenSound, java.util.Map.of());
    }

    private void showCategory(Player player, Session session, Category category, boolean backToMenu,
                              boolean playOpenSound, java.util.Map<PlayerSettingKey, String> draftOverrides) {
        if (!usable(player, session)) return;
        String language = session.language;
        long generation = session.characterGeneration;
        Component title = Component.text(plainLegacy(text(language, "setting_title")) + " ─ " + category.label,
                GOLD_TITLE, TextDecoration.BOLD);

        var builder = DialogMenus.builder(title)
                .category("settings")
                .afterAction(DialogAfterAction.NONE)
                .onRefresh(() -> {
                    Session current = sessions.gameplay(player);
                    if (validSettingsSession(player, current, generation)) {
                        showCategory(player, current, category, backToMenu, false);
                    }
                })
                .bodyText(Component.text(category.description, ACCENT)
                        .append(Component.newline())
                        .append(Component.text("値を調整し、「設定を保存」または「保存して戻る」で反映します。", MUTED)));

        var activeKeys = new ArrayList<PlayerSettingKey>();
        var unavailableNames = new ArrayList<String>();
        for (PlayerSettingKey key : category.keys) {
            if (!PlayerSettingActions.available(player, key)) {
                unavailableNames.add(plainLegacy(text(language, key.messageKey())));
                continue;
            }
            activeKeys.add(key);
            String currentValue = draftOverrides.getOrDefault(key, session.settings.value(key));
            Component label = Component.text(plainLegacy(text(language, key.messageKey())), NamedTextColor.WHITE);
            if (key.isPercentage()) {
                float initial = key.parseIntOrDefault(currentValue);
                builder.input(new DialogInput.NumberRange(
                        inputKey(key), OPTION_WIDTH, label, "%s: %s%%",
                        key.minValue(), key.maxValue(), initial, 1.0f));
            } else {
                var options = new ArrayList<DialogInput.SingleOption.Option>();
                for (String choice : key.choices()) {
                    Component optionText = key.onOff()
                            ? Component.text(key.label(choice), "ON".equals(choice) ? NamedTextColor.GREEN : NamedTextColor.RED)
                            : Component.text(key.label(choice), NamedTextColor.YELLOW);
                    options.add(new DialogInput.SingleOption.Option(choice, optionText, choice.equals(currentValue)));
                }
                builder.input(new DialogInput.SingleOption(inputKey(key), OPTION_WIDTH, options, label, true));
            }
        }

        if (category.includeLanguage) {
            builder.bodyText(languageNotice(language));
            var langOptions = new ArrayList<DialogInput.SingleOption.Option>();
            langOptions.add(new DialogInput.SingleOption.Option(
                    "ja", Component.text(LANGUAGE.label("ja"), NamedTextColor.YELLOW), "ja".equals(language)));
            if (api.englishAvailable()) {
                langOptions.add(new DialogInput.SingleOption.Option(
                        "en", Component.text(LANGUAGE.label("en"), NamedTextColor.YELLOW), "en".equals(language)));
            }
            builder.input(new DialogInput.SingleOption("lang", OPTION_WIDTH, langOptions,
                    Component.text(plainLegacy(text(language, "language_title")), NamedTextColor.WHITE), true));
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
                    handleCategorySave(player, session, generation, category, activeKeys, backToMenu, payload, false);
                });

        Component saveBackLabel = DialogMenus.iconLabel(player, "back",
                Component.text("保存して戻る", NamedTextColor.AQUA));
        builder.submitButton(saveBackLabel, Component.text("変更を保存して設定カテゴリ一覧へ戻ります", NamedTextColor.GRAY),
                DialogMenus.DEFAULT_BUTTON_WIDTH, payload -> {
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    handleCategorySave(player, session, generation, category, activeKeys, backToMenu, payload, true);
                });

        Component backLabel = DialogMenus.iconLabel(player, "back",
                Component.text("カテゴリ一覧へ戻る", NamedTextColor.WHITE));
        builder.exitAction(backLabel, Component.text("変更せずに設定カテゴリ一覧へ戻ります", NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH, () -> {
                    GuiSound.SELECT.play(player);
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    showSettingsHub(player, session, backToMenu, false);
                });

        if (builder.showMultiAction(player, 2) != 0L && playOpenSound) {
            GuiSound.OPEN.play(player);
        }
    }

    private boolean validSettingsSession(Player player, Session session, long generation) {
        return sessions.isCurrent(player, session) && session.characterGeneration == generation
                && session.settings != null && session.character != null
                && !session.joining && !session.reloading && !session.transferring && !session.departed;
    }

    private record ParsedForm(EnumMap<PlayerSettingKey, String> allValues,
                              EnumMap<PlayerSettingKey, String> changes,
                              String nextLanguage) {}

    private void handleCategorySave(Player player, Session session, long generation, Category category,
                                    List<PlayerSettingKey> activeKeys, boolean backToMenu,
                                    CompoundBinaryTag payload, boolean returnToHub) {
        ParsedForm parsed = parseForm(player, session, generation, activeKeys, category.includeLanguage, payload);
        if (parsed == null) {
            DialogMenus.close(player);
            return;
        }
        // アクションリング透明度が 0% のまま保存しようとした場合のみ確認警告を出す（1% 以上や他項目は警告不要）。
        if (activeKeys.contains(ACTION_RING_OPACITY) && "0".equals(parsed.allValues.get(ACTION_RING_OPACITY))) {
            GuiSound.SELECT.play(player);
            showActionRingZeroWarning(player, session, generation, category, activeKeys, backToMenu, parsed, returnToHub);
            return;
        }
        boolean changed = commitForm(player, session, generation, activeKeys, parsed);
        (changed ? GuiSound.SUCCESS : GuiSound.SELECT).play(player);
        if (returnToHub) showSettingsHub(player, session, backToMenu, false);
        else showCategory(player, session, category, backToMenu, false);
    }

    private void showActionRingZeroWarning(Player player, Session session, long generation, Category category,
                                           List<PlayerSettingKey> activeKeys, boolean backToMenu,
                                           ParsedForm parsed, boolean returnToHub) {
        Component warnTitle = Component.text("アクションリング非表示の確認", NamedTextColor.RED, TextDecoration.BOLD);
        Component warnBody = Component.text("アクションリングの透明度が 0% に設定されています。", NamedTextColor.YELLOW)
                .append(Component.newline())
                .append(Component.text("このまま保存すると、アクションリングが表示されなくなりますがよろしいですか？", NamedTextColor.WHITE));
        DialogMenus.confirm(
                player,
                warnTitle,
                List.of(new net.minestom.server.dialog.DialogBody.PlainMessage(warnBody, DialogMenus.BODY_WIDTH)),
                Component.text("このまま保存する", NamedTextColor.RED, TextDecoration.BOLD),
                Component.text("アクションリングを非表示（透明度 0%）として保存します", NamedTextColor.GRAY),
                () -> {
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    boolean changed = commitForm(player, session, generation, activeKeys, parsed);
                    (changed ? GuiSound.SUCCESS : GuiSound.SELECT).play(player);
                    if (returnToHub) showSettingsHub(player, session, backToMenu, false);
                    else showCategory(player, session, category, backToMenu, false);
                },
                Component.text("戻って調整する", NamedTextColor.WHITE),
                Component.text("保存せず設定画面へ戻ります", NamedTextColor.GRAY),
                () -> {
                    GuiSound.CANCEL.play(player);
                    if (!validSettingsSession(player, session, generation)) {
                        DialogMenus.close(player);
                        return;
                    }
                    showCategory(player, session, category, backToMenu, false, parsed.allValues);
                });
    }

    private ParsedForm parseForm(Player player, Session session, long generation,
                                 List<PlayerSettingKey> keys, boolean includeLanguage, CompoundBinaryTag payload) {
        var allValues = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        var changes = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        String nextLanguage = null;
        synchronized (session) {
            if (!validSettingsSession(player, session, generation)) return null;
            for (PlayerSettingKey key : keys) {
                String saved = session.settings.value(key);
                String chosen;
                if (key.isPercentage()) {
                    int val = Math.clamp(DialogMenus.readInt(payload, inputKey(key), key.parseIntOrDefault(saved)),
                            key.minValue(), key.maxValue());
                    chosen = String.valueOf(val);
                } else {
                    String raw = DialogMenus.readString(payload, inputKey(key), saved);
                    String parsed = key.parse(raw);
                    chosen = parsed == null ? saved : parsed;
                }
                allValues.put(key, chosen);
                if (!saved.equals(chosen)) changes.put(key, chosen);
            }
            if (includeLanguage) {
                String requested = DialogMenus.readString(payload, "lang", session.language);
                if (("ja".equals(requested) || ("en".equals(requested) && api.englishAvailable()))
                        && !requested.equals(session.language)) {
                    nextLanguage = requested;
                }
            }
        }
        return new ParsedForm(allValues, changes, nextLanguage);
    }

    private boolean commitForm(Player player, Session session, long generation,
                               List<PlayerSettingKey> keys, ParsedForm parsed) {
        synchronized (session) {
            if (!validSettingsSession(player, session, generation)) return false;
            if (!parsed.changes.isEmpty()) {
                session.settings.edit(parsed.changes);
                navigation.settings.publish(player, session, parsed.changes, true);
            }
            if (keys.contains(NIGHT_VISION) && !parsed.changes.containsKey(NIGHT_VISION)) {
                PlayerSettingActions.syncNightVision(player);
            }
        }
        if (parsed.nextLanguage != null) {
            navigation.changeLanguage(player, parsed.nextLanguage, () -> {});
        }
        return !parsed.changes.isEmpty() || parsed.nextLanguage != null;
    }

    private static String inputKey(PlayerSettingKey key) {
        return "s_" + key.name().toLowerCase(Locale.ROOT);
    }

    private String text(String language, String key) {
        return api.message(language, key);
    }

    private Component colored(String language, String key) {
        return api.messages().component(language, key).decoration(TextDecoration.ITALIC, false);
    }

    private Component languageNotice(String language) {
        Component future = colored(language, "language_en_notice_2");
        if (!api.englishAvailable()) return future;
        return colored(language, "language_en_notice_1")
                .append(Component.newline())
                .append(future);
    }

    private static String plainLegacy(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(LEGACY.deserialize(raw.replace('§', '&')));
    }
}
