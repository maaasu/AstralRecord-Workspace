package dev.astralrecord.server.feature.player.setting;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.*;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerMenus;

public final class PlayerSettingMenu {
    public record Entry(int slot, PlayerSettingKey key, Material material, String role, String... notes) {}
    private static final List<Entry> GENERAL = List.of(
            new Entry(12, DAMAGE_LOG_DISPLAY, Material.REDSTONE, "setting_damage_log", "P_6831"),
            new Entry(13, DAMAGE_NUMBER_SIZE, Material.NAME_TAG, "setting_damage_size"),
            new Entry(14, DAMAGE_LOG_MESSAGE, Material.PAPER, "setting_damage_message", "P_6832"),
            new Entry(15, PARTICLE_DENSITY, Material.BLAZE_POWDER, "setting_particles"),
            new Entry(16, BUFF_SIDEBAR_DISPLAY, Material.POTION, "setting_buff_sidebar", "P_6833"),
            new Entry(21, ARMOR_DISPLAY, Material.IRON_CHESTPLATE, "equipment"),
            new Entry(22, NIGHT_VISION, Material.SPYGLASS, "setting_night_vision"),
            new Entry(23, SKILL_TREE_COMPACT_DISPLAY, Material.BOOK, "setting_skill_tree", "P_5327"),
            new Entry(24, RANDOM_STATUS_RANGE_DISPLAY, Material.COMPARATOR, "setting_status_range"),
            new Entry(25, ACTION_RING_HOLD_SELECT, Material.TRIDENT, "setting_action_ring", "P_5395", "P_6827", "P_6828"),
            new Entry(30, DROP_LOG_DISPLAY, Material.CHEST, "setting_drop_log"),
            new Entry(31, AUTO_SAVE_MESSAGE, Material.WRITABLE_BOOK, "setting_auto_save"),
            new Entry(32, GUIDE_REMINDER, Material.KNOWLEDGE_BOOK, "guide"),
            new Entry(34, DEFEAT_LOG_DISPLAY, Material.OAK_SIGN, "setting_defeat_log"));
    private static final List<Entry> HUD = List.of(
            new Entry(12, QUEST_HUD_DISPLAY, Material.MAP, "quest"),
            new Entry(13, ACTION_RING_COOLDOWN_DISPLAY, Material.TRIDENT, "setting_action_ring_cooldown"),
            new Entry(14, EQUIPPED_SKILL_COOLDOWN_DISPLAY, Material.BOOK, "setting_equipped_skill_cooldown"),
            new Entry(15, COMBAT_DPS_DISPLAY, Material.CLOCK, "setting_dps"),
            new Entry(16, GUIDE_DISPLAY, Material.KNOWLEDGE_BOOK, "guide", "P_6835"),
            new Entry(21, WORLD_NAME_DISPLAY, Material.FILLED_MAP, "setting_world_name"),
            new Entry(22, AREA_NAME_DISPLAY, Material.COMPASS, "setting_area_name"),
            new Entry(23, DODGE_CHARGE_DISPLAY, Material.FEATHER, "setting_dodge_charge"),
            new Entry(24, ATTACK_TELEGRAPH_DISPLAY, Material.TARGET, "settings"),
            new Entry(25, ACTION_RING_OPACITY, Material.TRIDENT, "setting_action_ring"),
            new Entry(30, MSPT_DISPLAY, Material.CLOCK, "setting_performance"),
            new Entry(31, PING_DISPLAY, Material.REDSTONE, "setting_ping"),
            new Entry(32, SKILL_CAST_TIME_OPACITY, Material.CLOCK, "processing"),
            new Entry(33, SKILL_ACTIVATION_NAME_OPACITY, Material.NAME_TAG, "skill"));
    /** 表示言語のボタンの位置。 */
    public static final int LANGUAGE_SLOT = 33;
    private static final Tag<PlayerSettingMenu> PAGE = Tag.Transient("astralrecord.settings_page");
    private final Player player;
    private final Session session;
    private final long generation;
    private final PlayerSettingActions settings;
    private final PlayerMenus navigation;
    private final boolean hud;
    private final Runnable returnAction;
    private static final Tag<Runnable> REFRESH = Tag.Transient("astralrecord.settings_refresh");
    private enum PercentMode {
        UP_10("増加 +10%", 10),
        DOWN_10("減少 -10%", -10),
        UP_1("増加 +1%", 1),
        DOWN_1("減少 -1%", -1);

        final String label;
        final int delta;

        PercentMode(String label, int delta) {
            this.label = label;
            this.delta = delta;
        }

        PercentMode next() {
            var values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }
    private final ActionMenu menu;
    private final Map<PlayerSettingKey, String> draft = new EnumMap<>(PlayerSettingKey.class);
    private PercentMode percentMode = PercentMode.UP_10;
    private boolean confirmingZero;

