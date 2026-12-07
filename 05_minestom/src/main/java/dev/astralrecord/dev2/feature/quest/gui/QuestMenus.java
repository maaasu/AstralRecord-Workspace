package dev.astralrecord.dev2.feature.quest.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.dev2.feature.quest.service.QuestCatalog;
import dev.astralrecord.dev2.feature.quest.service.QuestService;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class QuestMenus {
    private static final int CONTENT_SLOTS = 28;
    private static final int BACK = 49;
    private static final int PREVIOUS = 45;
    private static final int NEXT = 53;
    private static final int CARD = 22;

    @FunctionalInterface public interface Work { Runnable run(UUID player, UUID account, UUID lease, int limit, String language) throws IOException; }
    @FunctionalInterface public interface Dispatch { void submit(Player player, Work work); }
    private record BoardVisit(String board, String npc, BooleanSupplier near) {}
    private record Visit(BoardVisit board, Runnable back) {}

    private record View(AbstractInventory window, AbstractInventory page) {
        static View capture(Player player) {
            var window = player.getOpenInventory();
            return new View(window, BedrockInventoryBridge.page(window));
        }

        boolean isCurrent(Player player) {
            var current = player.getOpenInventory();
            return current == window && BedrockInventoryBridge.page(current) == page;
        }
    }

    private enum Change { ACCEPT, ABANDON, REPORT }
    private final QuestService quests;
    private final Dispatch dispatch;
    private final MessageCatalog messages;
    private final BiConsumer<Player, QuestService.Page> pageChanged;
    private final Function<Player, QuestService.RewardCommit> rewards;
    private final Predicate<Player> javaGuiPack;

    public QuestMenus(Path root, QuestService quests, Dispatch dispatch) throws IOException {
        this(root, quests, dispatch, (player, page) -> {}, player -> null, player -> false);
    }

    public QuestMenus(Path root, QuestService quests, Dispatch dispatch,
                      BiConsumer<Player, QuestService.Page> pageChanged,
                      Function<Player, QuestService.RewardCommit> rewards,
                      Predicate<Player> javaGuiPack) throws IOException {
        this.quests = quests;
        this.dispatch = dispatch;
        this.pageChanged = pageChanged;
        this.rewards = rewards;
        this.javaGuiPack = javaGuiPack;
        messages = MessageCatalog.load(root, "quest");
    }
    public void openList(Player player) { open(player, new Visit(null, null)); }
    public void openList(Player player, Runnable back) { open(player, new Visit(null, back)); }
    public void openBoard(Player player, String boardId, String npcId, BooleanSupplier stillNear) {
        open(player, new Visit(new BoardVisit(boardId, npcId, stillNear), null));
    }
    private void open(Player p, Visit visit) {
        var old = View.capture(p);
        var request = BedrockInventoryBridge.watchPageRequest(p);
        dispatch.submit(p,(owner,account,lease,limit,lang) -> {
            var page = quests.load(account,limit);
            pageChanged.accept(p, page);
            return () -> {
                if (old.isCurrent(p) && request.getAsBoolean() && near(p, visit.board(), lang))
                    overview(p, page, lang, visit, 1, GuiSound.OPEN);
            };
        });
    }

    private boolean near(Player p, BoardVisit visit, String lang) {
        if (visit == null || visit.near.getAsBoolean()) return true;
        p.sendMessage(component(msg(lang,"away")));
        return false;
    }

    private void overview(Player p, QuestService.Page page, String lang, Visit visit, int index) {
        overview(p, page, lang, visit, index, null);
    }

    private void overview(Player p, QuestService.Page page, String lang, Visit visit, int index, GuiSound cue) {
        var context = visit.board();
        var board = context == null ? null : page.catalog().board(context.board());
        if (context != null && board == null) {
            p.sendMessage(component(msg(lang, "board_missing")));
            return;
        }
        List<QuestCatalog.Entry> entries = board == null ? activeEntries(page) : board.entries();
        int max = entries.stream().mapToInt(QuestCatalog.Entry::page).max().orElse(1);
        int shown = Math.clamp(index, 1, max);
        Component title = board == null
                ? label(lang, "list").color(NamedTextColor.DARK_GREEN).decorate(TextDecoration.BOLD)
                : component(board.name());
        if (max > 1) title = title.append(Component.text(" (" + shown + "/" + max + ")", NamedTextColor.GRAY));
        ActionMenu menu = framed(p, title);
        for (var entry : visibleEntries(entries, shown).entrySet()) {
            int slot = entry.getKey();
            var quest = page.catalog().quest(entry.getValue().quest());
            var state = page.status(quest);
            ItemStack card = card(page, lang, quest, context == null);
            if (context == null) {
                menu.button(slot, card, () -> detail(p, page, lang, visit, shown, quest));
                menu.onDrop(slot, () -> confirm(p, page, lang, visit, shown, quest));
            } else if (state == QuestService.Status.AVAILABLE) {
                menu.button(slot, card, () -> change(p, page, lang, visit, shown, quest, Change.ACCEPT));
            } else if (state == QuestService.Status.READY) {
                menu.button(slot, card, () -> change(p, page, lang, visit, shown, quest, Change.REPORT));
            } else {
                menu.button(slot, card, () -> detail(p, page, lang, visit, shown, quest));
            }
        }
        if (board == null) {
            int firstUnavailable = Math.max(entries.size(), page.limit()) - (shown - 1) * CONTENT_SLOTS;
            ItemStack limit = item(Material.BOOK, label(lang, "limit_guide").color(NamedTextColor.YELLOW)
                    .decorate(TextDecoration.BOLD)).withLore(List.of(
                            label(lang, "limit_current", "limit", page.limit()).color(NamedTextColor.GRAY),
                            label(lang, "limit_help").color(NamedTextColor.GRAY)));
            for (int slot = Math.max(0, firstUnavailable); slot < CONTENT_SLOTS; slot++) {
                menu.setItemStack(contentSlot(slot), ActionMenu.control(limit));
            }
        }
        if (board != null || max > 1) {
            pageButton(menu, PREVIOUS, lang, "previous", shown > 1, () -> overview(p, page, lang, visit, shown - 1, GuiSound.PAGE));
            pageButton(menu, NEXT, lang, "next", shown < max, () -> overview(p, page, lang, visit, shown + 1, GuiSound.PAGE));
        }
        if (visit.back() == null) {
            menu.button(BACK, close(lang), p::closeInventory);
        } else {
            menu.button(BACK, back(lang, "back_main", Material.PLAYER_HEAD), visit.back());
        }
        if (BedrockInventoryBridge.open(p, menu) != null && cue != null) cue.play(p);
    }

    private static List<QuestCatalog.Entry> activeEntries(QuestService.Page page) {
        List<QuestCatalog.Entry> entries = new ArrayList<>();
        for (JsonElement value : page.state().getAsJsonArray("activeQuests")) {
            String id = value.getAsJsonObject().get("questId").getAsString();
            if (page.catalog().quest(id) != null) {
                int index = entries.size();
                entries.add(new QuestCatalog.Entry(id, index / CONTENT_SLOTS + 1, index % CONTENT_SLOTS));
            }
        }
        return entries;
    }

    private static Map<Integer, QuestCatalog.Entry> visibleEntries(List<QuestCatalog.Entry> entries, int page) {
        var visible = new LinkedHashMap<Integer, QuestCatalog.Entry>();
        for (var entry : entries) {
            if (entry.page() == page && entry.slot() >= 0 && entry.slot() < CONTENT_SLOTS) {
                // Paper と同じく、同じ位置を指定した場合は定義順の最後の項目を表示する。
                visible.put(contentSlot(entry.slot()), entry);
            }
        }
        return visible;
    }

    private static int contentSlot(int slot) {
        return (slot / 7 + 1) * 9 + slot % 7 + 1;
    }

    private ActionMenu framed(Player player, Component title) {
        boolean pack = javaGuiPack.test(player) && !BedrockInventoryBridge.isBedrock(player);
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, InventoryMenusPaperArt.title(false, pack, title));
        ItemStack frame = InventoryMenusPaperArt.icon("frame",
                item(Material.BLACK_STAINED_GLASS_PANE, Component.space()));
        for (int slot = 0; slot < menu.getSize(); slot++) {
            int column = slot % 9;
            if (slot < 9 || slot >= 45 || column == 0 || column == 8) menu.setItemStack(slot, frame);
        }
        return menu;
    }

    private void pageButton(ActionMenu menu, int slot, String lang, String role, boolean enabled, Runnable action) {
        ItemStack icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled",
                item(Material.PLAYER_HEAD, label(lang, enabled ? role : "disabled")));
        if (enabled) menu.button(slot, icon, action);
        else menu.setItemStack(slot, ActionMenu.control(icon));
    }

    private ItemStack close(String lang) {
        return InventoryMenusPaperArt.icon("close",
                item(Material.BARRIER, label(lang, "close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD))
                        .withLore(List.of(label(lang, "close_hint").color(NamedTextColor.GRAY))));
    }

    private ItemStack back(String lang, String key, Material material) {
        return InventoryMenusPaperArt.navigation("back",
                item(material, label(lang, key).color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                        .withLore(List.of(label(lang, "back_hint").color(NamedTextColor.GRAY))));
    }

    private void detail(Player p, QuestService.Page page, String lang, Visit visit, int index, QuestCatalog.Quest quest) {
        ActionMenu menu = framed(p, label(lang, "detail"));
        menu.setItemStack(CARD, ActionMenu.control(card(page, lang, quest, visit.board() == null)));
        menu.button(BACK, overviewBack(lang, visit), () -> overview(p, page, lang, visit, index));
        if (page.active(quest.id()) != null)
            menu.button(31, item(Material.BARRIER, label(lang, "discard")),
                    () -> confirm(p, page, lang, visit, index, quest));
        BedrockInventoryBridge.open(p, menu);
    }

    private void confirm(Player p, QuestService.Page page, String lang, Visit visit, int index, QuestCatalog.Quest quest) {
        ActionMenu menu = framed(p, label(lang, "confirm"));
        menu.setItemStack(CARD, ActionMenu.control(card(page, lang, quest, visit.board() == null)));
        Runnable cancel = () -> detail(p, page, lang, visit, index, quest);
        menu.button(20, InventoryMenusPaperArt.icon("cancel", item(Material.RED_CONCRETE, label(lang, "cancel"))), cancel);
        menu.button(24, InventoryMenusPaperArt.icon("confirm", item(Material.LIME_CONCRETE, label(lang, "discard"))),
                () -> change(p, page, lang, visit, index, quest, Change.ABANDON));
        menu.button(BACK, overviewBack(lang, visit), () -> overview(p, page, lang, visit, index));
        BedrockInventoryBridge.open(p, menu);
    }

    private ItemStack overviewBack(String lang, Visit visit) {
        return visit.board() == null ? back(lang, "back_list", Material.MAP)
                : back(lang, "back_board", Material.WRITABLE_BOOK);
    }

    private void change(Player p, QuestService.Page old, String language, Visit visit, int index,
                        QuestCatalog.Quest quest, Change change) {
        var board = visit.board();
        if (!near(p, board, language)) return;
        var inventory = View.capture(p);
        dispatch.submit(p,(owner,account,lease,limit,lang) -> {
            if (!account.toString().equalsIgnoreCase(old.state().get("accountId").getAsString()))
                return () -> { if (inventory.isCurrent(p)) open(p, visit); };
            if (lease == null) return () -> p.sendMessage(component(msg(lang,"read_only")));
            if (board != null && !board.near.getAsBoolean())
                return () -> p.sendMessage(component(msg(lang, "away")));
            QuestService.Page result = switch(change) {
                case ACCEPT -> quests.accept(owner, account, lease, limit, old.version(), board.board, board.npc, quest.id());
                case ABANDON -> quests.abandon(owner,account,lease,limit,old.version(),quest.id());
                case REPORT -> quests.report(owner, account, lease, limit, old.version(), board.board,
                        board.npc, quest.id(), rewards.apply(p));
            };
            pageChanged.accept(p, result);
            return () -> {
                String notice = result.notice();
                if (notice != null) {
                    p.sendMessage(component(msg(lang, notice)));
                    switch (notice) {
                        case "accepted", "completed", "abandoned" -> GuiSound.SELECT.play(p);
                        default -> GuiSound.DENY.play(p);
                    }
                }
                if (inventory.isCurrent(p) && near(p, board, lang)) overview(p, result, lang, visit, index);
            };
        });
    }

    private ItemStack card(QuestService.Page page, String lang, QuestCatalog.Quest quest, boolean listMode) {
        QuestService.Status status = page.status(quest);
        NamedTextColor color = switch (status) {
            case AVAILABLE -> NamedTextColor.GREEN;
            case ACTIVE -> NamedTextColor.AQUA;
            case READY -> NamedTextColor.GOLD;
            case COMPLETED -> NamedTextColor.DARK_GRAY;
            case COOLDOWN -> NamedTextColor.YELLOW;
            case LOCKED -> NamedTextColor.RED;
        };
        String state = msg(lang, "status_" + status.name().toLowerCase(Locale.ROOT),
                "seconds", page.remaining(quest.id()));
        String completionKey = "AUTO".equals(quest.completion()) && !quest.hasRewards() ? "completion_auto"
                : quest.npc().isEmpty() ? "completion_source" : "completion_npc";
        String completion = msg(lang, completionKey);
        String repeat = msg(lang, switch (quest.repeat()) {
            case "ONCE" -> "repeat_once";
            case "COOLDOWN" -> quest.cooldown() > 0 ? "repeat_cooldown" : "repeat_available";
            default -> "repeat_available";
        }, "seconds", quest.cooldown());

        List<Component> lore = new ArrayList<>();
        lore.add(label(lang, "state", "status", state).colorIfAbsent(color));
        quest.description().forEach(line -> lore.add(component(line).colorIfAbsent(NamedTextColor.GRAY)));
        lore.add(Component.empty());
        lore.add(section(lang, "info", NamedTextColor.AQUA));
        lore.add(label(lang, "completion", "method", completion).color(NamedTextColor.GRAY));
        lore.add(label(lang, "repeat", "method", repeat).color(NamedTextColor.GRAY));
        lore.add(Component.empty());
        lore.add(section(lang, "objectives", NamedTextColor.GOLD));
        JsonObject active = page.active(quest.id());
        for (var objective : quest.objectives()) {
            lore.add(objective(lang, active, objective, listMode));
        }
        if (!quest.requirements().isEmpty()) {
            lore.add(Component.empty());
            lore.add(section(lang, "requirements", NamedTextColor.AQUA));
            for (var item : quest.requirements()) {
                lore.add(label(lang, item.consume() ? "consume" : "keep", "name", item.name(), "amount", item.amount())
                        .colorIfAbsent(NamedTextColor.GRAY));
            }
        }
        lore.add(Component.empty());
        lore.add(section(lang, "rewards", NamedTextColor.YELLOW));
        if (!quest.hasRewards()) lore.add(label(lang, "no_rewards").color(NamedTextColor.DARK_GRAY));
        if (quest.exp() > 0) lore.add(label(lang, "exp", "amount", quest.exp()).color(NamedTextColor.GREEN));
        if (quest.gold() > 0) lore.add(label(lang, "gold", "amount", quest.gold()).color(NamedTextColor.GOLD));
        for (var item : quest.rewards()) {
            lore.add(label(lang, "item", "name", item.name(), "amount", item.amount()).colorIfAbsent(NamedTextColor.WHITE));
        }
        String action = listMode ? "action_abandon" : switch (status) {
            case AVAILABLE -> "action_accept";
            case ACTIVE -> completionKey;
            case READY -> "action_report";
            case COMPLETED -> "repeat_once";
            case COOLDOWN -> "status_cooldown";
            case LOCKED -> "action_locked";
        };
        lore.add(Component.empty());
        lore.add(label(lang, action, "seconds", page.remaining(quest.id())).color(listMode ? NamedTextColor.RED : color));

        Material icon = Material.fromKey(quest.icon().toLowerCase(Locale.ROOT));
        return item(icon == null ? Material.PAPER : icon, component(quest.name()).colorIfAbsent(color)
                .decorate(TextDecoration.BOLD)).withLore(lore);
    }

    private Component objective(String lang, JsonObject active, QuestCatalog.Objective objective, boolean listMode) {
        int current = Math.min(objective.amount(), QuestService.progress(active, objective.id()));
        boolean complete = current >= objective.amount();
        String type = msg(lang, "GATHERING".equals(objective.type()) ? "objective_gather" : "objective_kill");
        String level = objective.level() == null ? "" : msg(lang, "objective_level", "level", objective.level());
        Component description = component("- " + type + "　" + objective.label() + level).colorIfAbsent(NamedTextColor.WHITE);
        NamedTextColor color = complete ? NamedTextColor.GREEN : NamedTextColor.YELLOW;
        Component progress = Component.text("  " + current + " / " + objective.amount(), color);
        if (listMode) {
            progress = progress.append(Component.text("  " + msg(lang, complete ? "objective_complete" : "objective_incomplete")));
        }
        return description.append(progress);
    }

    private Component section(String lang, String key, NamedTextColor color) {
        return label(lang, key).color(color).decorate(TextDecoration.BOLD);
    }

    private Component label(String lang, String key, Object... args) {
        return component(msg(lang, key, args));
    }

    private String msg(String lang,String key,Object... args) {
        return messages.format(lang, key, args);
    }
    private static Component component(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§','&')).decoration(TextDecoration.ITALIC,false);
    }
    private static ItemStack item(Material material, Component name) { return ItemStack.of(material).withCustomName(name); }
}
