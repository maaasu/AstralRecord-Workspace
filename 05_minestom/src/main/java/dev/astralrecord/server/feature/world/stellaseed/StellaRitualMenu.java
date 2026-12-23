package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData.Instance;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData.RunLoadout;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/**
 * 星標から開く三角形スロット GUI（中央に観測盤、周囲 3 頂点にステラの種）。
 * Java 版は専用カスタム背景パネル（\uea27）で三角形の接続線と枠を表示し、
 * 統合版を含めすべて左クリック／タップのみで操作完結する。
 */
final class StellaRitualMenu {
    static final int SLOT_SEED_TOP = 4;      // 行0 列4（上頂点）
    static final int SLOT_DISC_CENTER = 22;  // 行2 列4（中央：観測盤）
    static final int SLOT_SEED_LEFT = 38;    // 行4 列2（左下頂点）
    static final int SLOT_SEED_RIGHT = 42;   // 行4 列6（右下頂点）

    private static final int[] SEED_SLOTS = {SLOT_SEED_TOP, SLOT_SEED_LEFT, SLOT_SEED_RIGHT};

    private record OwnedStella(UUID entryId, Instance item) {}

    private StellaRitualMenu() {}

    static void open(
            Player player,
            SectorNode node,
            StellaSeedMapTemplates.TemplateSource templatePreview,
            EconomySettlement settlement,
            Runnable onMap,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify) {
        if (settlement == null) {
            notify.accept(Component.text("所持品情報を読み込めませんでした。", NamedTextColor.RED));
            return;
        }
        settlement.read(player,
                view -> openBoard(player, node, templatePreview, settlement, view, null, new OwnedStella[3],
                        onMap, onOpenGate, notify),
                failure -> {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("所持品情報を取得できませんでした: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static void openBoard(
            Player player,
            SectorNode node,
            StellaSeedMapTemplates.TemplateSource templatePreview,
            EconomySettlement settlement,
            View view,
            OwnedStella selectedDisc,
            OwnedStella[] selectedSeeds,
            Runnable onMap,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify) {
        List<OwnedStella> ownedDiscs = collectOwned(view, true);
        List<OwnedStella> ownedSeeds = collectOwned(view, false);

        // 選択中アイテムが所持品に存在するか再検証
        OwnedStella disc = selectedDisc != null && ownedDiscs.stream().anyMatch(d -> d.entryId().equals(selectedDisc.entryId()))
                ? selectedDisc : null;
        OwnedStella[] seeds = new OwnedStella[3];
        if (disc != null) {
            for (int i = 0; i < 3; i++) {
                OwnedStella s = selectedSeeds[i];
                if (s != null && ownedSeeds.stream().anyMatch(o -> o.entryId().equals(s.entryId()))) {
                    seeds[i] = s;
                }
            }
        }

        ActionMenu menu = new ActionMenu(
                InventoryType.CHEST_6_ROW,
                Component.text("星標 ─ " + node.area.displayName(), node.area.accentColor(), TextDecoration.BOLD));
        menu.useStellaRitualPanel();

        // 背景パネルの三角形ラインが見えるよう、装飾スロットは空のままにする（ActionMenu が移動を禁止）。

        // エリア情報（左上 slot 0）
        List<Component> areaLore = new ArrayList<>();
        areaLore.add(Component.text("セクター座標: (" + node.sector.x() + ", " + node.sector.z() + ")", NamedTextColor.GRAY));
        areaLore.add(Component.text(node.cleared ? "クリア済み（再挑戦可）" : "未クリア",
                node.cleared ? NamedTextColor.GOLD : NamedTextColor.AQUA));
        areaLore.addAll(node.area.features());
        if (templatePreview == null) {
            areaLore.add(Component.text("※挑戦マップが見つかりません", NamedTextColor.RED));
        } else if (templatePreview.fallback()) {
            areaLore.add(Component.text("※" + node.area.displayName() + "未構築のため 平原・丘陵 地形を使用", NamedTextColor.DARK_GRAY));
        }
        menu.setItemStack(0, ActionMenu.control(InventoryMenusPaperArt.icon("stella_" + node.area.id(),
                ItemStack.of(node.area.icon())
                        .with(DataComponents.CUSTOM_NAME, Component.text(node.area.displayName(), node.area.accentColor(), TextDecoration.BOLD))
                        .with(DataComponents.LORE, areaLore))));

        // 中央スロット：観測盤（必須）
        final OwnedStella currentDisc = disc;
        final OwnedStella[] currentSeeds = seeds;
        if (currentDisc == null) {
            menu.button(SLOT_DISC_CENTER,
                    ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS_PANE)
                            .with(DataComponents.CUSTOM_NAME, Component.text("【必須】観測盤をセット", NamedTextColor.AQUA, TextDecoration.BOLD))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("クリックして手持ちの観測盤を選択", NamedTextColor.GRAY),
                                    Component.text("所持数: " + ownedDiscs.size() + " 個", NamedTextColor.YELLOW),
                                    Component.text("観測盤がない場合は拠点の商人から購入できます", NamedTextColor.DARK_GRAY))),
                    () -> {
                        if (ownedDiscs.isEmpty()) {
                            GuiSound.DENY.play(player);
                            notify.accept(Component.text("手持ちに観測盤がありません。拠点のステラ観測商人から購入できます。", NamedTextColor.YELLOW));
                            return;
                        }
                        openPicker(player, "観測盤を選択", ownedDiscs, List.of(), picked -> {
                            openBoard(player, node, templatePreview, settlement, view, picked, new OwnedStella[3],
                                    onMap, onOpenGate, notify);
                        }, () -> openBoard(player, node, templatePreview, settlement, view, currentDisc, currentSeeds,
                                onMap, onOpenGate, notify));
                    });
        } else {
            ItemStack discIcon = currentDisc.item().toDisplayStack();
            List<Component> lore = new ArrayList<>(discIcon.get(DataComponents.LORE, List.of()));
            lore.add(Component.empty());
            lore.add(Component.text("クリックで外す（種もリセットされます）", NamedTextColor.YELLOW));
            menu.button(SLOT_DISC_CENTER, discIcon.with(DataComponents.LORE, lore), () -> {
                GuiSound.SELECT.play(player);
                openBoard(player, node, templatePreview, settlement, view, null, new OwnedStella[3],
                        onMap, onOpenGate, notify);
            });
        }

        // 周囲 3 頂点スロット：ステラの種
        for (int i = 0; i < 3; i++) {
            final int slotIndex = i;
            int guiSlot = SEED_SLOTS[i];
            if (currentDisc == null) {
                menu.button(guiSlot,
                        ItemStack.of(Material.BARRIER)
                                .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種 枠" + (i + 1) + "（ロック中）", NamedTextColor.DARK_GRAY))
                                .with(DataComponents.LORE, List.of(
                                        Component.text("先に中央へ観測盤をセットしてください", NamedTextColor.GRAY))),
                        () -> GuiSound.DENY.play(player));
            } else if (currentSeeds[i] == null) {
                menu.button(guiSlot,
                        ItemStack.of(Material.LIME_STAINED_GLASS_PANE)
                                .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種 枠" + (i + 1) + "（空き）", NamedTextColor.GREEN, TextDecoration.BOLD))
                                .with(DataComponents.LORE, List.of(
                                        Component.text("クリックして手持ちのステラの種を選択", NamedTextColor.GRAY),
                                        Component.text("種なしでも Tier 1 として挑戦できます", NamedTextColor.DARK_GRAY))),
                        () -> {
                            List<UUID> usedIds = new ArrayList<>();
                            for (OwnedStella s : currentSeeds) if (s != null) usedIds.add(s.entryId());
                            List<OwnedStella> available = ownedSeeds.stream()
                                    .filter(o -> !usedIds.contains(o.entryId()))
                                    .toList();
                            if (available.isEmpty()) {
                                GuiSound.DENY.play(player);
                                notify.accept(Component.text("セットできるステラの種がありません。", NamedTextColor.YELLOW));
                                return;
                            }
                            openPicker(player, "ステラの種を選択（枠" + (slotIndex + 1) + "）", available, usedIds, picked -> {
                                OwnedStella[] nextSeeds = currentSeeds.clone();
                                nextSeeds[slotIndex] = picked;
                                openBoard(player, node, templatePreview, settlement, view, currentDisc, nextSeeds,
                                        onMap, onOpenGate, notify);
                            }, () -> openBoard(player, node, templatePreview, settlement, view, currentDisc, currentSeeds,
                                    onMap, onOpenGate, notify));
                        });
            } else {
                ItemStack seedIcon = currentSeeds[i].item().toDisplayStack();
                List<Component> lore = new ArrayList<>(seedIcon.get(DataComponents.LORE, List.of()));
                lore.add(Component.empty());
                lore.add(Component.text("クリックでこの枠から外す", NamedTextColor.YELLOW));
                menu.button(guiSlot, seedIcon.with(DataComponents.LORE, lore), () -> {
                    GuiSound.SELECT.play(player);
                    OwnedStella[] nextSeeds = currentSeeds.clone();
                    nextSeeds[slotIndex] = null;
                    openBoard(player, node, templatePreview, settlement, view, currentDisc, nextSeeds,
                            onMap, onOpenGate, notify);
                });
            }
        }

        // 下段ナビゲーション
        menu.button(45, InventoryMenusPaperArt.icon("guide", ItemStack.of(Material.KNOWLEDGE_BOOK)
                .withCustomName(Component.text("ステラマップ", NamedTextColor.AQUA))
                .withLore(List.of(Component.text("星標の位置を確認・クリア済みの星標へ移動", NamedTextColor.GRAY)))),
                onMap);

        // 挑戦プレビュー＆開始ボタン
        if (currentDisc != null) {
            List<Instance> chosenSeedItems = new ArrayList<>();
            for (OwnedStella s : currentSeeds) if (s != null) chosenSeedItems.add(s.item());
            RunLoadout loadout = RunLoadout.of(currentDisc.item(), chosenSeedItems);
            int fusionRate = StellaItemData.finalSuccessRatePct(chosenSeedItems);
            int maxGrowth = chosenSeedItems.stream().mapToInt(Instance::growthLevel).max().orElse(0);

            List<Component> summaryLore = new ArrayList<>();
            summaryLore.add(Component.text("挑戦ティア: Tier." + loadout.tier()
                    + (chosenSeedItems.isEmpty() ? "（種なし）" : "（種 " + chosenSeedItems.size() + " 個の平均）"), NamedTextColor.GOLD));
            summaryLore.add(Component.text("許容死亡回数: "
                    + (loadout.allowedDeaths() == 0 ? "0回（1回死亡で即失敗）" : loadout.allowedDeaths() + "回"),
                    loadout.allowedDeaths() == 0 ? NamedTextColor.RED : NamedTextColor.YELLOW));
            if (!chosenSeedItems.isEmpty()) {
                String modeLabel = chosenSeedItems.size() == 1 ? "単体成長率" : chosenSeedItems.size() + "種融合成功率";
                String nextOutcome = (maxGrowth + 1 >= StellaItemData.MAX_GROWTH)
                        ? "成功で結実の観測盤へ変化"
                        : "成功で成長度 " + (maxGrowth + 1);
                summaryLore.add(Component.text("クリア時 " + modeLabel + ": " + fusionRate + "%（" + nextOutcome + "）",
                        NamedTextColor.GREEN));
                summaryLore.add(Component.text("※融合失敗・挑戦失敗時はセットした種も消滅します", NamedTextColor.RED));
            }
            menu.setItemStack(48, ActionMenu.control(ItemStack.of(Material.BOOK)
                    .with(DataComponents.CUSTOM_NAME, Component.text("挑戦プレビュー", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .with(DataComponents.LORE, summaryLore)));

            boolean gateOpen = node.activeGate != null;
            menu.button(50,
                    ItemStack.of(Material.ENDER_PEARL)
                            .with(DataComponents.CUSTOM_NAME, Component.text(
                                    gateOpen ? "挑戦ゲートを開き直す" : "挑戦ゲートを開く",
                                    NamedTextColor.AQUA, TextDecoration.BOLD))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("セットした観測盤と種を消費してゲートを開きます。", NamedTextColor.YELLOW),
                                    Component.text("星標の横に 30 秒間だけ挑戦ゲートが開きます。", NamedTextColor.GRAY))),
                    () -> consumeAndOpenGate(player, settlement, view, currentDisc, currentSeeds, loadout, onOpenGate, notify));
        } else {
            menu.setItemStack(48, ActionMenu.control(ItemStack.of(Material.PAPER)
                    .with(DataComponents.CUSTOM_NAME, Component.text("観測盤が未セットです", NamedTextColor.GRAY))
                    .with(DataComponents.LORE, List.of(
                            Component.text("中央スロットへ観測盤をセットすると挑戦できます。", NamedTextColor.GRAY)))));
            menu.button(50,
                    ItemStack.of(Material.GRAY_DYE)
                            .with(DataComponents.CUSTOM_NAME, Component.text("挑戦ゲートを開く（観測盤が必要）", NamedTextColor.DARK_GRAY))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("先に中央スロットへ観測盤をセットしてください。", NamedTextColor.RED))),
                    () -> GuiSound.DENY.play(player));
        }

        openOrRefresh(player, menu);
    }

    private static void consumeAndOpenGate(
            Player player,
            EconomySettlement settlement,
            View expectedView,
            OwnedStella disc,
            OwnedStella[] seeds,
            RunLoadout loadout,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify) {
        Map<UUID, Long> consumeMap = new LinkedHashMap<>();
        consumeMap.put(disc.entryId(), 1L);
        for (OwnedStella s : seeds) {
            if (s != null) consumeMap.put(s.entryId(), 1L);
        }
        player.closeInventory();
        settlement.local(player, expectedView,
                (working, operation) -> InventoryStore.discard(working, consumeMap, false),
                () -> {
                    GuiSound.CONFIRM.play(player);
                    onOpenGate.accept(loadout);
                },
                failure -> {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("観測盤・種の消費に失敗しました: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static void openPicker(
            Player player,
            String title,
            List<OwnedStella> candidates,
            List<UUID> excludedIds,
            Consumer<OwnedStella> onPick,
            Runnable onBack) {
        ActionMenu picker = new ActionMenu(
                InventoryType.CHEST_6_ROW,
                Component.text(title, NamedTextColor.GOLD, TextDecoration.BOLD));
        ItemStack filler = ActionMenu.control(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .with(DataComponents.CUSTOM_NAME, Component.text(" ")));
        for (int slot = 45; slot < 54; slot++) picker.setItemStack(slot, filler);

        int slot = 0;
        for (OwnedStella owned : candidates) {
            if (excludedIds.contains(owned.entryId())) continue;
            if (slot >= 45) break;
            ItemStack icon = owned.item().toDisplayStack();
            List<Component> lore = new ArrayList<>(icon.get(DataComponents.LORE, List.of()));
            lore.add(Component.empty());
            lore.add(Component.text("左クリックでセット", NamedTextColor.AQUA));
            picker.button(slot++, icon.with(DataComponents.LORE, lore), () -> {
                GuiSound.SELECT.play(player);
                onPick.accept(owned);
            });
        }
        picker.button(49,
                ItemStack.of(Material.ARROW).with(DataComponents.CUSTOM_NAME, Component.text("◀ 戻る", NamedTextColor.YELLOW)),
                () -> {
                    GuiSound.SELECT.play(player);
                    onBack.run();
                });
        openOrRefresh(player, picker);
    }

    private static List<OwnedStella> collectOwned(View view, boolean discsOnly) {
        List<OwnedStella> out = new ArrayList<>();
        for (String containerType : List.of("HOTBAR", "BAG")) {
            var container = view.container(containerType);
            if (container == null || !container.enabled()) continue;
            for (Entry row : container.rows()) {
                if (row.instanceId() == null) continue;
                if (!StellaItemData.INSTANCE_TYPE.equalsIgnoreCase(Objects.toString(row.instanceType(), ""))) continue;
                Instance item = StellaItemData.parseFromMetadata(row.instanceId(), row.itemId(), row.metadata());
                if (item == null) continue;
                if (discsOnly ? item.kind().isDisc() : item.kind() == StellaItemData.Kind.STELLA_SEED) {
                    out.add(new OwnedStella(row.id(), item));
                }
            }
        }
        return out;
    }

    private static void openOrRefresh(Player player, ActionMenu menu) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current
                && current.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, current);
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            GuiSound.OPEN.play(player);
        }
    }
}
