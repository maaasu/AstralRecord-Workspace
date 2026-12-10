package dev.astralrecord.server.feature.quest.guide;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.GUIDE_DISPLAY;
import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.GUIDE_REMINDER;

import dev.astralrecord.server.feature.player.setting.PlayerSettings;

import dev.astralrecord.server.feature.quest.guide.GuideService.Action;
import dev.astralrecord.server.feature.quest.guide.GuideService.Chapter;
import dev.astralrecord.server.feature.quest.guide.GuideService.ChapterView;
import dev.astralrecord.server.feature.quest.guide.GuideService.Context;
import dev.astralrecord.server.feature.quest.guide.GuideService.Key;
import dev.astralrecord.server.feature.quest.guide.GuideService.Progress;
import dev.astralrecord.server.feature.quest.guide.GuideService.Reminder;
import dev.astralrecord.server.feature.quest.guide.GuideService.Signal;
import dev.astralrecord.server.feature.quest.guide.GuideService.Step;
import dev.astralrecord.server.feature.quest.guide.GuideService.Update;
import dev.astralrecord.server.feature.quest.guide.GuideService.View;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** チャプターの表示と、接続ごとのガイド更新待ちを管理する。 */
public final class GuideMenus {
    private static final int BACK_SLOT = 49;
    private static final int SUMMARY_SLOT = 4;
    private static final int ACTION_SLOT = 22;
    private static final int FIRST_STEP_SLOT = 28;
    private static final int CHAPTER_LIST_SLOT = 45;
    private static final int REWARD_SLOT = 51;
    private static final String GUIDE_COMMAND = "/guide";
    private static final Pattern ITEM = Pattern.compile("\\{item:([^}]+)}");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final System.Logger LOG = System.getLogger(GuideMenus.class.getName());

    @FunctionalInterface
    public interface Submit {
        boolean submit(Player player, Work work);
    }

    @FunctionalInterface
    public interface Work {
        Runnable run(Context context) throws IOException;
    }

    private record OpenRequest(BooleanSupplier currentVisit) {}
    private record HudCache(GuideReminderDefinitions.Loaded catalogue, Set<Key> completed, boolean opened,
                            dev.astralrecord.server.feature.quest.hud.QuestTrackingHud.Guide display) {}
    private static final class State {
        final LinkedHashSet<Signal> pending = new LinkedHashSet<>();
        boolean running;
        boolean needsRetry;
        Task retry;
        OpenRequest open;
        Progress progress;
        Set<Key> completed;
        boolean guideOpened;
        HudCache hud;
        View view;
        ActionMenu page;
        String openChapter;
        String language = "ja";
    }

    private final GuideService service;
    private final Submit submit;
    private final BiConsumer<Player, String> menuAction;
    private final BiConsumer<Player, String> npcAction;
    private final BiFunction<String, String, String> message;
    private final Function<String, String> itemName;
    private final ConcurrentHashMap<Player, State> players = new ConcurrentHashMap<>();

    public GuideMenus(GuideService service, Submit submit, BiConsumer<Player, String> menuAction,
                      BiConsumer<Player, String> npcAction, BiFunction<String, String, String> message,
                      Function<String, String> itemName) {
        this.service = service;
        this.submit = submit;
        this.menuAction = menuAction;
        this.npcAction = npcAction;
        this.message = message;
        this.itemName = itemName;
    }

    public void open(Player player) {
        State state = players.computeIfAbsent(player, ignored -> new State());
        synchronized (state) {
            state.open = new OpenRequest(BedrockInventoryBridge.watchPageRequest(player));
        }
        flush(player, state);
    }

    public void record(Player player, Signal signal) {
        record(player, List.of(signal));
    }

    public void record(Player player, List<Signal> signals) {
        List<Signal> tracked = signals.stream().filter(service::tracks).toList();
        if (tracked.isEmpty()) return;
        State state = players.computeIfAbsent(player, ignored -> new State());
        synchronized (state) {
            enqueue(state, tracked);
        }
        flush(player, state);
    }

