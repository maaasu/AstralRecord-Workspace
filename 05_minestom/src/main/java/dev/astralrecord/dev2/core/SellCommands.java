package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.sell.SellSettlement;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 売却を確定するまで、操作画面には売却対象の数量だけを保持する。 */
final class SellCommands {
    private static final int ITEMS_PER_PAGE = 45;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final EconomySettlement settlement;

    private static final class Draft {
        final View inventory;
        final MasterData.Snapshot definitions;
        final Map<UUID, Long> selected = new LinkedHashMap<>();
        boolean submitting;

        Draft(View inventory, MasterData.Snapshot definitions) {
            this.inventory = inventory;
            this.definitions = definitions;
        }
    }

    SellCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement) {
        this.api = api;
        this.sessions = sessions;
        this.settlement = settlement;
    }

    void register() {
        GameCommands.registerPlayerCommand("sell", this::openFromCommand);
    }

    private void openFromCommand(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || session.joining || session.transferring || session.reloading || !character.gameplay()) {
            tell(player, "inventory_loading");
            return;
        }
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        boolean queued = sessions.submit(session, () -> {
            String denied = permission(player.getUuid());
            sessions.onTick(player, session, () -> {
                if (session.character == null || !character.accountId().equals(session.character.accountId())
                        || BedrockInventoryBridge.page(player.getOpenInventory()) != previous) return;
                if (denied == null) open(player);
                else tell(player, denied);
            });
        });
        if (!queued) tell(player, "request_pending");
    }

    private String permission(UUID player) {
        try {
            return api.hasAdministratorPermission(player) ? null : "sell_permission_denied";
        } catch (IOException | RuntimeException unavailable) {
            return "storage_command_permission_unavailable";
        }
    }

    /** アイテム買取 NPC と管理者コマンドで共通の売却画面を開く。 */
    void open(Player player) {
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        settlement.read(player, view -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) == previous) {
                showItems(player, new Draft(view, settlement.definitions(player)), 0, false);
            }
        }, error -> tell(player, "inventory_retry"));
    }

    private void showItems(Player player, Draft draft, int page, boolean confirmation) {
        var rows = draft.inventory.entries().stream().filter(row -> row.itemId() != null).toList();
        if (confirmation) rows = rows.stream().filter(row -> draft.selected.containsKey(row.id())).toList();
        int pages = Math.max(1, Math.ceilDiv(rows.size(), ITEMS_PER_PAGE));
        int current = Math.clamp(page, 0, pages - 1);
        var title = confirmation ? message(player, "sell_confirm_title")
                : message(player, "sell_title", Component.text(current + 1), Component.text(pages));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        int first = current * ITEMS_PER_PAGE;
        for (int i = first; i < Math.min(first + ITEMS_PER_PAGE, rows.size()); i++) {
            var row = rows.get(i);
            var master = draft.definitions.item(row.itemId());
            long selected = draft.selected.getOrDefault(row.id(), 0L);
            var icon = item(player, draft, row, confirmation ? selected : row.quantity());
            if (selected > 0) icon = addLore(icon, message(player, "sell_selected",
                    Component.text(selected), Component.text(row.quantity())));
            String refusal = SellSettlement.refusal(draft.inventory, row, master);
            if (refusal != null) icon = addLore(icon, message(player, refusal));
            menu.button(i - first, icon, () -> {
                if (draft.submitting) return;
                if (refusal != null) tell(player, refusal);
                else showQuantity(player, draft, row, current);
            });
        }
        if (current > 0) {
            menu.button(45, control(Material.ARROW, message(player, "trash_previous")),
                    () -> showItems(player, draft, current - 1, confirmation));
        }
        if (current + 1 < pages) {
            menu.button(53, control(Material.ARROW, message(player, "trash_next")),
                    () -> showItems(player, draft, current + 1, confirmation));
        }
        if (!draft.selected.isEmpty()) {
            try {
                var total = SellSettlement.total(draft.inventory, draft.definitions, draft.selected);
                var summary = message(player, "sell_summary", Component.text(total.quantity()), Component.text(total.gold()));
                if (confirmation) {
                    menu.button(49, control(Material.GOLD_INGOT, message(player, "sell_confirm"), summary),
                            () -> finish(player, draft, menu, total));
                } else {
                    menu.button(49, control(Material.GOLD_INGOT, message(player, "sell_preview"), summary),
                            () -> showItems(player, draft, 0, true));
                }
            } catch (IOException invalid) {
                menu.setItemStack(49, control(Material.BARRIER, message(player, "inventory_retry")));
            }
        }
        if (confirmation) menu.button(46, control(Material.BARRIER, message(player, "trash_back")),
                () -> showItems(player, draft, 0, false));
        BedrockInventoryBridge.open(player, menu);
    }

    private void showQuantity(Player player, Draft draft, Entry row, int previous) {
        long maximum = row.quantity();
        long selected = draft.selected.getOrDefault(row.id(), 0L);
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, message(player, "sell_selection_title"));
        menu.setItemStack(13, addLore(item(player, draft, row, selected),
                message(player, "sell_selected", Component.text(selected), Component.text(maximum))));
        if (row.instanceId() == null) {
            adjust(player, draft, row, previous, menu, 9, -10, selected);
            adjust(player, draft, row, previous, menu, 10, -1, selected);
            adjust(player, draft, row, previous, menu, 16, 1, selected);
            adjust(player, draft, row, previous, menu, 17, 10, selected);
            menu.button(26, control(Material.CHEST, message(player, "sell_pick_all")), () -> {
                for (var match : draft.inventory.entries()) {
                    if (match.instanceId() == null && row.itemId().equalsIgnoreCase(match.itemId())
                            && SellSettlement.refusal(draft.inventory, match, draft.definitions.item(match.itemId())) == null)
                        set(draft, match.id(), match.quantity());
                }
                showItems(player, draft, previous, false);
            });
        }
        menu.button(18, control(Material.ARROW, message(player, "trash_back")),
                () -> showItems(player, draft, previous, false));
        menu.button(21, control(Material.RED_DYE, message(player, "sell_selected",
                Component.text(0), Component.text(maximum))), () -> {
            set(draft, row.id(), 0);
            showItems(player, draft, previous, false);
        });
        menu.button(23, control(Material.LIME_DYE, message(player, "sell_selected",
                Component.text(maximum), Component.text(maximum))), () -> {
            set(draft, row.id(), maximum);
            showItems(player, draft, previous, false);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void adjust(Player player, Draft draft, Entry row, int previous, ActionMenu menu,
                        int slot, int delta, long selected) {
        long next = delta > 0 ? selected + Math.min(delta, row.quantity() - selected) : Math.max(0, selected + delta);
        if (next == selected) return;
        String label = delta > 0 ? "+" + delta : Integer.toString(delta);
        menu.button(slot, control(delta > 0 ? Material.LIME_DYE : Material.RED_DYE,
                message(player, "shop_adjust", Component.text(label))), () -> {
            set(draft, row.id(), next);
            showQuantity(player, draft, row, previous);
        });
    }

    private static void set(Draft draft, UUID id, long quantity) {
        if (quantity == 0) draft.selected.remove(id);
        else draft.selected.put(id, quantity);
    }

    private void finish(Player player, Draft draft, ActionMenu menu, SellSettlement.Total total) {
        if (draft.submitting) return;
        draft.submitting = true;
        var selected = Map.copyOf(draft.selected);
        settlement.local(player, draft.inventory,
                (view, operation) -> SellSettlement.sell(view, draft.definitions, selected, operation), () -> {
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu) player.closeInventory();
                    tell(player, "P_5604", Component.text(total.quantity()), Component.text(total.gold()));
                    player.playSound(Sound.sound(Key.key("minecraft:entity.villager.trade"),
                            Sound.Source.PLAYER, 0.65f, 0.85f));
                }, failure -> {
                    draft.submitting = false;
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
                draft.definitions::item);
    }

    private Component message(Player player, String key, Component... args) {
        return api.messages().component(settlement.language(player), key, args);
    }

    private void tell(Player player, String key, Component... args) {
        api.messages().sendSystem(player, settlement.language(player), key, args);
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(label).withLore(List.of(lore)));
    }

    private static ItemStack addLore(ItemStack item, Component line) {
        var lore = new java.util.ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(line);
        return item.withLore(lore);
    }
}
