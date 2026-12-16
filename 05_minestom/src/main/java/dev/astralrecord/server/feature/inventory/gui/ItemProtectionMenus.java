package dev.astralrecord.server.feature.inventory.gui;

import dev.astralrecord.server.ServerExceptions;

import com.google.gson.JsonObject;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 所有している装備個体の保護状態を確認・切替する GUI。 */
public final class ItemProtectionMenus {
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    private static final Component DIVIDER = Component.text("◈───────────◈", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false);
    private static final int PAGE_SIZE = 45;

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;

    private record OwnedEquipment(UUID instanceId, String itemId, JsonObject instance, boolean equipped) {
        boolean isProtected() {
            return instance != null && instance.has("isProtected") && !instance.get("isProtected").isJsonNull()
                    && instance.get("isProtected").getAsBoolean();
        }
    }

    public ItemProtectionMenus(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventories) {
        this.api = Objects.requireNonNull(api);
        this.masters = Objects.requireNonNull(masters);
        this.sessions = Objects.requireNonNull(sessions);
        this.inventories = Objects.requireNonNull(inventories);
    }

    public void open(Player player, Runnable back) {
        openPage(player, 0, back, GuiSound.OPEN);
    }

    private void openPage(Player player, int pageIndex, Runnable back, GuiSound cue) {
        var session = sessions.get(player);
        if (session == null || session.transferring || session.reloading || session.joining || session.character == null) {
            GuiSound.DENY.play(player);
            if (session != null) api.messages().sendSystem(player, session.language, "inventory_loading");
            return;
        }
        var view = session.inventory.view();
        var defs = masters.snapshot();
        if (view == null || defs == null) {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, session.language, "inventory_retry");
            return;
        }
        String lang = session.language;
        List<OwnedEquipment> items = collectOwnedEquipment(view);
        int totalPages = Math.max(1, Math.ceilDiv(items.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "item_protection_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, items.size());
        for (int i = start; i < end; i++) {
            OwnedEquipment entry = items.get(i);
            ItemStack preview = renderEquipment(player, defs, entry, session.guiPackReady, true, lang);
            menu.button(i - start, preview, () -> {
                GuiSound.SELECT.play(player);
                openConfirm(player, entry.instanceId(), !entry.isProtected(), page, back);
            });
        }

        // 下段ナビゲーション
        ItemStack prev = InventoryMenusPaperArt.navigation(page > 0 ? "previous" : "disabled",
                control(Material.PLAYER_HEAD, msg(lang, page > 0 ? "trash_previous" : "sell_stage_page_disabled"),
                        msg(lang, page > 0 ? "sell_stage_page" : "sell_stage_page_unavailable",
                                Component.text(page), Component.text(totalPages))));
        menu.button(45, prev, page > 0
                ? () -> openPage(player, page - 1, back, GuiSound.PAGE)
                : () -> GuiSound.DENY.play(player));

        ItemStack next = InventoryMenusPaperArt.navigation(page + 1 < totalPages ? "next" : "disabled",
                control(Material.PLAYER_HEAD, msg(lang, page + 1 < totalPages ? "trash_next" : "sell_stage_page_disabled"),
                        msg(lang, page + 1 < totalPages ? "sell_stage_page" : "sell_stage_page_unavailable",
                                Component.text(page + 2), Component.text(totalPages))));
        menu.button(53, next, page + 1 < totalPages
                ? () -> openPage(player, page + 1, back, GuiSound.PAGE)
                : () -> GuiSound.DENY.play(player));

        if (back != null) {
            menu.button(48, InventoryMenusPaperArt.navigation("back",
                    control(Material.PLAYER_HEAD, msg(lang, "back_main").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                            msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
                GuiSound.SELECT.play(player);
                back.run();
            });
        }
        menu.button(49, InventoryMenusPaperArt.icon("close",
                control(Material.BARRIER, msg(lang, "close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        msg(lang, "close_hint").color(NamedTextColor.GRAY))), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });

        List<Component> guideLore = new ArrayList<>();
        guideLore.add(DIVIDER);
        guideLore.add(msg(lang, items.isEmpty() ? "item_protection_empty" : "item_protection_guide_help")
                .color(NamedTextColor.GRAY));
        guideLore.add(msg(lang, "item_protection_guide_effect").color(NamedTextColor.GOLD));
        menu.setItemStack(50, InventoryMenusPaperArt.icon("guide",
                control(Material.KNOWLEDGE_BOOK,
                        msg(lang, "item_protection_page_info", Component.text(items.size()),
                                Component.text(page + 1), Component.text(totalPages))
                                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        guideLore.toArray(Component[]::new)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));

        if (BedrockInventoryBridge.open(player, menu) != null && cue != null) cue.play(player);
    }

    private void openConfirm(Player player, UUID instanceId, boolean enableProtection, int returnPage, Runnable back) {
        var session = sessions.get(player);
        if (session == null || session.transferring || session.reloading || session.character == null) return;
        var view = session.inventory.view();
        var defs = masters.snapshot();
        if (view == null || defs == null) {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, session.language, "inventory_retry");
            return;
        }
        OwnedEquipment target = findOwned(view, instanceId);
        if (target == null) {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, session.language, "inventory_retry");
            openPage(player, returnPage, back, null);
            return;
        }
        String lang = session.language;
        Component title = ChestGuiTitle.plain(msg(lang, enableProtection
                ? "item_protection_confirm_enable_title" : "item_protection_confirm_disable_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_3_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

        menu.setItemStack(4, InventoryMenusPaperArt.icon("item_protection",
                control(Material.SHIELD,
                        msg(lang, enableProtection ? "item_protection_enable_label" : "item_protection_disable_label")
                                .color(enableProtection ? NamedTextColor.GOLD : NamedTextColor.YELLOW)
                                .decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, enableProtection ? "item_protection_enable_desc" : "item_protection_disable_desc")
                                .color(NamedTextColor.GRAY)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));

        menu.setItemStack(13, renderEquipment(player, defs, target, session.guiPackReady, false, lang));

        menu.button(11, InventoryMenusPaperArt.icon("cancel",
                control(Material.RED_CONCRETE, msg(lang, "cancel").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        DIVIDER, msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            openPage(player, returnPage, back, GuiSound.CANCEL);
        });

        menu.button(15, InventoryMenusPaperArt.icon("confirm",
                control(Material.LIME_CONCRETE,
                        msg(lang, enableProtection ? "item_protection_enable_action" : "item_protection_disable_action")
                                .color(NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, enableProtection ? "item_protection_enable_desc" : "item_protection_disable_desc")
                                .color(NamedTextColor.GRAY))), () -> {
            applyProtection(player, instanceId, enableProtection, returnPage, back);
        });

        BedrockInventoryBridge.open(player, menu);
    }

    private void applyProtection(Player player, UUID instanceId, boolean enableProtection, int returnPage, Runnable back) {
        var session = sessions.get(player);
        if (session == null || session.transferring || session.reloading || session.character == null) return;
        String lang = session.language;
        try {
            var current = session.inventory.view();
            if (current == null) throw new IOException("所持品を読み込めていません");
            var updated = inventories.mutateLocal(player, current,
                    view -> InventoryStore.setEquipmentProtected(view, instanceId, enableProtection));
            if (updated != current) {
                inventories.requestSave(player);
                (enableProtection ? GuiSound.PROTECT_LOCK : GuiSound.PROTECT_UNLOCK).play(player);
                api.messages().sendSystem(player, lang,
                        enableProtection ? "item_protection_enabled" : "item_protection_disabled");
            } else {
                GuiSound.SELECT.play(player);
            }
            openPage(player, returnPage, back, null);
        } catch (IOException failed) {
            ServerExceptions.report("ItemProtectionMenus#applyProtection", failed);
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, lang, "inventory_retry");
            openPage(player, returnPage, back, null);
        }
    }

    private static List<OwnedEquipment> collectOwnedEquipment(InventoryStore.View view) {
        Map<UUID, OwnedEquipment> ordered = new LinkedHashMap<>();
        // 装備中を先頭に配置
        for (var equipped : view.equipped()) {
            UUID id = equipped.instanceId();
            var instance = view.equipmentInstance(id);
            if (instance != null && instance.has("itemId") && !instance.get("itemId").isJsonNull()
                    && instance.get("itemId").isJsonPrimitive()) {
                ordered.putIfAbsent(id, new OwnedEquipment(id, instance.get("itemId").getAsString(), instance, true));
            }
        }
        for (String containerName : List.of("HOTBAR", "BAG")) {
            var container = view.container(containerName);
            if (container == null || !container.enabled()) continue;
            for (var row : container.rows()) {
                if (row.instanceId() == null || !"EQUIPMENT".equals(row.instanceType())) continue;
                var instance = view.equipmentInstance(row.instanceId());
                if (instance != null) {
                    ordered.putIfAbsent(row.instanceId(),
                            new OwnedEquipment(row.instanceId(), row.itemId(), instance, false));
                }
            }
        }
        return List.copyOf(ordered.values());
    }

    private static OwnedEquipment findOwned(InventoryStore.View view, UUID instanceId) {
        for (OwnedEquipment entry : collectOwnedEquipment(view)) {
            if (entry.instanceId().equals(instanceId)) return entry;
        }
        return null;
    }

    private ItemStack renderEquipment(Player player, MasterData.Snapshot defs, OwnedEquipment entry,
                                      boolean javaPack, boolean includeActionHint, String lang) {
        var master = defs.item(entry.itemId());
        var nameField = master == null ? null : master.get("name");
        String name = nameField == null || nameField.isJsonNull() ? entry.itemId() : nameField.getAsString();
        ItemStack stack = ItemAppearance.displayStack(master, entry.itemId(), name, 1L, true, javaPack,
                BedrockInventoryBridge.isBedrock(player), entry.instance(), defs::item, defs::characterClass);
        if (!includeActionHint) return stack;
        List<Component> lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.add(DIVIDER);
        if (entry.equipped()) {
            lore.add(msg(lang, "item_protection_equipped_badge").color(NamedTextColor.AQUA));
        }
        lore.add(msg(lang, entry.isProtected() ? "item_protection_click_disable" : "item_protection_click_enable")
                .color(entry.isProtected() ? NamedTextColor.YELLOW : NamedTextColor.GREEN));
        return stack.withLore(lore);
    }

    private Component msg(String lang, String key, Component... args) {
        return api.messages().component(lang, key, args);
    }

    private static ItemStack blankPanel() {
        return InventoryMenusPaperArt.icon("panel", control(Material.GRAY_STAINED_GLASS_PANE, Component.space()));
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(label).withLore(List.of(lore)));
    }
}
