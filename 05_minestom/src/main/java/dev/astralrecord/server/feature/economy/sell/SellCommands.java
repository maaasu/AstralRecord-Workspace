package dev.astralrecord.server.feature.economy.sell;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.PlayerInventoryOverlay;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.function.BiFunction;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 売却を確定するまで、操作画面には売却対象の数量だけを保持する。 */
public final class SellCommands {
    private static final net.minestom.server.tag.Tag<Boolean> SELL = net.minestom.server.tag.Tag.Boolean("astralrecord.sell_menu");

    public static boolean isOpen(Player player) {
        var page = BedrockInventoryBridge.page(player.getOpenInventory());
        return page instanceof ActionMenu menu && Boolean.TRUE.equals(menu.getTag(SELL));
    }

    private static final int ITEMS_PER_PAGE = 45;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final EconomySettlement settlement;
    private final BiFunction<Player, Integer, Entry> source;
    private final BiFunction<Player, Integer, Integer> bagSlot;

    private static final class Draft {
        public final View inventory;
        public final MasterData.Snapshot definitions;
        public final Map<UUID, Long> selected = new LinkedHashMap<>();
        public boolean submitting;
        public GuiQuantityMode quantityMode = GuiQuantityMode.ONE;
        public Map<Integer, UUID> projectedBag = Map.of();

        public Draft(View inventory, MasterData.Snapshot definitions) {
            this.inventory = inventory;
            this.definitions = definitions;
        }
    }

