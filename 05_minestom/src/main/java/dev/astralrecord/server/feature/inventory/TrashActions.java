package dev.astralrecord.server.feature.inventory;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Slot;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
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
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;

/** 仮置きの表示と、確定時にだけ行う所持品の破棄を管理する。 */
public final class TrashActions {
    private static final int PAGE_SIZE = 45;
    private static final int PREVIOUS = 45, GUIDE = 46, MODE = 47, BACK = 49, NEXT = 52, CONFIRM = 53;
    private static final int QUESTION = 4, DISPOSE = 12, CANCEL = 14;
    private static final Tag<Page> PAGE = Tag.Transient("astralrecord.trash_page");
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;

    public TrashActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
    }

    private static final class Draft {
        public final Player player;
        public final Session session;
        public final View base;
        public final MasterData.Snapshot masters;
        public final Runnable back;
        public final ItemStack[] hotbar = new ItemStack[9];
        public final Map<UUID, Long> staged = new LinkedHashMap<>();
        public final Map<UUID, ItemStack> icons = new HashMap<>();
        public View preview;
        public ActionMenu page;
        public int index;
        public GuiQuantityMode quantityMode = GuiQuantityMode.ONE;
        public boolean iconsPackReady;
        public boolean closed;

        public Draft(Player player, Session session, View base, MasterData.Snapshot masters, Runnable back) {
            this.player = player;
            this.session = session;
            this.base = base;
            this.masters = masters;
            this.back = back;
            this.preview = base;
            for (int i = 0; i < hotbar.length; i++) hotbar[i] = player.getInventory().getItemStack(i);
        }
    }

    private record Page(Draft draft, boolean confirm) {}

    public void open(Player player) {
        open(player, null);
    }

    public void open(Player player, Runnable back) {
        Session session = sessions.get(player);
        if (!canUse(player, session) || page(player) != null) return;
        var pageRequest = BedrockInventoryBridge.watchPageRequest(player);
        inventory.readLocal(player, view -> {
            if (!canUse(player, session) || !pageRequest.getAsBoolean()
                    || session.inventory.view() != view) return;
            var draft = new Draft(player, session, view, inventory.definitions(session), back);
            showList(draft, 0);
            if (!draft.closed) GuiSound.OPEN.play(player);
        }, error -> {
            if (canUse(player, session) && pageRequest.getAsBoolean()) message(player, session, "inventory_retry");
        });
    }

    public boolean isOpen(Player player) {
        return page(player) != null;
    }

    public boolean click(InventoryPreClickEvent event) {
        Player player = event.getPlayer();
        Page current = page(player);
        if (current == null) return false;
        var draft = current.draft();
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || draft.closed || draft.player != player) return true;
        if (!canUse(player, draft.session) || draft.session.inventory.view() != draft.base) {
            finish(draft);
            player.closeInventory();
            return true;
        }
        Click click = event.getClick();
        int slot = event.getSlot();
        if (slot < 0 || amount(click, 1, 1) == 0 || !player.getInventory().getCursorItem().isAir()) return true;
        if (event.getInventory() == player.getInventory()) {
            if (!current.confirm() && slot < 36) stage(draft, inventory.menus.storageSource(player, slot), click);
        } else if (event.getInventory() == player.getOpenInventory()) {
            if (current.confirm()) {
                if (slot == DISPOSE) commit(draft);
                else if (slot == CANCEL) cancel(draft);
            } else if (slot < PAGE_SIZE) {
                unstage(draft, slot, click);
            } else if (slot == PREVIOUS) {
                if (draft.index > 0) {
                    GuiSound.PAGE.play(player);
                    showList(draft, draft.index - 1);
                } else {
                    GuiSound.DENY.play(player);
                }
            } else if (slot == NEXT) {
                if (draft.index + 1 < pages(draft)) {
                    GuiSound.PAGE.play(player);
                    showList(draft, draft.index + 1);
                } else {
                    GuiSound.DENY.play(player);
                }
            } else if (slot == MODE) {
                draft.quantityMode = draft.quantityMode.next();
                GuiSound.TOGGLE.play(player);
                renderList(draft, draft.page);
            } else if (slot == CONFIRM) {
                if (draft.staged.isEmpty()) {
                    GuiSound.CLOSE.play(player);
                    player.closeInventory();
                } else {
                    GuiSound.CONFIRM.play(player);
                    showConfirm(draft);
                }
            } else if (slot == BACK) {
                if (draft.back != null) {
                    GuiSound.SELECT.play(player);
                    finish(draft);
                    // 別画面を直接開いてカーソル位置を維持し、開けなかった場合だけ閉じる。
                    draft.back.run();
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) == draft.page) {
                        player.closeInventory();
                    }
                } else {
                    GuiSound.CLOSE.play(player);
                    finish(draft);
                    player.closeInventory();
                }
            }
        }
        return true;
    }

    public void close(InventoryCloseEvent event) {
        if (!(event.getInventory() instanceof ActionMenu display)) return;
        ActionMenu logical = BedrockInventoryBridge.logical(display);
        Page page = logical.getTag(PAGE);
        if (page != null && page.draft().player == event.getPlayer()) {
            if (event.isFromClient() && page.draft().page == logical && !page.draft().closed) {
                GuiSound.CLOSE.play(event.getPlayer());
            }
            closePage(page.draft(), logical);
        }
    }

    private void closePage(Draft draft, ActionMenu page) {
        if (draft.page == page) finish(draft);
    }

    private void stage(Draft draft, Entry entry, Click click) {
        if (entry == null) return;
        long staged = draft.staged.getOrDefault(entry.id(), 0L);
        long remaining = entry.quantity() - staged;
        if (remaining <= 0) return;
        long add = draft.quantityMode.resolve(click, remaining, stackLimit(draft, entry));
        if (add <= 0) return;
        update(draft, entry.id(), staged + Math.min(remaining, add));
    }

    private void unstage(Draft draft, int slot, Click click) {
        int index = draft.index * PAGE_SIZE + slot;
        if (index >= draft.staged.size()) return;
        var selection = new ArrayList<>(draft.staged.entrySet()).get(index);
        var entry = draft.base.row(selection.getKey());
        long quantity = selection.getValue();
        update(draft, entry.id(), quantity - draft.quantityMode.resolve(click, quantity, stackLimit(draft, entry)));
    }

    private void update(Draft draft, UUID id, long count) {
        var staged = new LinkedHashMap<>(draft.staged);
        if (count == 0) staged.remove(id);
        else staged.put(id, count);
        try {
            // 下段は即時に詰める。仮置きの内容は所持品メモリにも保存バッチにも含めない。
            var next = InventoryStore.discard(draft.base, staged);
            draft.staged.clear();
            draft.staged.putAll(staged);
            draft.icons.remove(id);
            projectPreview(draft, next);
            int normalized = Math.min(draft.index, pages(draft) - 1);
            if (normalized != draft.index || !BedrockInventoryBridge.isBedrock(draft.player)
                    && !draft.page.getTitle().equals(listTitle(draft, normalized))) {
                showList(draft, normalized);
            } else {
                renderList(draft, draft.page);
            }
            GuiSound.SELECT.play(draft.player);
        } catch (InventoryStore.InvalidMove denied) {
            notifyDenial(draft, denied);
        } catch (IOException unavailable) {
            ServerExceptions.report("TrashActions#update", unavailable);
            message(draft.player, draft.session, "inventory_retry");
        }
    }

    private void cancel(Draft draft) {
        GuiSound.CANCEL.play(draft.player);
        int returned = draft.staged.size();
        draft.staged.clear();
        draft.icons.clear();
        projectPreview(draft, draft.base);
        if (returned > 0) message(draft.player, draft.session, "P_5602", Component.text(returned));
        showList(draft, 0);
    }

    private void commit(Draft draft) {
        int count = draft.staged.size();
        try {
            inventory.mutateLocal(draft.player, draft.base, current -> InventoryStore.discard(current, draft.staged));
        } catch (InventoryStore.InvalidMove denied) {
            notifyDenial(draft, denied);
            return;
        } catch (IOException unavailable) {
            ServerExceptions.report("TrashActions#commit", unavailable);
            finish(draft);
            draft.player.closeInventory();
            message(draft.player, draft.session, "inventory_retry");
            return;
        }
        draft.closed = true;
        draft.player.closeInventory();
        inventory.requestSave(draft.player);
        message(draft.player, draft.session, "P_5601", Component.text(count));
        GuiSound.DISCARD.play(draft.player);
    }

    private void notifyDenial(Draft draft, InventoryStore.InvalidMove denied) {
        var reason = denied.denial();
        message(draft.player, draft.session, reason.key(),
                reason.arguments().stream().map(Component::text).toArray(Component[]::new));
        GuiSound.DENY.play(draft.player);
    }

    private void finish(Draft draft) {
        if (draft.closed) return;
        draft.closed = true;
        int count = draft.staged.size();
        if (count == 0 || !draft.player.isOnline() || !sessions.isCurrent(draft.player, draft.session)) return;
        var character = draft.session.character;
        var current = draft.session.inventory.view();
        if (character == null || current == null || !character.accountId().equals(draft.base.accountId())) return;
        if (current == draft.base) {
            projectPreview(draft, current);
        } else {
            character.apply(draft.player, false);
            inventory.menus.projectBag(draft.player,
                    InventoryActions.inventoryData(current, inventory.definitions(draft.session), draft.session, character));
        }
        message(draft.player, draft.session, "P_5602", Component.text(count));
    }

    private void projectPreview(Draft draft, View view) {
        // 装備と最大 HP は確定まで現在のキャラクターの状態を使う。
        var playerInventory = draft.player.getInventory();
        for (int i = 0; i < draft.hotbar.length; i++) {
            Slot slot = new Slot("HOTBAR", i + 1);
            Entry item = view.entryAt(slot);
            if (Objects.equals(draft.preview.entryAt(slot), item)) continue;
            ItemStack original = draft.hotbar[i];
            int amount = item == null ? 0 : (int) Math.min(original.maxStackSize(), item.quantity());
            playerInventory.setItemStack(i, amount == 0 ? ItemStack.AIR : original.withAmount(amount));
        }
        draft.preview = view;
        inventory.menus.projectBag(draft.player,
                InventoryActions.inventoryData(view, draft.masters, draft.session, draft.session.character));
    }

    private void showList(Draft draft, int index) {
        draft.index = index;
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, listTitle(draft, index));
        menu.useTrashPanel();
        renderList(draft, menu);
        show(draft, menu, false);
    }

    private Component listTitle(Draft draft, int index) {
        return text(draft, "trash_title", Component.text(index + 1), Component.text(pages(draft)));
    }

    private void renderList(Draft draft, ActionMenu menu) {
        if (draft.iconsPackReady != draft.session.guiPackReady) {
            draft.icons.clear();
            draft.iconsPackReady = draft.session.guiPackReady;
        }
        ItemStack spacer = GuiChrome.panelPane();
        var items = new ArrayList<>(draft.staged.entrySet());
        int start = draft.index * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE; slot++) {
            int i = start + slot;
            ItemStack item = spacer;
            if (i < items.size()) {
                var staged = items.get(i);
                item = draft.icons.computeIfAbsent(staged.getKey(), ignored -> display(draft, staged));
            }
            setSlot(draft, menu, slot, item);
        }
        for (int slot = PAGE_SIZE; slot < menu.getSize(); slot++) {
            ItemStack item = switch (slot) {
                case PREVIOUS -> navigation(draft, true);
                case NEXT -> navigation(draft, false);
                case GUIDE -> InventoryMenusPaperArt.icon("guide",
                        button(draft, Material.KNOWLEDGE_BOOK, "trash_guide").withLore(List.of(
                                text(draft, "trash_guide_left"), text(draft, "trash_guide_right"),
                                text(draft, "trash_guide_shift"), text(draft, "trash_guide_return"))))
                        .with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item");
                case MODE -> draft.quantityMode.button(api.messages(), draft.session.language, true);
                case BACK -> draft.back != null
                        ? GuiChrome.backItem(text(draft, "trash_back"), text(draft, "gui_back_help"))
                        : GuiChrome.closeItem(text(draft, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                                text(draft, "gui_close_help"));
                case CONFIRM -> InventoryMenusPaperArt.icon("trash", button(draft, Material.LAVA_BUCKET, "trash_preview"));
                default -> spacer;
            };
            setSlot(draft, menu, slot, item);
        }
    }

    private static void setSlot(Draft draft, ActionMenu logical, int slot, ItemStack item) {
        if (logical.getItemStack(slot).equals(item)) return;
        logical.setItemStack(slot, item);
        if (draft.player.getOpenInventory() instanceof ActionMenu display && display != logical
                && BedrockInventoryBridge.logical(display) == logical) display.setItemStack(slot, item);
    }

    private ItemStack navigation(Draft draft, boolean previous) {
        boolean enabled = previous ? draft.index > 0 : draft.index + 1 < pages(draft);
        String role = enabled ? previous ? "previous" : "next" : "disabled";
        var button = button(draft, Material.PLAYER_HEAD, previous ? "trash_previous" : "trash_next");
        return InventoryMenusPaperArt.navigation(role, button);
    }

    private ItemStack display(Draft draft, Map.Entry<UUID, Long> staged) {
        var row = draft.base.row(staged.getKey());
        var master = row.itemId() == null ? null : draft.masters.item(row.itemId());
        String name = master != null && master.get("name") instanceof com.google.gson.JsonPrimitive label
                ? label.getAsString() : row.itemId();
        var stack = StellaItemData.decorateItemStack(
                ItemAppearance.displayStack(master, row.itemId(), name, staged.getValue(),
                        row.instanceId() != null, draft.session.guiPackReady, BedrockInventoryBridge.isBedrock(draft.player),
                        draft.base.equipmentInstance(row.instanceId()), draft.masters::item, draft.masters::characterClass),
                row);
        var lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.add(text(draft, "trash_amount", Component.text(staged.getValue())));
        return stack.withLore(lore);
    }

    private void showConfirm(Draft draft) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, text(draft, "trash_confirm_title"));
        GuiChrome.fillPanel(menu);
        menu.setItemStack(QUESTION, InventoryMenusPaperArt.icon("trash",
                button(draft, Material.LAVA_BUCKET, "trash_confirm_title").withLore(List.of(
                        text(draft, "trash_confirm_count", Component.text(draft.staged.size())),
                        text(draft, "trash_confirm_caution"),
                        text(draft, "trash_confirm_help"))))
                .with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item"));
        menu.setItemStack(DISPOSE, GuiChrome.confirmItem(text(draft, "trash_dispose"), List.of()));
        menu.setItemStack(CANCEL, GuiChrome.cancelItem(text(draft, "trash_back"), List.of()));
        show(draft, menu, true);
    }

    private void show(Draft draft, ActionMenu menu, boolean confirm) {
        draft.page = menu;
        menu.setTag(PAGE, new Page(draft, confirm));
        BedrockInventoryBridge.onReplace(menu, () -> closePage(draft, menu));
        if (BedrockInventoryBridge.open(draft.player, menu) == null) finish(draft);
    }

    private static Page page(Player player) {
        var logical = BedrockInventoryBridge.page(player.getOpenInventory());
        return logical instanceof ActionMenu menu ? menu.getTag(PAGE) : null;
    }

    private boolean canUse(Player player, Session session) {
        return session != null && player.isOnline() && sessions.isCurrent(player, session)
                && session.character != null && session.character.gameplay()
                && !session.joining && !session.reloading && !session.transferring
                && !session.inventory.blocked()
                && api.hasCharacterRuntime(player.getUuid(), session.character.accountId(), session.leaseId);
    }

    private static int pages(Draft draft) {
        return Math.max(1, Math.ceilDiv(draft.staged.size(), PAGE_SIZE));
    }

    public static long amount(Click click, long available, int limit) {
        if (available <= 0) return 0;
        return switch (ActionMenu.normalizeClick(click)) {
            case Click.Left ignored -> 1;
            case Click.Right ignored -> 1 + (available - 1) / 2;
            case Click.LeftShift ignored -> Math.min(available, Math.max(1, limit));
            case Click.RightShift ignored -> available;
            default -> 0;
        };
    }

    private static int stackLimit(Draft draft, Entry entry) {
        var master = entry.itemId() == null ? null : draft.masters.item(entry.itemId());
        return ItemAppearance.from(master).stack(1, entry.instanceId() != null).maxStackSize();
    }

    private ItemStack button(Draft draft, Material type, String key) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(type).withCustomName(text(draft, key)));
    }

    private Component text(Draft draft, String key, Component... args) {
        return api.messages().component(draft.session.language, key, args).decoration(TextDecoration.ITALIC, false);
    }

    private void message(Player player, Session session, String key, Component... args) {
        api.messages().sendSystem(player, session.language, key, args);
    }
}
