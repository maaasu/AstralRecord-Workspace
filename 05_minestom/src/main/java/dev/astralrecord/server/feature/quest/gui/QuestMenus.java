package dev.astralrecord.server.feature.quest.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.quest.service.QuestCatalog;
import dev.astralrecord.server.feature.quest.service.QuestService;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiResourcePackIcons;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class QuestMenus {
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    private static final Component DIVIDER = Component.text("◈───────────◈", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false);
    private static final int CONTENT_SLOTS = 28;
    private static final int BACK = 49;
    private static final int PREVIOUS = 45;
    private static final int NEXT = 53;
    private static final int SCROLL_SLOT = 13;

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

    public QuestMenus(Path root, QuestService quests, Dispatch dispatch) throws IOException {
        this(root, quests, dispatch, (player, page) -> {}, player -> null);
    }

    public QuestMenus(Path root, QuestService quests, Dispatch dispatch,
                      BiConsumer<Player, QuestService.Page> pageChanged,
                      Function<Player, QuestService.RewardCommit> rewards) throws IOException {
        this.quests = quests;
        this.dispatch = dispatch;
        this.pageChanged = pageChanged;
        this.rewards = rewards;
        messages = MessageCatalog.load(root);
    }

    public void openList(Player player) { open(player, new Visit(null, null)); }
    public void openList(Player player, Runnable back) { open(player, new Visit(null, back)); }
    public void openBoard(Player player, String boardId, String npcId, BooleanSupplier stillNear) {
        open(player, new Visit(new BoardVisit(boardId, npcId, stillNear), null));
    }

    private void open(Player p, Visit visit) {
        var old = View.capture(p);
        var request = BedrockInventoryBridge.watchPageRequest(p);
        dispatch.submit(p, (owner, account, lease, limit, lang) -> {
            var page = quests.load(account, limit);
            pageChanged.accept(p, page);
            return () -> {
                if (old.isCurrent(p) && request.getAsBoolean() && near(p, visit.board(), lang))
                    overview(p, page, lang, visit, 1, GuiSound.OPEN);
            };
        });
    }

    private boolean near(Player p, BoardVisit visit, String lang) {
        if (visit == null || visit.near.getAsBoolean()) return true;
        p.sendMessage(component(msg(lang, "away")));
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
                ? label(lang, "quest_list").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
                : component(board.name());
        if (max > 1) title = title.append(Component.text(" (" + shown + "/" + max + ")", NamedTextColor.GRAY));
        ActionMenu menu = framed(title, false);
        for (var entry : visibleEntries(entries, shown).entrySet()) {
            int slot = entry.getKey();
            var quest = page.catalog().quest(entry.getValue().quest());
            var state = page.status(quest);
            ItemStack card = card(page, lang, quest, context == null);
            if (context == null) {
                menu.button(slot, card, () -> { GuiSound.SELECT.play(p); detail(p, page, lang, visit, shown, quest); });
                menu.onDrop(slot, () -> { GuiSound.SELECT.play(p); confirm(p, page, lang, visit, shown, quest); });
            } else if (state == QuestService.Status.AVAILABLE) {
                menu.buttonClick(slot, card, click -> {
                    if (click instanceof Click.LeftShift || click instanceof Click.RightShift) {
                        change(p, page, lang, visit, shown, quest, Change.ACCEPT);
                    } else {
                        GuiSound.SELECT.play(p);
                        detail(p, page, lang, visit, shown, quest);
                    }
                });
            } else if (state == QuestService.Status.READY) {
                menu.buttonClick(slot, card, click -> {
                    if (click instanceof Click.LeftShift || click instanceof Click.RightShift) {
                        change(p, page, lang, visit, shown, quest, Change.REPORT);
                    } else {
                        GuiSound.SELECT.play(p);
                        detail(p, page, lang, visit, shown, quest);
                    }
                });
            } else {
                menu.button(slot, card, () -> { GuiSound.SELECT.play(p); detail(p, page, lang, visit, shown, quest); });
            }
        }
        if (board == null) {
            int firstUnavailable = Math.max(entries.size(), page.limit()) - (shown - 1) * CONTENT_SLOTS;
            ItemStack limit = themed(InventoryMenusPaperArt.icon("guide",
                    item(Material.KNOWLEDGE_BOOK, label(lang, "limit_guide").color(NamedTextColor.GOLD)
                            .decorate(TextDecoration.BOLD)).withLore(List.of(
                            DIVIDER,
                            label(lang, "limit_current", "limit", page.limit()).color(NamedTextColor.YELLOW),
                            label(lang, "limit_help").color(NamedTextColor.GRAY)))));
            for (int slot = Math.max(0, firstUnavailable); slot < CONTENT_SLOTS; slot++) {
                menu.setItemStack(contentSlot(slot), ActionMenu.control(limit));
            }
        }
        if (board != null || max > 1) {
            pageButton(menu, PREVIOUS, lang, "previous", shown > 1,
                    () -> overview(p, page, lang, visit, shown - 1, GuiSound.PAGE), () -> GuiSound.DENY.play(p));
            pageButton(menu, NEXT, lang, "next", shown < max,
                    () -> overview(p, page, lang, visit, shown + 1, GuiSound.PAGE), () -> GuiSound.DENY.play(p));
        }
        if (visit.back() == null) {
            menu.button(BACK, close(lang), () -> { GuiSound.CLOSE.play(p); p.closeInventory(); });
        } else {
            menu.button(BACK, back(lang, "back_main", Material.PLAYER_HEAD), () -> {
                GuiSound.SELECT.play(p);
                visit.back().run();
            });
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

    private ActionMenu framed(Component title, boolean fillPanel) {
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack frame = InventoryMenusPaperArt.icon("frame",
                item(Material.BLACK_STAINED_GLASS_PANE, Component.space()));
        ItemStack panel = fillPanel ? InventoryMenusPaperArt.icon("panel",
                item(Material.GRAY_STAINED_GLASS_PANE, Component.space())) : null;
        for (int slot = 0; slot < menu.getSize(); slot++) {
            int column = slot % 9;
            if (slot < 9 || slot >= 45 || column == 0 || column == 8) menu.setItemStack(slot, ActionMenu.control(frame));
            else if (panel != null) menu.setItemStack(slot, ActionMenu.control(panel));
        }
        return menu;
    }

    private void pageButton(ActionMenu menu, int slot, String lang, String role, boolean enabled,
                            Runnable action, Runnable denied) {
        ItemStack icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled",
                item(Material.PLAYER_HEAD, label(lang, enabled ? role : "disabled")));
        menu.button(slot, icon, enabled ? action : denied);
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

    /** 依頼書（ギルドの依頼詳細画面）：依頼内容・目標・受領条件・報酬をリソースパックの絵柄で視覚化する。 */
    private void detail(Player p, QuestService.Page page, String lang, Visit visit, int index, QuestCatalog.Quest quest) {
        QuestService.Status status = page.status(quest);
        Component title = label(lang, "quest_request_title").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD);
        ActionMenu menu = framed(title, true);

        // 上段中央：依頼書本体（クエストロール＋装飾ツールチップ）
        menu.setItemStack(SCROLL_SLOT, ActionMenu.control(requestScroll(page, lang, quest, visit.board() == null)));

        // 中段：達成目標ストリップ（19=見出し、20..25=個別目標カード）
        JsonObject active = page.active(quest.id());
        List<Component> objHeaderLore = new ArrayList<>();
        objHeaderLore.add(DIVIDER);
        for (var obj : quest.objectives()) objHeaderLore.add(objective(lang, active, obj, true));
        menu.setItemStack(19, ActionMenu.control(themed(InventoryMenusPaperArt.icon("adventure",
                item(Material.SPYGLASS, Component.text("◆ ", NamedTextColor.GOLD)
                        .append(label(lang, "objectives").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)))
                        .withLore(objHeaderLore)))));
        int objSlot = 20;
        for (var obj : quest.objectives()) {
            if (objSlot > 25) break;
            menu.setItemStack(objSlot++, ActionMenu.control(objectiveCard(lang, active, obj)));
        }

        // 下段：依頼報酬＆受領条件ストリップ（28=報酬見出し、29..33=個別報酬、34=受領条件）
        List<Component> rewardHeaderLore = new ArrayList<>();
        rewardHeaderLore.add(DIVIDER);
        if (!quest.hasRewards()) rewardHeaderLore.add(label(lang, "no_rewards").color(NamedTextColor.DARK_GRAY));
        if (quest.exp() > 0) rewardHeaderLore.add(label(lang, "exp", "amount", quest.exp()).color(NamedTextColor.GREEN));
        if (quest.gold() > 0) rewardHeaderLore.add(label(lang, "gold", "amount", quest.gold()).color(NamedTextColor.GOLD));
        for (var rewardItem : quest.rewards()) {
            rewardHeaderLore.add(label(lang, "item", "name", rewardItem.name(), "amount", rewardItem.amount())
                    .colorIfAbsent(NamedTextColor.WHITE));
        }
        menu.setItemStack(28, ActionMenu.control(themed(InventoryMenusPaperArt.navigation("currency",
                item(Material.PLAYER_HEAD, Component.text("◆ ", NamedTextColor.YELLOW)
                        .append(label(lang, "rewards").color(NamedTextColor.YELLOW).decorate(TextDecoration.BOLD)))
                        .withLore(rewardHeaderLore)))));

        int rewardSlot = 29;
        int maxRewardSlot = quest.requirements().isEmpty() ? 34 : 33;
        if (quest.gold() > 0 && rewardSlot <= maxRewardSlot) {
            menu.setItemStack(rewardSlot++, ActionMenu.control(themed(InventoryMenusPaperArt.navigation("currency",
                    item(Material.PLAYER_HEAD, label(lang, "gold", "amount", quest.gold())
                            .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                            .withLore(List.of(DIVIDER, label(lang, "quest_reward_gold_hint").color(NamedTextColor.GRAY)))))));
        }
        if (quest.exp() > 0 && rewardSlot <= maxRewardSlot) {
            menu.setItemStack(rewardSlot++, ActionMenu.control(themed(
                    item(Material.EXPERIENCE_BOTTLE, label(lang, "exp", "amount", quest.exp())
                            .color(NamedTextColor.GREEN).decorate(TextDecoration.BOLD))
                            .withLore(List.of(DIVIDER, label(lang, "quest_reward_exp_hint").color(NamedTextColor.GRAY))))));
        }
        for (var rewardItem : quest.rewards()) {
            if (rewardSlot > maxRewardSlot) break;
            menu.setItemStack(rewardSlot++, ActionMenu.control(themed(InventoryMenusPaperArt.icon("inventory",
                    item(Material.CHEST, label(lang, "item", "name", rewardItem.name(), "amount", rewardItem.amount())
                            .colorIfAbsent(NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                            .withLore(List.of(DIVIDER, label(lang, "quest_reward_item_hint").color(NamedTextColor.GRAY)))))));
        }
        if (!quest.requirements().isEmpty()) {
            List<Component> reqLore = new ArrayList<>();
            reqLore.add(DIVIDER);
            for (var req : quest.requirements()) {
                reqLore.add(label(lang, req.consume() ? "consume" : "keep", "name", req.name(), "amount", req.amount())
                        .colorIfAbsent(NamedTextColor.GRAY));
            }
            menu.setItemStack(34, ActionMenu.control(themed(InventoryMenusPaperArt.icon("guide",
                    item(Material.KNOWLEDGE_BOOK, Component.text("◆ ", NamedTextColor.AQUA)
                            .append(label(lang, "requirements").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD)))
                            .withLore(reqLore)))));
        }

        // 操作行（38..42）：受領 / 報告 / 破棄
        boolean onBoard = visit.board() != null;
        boolean isActive = active != null;
        if (onBoard && status == QuestService.Status.AVAILABLE) {
            menu.button(40, InventoryMenusPaperArt.icon("confirm",
                            item(Material.LIME_CONCRETE, label(lang, "accept").color(NamedTextColor.GREEN)
                                    .decorate(TextDecoration.BOLD))
                                    .withLore(List.of(DIVIDER, label(lang, "action_accept").color(NamedTextColor.GRAY)))),
                    () -> change(p, page, lang, visit, index, quest, Change.ACCEPT));
        } else if (onBoard && status == QuestService.Status.READY) {
            menu.button(isActive ? 38 : 40, InventoryMenusPaperArt.icon("confirm",
                            item(Material.LIME_CONCRETE, label(lang, "report").color(NamedTextColor.GOLD)
                                    .decorate(TextDecoration.BOLD))
                                    .withLore(List.of(DIVIDER, label(lang, "action_report").color(NamedTextColor.GRAY)))),
                    () -> change(p, page, lang, visit, index, quest, Change.REPORT));
            if (isActive) {
                menu.button(42, InventoryMenusPaperArt.icon("cancel",
                                item(Material.RED_CONCRETE, label(lang, "discard").color(NamedTextColor.RED)
                                        .decorate(TextDecoration.BOLD))
                                        .withLore(List.of(DIVIDER, label(lang, "quest_discard_hint").color(NamedTextColor.GRAY)))),
                        () -> { GuiSound.SELECT.play(p); confirm(p, page, lang, visit, index, quest); });
            }
        } else if (isActive) {
            menu.button(40, InventoryMenusPaperArt.icon("cancel",
                            item(Material.RED_CONCRETE, label(lang, "discard").color(NamedTextColor.RED)
                                    .decorate(TextDecoration.BOLD))
                                    .withLore(List.of(DIVIDER, label(lang, "quest_discard_hint").color(NamedTextColor.GRAY)))),
                    () -> { GuiSound.SELECT.play(p); confirm(p, page, lang, visit, index, quest); });
        }

        menu.button(BACK, overviewBack(lang, visit), () -> overview(p, page, lang, visit, index, GuiSound.SELECT));
        BedrockInventoryBridge.open(p, menu);
    }

    private ItemStack objectiveCard(String lang, JsonObject active, QuestCatalog.Objective obj) {
        int current = Math.min(obj.amount(), QuestService.progress(active, obj.id()));
        boolean complete = current >= obj.amount();
        boolean gathering = "GATHERING".equals(obj.type());
        String type = msg(lang, gathering ? "objective_gather" : "objective_kill");
        String level = obj.level() == null ? "" : msg(lang, "objective_level", "level", obj.level());
        Component name = Component.text("[" + type + "] ", complete ? NamedTextColor.GREEN : NamedTextColor.GOLD)
                .append(component(obj.label() + level).colorIfAbsent(NamedTextColor.WHITE))
                .decorate(TextDecoration.BOLD);
        List<Component> lore = List.of(
                DIVIDER,
                Component.text(current + " / " + obj.amount() + "  ", complete ? NamedTextColor.GREEN : NamedTextColor.YELLOW)
                        .append(Component.text("[" + msg(lang, complete ? "objective_complete" : "objective_incomplete") + "]",
                                complete ? NamedTextColor.GREEN : NamedTextColor.GRAY)));

        ItemStack base;
        if (gathering) {
            base = InventoryMenusPaperArt.icon("inventory", item(Material.CHEST, name).withLore(lore));
        } else {
            String mobRole = "mob_head_" + obj.target().toLowerCase(Locale.ROOT);
            if (GuiResourcePackIcons.modelId(mobRole, Material.PAPER) != null) {
                base = GuiResourcePackIcons.apply(mobRole, item(Material.PAPER, name).withLore(lore));
            } else {
                base = InventoryMenusPaperArt.icon("weapon_category_sword", item(Material.IRON_SWORD, name).withLore(lore));
            }
        }
        return themed(base);
    }

    private void confirm(Player p, QuestService.Page page, String lang, Visit visit, int index, QuestCatalog.Quest quest) {
        ActionMenu menu = framed(label(lang, "confirm").color(NamedTextColor.RED).decorate(TextDecoration.BOLD), true);
        menu.setItemStack(SCROLL_SLOT, ActionMenu.control(requestScroll(page, lang, quest, visit.board() == null)));
        Runnable cancel = () -> { GuiSound.CANCEL.play(p); detail(p, page, lang, visit, index, quest); };
        menu.button(29, InventoryMenusPaperArt.icon("cancel",
                        item(Material.RED_CONCRETE, label(lang, "cancel").color(NamedTextColor.RED).decorate(TextDecoration.BOLD))
                                .withLore(List.of(DIVIDER, label(lang, "back_hint").color(NamedTextColor.GRAY)))),
                cancel);
        menu.button(33, InventoryMenusPaperArt.icon("confirm",
                        item(Material.LIME_CONCRETE, label(lang, "discard").color(NamedTextColor.GREEN).decorate(TextDecoration.BOLD))
                                .withLore(List.of(DIVIDER, label(lang, "quest_discard_caution").color(NamedTextColor.RED)))),
                () -> change(p, page, lang, visit, index, quest, Change.ABANDON));
        menu.button(BACK, overviewBack(lang, visit), () -> overview(p, page, lang, visit, index, GuiSound.CANCEL));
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
        dispatch.submit(p, (owner, account, lease, limit, lang) -> {
            if (!account.toString().equalsIgnoreCase(old.state().get("accountId").getAsString()))
                return () -> { if (inventory.isCurrent(p)) open(p, visit); };
            if (lease == null) return () -> p.sendMessage(component(msg(lang, "read_only")));
            if (board != null && !board.near.getAsBoolean())
                return () -> p.sendMessage(component(msg(lang, "away")));
            QuestService.Page result = switch (change) {
                case ACCEPT -> quests.accept(owner, account, lease, limit, old.version(), board.board, board.npc, quest.id());
                case ABANDON -> quests.abandon(owner, account, lease, limit, old.version(), quest.id());
                case REPORT -> quests.report(owner, account, lease, limit, old.version(), board.board,
                        board.npc, quest.id(), rewards.apply(p));
            };
            pageChanged.accept(p, result);
            return () -> {
                String notice = result.notice();
                if (notice != null) {
                    p.sendMessage(component(msg(lang, notice)));
                    switch (notice) {
                        case "accepted" -> GuiSound.QUEST_ACCEPT.play(p);
                        case "completed" -> GuiSound.QUEST_COMPLETE.play(p);
                        case "abandoned" -> GuiSound.QUEST_ABANDON.play(p);
                        default -> GuiSound.DENY.play(p);
                    }
                }
                if (inventory.isCurrent(p) && near(p, board, lang)) overview(p, result, lang, visit, index);
            };
        });
    }

    private ItemStack requestScroll(QuestService.Page page, String lang, QuestCatalog.Quest quest, boolean listMode) {
        return cardWithIcon(page, lang, quest, listMode, true);
    }

    private ItemStack card(QuestService.Page page, String lang, QuestCatalog.Quest quest, boolean listMode) {
        return cardWithIcon(page, lang, quest, listMode, false);
    }

    private ItemStack cardWithIcon(QuestService.Page page, String lang, QuestCatalog.Quest quest,
                                   boolean listMode, boolean forceScrollIcon) {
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
        lore.add(DIVIDER);
        lore.add(Component.text("[" + state + "]", color).decorate(TextDecoration.BOLD));
        if (!quest.description().isEmpty()) {
            lore.add(Component.empty());
            quest.description().forEach(line -> lore.add(component(line).colorIfAbsent(NamedTextColor.GRAY)));
        }
        lore.add(Component.empty());
        lore.add(section(lang, "quest_info", NamedTextColor.AQUA));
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
        lore.add(DIVIDER);
        lore.add(label(lang, action, "seconds", page.remaining(quest.id())).color(listMode ? NamedTextColor.RED : color));

        Component title = component(quest.name()).colorIfAbsent(color).decorate(TextDecoration.BOLD);
        Material icon = Material.fromKey(quest.icon().toLowerCase(Locale.ROOT));
        ItemStack stack;
        if (forceScrollIcon || icon == null || icon == Material.PAPER || icon == Material.MAP) {
            stack = InventoryMenusPaperArt.icon("quest", item(Material.MAP, title).withLore(lore));
        } else {
            stack = item(icon, title).withLore(lore);
        }
        return themed(stack);
    }

    private Component objective(String lang, JsonObject active, QuestCatalog.Objective objective, boolean listMode) {
        int current = Math.min(objective.amount(), QuestService.progress(active, objective.id()));
        boolean complete = current >= objective.amount();
        String type = msg(lang, "GATHERING".equals(objective.type()) ? "objective_gather" : "objective_kill");
        String level = objective.level() == null ? "" : msg(lang, "objective_level", "level", objective.level());
        Component marker = Component.text(complete ? "✔ " : "◇ ", complete ? NamedTextColor.GREEN : NamedTextColor.GOLD);
        Component description = marker.append(component(type + "　" + objective.label() + level).colorIfAbsent(NamedTextColor.WHITE));
        NamedTextColor color = complete ? NamedTextColor.GREEN : NamedTextColor.YELLOW;
        Component progress = Component.text("  " + current + " / " + objective.amount(), color);
        if (listMode) {
            progress = progress.append(Component.text("  [" + msg(lang, complete ? "objective_complete" : "objective_incomplete") + "]",
                    complete ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY));
        }
        return description.append(progress);
    }

    private Component section(String lang, String key, NamedTextColor color) {
        return Component.text("◆ ", color).append(label(lang, key).color(color).decorate(TextDecoration.BOLD));
    }

    private Component label(String lang, String key, Object... args) {
        return component(msg(lang, key, args));
    }

    private String msg(String lang, String key, Object... args) {
        return messages.format(lang, key, args);
    }

    private static Component component(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack item(Material material, Component name) {
        return ItemStack.of(material).withCustomName(name);
    }

    private static ItemStack themed(ItemStack item) {
        return item.with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
    }
}
