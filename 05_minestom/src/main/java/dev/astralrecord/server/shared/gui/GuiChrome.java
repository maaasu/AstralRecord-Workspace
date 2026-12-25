package dev.astralrecord.server.shared.gui;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/**
 * チェスト GUI 全体で共用する装飾フィラー・ナビゲーション・終了ボタン（戻る／閉じる排他）の規約ヘルパー。
 * 戻る先がある画面では最下段中央（{@code size - 5}）に「戻る」、ない画面では「閉じる」だけを配置し、
 * 両方を同時に並べない。
 */
public final class GuiChrome {
    private static final String HEADS_RESOURCE =
            "/dev/astralrecord/server/feature/inventory/gui/inventory-navigation-heads.tsv";
    private static final Map<String, String> HEADS = readHeads();
    private static final ItemStack PANEL_PANE = GuiResourcePackIcons.apply("panel",
            ActionMenu.control(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
    private static final ItemStack FRAME_PANE = GuiResourcePackIcons.apply("frame",
            ActionMenu.control(ItemStack.of(Material.BLACK_STAINED_GLASS_PANE).withCustomName(Component.space())));
    private static final Component DEFAULT_BACK_LABEL = Component.text("戻る", NamedTextColor.WHITE, TextDecoration.BOLD);
    private static final Component DEFAULT_BACK_HELP = Component.text("前の画面に戻ります", NamedTextColor.GRAY);
    private static final Component DEFAULT_CLOSE_LABEL = Component.text("閉じる", NamedTextColor.RED, TextDecoration.BOLD);
    private static final Component DEFAULT_CLOSE_HELP = Component.text("この画面を閉じます", NamedTextColor.GRAY);

    private GuiChrome() {}

    public static ItemStack panelPane() {
        return PANEL_PANE;
    }

    public static ItemStack framePane() {
        return FRAME_PANE;
    }

    public static void fillPanel(ActionMenu menu) {
        fillPanel(menu, 0, menu.getSize());
    }

    public static void fillPanel(ActionMenu menu, int startSlot) {
        fillPanel(menu, startSlot, menu.getSize());
    }

    public static void fillPanel(ActionMenu menu, int startSlot, int endExclusive) {
        int clampedStart = Math.max(0, startSlot);
        int clampedEnd = Math.min(menu.getSize(), endExclusive);
        for (int slot = clampedStart; slot < clampedEnd; slot++) {
            menu.setItemStack(slot, PANEL_PANE);
        }
    }

    public static void fillFrame(ActionMenu menu, boolean fillInner) {
        int size = menu.getSize();
        int lastRowStart = size - 9;
        for (int slot = 0; slot < size; slot++) {
            int col = slot % 9;
            boolean edge = slot < 9 || slot >= lastRowStart || col == 0 || col == 8;
            if (edge) menu.setItemStack(slot, FRAME_PANE);
            else if (fillInner) menu.setItemStack(slot, PANEL_PANE);
        }
    }

    /** 最下段中央スロット（1 行=4, 3 行=22, 5 行=40, 6 行=49）。 */
    public static int bottomCenter(ActionMenu menu) {
        return menu.getSize() - 5;
    }

    /** 最下段左端の「前のページ」スロット（6 行=45）。 */
    public static int previousSlot(ActionMenu menu) {
        return menu.getSize() - 9;
    }

    /** 最下段右端の「次のページ」スロット（6 行=53）。 */
    public static int nextSlot(ActionMenu menu) {
        return menu.getSize() - 1;
    }

    public static ItemStack icon(String role, ItemStack base) {
        return GuiResourcePackIcons.apply(role, base);
    }

    /** パック未適用時の木製矢印・戻るボタンにも共通テクスチャを適用する。 */
    public static ItemStack navigation(String role, ItemStack base) {
        String texture = HEADS.get(role);
        if (texture == null || base.material() != Material.PLAYER_HEAD) {
            return GuiResourcePackIcons.apply(role, base);
        }
        ItemStack modeled = GuiResourcePackIcons.apply(role, base);
        CustomModelData data = modeled.get(DataComponents.CUSTOM_MODEL_DATA);
        Integer expected = GuiResourcePackIcons.modelId(role, base.material());
        if (base.has(DataComponents.PROFILE) || expected == null || data == null || data.floats().isEmpty()
                || data.floats().getFirst() != expected.floatValue()) {
            return modeled;
        }
        UUID uuid = UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(uuid, "GuiIcon",
                List.of(new GameProfile.Property("textures", texture, null)));
        return modeled.with(DataComponents.PROFILE, new ResolvableProfile(profile));
    }

    public static ItemStack backItem(Component label, Component help) {
        return backItem(label, help == null ? List.of() : List.of(help));
    }

    public static ItemStack backItem(Component label, List<Component> lore) {
        return navigation("back", ActionMenu.control(ItemStack.of(Material.PLAYER_HEAD)
                .withCustomName(label)
                .withLore(lore)));
    }

    public static ItemStack closeItem(Component label, Component help) {
        return closeItem(label, help == null ? List.of() : List.of(help));
    }

    public static ItemStack closeItem(Component label, List<Component> lore) {
        return GuiResourcePackIcons.apply("close", ActionMenu.control(ItemStack.of(Material.BARRIER)
                .withCustomName(label)
                .withLore(lore)));
    }

    public static ItemStack confirmItem(Component label, List<Component> lore) {
        return GuiResourcePackIcons.apply("confirm", ActionMenu.control(ItemStack.of(Material.LIME_CONCRETE)
                .withCustomName(label)
                .withLore(lore)));
    }

    public static ItemStack cancelItem(Component label, List<Component> lore) {
        return GuiResourcePackIcons.apply("cancel", ActionMenu.control(ItemStack.of(Material.RED_CONCRETE)
                .withCustomName(label)
                .withLore(lore)));
    }

    public static ItemStack pageItem(boolean next, boolean enabled, Component label, List<Component> lore) {
        String role = enabled ? (next ? "next" : "previous") : "disabled";
        return navigation(role, ActionMenu.control(ItemStack.of(Material.PLAYER_HEAD)
                .withCustomName(label)
                .withLore(lore)));
    }

    /** 最下段中央に「戻る」（{@code back != null}）または「閉じる」（{@code back == null}）のどちらか一方を置く。 */
    public static void exitButton(ActionMenu menu, Player player, Runnable back,
                                  Component backLabel, Component backHelp,
                                  Component closeLabel, Component closeHelp) {
        exitButton(menu, bottomCenter(menu), player, back, backLabel, backHelp, closeLabel, closeHelp);
    }

    public static void exitButton(ActionMenu menu, int slot, Player player, Runnable back,
                                  Component backLabel, Component backHelp,
                                  Component closeLabel, Component closeHelp) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        if (back != null) {
            backButton(menu, slot, player, back, backLabel, backHelp);
        } else {
            closeButton(menu, slot, player, closeLabel, closeHelp);
        }
    }

    public static void exitButton(ActionMenu menu, Player player, Runnable back) {
        exitButton(menu, bottomCenter(menu), player, back,
                DEFAULT_BACK_LABEL, DEFAULT_BACK_HELP, DEFAULT_CLOSE_LABEL, DEFAULT_CLOSE_HELP);
    }

    public static void exitButton(ActionMenu menu, Player player, Runnable back, Component backLabel, Component backHelp) {
        exitButton(menu, bottomCenter(menu), player, back, backLabel, backHelp, DEFAULT_CLOSE_LABEL, DEFAULT_CLOSE_HELP);
    }

    public static void backButton(ActionMenu menu, Player player, Runnable back, Component label, Component help) {
        backButton(menu, bottomCenter(menu), player, back, label, help);
    }

    public static void backButton(ActionMenu menu, int slot, Player player, Runnable back, Component label, Component help) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(back, "back");
        menu.button(slot, backItem(label, help), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
    }

    public static void closeButton(ActionMenu menu, Player player) {
        closeButton(menu, bottomCenter(menu), player, DEFAULT_CLOSE_LABEL, DEFAULT_CLOSE_HELP);
    }

    public static void closeButton(ActionMenu menu, Player player, Component label, Component help) {
        closeButton(menu, bottomCenter(menu), player, label, help);
    }

    public static void closeButton(ActionMenu menu, int slot, Player player, Component label, Component help) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        menu.button(slot, closeItem(label, help), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
    }

    /** ページ送りボタン。移動可能なら {@link GuiSound#PAGE}、端で押されたら {@link GuiSound#DENY} を鳴らす。 */
    public static void pageButton(ActionMenu menu, int slot, Player player, boolean next, boolean enabled,
                                  Component label, List<Component> lore, Runnable onMove) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        if (enabled) Objects.requireNonNull(onMove, "onMove");
        menu.button(slot, pageItem(next, enabled, label, lore), enabled
                ? () -> {
                    GuiSound.PAGE.play(player);
                    onMove.run();
                }
                : () -> GuiSound.DENY.play(player));
    }