    public PlayerSettingMenu(Player player, Session session, PlayerSettingActions settings, PlayerMenus navigation, boolean hud, Runnable returnAction) {
        this.player = player;
        this.session = session;
        this.generation = session.characterGeneration;
        this.settings = settings;
        this.navigation = navigation;
        this.hud = hud;
        this.returnAction = returnAction;
        menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                hud ? msg("P_6810") : msg("setting_title").color(NamedTextColor.AQUA));
    }

    private Component msg(String key, Component... args) {
        return settings.messages.component(session.language, key, args).decoration(TextDecoration.ITALIC, false);
    }

    public void open() {
        boolean standalone = player.getOpenInventory() == null && !DialogMenus.isOpen(player);
        // 画面切り替え時にカーソル位置を中央へ戻さないよう、ClearDialogPacket は送らずセッションのみ解除する。
        DialogMenus.detach(player);
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(PAGE))
            page.getTag(PAGE).saveFromReplace();
        draw();
        menu.setTag(PAGE, this);
        BedrockInventoryBridge.onReplace(menu, this::saveFromReplace);
        menu.setTag(REFRESH, () -> {
            draw();
            BedrockInventoryBridge.refresh(player, menu);
        });
        BedrockInventoryBridge.open(player, menu);
        if (standalone && BedrockInventoryBridge.page(player.getOpenInventory()) == menu) GuiSound.OPEN.play(player);
    }

    /** @return Java 版の各ページに並べる項目。キー操作の設定画面も同じ並びを使う。 */
    public static List<Entry> entries(boolean hud) {
        return hud ? HUD : GENERAL;
    }

    public static boolean isOpen(Player player) {
        return BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(PAGE);
    }

    public static Runnable returnAction(Player player) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(PAGE)) {
            var menu = page.getTag(PAGE);
            if (menu.currentGeneration()) return menu.returnAction;
        }
        return null;
    }

    public static void refresh(Player player) {
        if (DialogMenus.isOpen(player, "settings")) {
            DialogMenus.refresh(player);
        }
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(REFRESH))
            page.getTag(REFRESH).run();
    }

    public static void finish(Player player) {
        if (DialogMenus.isOpen(player)) DialogMenus.close(player);
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(PAGE))
            page.getTag(PAGE).saveFromReplace();
    }

    public static void collect(Player player) {
        if (DialogMenus.isOpen(player)) DialogMenus.close(player);
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu page && page.hasTag(PAGE)) {
            PlayerSettingMenu target = page.getTag(PAGE);
            target.discardUnconfirmedActionRingZero();
            target.commit(false);
        }
    }

    public static void closed(net.minestom.server.event.inventory.InventoryCloseEvent event) {
        if (BedrockInventoryBridge.page(event.getInventory()) instanceof ActionMenu page && page.hasTag(PAGE)) {
            PlayerSettingMenu target = page.getTag(PAGE);
            if (!target.confirmingZero) {
                target.discardUnconfirmedActionRingZero();
                target.save();
            }
        }
    }

    private void saveFromReplace() {
        discardUnconfirmedActionRingZero();
        save();
    }

    private void discardUnconfirmedActionRingZero() {
        synchronized (session) {
            if (!needsActionRingZeroConfirm()) return;
            draft.remove(ACTION_RING_OPACITY);
            if (player.isOnline()) {
                player.sendMessage(Component.text("アクションリング透明度 0% は確認操作が必要なため保存せず取り消しました。",
                        NamedTextColor.YELLOW));
            }
        }
    }

    private void save() {
        commit(true);
    }

    private void commit(boolean notify) {
        synchronized (session) {
            if (!currentGeneration()) {
                draft.clear();
                return;
            }
            if (draft.isEmpty() || session.settings == null) return;
            var changes = new EnumMap<>(draft);
            session.settings.edit(changes);
            draft.clear();
            if (notify && !session.transferring && player.isOnline() && settings.sessions.isCurrent(player, session))
                settings.publish(player, session, changes, true);
        }
    }

    private boolean currentGeneration() {
        return session.characterGeneration == generation;
    }

    private void button(int slot, ItemStack item, Runnable click) {
        menu.button(slot, item, () -> {
            synchronized (session) {
                if (BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
                if (!currentGeneration()) {
                    player.closeInventory();
                    return;
                }
                if (!session.transferring && !session.reloading) click.run();
            }
        });
    }

    private void draw() {
        heading(10, Material.ORANGE_BANNER, NamedTextColor.GOLD, hud ? "P_6820" : "P_6816");
        heading(19, Material.CYAN_BANNER, NamedTextColor.AQUA, hud ? "P_6821" : "P_6817");
        heading(28, Material.YELLOW_BANNER, NamedTextColor.YELLOW, hud ? "P_6822" : "P_6818");
        for (var entry : hud ? HUD : GENERAL) {
            if (entry.key == ACTION_RING_HOLD_SELECT && BedrockInventoryBridge.isBedrock(player))
                continue;
            button(entry);
        }
        menu.setItemStack(47, icon(Material.WRITABLE_BOOK, "setting_save_guide", msg("P_6819"),
                List.of(msg("P_5328"), msg("P_6830"))));
        ItemStack percentToggle = icon(Material.COMPARATOR, "settings",
                Component.text("％調整モード: ", NamedTextColor.GOLD)
                        .append(Component.text(percentMode.label, NamedTextColor.YELLOW))
                        .decoration(TextDecoration.ITALIC, false),
                List.of(
                        Component.text("クリックで切替（+10% → -10% → +1% → -1%）", NamedTextColor.GRAY)
                                .decoration(TextDecoration.ITALIC, false),
                        Component.text("Java版補助: 右=-10% / Shift+左=-1% / Shift+右=+1%", NamedTextColor.DARK_GRAY)
                                .decoration(TextDecoration.ITALIC, false)));
        if (percentMode != PercentMode.UP_10) {
            percentToggle = percentToggle.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        button(48, percentToggle, () -> {
            GuiSound.TOGGLE.play(player);
            percentMode = percentMode.next();
            draw();
            BedrockInventoryBridge.refresh(player, menu);
        });
        boolean back = hud || returnAction != null;
        button(49, InventoryMenusPaperArt.navigation(back ? "back" : "close",
                ItemStack.of(hud ? Material.COMPARATOR : back ? Material.PLAYER_HEAD : Material.BARRIER)
                        .withCustomName(msg(hud ? "setting_back_general" : back ? "setting_back_menu" : "setting_close"))
                        .withLore(msg(back ? "setting_back_hint" : "setting_close_hint"))), () -> {
            Runnable proceed = () -> {
                if (hud) GuiSound.SELECT.play(player);
                else if (returnAction == null) GuiSound.CLOSE.play(player);
                save();
                if (hud) navigation.openSettingsPage(player, session, false, returnAction);
                else if (returnAction != null) returnAction.run();
                else player.closeInventory();
            };
            if (needsActionRingZeroConfirm()) {
                GuiSound.SELECT.play(player);
                openActionRingZeroConfirm(proceed);
                return;
            }
            proceed.run();
        });
        if (!hud) {
            button(51, icon(Material.COMPARATOR, "setting_screen_hud", msg("P_6810"),
                    List.of(msg("P_6811"), msg("P_6814"))), () -> {
                GuiSound.SELECT.play(player);
                save();
                navigation.openSettingsPage(player, session, true, returnAction);
            });
            boolean englishAvailable = settings.messages.englishAvailable();
            var languageLore = new ArrayList<Component>();
            languageLore.add(msg("option_" + session.language));
            languageLore.add(msg("ja".equals(session.language) && !englishAvailable
                    ? "option_unavailable" : "P_6825"));
            if (englishAvailable) languageLore.add(msg("language_en_notice_1"));
            languageLore.add(msg("language_en_notice_2"));
            button(LANGUAGE_SLOT, ItemStack.of(Material.WRITABLE_BOOK).withCustomName(msg("language_title"))
                    .withLore(languageLore), () ->
                    navigation.changeLanguage(player, session.language.equals("ja") ? "en" : "ja", () -> {
                        if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu) refresh(player);
                    }));
        }
    }

    private void heading(int slot, Material material, NamedTextColor color, String title) {
        menu.setItemStack(slot, ItemStack.of(material).withCustomName(msg(title).color(color)).withLore(msg("P_6829")));
    }

    private boolean needsActionRingZeroConfirm() {
        return "0".equals(draft.get(ACTION_RING_OPACITY));
    }

    private void openActionRingZeroConfirm(Runnable onConfirm) {
        var confirmMenu = new ActionMenu(InventoryType.CHEST_3_ROW,
                Component.text("アクションリング非表示の確認", NamedTextColor.RED, TextDecoration.BOLD));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < confirmMenu.getSize(); slot++) confirmMenu.setItemStack(slot, panel);
        confirmMenu.setItemStack(4, ActionMenu.control(ItemStack.of(Material.TRIDENT)
                .withCustomName(Component.text("アクションリングの透明度が 0% です", NamedTextColor.YELLOW))
                .withLore(List.of(
                        Component.text("このまま保存するとアクションリングが", NamedTextColor.WHITE),
                        Component.text("表示されなくなりますがよろしいですか？", NamedTextColor.WHITE)))));
        confirmMenu.button(12, InventoryMenusPaperArt.icon("confirm",
                ItemStack.of(Material.LIME_CONCRETE).withCustomName(Component.text("このまま保存する", NamedTextColor.RED))), () -> {
            synchronized (session) {
                confirmingZero = false;
                if (!currentGeneration()) {
                    player.closeInventory();
                    return;
                }
                if (session.transferring || session.reloading) return;
                GuiSound.SUCCESS.play(player);
                onConfirm.run();
            }
        });
        confirmMenu.button(14, InventoryMenusPaperArt.icon("cancel",
                ItemStack.of(Material.RED_CONCRETE).withCustomName(Component.text("戻って調整する", NamedTextColor.WHITE))), () -> {
            synchronized (session) {
                confirmingZero = false;
                if (!currentGeneration()) {
                    player.closeInventory();
                    return;
                }
                if (session.transferring || session.reloading) return;
                GuiSound.CANCEL.play(player);
                BedrockInventoryBridge.open(player, menu);
            }
        });
        // 確認画面へ切り替える際に元の下書きを自動保存しないよう、confirmingZero と onReplace を一時制御する。
        confirmingZero = true;
        BedrockInventoryBridge.onReplace(menu, () -> {});
        try {
            if (BedrockInventoryBridge.open(player, confirmMenu) == null) confirmingZero = false;
        } finally {
            BedrockInventoryBridge.onReplace(menu, this::saveFromReplace);
        }
    }

    private void button(Entry entry) {
        var key = entry.key;
        Component name = settings.name(player, key).decoration(TextDecoration.ITALIC, false);
        if (!PlayerSettingActions.available(player, key)) {
            menu.setItemStack(entry.slot, icon(entry.material, entry.role, name.color(NamedTextColor.RED),
                    List.of(msg("P_6812", name))));
            return;
        }
        if (session.settings == null || session.character == null) {
            menu.setItemStack(entry.slot, icon(entry.material, entry.role, name.color(NamedTextColor.GRAY),
                    List.of(msg("setting_loading"))));
            return;
        }
        String saved = session.settings.value(key);
        String chosen = draft.getOrDefault(key, saved);
        var lore = new ArrayList<Component>();
        boolean changed = !chosen.equals(saved);
        var color = NamedTextColor.AQUA;
        if (key.onOff()) color = chosen.equals("ON") ? NamedTextColor.GREEN : NamedTextColor.RED;
        else if (key.isPercentage()) color = "0".equals(chosen) ? NamedTextColor.RED : NamedTextColor.GREEN;
        lore.add(changed ? msg("P_5329", Component.text(key.label(saved)), Component.text(key.label(chosen)))
                : msg("P_5396", Component.text(key.label(saved))).color(color));
        if (key.isPercentage()) {
            lore.add(Component.text("左クリック: " + percentMode.label + "（下部ボタンで切替）", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text("Java版補助: 右=-10% / Shift+左=-1% / Shift+右=+1%", NamedTextColor.DARK_GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        } else {
            lore.add(msg(key == DAMAGE_NUMBER_SIZE ? "P_5397" : key == PARTICLE_DENSITY ? "P_6826" : "P_6825"));
        }
        for (String note : entry.notes) lore.add(msg(note));
        ItemStack item = icon(entry.material, entry.role, name.color(NamedTextColor.WHITE), lore);
        ItemStack display = changed ? item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true) : item;
        if (key.isPercentage()) {
            menu.buttonClick(entry.slot, display, click -> {
                synchronized (session) {
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
                    if (!currentGeneration()) {
                        player.closeInventory();
                        return;
                    }
                    if (session.transferring || session.reloading) return;
                    GuiSound.TOGGLE.play(player);
                    int cur = key.parseIntOrDefault(chosen);
                    String next;
                    if (click instanceof Click.LeftShift) next = String.valueOf(Math.max(key.minValue(), cur - 1));
                    else if (click instanceof Click.RightShift) next = String.valueOf(Math.min(key.maxValue(), cur + 1));
                    else if (click instanceof Click.Right) next = key.previous(chosen);
                    else {
                        int delta = percentMode.delta;
                        if (Math.abs(delta) == 1) {
                            next = String.valueOf(Math.clamp(cur + delta, key.minValue(), key.maxValue()));
                        } else {
                            next = delta > 0 ? key.next(chosen) : key.previous(chosen);
                        }
                    }
                    if (session.settings.value(key).equals(next)) draft.remove(key);
                    else draft.put(key, next);
                    button(entry);
                    BedrockInventoryBridge.refresh(player, menu);
                }
            });
            return;
        }
        button(entry.slot, display, () -> {
            GuiSound.TOGGLE.play(player);
            String next = key.next(chosen);
            if (session.settings.value(key).equals(next)) draft.remove(key);
            else draft.put(key, next);
            button(entry);
            BedrockInventoryBridge.refresh(player, menu);
        });
    }

    private static ItemStack icon(Material material, String role, Component name, List<Component> lore) {
        return InventoryMenusPaperArt.icon(role, ItemStack.of(material).withCustomName(name).withLore(lore));
    }
}