    /** 描画tickではAPIを読まず、現在のキャラクターで確定した進捗だけを使う。 */
    public dev.astralrecord.server.feature.quest.hud.QuestTrackingHud.Guide hud(
            Player player, UUID accountId, GuideReminderDefinitions definitions) {
        if (!PlayerSettings.enabled(player, GUIDE_DISPLAY)) return null;
        var loaded = definitions.current();
        var state = players.get(player);
        if (loaded == null || state == null) return null;
        synchronized (state) {
            if (!current(player, state) || state.completed == null || !state.progress.accountId.equals(accountId))
                return null;
            var cached = state.hud;
            if (cached != null && cached.catalogue() == loaded && cached.completed() == state.completed
                    && cached.opened() == state.guideOpened) return cached.display();
            var chapter = GuideService.reminder(loaded.chapters(), state.completed, state.guideOpened).nextChapter();
            var step = chapter == null ? null : chapter.next();
            dev.astralrecord.server.feature.quest.hud.QuestTrackingHud.Guide display = null;
            if (step != null) {
                var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
                var definition = chapter.chapter();
                display = new dev.astralrecord.server.feature.quest.hud.QuestTrackingHud.Guide(
                        definition.number(), plain.serialize(masterText(definition.title())),
                        chapter.completed().size(), definition.steps().size(), definition.steps().indexOf(step) + 1,
                        plain.serialize(masterText(step.text())));
            }
            state.hud = new HudCache(loaded, state.completed, state.guideOpened, display);
            return display;
        }
    }

    /** 1回分の定期通知を、ガイド進行を読み込んだ現在の接続へ送る。 */
    public void sendReminder(Player player, UUID accountId, String language, GuideReminderDefinitions definitions) {
        sendReminder(player, accountId, language, definitions, false);
    }

    public void sendReminder(Player player, UUID accountId, String language, GuideReminderDefinitions definitions,
                             boolean javaGuideHud) {
        if (!PlayerSettings.enabled(player, GUIDE_REMINDER) || !PlayerSettings.enabled(player, GUIDE_DISPLAY)) return;
        State state = players.get(player);
        if (state == null) return;
        var loaded = definitions.current();
        if (loaded == null) return;
        Reminder reminder;
        synchronized (state) {
            if (!current(player, state) || state.completed == null || !state.progress.accountId.equals(accountId)) return;
            reminder = GuideService.reminder(loaded.chapters(), state.completed, state.guideOpened);
        }
        var messages = new ArrayList<Component>(3);
        if (reminder.showLink()) {
            Component link = label(language, "P_5600").clickEvent(ClickEvent.runCommand(GUIDE_COMMAND));
            messages.add(systemMessage(language, link));
        }
        // Paperと同じく、Javaの専用HUDで表示する番号付きの章だけ重複するチャットを省く。
        ChapterView chapter = reminder.nextChapter();
        if (chapter != null && !(javaGuideHud && chapter.chapter().number() > 0)) {
            messages.add(systemMessage(language, label(language, "P_5185", masterText(chapter.chapter().title()))));
            messages.add(systemMessage(language, label(language, "P_5186", masterText(chapter.next().text()))));
        }
        for (Component message : messages) {
            if (definitions.current() != loaded) return;
            player.sendMessage(message);
        }
    }

    public void close(Player player) {
        detach(player);
    }

    /** 退出前の接続キューで、切り離した旧キャラクターの観測済みイベントを保存する。 */
    public Work detach(Player player) {
        State state = players.remove(player);
        if (state == null) return null;
        synchronized (state) {
            if (state.retry != null) state.retry.cancel();
            state.open = null;
            if (state.pending.isEmpty() && !state.running && !state.needsRetry) return null;
        }
        return context -> {
            List<Signal> remaining;
            synchronized (state) {
                if (state.pending.isEmpty() && !state.needsRetry) return null;
                if (state.progress == null) state.progress = new Progress(context.accountId());
                if (!state.progress.accountId.equals(context.accountId())) return null;
                remaining = List.copyOf(state.pending);
            }
            try {
                saveDetached(context, state.progress, remaining, false);
            } catch (IOException firstFailure) {
                // 退出時は通常の画面から再試行できない。確定済み進行を読み直して一度だけ再試行する。
                try {
                    saveDetached(context, state.progress, remaining, true);
                } catch (IOException retryFailure) {
                    if (retryFailure != firstFailure) retryFailure.addSuppressed(firstFailure);
                    throw retryFailure;
                }
            }
            return null;
        };
    }

    private void saveDetached(Context context, Progress progress, List<Signal> remaining, boolean refresh)
            throws IOException {
        var update = service.update(context, progress, remaining, refresh, () -> true);
        if (update.rewardFailure() != null) throw update.rewardFailure();
    }