    /** 標準日本語のページ送り（左端: 前ページ、右端: 次ページ）。{@code pageIndex} は 0 始まり。 */
    public static void pageButtons(ActionMenu menu, Player player, int pageIndex, int totalPages, IntConsumer onPage) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(onPage, "onPage");
        int safeTotal = Math.max(1, totalPages);
        int safePage = Math.clamp(pageIndex, 0, safeTotal - 1);
        boolean hasPrev = safePage > 0;
        boolean hasNext = safePage + 1 < safeTotal;
        pageButton(menu, previousSlot(menu), player, false, hasPrev,
                hasPrev ? Component.text("前のページ (" + safePage + "/" + safeTotal + ")", NamedTextColor.AQUA)
                        : Component.text("これ以上操作できません", NamedTextColor.DARK_GRAY, TextDecoration.BOLD),
                List.of(hasPrev ? Component.text("クリックで前のページへ移動", NamedTextColor.YELLOW)
                        : Component.text("移動できるページがありません", NamedTextColor.DARK_GRAY)),
                () -> onPage.accept(safePage - 1));
        pageButton(menu, nextSlot(menu), player, true, hasNext,
                hasNext ? Component.text("次のページ (" + (safePage + 2) + "/" + safeTotal + ")", NamedTextColor.AQUA)
                        : Component.text("これ以上操作できません", NamedTextColor.DARK_GRAY, TextDecoration.BOLD),
                List.of(hasNext ? Component.text("クリックで次のページへ移動", NamedTextColor.YELLOW)
                        : Component.text("移動できるページがありません", NamedTextColor.DARK_GRAY)),
                () -> onPage.accept(safePage + 1));
    }

    public static void confirmButton(ActionMenu menu, int slot, Player player,
                                     Component label, List<Component> lore, Runnable action) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(action, "action");
        menu.button(slot, confirmItem(label, lore), () -> {
            GuiSound.CONFIRM.play(player);
            action.run();
        });
    }

    public static void cancelButton(ActionMenu menu, int slot, Player player,
                                    Component label, List<Component> lore, Runnable action) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(action, "action");
        menu.button(slot, cancelItem(label, lore), () -> {
            GuiSound.CANCEL.play(player);
            action.run();
        });
    }

    private static Map<String, String> readHeads() {
        Map<String, String> result = new HashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(GuiChrome.class.getResourceAsStream(HEADS_RESOURCE), HEADS_RESOURCE),
                StandardCharsets.UTF_8))) {
            for (String line : reader.lines().toList()) {
                String[] row = line.split("\\t");
                if (row.length != 2 || result.putIfAbsent(row[0], row[1]) != null) {
                    throw new IllegalStateException("画面移動用のヘッド定義が不正です。");
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException(HEADS_RESOURCE, error);
        }
        return Map.copyOf(result);
    }
}