    public SellCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement,
                 BiFunction<Player, Integer, Entry> source) {
        this(api, sessions, settlement, source, (player, slot) -> null);
    }

    public SellCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement,
                 BiFunction<Player, Integer, Entry> source, BiFunction<Player, Integer, Integer> bagSlot) {
        this.api = api;
        this.sessions = sessions;
        this.settlement = settlement;
        this.source = source;
        this.bagSlot = bagSlot;
    }

    public void register(AdminCommandAccess access) {
        var command = new Command("sell");
        command.setCondition(access.condition(false));
        command.setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            var origin = BedrockInventoryBridge.page(player.getOpenInventory());
            access.run(player, "sell_permission_denied", "storage_command_permission_unavailable", session -> {
                if (session.character == null || !session.character.gameplay()) {
                    tell(player, "inventory_loading");
                } else if (BedrockInventoryBridge.page(player.getOpenInventory()) == origin) {
                    open(player);
                }
            });
        });
        MinecraftServer.getCommandManager().register(command);
    }

    /** アイテム買取 NPC と管理者コマンドで共通の売却画面を開く。 */
    public void open(Player player) {
        openFromNpc(player, () -> true);
    }

    public void openFromNpc(Player player, java.util.function.BooleanSupplier reachable) {
        if (!reachable.getAsBoolean()) return;
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        var pageRequest = BedrockInventoryBridge.watchPageRequest(player);
        settlement.read(player, view -> {
            if (!pageRequest.getAsBoolean() || !reachable.getAsBoolean()) return;
            showItems(player, new Draft(view, settlement.definitions(player)), 0, false);
            if (BedrockInventoryBridge.page(player.getOpenInventory()) != previous) GuiSound.OPEN.play(player);
        }, error -> {
            if (pageRequest.getAsBoolean() && reachable.getAsBoolean()) tell(player, "inventory_retry");
        });
    }

    private void showItems(Player player, Draft draft, int page, boolean refresh) {
        List<UUID> chosen = List.copyOf(draft.selected.keySet());
        int pages = Math.max(1, Math.ceilDiv(chosen.size(), ITEMS_PER_PAGE));
        int current = Math.clamp(page, 0, pages - 1);
        var opened = BedrockInventoryBridge.page(player.getOpenInventory());
        // Paper 版も開いた時のページをタイトルに出し、ページ操作では同じ画面を再描画する。
        Component title = refresh && opened instanceof ActionMenu currentMenu ? currentMenu.getTitle()
                : ChestGuiTitle.plain(message(player, "sell_stage_title", Component.text(current + 1),
                        Component.text(pages)));
        var menu = stageLayout(title);
        menu.onPlayerInventoryClick((slot, click) -> select(player, draft, current, slot, click));
        int first = current * ITEMS_PER_PAGE;
        for (int i = first; i < Math.min(first + ITEMS_PER_PAGE, chosen.size()); i++) {
            var row = draft.inventory.row(chosen.get(i));
            long selected = draft.selected.getOrDefault(row.id(), 0L);
            var icon = item(player, draft, row, selected);
            var notes = new java.util.ArrayList<>(icon.get(DataComponents.LORE, List.of()));
            if (selected > icon.amount())
                notes.add(message(player, "sell_selected", Component.text(selected), Component.text(row.quantity())));
            try {
                long subtotal = SellSettlement.total(draft.inventory, draft.definitions, Map.of(row.id(), selected)).gold();
                notes.add(message(player, "sell_stage_unit_price", Component.text(subtotal / selected)));
                notes.add(message(player, "sell_stage_subtotal", Component.text(subtotal)));
            } catch (IOException invalid) {
                if (!(invalid instanceof SellSettlement.Rejected) && !(invalid instanceof InventoryStore.InvalidMove)) {
                    ServerExceptions.report("SellCommands#showItems", invalid);
                }
                notes.add(message(player, "inventory_retry"));
            }
            icon = icon.withLore(notes);
            int stackLimit = icon.maxStackSize();
            menu.buttonClick(i - first, icon, click -> {
                if (draft.submitting || !player.getInventory().getCursorItem().isAir()) return;
                long requested = draft.quantityMode.resolve(click, selected, stackLimit);
                if (requested <= 0) return;
                set(draft, row.id(), selected - Math.min(selected, requested));
                GuiSound.SELECT.play(player);
                showItems(player, draft, current, true);
            });
        }
        var previous = pageButton("previous", current > 0, message(player, "trash_previous"),
                message(player, "sell_stage_page", Component.text(current), Component.text(pages)),
                message(player, "sell_stage_page_disabled"), message(player, "sell_stage_page_unavailable"));
        if (current > 0) menu.button(45, previous,
                () -> { GuiSound.PAGE.play(player); showItems(player, draft, current - 1, true); });
        else menu.button(45, previous, () -> GuiSound.DENY.play(player));
        var next = pageButton("next", current + 1 < pages, message(player, "trash_next"),
                message(player, "sell_stage_page", Component.text(current + 2), Component.text(pages)),
                message(player, "sell_stage_page_disabled"), message(player, "sell_stage_page_unavailable"));
        if (current + 1 < pages) menu.button(53, next,
                () -> { GuiSound.PAGE.play(player); showItems(player, draft, current + 1, true); });
        else menu.button(53, next, () -> GuiSound.DENY.play(player));
        Component value;
        try {
            value = message(player, "sell_stage_total", Component.text(SellSettlement.total(
                    draft.inventory, draft.definitions, draft.selected).gold()));
        } catch (IOException invalid) {
            if (!(invalid instanceof SellSettlement.Rejected) && !(invalid instanceof InventoryStore.InvalidMove)) {
                ServerExceptions.report("SellCommands#showItems", invalid);
            }
            value = message(player, "inventory_retry");
        }
        menu.setItemStack(46, InventoryMenusPaperArt.icon("guide", control(Material.KNOWLEDGE_BOOK,
                message(player, "sell_stage_guide"),
                message(player, "sell_stage_pick_one"), message(player, "sell_stage_pick_stack"),
                message(player, "sell_stage_pick_all"), message(player, "sell_stage_pick_half"), value,
                message(player, "sell_stage_guide_confirm"))).with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item"));
        menu.button(47, draft.quantityMode.button(api.messages(), settlement.language(player), true), () -> {
            if (draft.submitting) return;
            draft.quantityMode = draft.quantityMode.next();
            GuiSound.TOGGLE.play(player);
            showItems(player, draft, current, true);
        });
        ItemStack proceed = chosen.isEmpty()
                ? InventoryMenusPaperArt.icon("close", control(Material.BARRIER,
                        message(player, "sell_stage_close"), message(player, "sell_stage_close_help")))
                : InventoryMenusPaperArt.icon("confirm", control(Material.LIME_CONCRETE,
                        message(player, "sell_stage_preview"), value, message(player, "sell_stage_preview_help")));
        menu.button(49, proceed,
                () -> {
                    if (draft.submitting) return;
                    if (chosen.isEmpty()) { GuiSound.CLOSE.play(player); player.closeInventory(); }
                    else showConfirmation(player, draft, current);
                });
        var logical = menu;
        if (refresh && BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu currentMenu
                && currentMenu.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, currentMenu);
            logical = currentMenu;
        } else BedrockInventoryBridge.open(player, menu);
        projectSelection(player, draft, logical);
    }

    private void projectSelection(Player player, Draft draft, ActionMenu onScreen) {
        PlayerInventoryOverlay.projectBag(player, onScreen, () -> buildProjectedSelection(player, draft));
    }

    private List<ItemStack> buildProjectedSelection(Player player, Draft draft) {
        var items = new java.util.ArrayList<ItemStack>(36);
        var projected = new java.util.HashMap<Integer, UUID>();
        var projectedSlots = new java.util.HashMap<Integer, Entry>();
        var bag = draft.inventory.container("BAG");
        if (bag != null) compactSelection(bag.rows(), draft.selected)
                .forEach(row -> projectedSlots.put(row.slot(), row));
        for (int slot = 0; slot < 36; slot++) {
            var stack = player.getInventory().getItemStack(slot);
            Integer index = bagSlot.apply(player, slot);
            if (index != null) {
                var row = projectedSlots.get(index);
                if (row != null) {
                    var original = source.apply(player, slot);
                    if (original == null || !original.id().equals(row.id()))
                        stack = item(player, draft, row, row.quantity());
                    else stack = unselectedStack(stack, original.quantity(), draft.selected.getOrDefault(row.id(), 0L));
                    projected.put(slot, row.id());
                } else stack = ItemStack.AIR;
            } else {
                var row = source.apply(player, slot);
                if (row != null && row.equals(draft.inventory.row(row.id())))
                    stack = unselectedStack(stack, row.quantity(), draft.selected.getOrDefault(row.id(), 0L));
            }
            items.add(stack);
        }
        draft.projectedBag = Map.copyOf(projected);
        return items;
    }

    /** バッグの確定時と同じ前詰めを、所持品を書き換えずに適用する。 */
    public static List<Entry> compactSelection(List<Entry> rows, Map<UUID, Long> selected) {
        var remaining = new java.util.ArrayList<Entry>(rows.size());
        boolean emptiedSlot = false;
        for (var entry : rows) {
            long quantity = entry.quantity() - Math.clamp(selected.getOrDefault(entry.id(), 0L), 0, entry.quantity());
            if (quantity == 0) emptiedSlot = true;
            else remaining.add(quantity == entry.quantity() ? entry : entry.at(
                    new InventoryStore.Slot("BAG", entry.slot()),
                    quantity, entry.id()));
        }
        return emptiedSlot ? InventoryStore.compactBag(remaining)
                : List.copyOf(remaining);
    }

    public static ItemStack unselectedStack(ItemStack stack, long total, long selected) {
        if (stack.isAir() || selected <= 0) return stack;
        long remaining = Math.max(0L, total - Math.min(total, selected));
        return remaining == 0 ? ItemStack.AIR : stack.withAmount((int) Math.min(remaining, stack.maxStackSize()));
    }

    private void select(Player player, Draft draft, int page, int slot, Click click) {
        if (draft.submitting || !player.getInventory().getCursorItem().isAir()) return;
        var session = sessions.get(player);
        if (session == null || session.joining || session.transferring || session.reloading
                || session.character == null || !session.character.gameplay()) return;
        var projected = draft.projectedBag.get(slot);
        if (projected == null && bagSlot.apply(player, slot) != null) return;
        var view = session.inventory.view();
        var nativeEntry = projected == null ? source.apply(player, slot) : view == null ? null : view.row(projected);
        if (nativeEntry == null) return;
        var row = draft.inventory.row(nativeEntry.id());
        if (row == null || !row.equals(nativeEntry)) {
            tell(player, "inventory_retry");
            return;
        }
        String refusal = SellSettlement.refusal(draft.inventory, row, draft.definitions.item(row.itemId()));
        if (refusal != null) { GuiSound.DENY.play(player); tell(player, refusal); return; }

        boolean sameItems = (click instanceof Click.RightShift
                || click instanceof Click.Left && draft.quantityMode == GuiQuantityMode.ALL)
                && row.instanceId() == null;
        if (sameItems) {
            for (var match : draft.inventory.entries()) {
                if (match.instanceId() == null && Objects.equals(row.itemId(), match.itemId())
                        && SellSettlement.refusal(draft.inventory, match, draft.definitions.item(match.itemId())) == null)
                    set(draft, match.id(), match.quantity());
            }
        } else {
            long current = draft.selected.getOrDefault(row.id(), 0L);
            long remaining = row.quantity() - current;
            int limit = projected == null ? player.getInventory().getItemStack(slot).maxStackSize()
                    : item(player, draft, row, row.quantity()).maxStackSize();
            long amount = draft.quantityMode.resolve(click, remaining, limit);
            if (amount <= 0 || remaining <= 0) return;
            set(draft, row.id(), current + Math.min(amount, remaining));
        }
        GuiSound.SELECT.play(player);
        showItems(player, draft, page, true);
    }

    public static long units(Click click, long halfBasis, int stackLimit) {
        return switch (ActionMenu.normalizeClick(click)) {
            case Click.Left ignored -> 1;
            case Click.Right ignored -> halfBasis / 2 + halfBasis % 2;
            case Click.LeftShift ignored -> stackLimit;
            default -> 0;
        };
    }

    private void showConfirmation(Player player, Draft draft, int previousPage) {
        try {
            var total = SellSettlement.total(draft.inventory, draft.definitions, draft.selected);
            var summary = message(player, "sell_summary", Component.text(total.quantity()), Component.text(total.gold()));
            var lines = new java.util.ArrayList<Component>();
            lines.add(summary);
            lines.add(Component.empty());
            lines.add(message(player, "sell_confirm_items_header"));
            var preview = SellSettlement.previewLines(draft.inventory, draft.definitions, draft.selected);
            for (var line : preview.subList(0, Math.min(preview.size(), 18))) {
                var row = line.representative();
                var shown = item(player, draft, row, line.quantity());
                lines.add(message(player, "sell_stage_line", shown.get(DataComponents.CUSTOM_NAME, Component.text(row.itemId())),
                        Component.text(line.quantity()), Component.text(line.gold())));
            }
            if (preview.size() > 18)
                lines.add(message(player, "sell_stage_more", Component.text(preview.size() - 18)));
            lines.add(Component.empty());
            lines.add(message(player, "sell_confirm_caution"));
            var menu = confirmationLayout(ChestGuiTitle.plain(message(player, "sell_confirm_title")));
            menu.setItemStack(4, InventoryMenusPaperArt.navigation("currency",
                    control(Material.PLAYER_HEAD, message(player, "sell_preview"), lines.toArray(Component[]::new)))
                    .with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item"));
            menu.button(22, confirmationBack(message(player, "sell_stage_back"), message(player, "gui_back_help")),
                    () -> { if (!draft.submitting) { GuiSound.CANCEL.play(player); showItems(player, draft, previousPage, false); } });
            menu.button(26, InventoryMenusPaperArt.icon("confirm",
                            control(Material.LIME_CONCRETE, message(player, "sell_confirm"),
                                    message(player, "sell_confirm_help"), summary, message(player, "sell_confirm_caution"))),
                    () -> finish(player, draft, menu, total));
            if (BedrockInventoryBridge.open(player, menu) != null) {
                projectSelection(player, draft, menu);
                GuiSound.CONFIRM.play(player);
            }
        } catch (IOException invalid) {
            if (!(invalid instanceof SellSettlement.Rejected) && !(invalid instanceof InventoryStore.InvalidMove)) {
                ServerExceptions.report("SellCommands#showConfirmation", invalid);
            }
            GuiSound.DENY.play(player);
            tell(player, "inventory_retry");
        }
    }

    public static ActionMenu stageLayout(Component title) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        menu.setTag(SELL, true);
        var panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        return menu;
    }

    public static ActionMenu confirmationLayout(Component title) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, title);
        menu.setTag(SELL, true);
        var panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        return menu;
    }

    private static ItemStack blankPanel() {
        return InventoryMenusPaperArt.icon("panel", control(Material.GRAY_STAINED_GLASS_PANE, Component.text(" ")));
    }

    public static ItemStack confirmationBack(Component label, Component lore) {
        return InventoryMenusPaperArt.navigation("back", control(Material.EMERALD, label, lore));
    }

    public static ItemStack pageButton(String role, boolean enabled, Component label, Component lore,
                                Component disabledLabel, Component disabledLore) {
        return InventoryMenusPaperArt.navigation(enabled ? role : "disabled", control(Material.PLAYER_HEAD,
                enabled ? label : disabledLabel, enabled ? lore : disabledLore));
    }

    private static void set(Draft draft, UUID id, long quantity) {
        if (quantity == 0) draft.selected.remove(id);
        else draft.selected.put(id, quantity);
    }

    private void finish(Player player, Draft draft, ActionMenu menu, SellSettlement.Total total) {
        if (draft.submitting || !player.getInventory().getCursorItem().isAir()) return;
        draft.submitting = true;
        var selected = Map.copyOf(draft.selected);
        settlement.local(player, draft.inventory,
                (view, operation) -> SellSettlement.sell(view, draft.definitions, selected, operation), () -> {
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu) player.closeInventory();
                    tell(player, "P_5604", Component.text(total.quantity()), Component.text(total.gold()));
                    GuiSound.PURCHASE.play(player);
                }, failure -> {
                    draft.submitting = false;
                    GuiSound.DENY.play(player);
                    if (failure instanceof SellSettlement.Rejected denial) tell(player, denial.key());
                    else tell(player, "inventory_retry");
                });
    }

    private ItemStack item(Player player, Draft draft, Entry row, long quantity) {
        var master = draft.definitions.item(row.itemId());
        var session = sessions.get(player);
        var nameField = master == null ? null : master.get("name");
        String name = nameField == null || nameField.isJsonNull() ? row.itemId() : nameField.getAsString();
        return ItemAppearance.displayStack(master, row.itemId(), name, Math.max(1L, quantity),
                row.instanceId() != null, session != null && session.guiPackReady,
                BedrockInventoryBridge.isBedrock(player), draft.inventory.equipmentInstance(row.instanceId()),
                draft.definitions::item, draft.definitions::characterClass);
    }

    private Component message(Player player, String key, Component... args) {
        return api.messages().component(settlement.language(player), key, args);
    }

    private void tell(Player player, String key, Component... args) {
        api.messages().sendSystem(player, settlement.language(player), key, args);
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(label).withLore(List.of(lore)));
    }

}
