package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.skill.gui.SkillInventoryOverlay;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData.Instance;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData.RunLoadout;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/**
 * 星標から開く三角形スロット GUI（中央に観測盤、周囲 3 頂点にステラの種）。
 * 売却画面（SellCommands）と同じく SkillInventoryOverlay を用い、
 * 下の手持ち（バッグ・ホットバー）の観測盤・種をクリックするとそのまま枠へ移り、
 * セット済みの枠をクリックすると手持ちへ戻る自然な操作を提供する。
 * 統合版を含めすべて左クリック／タップのみで操作完結する。
 */
final class StellaRitualMenu {
    static final int SLOT_SEED_TOP = 4;      // 行0 列4（上頂点）
    static final int SLOT_DISC_CENTER = 22;  // 行2 列4（中央：観測盤）
    static final int SLOT_SEED_LEFT = 38;    // 行4 列2（左下頂点）
    static final int SLOT_SEED_RIGHT = 42;   // 行4 列6（右下頂点）

    private static final int[] SEED_SLOTS = {SLOT_SEED_TOP, SLOT_SEED_LEFT, SLOT_SEED_RIGHT};

    private record OwnedStella(UUID entryId, Instance item) {}

    private static final class Draft {
        final View view;
        final List<OwnedStella> ownedDiscs;
        final List<OwnedStella> ownedSeeds;
        OwnedStella disc;
        final OwnedStella[] seeds = new OwnedStella[3];
        boolean consumed;

        Draft(View view) {
            this.view = view;
            this.ownedDiscs = collectOwned(view, true);
            this.ownedSeeds = collectOwned(view, false);
        }

        boolean isStaged(UUID entryId) {
            if (entryId == null) return false;
            if (disc != null && entryId.equals(disc.entryId())) return true;
            for (OwnedStella s : seeds) {
                if (s != null && entryId.equals(s.entryId())) return true;
            }
            return false;
        }

        int remainingSeedCount() {
            int count = 0;
            for (OwnedStella owned : ownedSeeds) {
                if (!isStaged(owned.entryId())) count++;
            }
            return count;
        }
    }

    private StellaRitualMenu() {}