    private void flush(Player player, State state) {
        synchronized (state) {
            if (state.running || !current(player, state)) return;
            if (state.open == null && (state.retry != null || state.pending.isEmpty() && !state.needsRetry)) return;
            state.running = true;
            if (state.retry != null) {
                state.retry.cancel();
                state.retry = null;
            }
        }
        if (!submit.submit(player, context -> run(player, state, context))) {
            synchronized (state) {
                state.running = false;
            }
            retry(player, state);
        }
    }

    private Runnable run(Player player, State state, Context context) {
        OpenRequest opening;
        List<Signal> signals;
        synchronized (state) {
            if (!current(player, state)) return null;
            opening = state.open;
            state.open = null;
            signals = List.copyOf(state.pending);
            state.pending.clear();
            if (state.progress == null) state.progress = new Progress(context.accountId());
            if (!state.progress.accountId.equals(context.accountId())) {
                state.running = false;
                return null;
            }
        }
        Update updated;
        try {
            updated = service.update(context, state.progress, signals, opening != null, () -> current(player, state));
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.DEBUG, "ガイド進行に再試行が必要です。", failure);
            synchronized (state) {
                restorePending(state, signals);
                state.needsRetry = true;
                state.running = false;
            }
            return () -> {
                if (!current(player, state)) return;
                if (opening != null && opening.currentVisit().getAsBoolean()) player.sendMessage(systemMessage(context.language(),
                        label(context.language(), "guide_unavailable")));
                retry(player, state);
            };
        }
        synchronized (state) {
            if (!current(player, state)) restorePending(state, signals);
            state.completed = updated.completed();
            state.needsRetry = updated.retryRewards();
            state.running = false;
        }
        return () -> {
            if (!current(player, state)) return;
            View previous = state.view;
            state.view = updated.view();
            state.language = context.language();
            if (opening != null && opening.currentVisit().getAsBoolean()) {
                if (showList(player, state) && !state.view.chapters().isEmpty()) {
                    record(player, new Signal("GUIDE_OPENED", null));
                }
            } else if (!updated.view().equals(previous) && state.page != null
                    && BedrockInventoryBridge.page(player.getOpenInventory()) == state.page) {
                if (state.openChapter == null) showList(player, state);
                else showChapter(player, state, state.openChapter);
            }
            boolean loggedIn = signals.stream().anyMatch(signal -> signal.type().equals("PLAYER_LOGGED_IN"));
            boolean guideVisible = PlayerSettings.enabled(player, GUIDE_DISPLAY);
            if (guideVisible && !loggedIn) {
                for (Step step : updated.newlyCompleted()) {
                    player.sendMessage(systemMessage(state.language,
                            label(state.language, "guide_step_notice", masterText(step.text()))
                                    .clickEvent(ClickEvent.runCommand(GUIDE_COMMAND))));
                    GuiSound.GUIDE_STEP.play(player);
                }
            }
            Step next = state.view.next();
            if (guideVisible && next != null && (loggedIn || !updated.newlyCompleted().isEmpty()
                    && (previous == null || !next.equals(previous.next())))) {
                sendNextStepHint(player, state.language, next);
            }
            for (Chapter chapter : updated.rewardsSent()) {
                player.sendMessage(systemMessage(state.language,
                        label(state.language, "guide_reward_sent", masterText(chapter.title()))));
            }
            synchronized (state) {
                if (state.open == null && state.pending.isEmpty()) {
                    if (state.needsRetry) retry(player, state);
                    return;
                }
            }
            flush(player, state);
        };
    }

    private void retry(Player player, State state) {
        synchronized (state) {
            if (!current(player, state) || state.retry != null) return;
            state.retry = MinecraftServer.getSchedulerManager().buildTask(() -> {
                synchronized (state) {
                    state.retry = null;
                }
                flush(player, state);
            }).delay(TaskSchedule.seconds(15)).schedule();
        }
    }

    private static void restorePending(State state, List<Signal> signals) {
        List<Signal> arrived = List.copyOf(state.pending);
        state.pending.clear();
        enqueue(state, signals);
        enqueue(state, arrived);
    }

    private static void enqueue(State state, List<Signal> signals) {
        for (Signal signal : signals) {
            // 送信待ち・保存処理中の開封も、導線通知では開封済みとして扱う。
            if (signal.type().equals("GUIDE_OPENED")) state.guideOpened = true;
            state.pending.remove(signal);
            state.pending.add(signal);
        }
    }

    private void sendNextStepHint(Player player, String language, Step next) {
        player.sendMessage(systemMessage(language, label(language, "guide_next_step", masterText(next.text()))
                .clickEvent(ClickEvent.runCommand(GUIDE_COMMAND))));
    }

    private boolean current(Player player, State state) {
        return player.isOnline() && players.get(player) == state;
    }

    private boolean showList(Player player, State state) {
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, label(state.language, "guide_title"));
        fill(menu);
        if (state.view.chapters().isEmpty()) {
            menu.setItemStack(22, item(Material.BARRIER, label(state.language, "guide_no_chapters"), List.of()));
        }
        int slot = 0;
        for (ChapterView chapter : state.view.chapters()) {
            menu.button(slot++, chapterItem(state.language, chapter, false),
                    () -> {
                        GuiSound.SELECT.play(player);
                        showChapter(player, state, chapter.chapter().id());
                    });
        }
        menu.button(BACK_SLOT, backToMenu(state.language),
                () -> {
                    GuiSound.SELECT.play(player);
                    menuAction.accept(player, "main");
                });
        return show(player, state, menu, null);
    }

    private void showChapter(Player player, State state, String id) {
        if (!current(player, state)) return;
        ChapterView view = state.view.chapters().stream()
                .filter(entry -> entry.chapter().id().equals(id)).findFirst().orElse(null);
        if (view == null) {
            showList(player, state);
            return;
        }
        Chapter chapter = view.chapter();
        String language = state.language;
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, chapterTitle(language, chapter));
        fill(menu);
        menu.setItemStack(SUMMARY_SLOT, chapterItem(language, view, chapter.number() == 1));
        Step next = view.next();
        if (next == null) {
            menu.setItemStack(ACTION_SLOT, item(Material.EMERALD,
                    label(language, "guide_chapter_complete").color(NamedTextColor.GREEN), List.of()));
        } else {
            ItemStack action = item(actionMaterial(chapter, next), masterText(next.text()), details(next, true));
            setStep(menu, ACTION_SLOT, action, next, player, state, id);
        }
        int number = 0;
        for (Step step : chapter.steps()) {
            boolean done = view.completed().contains(step.id());
            boolean active = next == step;
            int slot = FIRST_STEP_SLOT + number;
            if (slot >= CHAPTER_LIST_SLOT) break;
            number++;
            Component title = label(language, done ? "guide_step_complete" : active ? "guide_step_current"
                    : "guide_step_pending", Component.text(number), masterText(step.text()));
            Material icon = done ? Material.LIME_DYE : active ? Material.NETHER_STAR : Material.GRAY_DYE;
            ItemStack marker = item(icon, title, details(step, active)).withAmount(number);
            if (!done && !active) marker = InventoryMenusPaperArt.icon("unset", marker);
            if (active) setStep(menu, slot, marker, step, player, state, id);
            else menu.setItemStack(slot, marker);
        }
        if (chapter.rewards().configured()) menu.setItemStack(REWARD_SLOT, rewardItem(language, view));
        menu.button(CHAPTER_LIST_SLOT, InventoryMenusPaperArt.icon("guide",
                item(Material.KNOWLEDGE_BOOK, label(language, "guide_chapter_list").color(NamedTextColor.AQUA),
                        List.of(label(language, "gui_back_help")))), () -> {
            GuiSound.SELECT.play(player);
            showList(player, state);
        });
        menu.button(BACK_SLOT, backToMenu(language),
                () -> {
                    GuiSound.SELECT.play(player);
                    menuAction.accept(player, "main");
                });
        show(player, state, menu, id);
    }

    private static void fill(ActionMenu menu) {
        ItemStack panel = InventoryMenusPaperArt.icon("panel",
                ActionMenu.control(item(Material.GRAY_STAINED_GLASS_PANE, Component.space(), List.of())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private ItemStack backToMenu(String language) {
        return InventoryMenusPaperArt.navigation("back", item(Material.PLAYER_HEAD,
                label(language, "guide_back").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(label(language, "gui_back_help"))));
    }

    private boolean show(Player player, State state, ActionMenu menu, String chapter) {
        boolean fresh = state.page == null
                || BedrockInventoryBridge.page(player.getOpenInventory()) != state.page;
        if (!current(player, state) || BedrockInventoryBridge.open(player, menu) == null) return false;
        state.page = menu;
        state.openChapter = chapter;
        if (fresh) GuiSound.OPEN.play(player);
        return true;
    }

    private void setStep(ActionMenu menu, int slot, ItemStack item, Step step, Player player, State state, String chapter) {
        Action action = step.action();
        if (action == null) {
            menu.setItemStack(slot, item);
            return;
        }
        menu.button(slot, item, () -> {
            if (!current(player, state) || state.page != menu) return;
            ChapterView shown = state.view.chapters().stream()
                    .filter(entry -> entry.chapter().id().equals(chapter)).findFirst().orElse(null);
            if (shown == null || !step.equals(shown.next())) return;
            GuiSound.SELECT.play(player);
            if (action.type().equals("OPEN_MENU")) menuAction.accept(player, action.target());
            else npcAction.accept(player, action.target());
        });
    }

    private ItemStack chapterItem(String language, ChapterView entry, boolean tutorialSummary) {
        Chapter chapter = entry.chapter();
        Material icon = chapter.icon().isBlank() ? null : Material.fromKey(chapter.icon().toLowerCase(Locale.ROOT));
        var lore = new ArrayList<Component>();
        if (!chapter.summary().isBlank()) lore.add(masterText(chapter.summary()));
        lore.add(entry.next() == null
                ? label(language, "guide_chapter_complete").color(NamedTextColor.GREEN)
                : label(language, "guide_progress", Component.text(entry.completed().size()),
                        Component.text(chapter.steps().size())).color(NamedTextColor.GRAY));
        if (tutorialSummary) {
            return InventoryMenusPaperArt.icon("guide", item(Material.KNOWLEDGE_BOOK, chapterTitle(language, chapter), lore));
        }
        return item(icon == null || icon == Material.AIR ? Material.WRITABLE_BOOK : icon,
                chapterTitle(language, chapter), lore);
    }

    private static Material actionMaterial(Chapter chapter, Step step) {
        if (chapter.number() != 1) return Material.COMPASS;
        return switch (step.id()) {
            case "receive_welcome_mail" -> Material.PAPER;
            case "open_initial_bundle" -> Material.BUNDLE;
            case "buy_starter_weapon" -> Material.GOLD_INGOT;
            case "equip_starter_weapon" -> Material.WOODEN_SWORD;
            case "defeat_grassboar" -> Material.STONE_SWORD;
            default -> Material.COMPASS;
        };
    }

    private Component chapterTitle(String language, Chapter chapter) {
        return label(language, "guide_chapter_title", Component.text(chapter.number()), masterText(chapter.title()))
                .color(NamedTextColor.GOLD);
    }

    private ItemStack rewardItem(String language, ChapterView view) {
        var lore = new ArrayList<Component>();
        var rewards = view.chapter().rewards();
        if (rewards.gold() > 0) lore.add(label(language, "guide_reward_gold", Component.text(rewards.gold())));
        for (var reward : rewards.items()) {
            lore.add(label(language, "guide_reward_item", Component.text(resolveItem(reward.id())),
                    Component.text(reward.amount())));
        }
        lore.add(label(language, view.rewardSent() ? "guide_reward_delivered" : "guide_reward_delivery"));
        return item(Material.PAPER, label(language, "guide_rewards"), lore);
    }

    private List<Component> details(Step step, boolean active) {
        var parts = new ArrayList<Component>();
        for (String detail : step.details()) parts.add(masterText(detail));
        if (active && step.action() != null && !step.action().description().isBlank()) {
            parts.add(masterText(step.action().description()));
        }
        return parts;
    }

    private Component masterText(String text) {
        String replaced = ITEM.matcher(text).replaceAll(match -> Matcher.quoteReplacement(resolveItem(match.group(1))));
        return COLORS.deserialize(replaced.replace('§', '&'));
    }

    private String resolveItem(String id) {
        String name = itemName.apply(id);
        return name == null || name.isBlank() ? id : name;
    }

    private Component label(String language, String key, Component... inserts) {
        return MessageCatalog.insert(COLORS.deserialize(message.apply(language, key)), inserts);
    }

    private Component systemMessage(String language, Component body) {
        return Component.empty().append(label(language, "P_5940")).append(Component.space()).append(body);
    }

    private static ItemStack item(Material material, Component title, List<Component> lore) {
        return ItemStack.of(material).withCustomName(noItalic(title)).withLore(lore.stream().map(GuideMenus::noItalic).toList());
    }

    private static Component noItalic(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