    static void open(
            Player player,
            SectorNode node,
            StellaSeedMapTemplates.TemplateSource templatePreview,
            EconomySettlement settlement,
            Runnable onMap,
            BooleanSupplier canOpenGate,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify) {
        if (settlement == null) {
            notify.accept(Component.text("所持品情報を読み込めませんでした。", NamedTextColor.RED));
            return;
        }
        BooleanSupplier stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
        settlement.read(player,
                view -> {
                    if (!stillVisiting.getAsBoolean()) return;
                    render(player, node, templatePreview, settlement, new Draft(view),
                            onMap, canOpenGate, onOpenGate, notify, false);
                },
                failure -> {
                    if (!stillVisiting.getAsBoolean()) return;
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("所持品情報を取得できませんでした: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static void render(
            Player player,
            SectorNode node,
            StellaSeedMapTemplates.TemplateSource templatePreview,
            EconomySettlement settlement,
            Draft draft,
            Runnable onMap,
            BooleanSupplier canOpenGate,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify,
            boolean refresh) {
        ActionMenu menu = new ActionMenu(
                InventoryType.CHEST_6_ROW,
                Component.text("星標 ─ " + node.area.displayName(), node.area.accentColor(), TextDecoration.BOLD));
        menu.useStellaRitualPanel();

        // 下段のバッグ・ホットバーから直接クリックして枠へセットする。
        menu.onPlayerInventoryClick((slot, click) -> {
            if (draft.consumed || !player.getInventory().getCursorItem().isAir() || !isSelectClick(click)) return;
            if (settlement.scrollBag(player, slot)) {
                if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu open) {
                    projectOverlay(player, settlement, draft, open);
                }
                return;
            }
            Entry clicked = settlement.bagSource(player, slot);
            if (clicked == null || draft.isStaged(clicked.id())) return;

            OwnedStella matchedDisc = findByEntryId(draft.ownedDiscs, clicked.id());
            if (matchedDisc != null) {
                draft.disc = matchedDisc;
                GuiSound.SELECT.play(player);
                render(player, node, templatePreview, settlement, draft, onMap, canOpenGate, onOpenGate, notify, true);
                return;
            }
            OwnedStella matchedSeed = findByEntryId(draft.ownedSeeds, clicked.id());
            if (matchedSeed != null) {
                if (draft.disc == null) {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("先に手持ちの観測盤をクリックして中央枠にセットしてください。", NamedTextColor.YELLOW));
                    return;
                }
                for (int i = 0; i < 3; i++) {
                    if (draft.seeds[i] == null) {
                        draft.seeds[i] = matchedSeed;
                        GuiSound.SELECT.play(player);
                        render(player, node, templatePreview, settlement, draft, onMap, canOpenGate, onOpenGate, notify, true);
                        return;
                    }
                }
                GuiSound.DENY.play(player);
                notify.accept(Component.text("ステラの種は最大3個までセットできます。枠の種をクリックすると戻せます。", NamedTextColor.YELLOW));
                return;
            }
            GuiSound.DENY.play(player);
            notify.accept(Component.text("観測盤またはステラの種をクリックしてセットしてください。", NamedTextColor.GRAY));
        });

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
        if (draft.disc == null) {
            menu.buttonClick(SLOT_DISC_CENTER,
                    ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS_PANE)
                            .with(DataComponents.CUSTOM_NAME, Component.text("【必須】観測盤スロット", NamedTextColor.AQUA, TextDecoration.BOLD))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("下の所持品から観測盤をクリックしてセット", NamedTextColor.GRAY),
                                    Component.text("所持数: " + draft.ownedDiscs.size() + " 個", NamedTextColor.YELLOW),
                                    Component.text("観測盤は拠点のステラ観測商人から購入できます", NamedTextColor.DARK_GRAY))),
                    click -> {
                        GuiSound.DENY.play(player);
                        if (draft.ownedDiscs.isEmpty()) {
                            notify.accept(Component.text("手持ちに観測盤がありません。拠点のステラ観測商人から購入できます。", NamedTextColor.YELLOW));
                        } else {
                            notify.accept(Component.text("下の所持品にある観測盤をクリックするとここにセットされます。", NamedTextColor.GRAY));
                        }
                    });
        } else {
            ItemStack discIcon = draft.disc.item().toDisplayStack();
            List<Component> lore = new ArrayList<>(discIcon.get(DataComponents.LORE, List.of()));
            lore.add(Component.empty());
            lore.add(Component.text("クリックで所持品へ戻す（セット中の種も戻ります）", NamedTextColor.YELLOW));
            menu.buttonClick(SLOT_DISC_CENTER, discIcon.with(DataComponents.LORE, lore), click -> {
                if (draft.consumed) return;
                draft.disc = null;
                Arrays.fill(draft.seeds, null);
                GuiSound.SELECT.play(player);
                render(player, node, templatePreview, settlement, draft, onMap, canOpenGate, onOpenGate, notify, true);
            });
        }

        // 周囲 3 頂点スロット：ステラの種
        for (int i = 0; i < 3; i++) {
            final int slotIndex = i;
            int guiSlot = SEED_SLOTS[i];
            if (draft.disc == null) {
                menu.buttonClick(guiSlot,
                        ItemStack.of(Material.BARRIER)
                                .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種 枠" + (i + 1) + "（ロック中）", NamedTextColor.DARK_GRAY))
                                .with(DataComponents.LORE, List.of(
                                        Component.text("先に手持ちの観測盤をクリックして中央枠にセットしてください", NamedTextColor.GRAY))),
                        click -> {
                            GuiSound.DENY.play(player);
                            notify.accept(Component.text("先に手持ちの観測盤をクリックして中央枠にセットしてください。", NamedTextColor.YELLOW));
                        });
            } else if (draft.seeds[i] == null) {
                menu.buttonClick(guiSlot,
                        ItemStack.of(Material.LIME_STAINED_GLASS_PANE)
                                .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種 枠" + (i + 1) + "（空き）", NamedTextColor.GREEN, TextDecoration.BOLD))
                                .with(DataComponents.LORE, List.of(
                                        Component.text("下の所持品からステラの種をクリックしてセット", NamedTextColor.GRAY),
                                        Component.text("種なしでも Tier.1 として挑戦できます", NamedTextColor.DARK_GRAY))),
                        click -> {
                            GuiSound.DENY.play(player);
                            if (draft.remainingSeedCount() == 0) {
                                notify.accept(Component.text("手持ちにセットできるステラの種がありません。", NamedTextColor.YELLOW));
                            } else {
                                notify.accept(Component.text("下の所持品にあるステラの種をクリックするとここにセットされます。", NamedTextColor.GRAY));
                            }
                        });
            } else {
                ItemStack seedIcon = draft.seeds[i].item().toDisplayStack();
                List<Component> lore = new ArrayList<>(seedIcon.get(DataComponents.LORE, List.of()));
                lore.add(Component.empty());
                lore.add(Component.text("クリックで所持品へ戻す", NamedTextColor.YELLOW));
                menu.buttonClick(guiSlot, seedIcon.with(DataComponents.LORE, lore), click -> {
                    if (draft.consumed) return;
                    draft.seeds[slotIndex] = null;
                    GuiSound.SELECT.play(player);
                    render(player, node, templatePreview, settlement, draft, onMap, canOpenGate, onOpenGate, notify, true);
                });
            }
        }

        // 下段ナビゲーション
        menu.buttonClick(45, InventoryMenusPaperArt.icon("guide", ItemStack.of(Material.KNOWLEDGE_BOOK)
                .withCustomName(Component.text("ステラマップ", NamedTextColor.AQUA))
                .withLore(List.of(Component.text("星標の位置を確認・クリア済みの星標へ移動", NamedTextColor.GRAY)))),
                click -> onMap.run());

        // 挑戦プレビュー＆開始ボタン
        if (draft.disc != null) {
            List<Instance> chosenSeedItems = new ArrayList<>();
            for (OwnedStella s : draft.seeds) if (s != null) chosenSeedItems.add(s.item());
            RunLoadout loadout = RunLoadout.of(draft.disc.item(), chosenSeedItems);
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
            menu.buttonClick(50,
                    ItemStack.of(Material.ENDER_PEARL)
                            .with(DataComponents.CUSTOM_NAME, Component.text(
                                    gateOpen ? "挑戦ゲートを開き直す" : "挑戦ゲートを開く",
                                    NamedTextColor.AQUA, TextDecoration.BOLD))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("セットした観測盤と種を消費してゲートを開きます。", NamedTextColor.YELLOW),
                                    Component.text("星標の横に 30 秒間だけ挑戦ゲートが開きます。", NamedTextColor.GRAY))),
                    click -> consumeAndOpenGate(player, settlement, draft, loadout, canOpenGate, onOpenGate, notify));
        } else {
            menu.setItemStack(48, ActionMenu.control(ItemStack.of(Material.PAPER)
                    .with(DataComponents.CUSTOM_NAME, Component.text("観測盤が未セットです", NamedTextColor.GRAY))
                    .with(DataComponents.LORE, List.of(
                            Component.text("下の所持品から観測盤をクリックしてセットしてください。", NamedTextColor.GRAY)))));
            menu.buttonClick(50,
                    ItemStack.of(Material.GRAY_DYE)
                            .with(DataComponents.CUSTOM_NAME, Component.text("挑戦ゲートを開く（観測盤が必要）", NamedTextColor.DARK_GRAY))
                            .with(DataComponents.LORE, List.of(
                                    Component.text("先に手持ちの観測盤をクリックして中央枠にセットしてください。", NamedTextColor.RED))),
                    click -> {
                        GuiSound.DENY.play(player);
                        notify.accept(Component.text("先に手持ちの観測盤をクリックして中央枠にセットしてください。", NamedTextColor.YELLOW));
                    });
        }

        ActionMenu logical = menu;
        if (refresh && BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current
                && current.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, current);
            logical = current;
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            GuiSound.OPEN.play(player);
        } else {
            return;
        }
        projectOverlay(player, settlement, draft, logical);
    }

    /** セット済みの観測盤・種を下段インベントリ表示から隠し、枠へ移った見た目を表現する。 */
    private static void projectOverlay(
            Player player, EconomySettlement settlement, Draft draft, ActionMenu logical) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) != logical) return;
        List<ItemStack> items = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            Entry entry = settlement.bagSource(player, slot);
            if (entry != null && draft.isStaged(entry.id())) {
                items.add(ItemStack.AIR);
            } else {
                items.add(player.getInventory().getItemStack(slot));
            }
        }
        SkillInventoryOverlay.show(player, logical, items);
    }

    private static void consumeAndOpenGate(
            Player player,
            EconomySettlement settlement,
            Draft draft,
            RunLoadout loadout,
            BooleanSupplier canOpenGate,
            Consumer<RunLoadout> onOpenGate,
            Consumer<Component> notify) {
        if (draft.consumed || draft.disc == null) return;
        if (!canOpenGate.getAsBoolean()) {
            GuiSound.DENY.play(player);
            player.closeInventory();
            return;
        }
        Map<UUID, Long> consumeMap = new LinkedHashMap<>();
        consumeMap.put(draft.disc.entryId(), 1L);
        for (OwnedStella s : draft.seeds) {
            if (s != null) consumeMap.put(s.entryId(), 1L);
        }
        try {
            settlement.mutateLocal(player, draft.view,
                    (working, operation) -> InventoryStore.discard(working, consumeMap, false));
        } catch (InventoryStore.InvalidMove denied) {
            GuiSound.DENY.play(player);
            player.closeInventory();
            notify.accept(Component.text("セットした観測盤・種を確認できませんでした。画面を開き直してください。", NamedTextColor.RED));
            return;
        } catch (IOException | RuntimeException failure) {
            String msg = failure.getMessage();
            if (failure instanceof RuntimeException
                    || (!"所持品の表示が更新されました".equals(msg) && !"所持品を変更できません".equals(msg))) {
                ServerExceptions.report("StellaRitualMenu#consumeAndOpenGate", failure);
            }
            GuiSound.DENY.play(player);
            player.closeInventory();
            notify.accept(Component.text("観測盤・種の消費に失敗しました。画面を開き直してください。", NamedTextColor.RED));
            return;
        }
        draft.consumed = true;
        player.closeInventory();
        GuiSound.CONFIRM.play(player);
        onOpenGate.accept(loadout);
    }

    private static boolean isSelectClick(Click click) {
        return click instanceof Click.Left || click instanceof Click.Right
                || click instanceof Click.LeftShift || click instanceof Click.RightShift;
    }

    private static OwnedStella findByEntryId(List<OwnedStella> list, UUID entryId) {
        if (entryId == null) return null;
        for (OwnedStella owned : list) {
            if (entryId.equals(owned.entryId())) return owned;
        }
        return null;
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
}
