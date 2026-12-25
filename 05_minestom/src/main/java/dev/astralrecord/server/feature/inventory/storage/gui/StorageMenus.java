package dev.astralrecord.server.feature.inventory.storage.gui;

import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuAppearance.control;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuAppearance.text;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuAppearance.themed;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.BACK;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.CONTENT;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.GUIDE;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.NEXT;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.PREVIOUS;
import static dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.SIZE;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.Choice;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.Filter;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.Options;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.Row;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenuLayout.Slice;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Amount;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Entry;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Kind;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.MoveRejected;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.View;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** 個人倉庫の画面と操作の受付。表示した版の移動要求を接続側の処理へ渡す。 */
public final class StorageMenus {
    public record Transfer(View shown, Kind source, UUID entryId, Amount amount, UUID operationId) {}

    /** moved は手元の所持品に反映した移動量。読込結果では 0。 */
    public record Result(View view, long moved) {}

    /** 読込は change=null。終端コールバックはプレイヤーの画面を操作できるスレッドで実行する。 */
    @FunctionalInterface
    public interface Dispatch {
        void submit(Player player, Transfer change, Consumer<Result> success, Consumer<Exception> failure);
    }

    /** 下段の正規化済みスロットに現に表示した、既存バッグ・ホットバーの所持行だけを返す。 */
    @FunctionalInterface
    public interface NativeSource {
        InventoryStore.Entry resolve(Player player, int minestomSlot);
    }

    @FunctionalInterface
    public interface Messenger {
        void send(Player player, String key, Component... args);
    }

    private static final Tag<Screen> SCREEN = Tag.Transient("astralrecord.storage_screen");
    private static final Tag<Options> PREFERENCES = Tag.Transient("astralrecord.storage_preferences");
    private static final Tag<GuiQuantityMode> QUANTITY_MODE = Tag.Transient("astralrecord.storage_qty_mode");

    private final Dispatch dispatch;
    private final NativeSource nativeSource;
    private final Messenger messages;
    private final Consumer<Player> saveOnClose;

    public StorageMenus(Dispatch dispatch, NativeSource nativeSource, Messenger messages, Consumer<Player> saveOnClose) {
        this.dispatch = Objects.requireNonNull(dispatch);
        this.nativeSource = Objects.requireNonNull(nativeSource);
        this.messages = Objects.requireNonNull(messages);
        this.saveOnClose = Objects.requireNonNull(saveOnClose);
    }

    private record Listing(View view, Options options, List<Row> rows) {
        Listing(View view, Options options) {
            this(view, options, StorageMenuLayout.visible(StorageMenuLayout.rows(view), options));
        }
    }

    private record Contents(Listing listing, Slice<Row> rows) {}

    private static final class Visit {
        final BooleanSupplier currentCharacter;
        boolean ended;
        boolean changingPage;

        Visit(BooleanSupplier currentCharacter) {
            this.currentCharacter = currentCharacter;
        }
    }

    private static final class Screen {
        final Player player;
        final boolean packReady;
        final Visit visit;
        final Contents contents;
        final Map<Integer, Runnable> controls = new HashMap<>();
        final AtomicBoolean pending = new AtomicBoolean();

        Screen(Player player, boolean packReady, Visit visit, Contents contents) {
            this.player = player;
            this.packReady = packReady;
            this.visit = visit;
            this.contents = contents;
        }
    }

    private record OpenPage(ActionMenu physical, ActionMenu logical, Screen screen) {
        boolean current() {
            return !screen.visit.ended && screen.visit.currentCharacter.getAsBoolean() && screen.player.isOnline()
                    && screen.player.getOpenInventory() == physical
                    && BedrockInventoryBridge.logical(physical) == logical
                    && logical.getTag(SCREEN) == screen;
        }
    }

    /** 所持品を非同期で読み込む場合だけロード画面を開く。 */
    public void open(Player player, boolean packReady, BooleanSupplier stillNear) {
        open(player, packReady, stillNear, () -> true);
    }

    public void open(Player player, boolean packReady, BooleanSupplier stillNear, BooleanSupplier currentCharacter) {
        if (!player.isOnline() || !currentCharacter.getAsBoolean() || !stillNear.getAsBoolean()) return;
        var old = openPage(player);
        if (old != null) {
            if (old.screen().visit.currentCharacter.getAsBoolean()) return;
            player.closeInventory();
            if (player.getOpenInventory() != null) return;
        }
        AbstractInventory origin = BedrockInventoryBridge.page(player.getOpenInventory());
        class Opening {
            OpenPage loadingPage;
            boolean finished;

            boolean acceptReply() {
                if (finished) return false;
                finished = true;
                return player.isOnline() && currentCharacter.getAsBoolean() && (loadingPage == null
                        ? BedrockInventoryBridge.page(player.getOpenInventory()) == origin
                        : loadingPage.current());
            }
        }
        var opening = new Opening();
        var visit = new Visit(currentCharacter);
        dispatch.submit(player, null, result -> {
            if (!opening.acceptReply()) return;
            if (!stillNear.getAsBoolean()) {
                if (opening.loadingPage != null) player.closeInventory();
                return;
            }
            Options options = player.getTag(PREFERENCES);
            showList(player, packReady, visit, new Listing(result.view(), options == null ? Options.DEFAULT : options), 0);
            if (opening.loadingPage == null) GuiSound.OPEN.play(player);
        }, failure -> {
            if (!opening.acceptReply()) return;
            if (opening.loadingPage != null) fail(opening.loadingPage, "storage_open_error");
            else {
                messages.send(player, "storage_open_error");
                GuiSound.DENY.play(player);
            }
        });
        if (opening.finished) return;
        var screen = new Screen(player, packReady, visit, null);
        var loading = menu(screen, "ストレージ", NamedTextColor.GOLD);
        loading.setItemStack(22, processing("倉庫を読み込んでいます"));
        ActionMenu displayed = BedrockInventoryBridge.open(player, loading);
        if (displayed == null) opening.finished = true;
        else {
            opening.loadingPage = new OpenPage(displayed, loading, screen);
            GuiSound.OPEN.play(player);
        }
    }

    /** 共有メニューや既存所持品のクリック処理より先に呼ぶ。倉庫であれば全入力を消費する。 */
    public boolean click(InventoryPreClickEvent event) {
        OpenPage open = openPage(event.getPlayer());
        if (open == null) return false;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        Screen screen = open.screen();
        if (!screen.visit.currentCharacter.getAsBoolean()) {
            screen.player.closeInventory();
            return true;
        }
        if (cancelled || screen.pending.get() || !open.current()) return true;

        Amount amount = amount(event.getClick(), quantityMode(screen.player));
        int slot = event.getSlot();
        if (slot < 0) return true;
        if (amount == null) {
            boolean content = event.getInventory() == open.physical() && slot < CONTENT;
            boolean owned = event.getInventory() == screen.player.getInventory() && slot < 36;
            if (screen.contents != null && (content || owned)) GuiSound.DENY.play(screen.player);
            return true;
        }
        if (event.getInventory() == open.physical()) {
            Runnable control = screen.controls.get(slot);
            if (control != null) {
                control.run();
            } else if (screen.contents != null && slot < CONTENT) {
                List<Row> shown = screen.contents.rows().items();
                if (slot < shown.size()) move(open, shown.get(slot).entry(), amount);
                else GuiSound.DENY.play(screen.player);
            } else if (slot < SIZE && !screen.controls.isEmpty()) {
                boolean plainClick = amount == Amount.ONE || amount == Amount.HALF;
                (plainClick ? GuiSound.DUMMY : GuiSound.DENY).play(screen.player);
            }
        } else if (event.getInventory() == screen.player.getInventory()
                && screen.contents != null && slot < 36) {
            deposit(open, slot, amount);
        }
        return true;
    }

    /** 閉じる音はクライアント操作だけ。保存は別画面への移動でも要求する。 */
    public void close(InventoryCloseEvent event) {
        OpenPage open = openPage(event.getPlayer());
        if (open == null || event.getInventory() != open.physical()) return;
        if (!open.screen().visit.changingPage) endVisit(open.screen(), event.isFromClient());
    }

    private void endVisit(Screen screen, boolean playClose) {
        if (screen.visit.ended) return;
        screen.visit.ended = true;
        if (playClose) GuiSound.CLOSE.play(screen.player);
        saveOnClose.accept(screen.player);
    }

    private static GuiQuantityMode quantityMode(Player player) {
        GuiQuantityMode mode = player.getTag(QUANTITY_MODE);
        return mode == null ? GuiQuantityMode.ONE : mode;
    }

    static Amount amount(Click click) {
        return amount(click, GuiQuantityMode.ONE);
    }

    static Amount amount(Click click, GuiQuantityMode mode) {
        return switch (ActionMenu.normalizeClick(click)) {
            case Click.Left ignored -> switch (mode) {
                case ONE -> Amount.ONE;
                case HALF -> Amount.HALF;
                case STACK -> Amount.STACK;
                case ALL -> Amount.ALL;
            };
            case Click.Right ignored -> Amount.HALF;
            case Click.LeftShift ignored -> Amount.STACK;
            case Click.RightShift ignored -> Amount.ALL;
            default -> null;
        };
    }

    private void deposit(OpenPage open, int slot, Amount amount) {
        Screen screen = open.screen();
        InventoryStore.Entry nativeEntry = nativeSource.resolve(screen.player, slot);
        if (!open.current()) return;
        if (nativeEntry == null) {
            GuiSound.DENY.play(screen.player);
            return;
        }
        Kind from = slot < 9 ? Kind.HOTBAR : Kind.BAG;
        View view = screen.contents.listing().view();
        Entry entry = view.entries(from).stream()
                .filter(candidate -> candidate.id().equals(nativeEntry.id()))
                .findFirst().orElse(null);
        if (entry == null || !from.name().equals(nativeEntry.container())
                || !Objects.equals(entry.slot(), nativeEntry.slot())
                || !Objects.equals(entry.updatedAt(), nativeEntry.updatedAt())) {
            fail(open, "storage_conflict");
            return;
        }
        move(open, entry, amount);
    }

    private void move(OpenPage open, Entry entry, Amount amount) {
        Screen screen = open.screen();
        Listing old = screen.contents.listing();
        var transfer = new Transfer(old.view(), entry.kind(), entry.id(), amount, UUID.randomUUID());
        if (!open.current() || !screen.pending.compareAndSet(false, true)) return;
        dispatch.submit(screen.player, transfer,
                updated -> saved(open, entry, updated),
                failure -> rejected(open, failure));
    }

    private void saved(OpenPage open, Entry entry, Result result) {
        if (!open.current()) return;
        Screen screen = open.screen();
        screen.pending.set(false);
        Listing old = screen.contents.listing();
        View updated = result.view();
        if (!old.view().accountId().equals(updated.accountId())) {
            fail(open, "storage_transfer_error");
            return;
        }
        if (entry.kind() == Kind.STORAGE && result.moved() > 0) {
            var row = StorageMenuLayout.storedRow(entry, old.view().item(entry.itemId()));
            if (row != null) {
                messages.send(screen.player, "P_5253", StorageMenuAppearance.itemName(row),
                        Component.text(result.moved()));
            }
        }
        showList(screen.player, screen.packReady, screen.visit, new Listing(updated, old.options()), screen.contents.rows().index());
        GuiSound.SELECT.play(screen.player);
    }

    private void rejected(OpenPage open, Exception failure) {
        if (!open.current()) return;
        if (!(failure instanceof MoveRejected)) {
            fail(open, "storage_transfer_error");
            return;
        }
        Screen screen = open.screen();
        GuiSound.DENY.play(screen.player);
        screen.pending.set(false);
    }

    private void fail(OpenPage open, String key) {
        if (!open.current()) return;
        Screen screen = open.screen();
        messages.send(screen.player, key);
        GuiSound.DENY.play(screen.player);
        screen.player.closeInventory();
    }

    private void showList(Player player, boolean packReady, Visit visit, Listing listing, int requested) {
        // 拡張トークンが減った場合も、すでに収納した行を取り出せるよう一覧に残す。
        var rows = StorageMenuLayout.page(listing.rows(), requested);
        var screen = new Screen(player, packReady, visit, new Contents(listing, rows));
        var menu = menu(screen, "ストレージ " + (rows.index() + 1) + "/" + rows.total(), NamedTextColor.GOLD);
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        for (int slot = 0; slot < rows.items().size(); slot++) {
            Row row = rows.items().get(slot);
            var instanceId = row.entry().instanceId();
            var individual = instanceId == null ? null : listing.view().inventory().equipmentInstance(instanceId);
            menu.setItemStack(slot, StorageMenuAppearance.storedItem(row, individual, packReady && !bedrock, bedrock,
                    listing.view()::item, listing.view()::characterClass));
        }
        navigation(screen, menu, rows, next -> showList(player, packReady, visit, listing, next));
        for (Filter filter : Filter.values()) {
            menu.setItemStack(filter.slot, filterButton(filter, listing.options()));
            screen.controls.put(filter.slot, () -> {
                GuiSound.SELECT.play(player);
                List<String> tags = filter == Filter.TAG ? listing.view().tags() : List.of();
                showChoices(screen, filter, filter.choices(tags), 0);
            });
        }
        GuiQuantityMode mode = quantityMode(player);
        ItemStack guideIcon = InventoryMenusPaperArt.icon("guide",
                control(Material.KNOWLEDGE_BOOK, "操作数量: " + mode.japaneseLabel() + "（ガイド）", NamedTextColor.YELLOW,
                        text("クリックでこのボタンの操作数量を切替", NamedTextColor.GOLD),
                        text("1個 → 半分 → 1スタック → 全部", NamedTextColor.GRAY),
                        text("下の所持品クリックで収納 / 上クリックで取り出し", NamedTextColor.GRAY),
                        text("Java版補助: 右=半分 / Shift+左=1スタック / Shift+右=全部", NamedTextColor.DARK_GRAY),
                        text("容量: 最大 " + listing.view().maxPages() + "ページ", NamedTextColor.AQUA)))
                .with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item");
        menu.setItemStack(GUIDE, mode == GuiQuantityMode.ONE ? guideIcon
                : guideIcon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true));
        screen.controls.put(GUIDE, () -> {
            player.setTag(QUANTITY_MODE, quantityMode(player).next());
            GuiSound.TOGGLE.play(player);
            showList(player, packReady, visit, listing, rows.index());
        });
        menu.setItemStack(BACK, GuiChrome.closeItem(
                Component.text("閉じる", NamedTextColor.RED),
                Component.text("ストレージを閉じます", NamedTextColor.GRAY)));
        screen.controls.put(BACK, () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        show(player, menu);
    }

    private void showChoices(Screen origin, Filter filter, List<Choice> choices, int requested) {
        Player player = origin.player;
        boolean packReady = origin.packReady;
        Listing listing = origin.contents.listing();
        Options options = listing.options();
        var screen = new Screen(player, packReady, origin.visit, null);
        var menu = menu(screen, filter.label + "を選択", filter.color);
        menu.useListPagedPanel();
        var page = StorageMenuLayout.page(choices, requested);
        for (int slot = 0; slot < page.items().size(); slot++) {
            Choice choice = page.items().get(slot);
            boolean selected = Objects.equals(choice.id(), options.selected(filter));
            String prefix = selected ? "✔ " : "";
            var item = control(choice.icon(), prefix + choice.label(), selected ? NamedTextColor.GREEN : filter.color,
                    text(selected ? "選択中" : "クリックで適用", NamedTextColor.GRAY));
            if (filter == Filter.DIRECTION) item = themed(directionIcon(choice.id()), item);
            menu.setItemStack(slot, selected ? item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true) : item);
            screen.controls.put(slot, () -> {
                GuiSound.SELECT.play(player);
                Options updated = options.select(filter, choice.id());
                player.setTag(PREFERENCES, updated);
                showList(player, packReady, origin.visit, new Listing(listing.view(), updated), 0);
            });
        }
        navigation(screen, menu, page, next -> showChoices(origin, filter, choices, next));
        menu.setItemStack(BACK, GuiChrome.backItem(
                Component.text("ストレージに戻る", NamedTextColor.WHITE),
                Component.text("クリックして戻ります", NamedTextColor.GRAY)));
        screen.controls.put(BACK, () -> {
            GuiSound.SELECT.play(player);
            showList(player, packReady, origin.visit, listing, origin.contents.rows().index());
        });
        show(player, menu);
    }

    private static ItemStack filterButton(Filter filter, Options options) {
        String selected = options.selected(filter);
        String label = StorageMenuLayout.label(filter, selected);
        var item = control(filter.icon, filter.label + " ┃ " + label, filter.color,
                text("クリックして" + filter.label + "を選択", NamedTextColor.GRAY));
        return switch (filter) {
            case DIRECTION -> themed(directionIcon(selected), item);
            case CATEGORY, RARITY, TAG -> selected == null ? item : item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            case SORT -> item;
        };
    }

    private static String directionIcon(String direction) {
        return "asc".equals(direction) ? "up" : "down";
    }

    private static void navigation(Screen screen, ActionMenu menu, Slice<?> page, Consumer<Integer> select) {
        navigationButton(screen, menu, PREVIOUS, page.index() - 1, page.total(), "previous", "前のページ", select);
        navigationButton(screen, menu, NEXT, page.index() + 1, page.total(), "next", "次のページ", select);
    }

    private static void navigationButton(Screen screen, ActionMenu menu, int slot, int target, int total,
                                         String role, String label, Consumer<Integer> select) {
        boolean enabled = target >= 0 && target < total;
        menu.setItemStack(slot, themed(enabled ? role : "disabled",
                control(Material.PLAYER_HEAD, enabled ? label : "移動できません",
                        enabled ? NamedTextColor.WHITE : NamedTextColor.GRAY,
                        text(enabled ? (target + 1) + " / " + total : "移動先のページがありません", NamedTextColor.GRAY))));
        screen.controls.put(slot, () -> {
            if (enabled) {
                GuiSound.PAGE.play(screen.player);
                select.accept(target);
            } else GuiSound.DENY.play(screen.player);
        });
    }

    private ActionMenu menu(Screen screen, String title, NamedTextColor color) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text(title, color));
        menu.setTag(SCREEN, screen);
        BedrockInventoryBridge.onReplace(menu, () -> {
            OpenPage current = openPage(screen.player);
            if (current == null || current.screen().visit != screen.visit) endVisit(screen, false);
        });
        ItemStack[] items = new ItemStack[SIZE];
        Arrays.fill(items, panel());
        menu.copyContents(items);
        return menu;
    }

    private void show(Player player, ActionMenu menu) {
        OpenPage previous = openPage(player);
        if (previous != null && previous.physical() == previous.logical()
                && previous.physical().getTitle().equals(menu.getTitle())) {
            previous.logical().setTag(SCREEN, menu.getTag(SCREEN));
            previous.logical().copyContents(menu.getItemStacks());
            return;
        }
        Screen next = menu.getTag(SCREEN);
        if (previous != null && previous.physical() != previous.logical()
                && previous.screen().visit == next.visit && sameListingPage(previous.screen(), next)) {
            // 入出庫による同じ一覧の再描画。統合版のウィンドウとカーソルはそのまま保持する。
            previous.logical().setTag(SCREEN, next);
            previous.logical().copyContents(menu.getItemStacks());
            BedrockInventoryBridge.refresh(player, previous.logical());
            return;
        }
        if (previous == null || previous.screen().visit != next.visit) {
            BedrockInventoryBridge.open(player, menu);
            return;
        }
        // カーソルに物がある統合版では、倉庫内の遷移でも物理ウィンドウを一度閉じる。
        next.visit.changingPage = true;
        try {
            BedrockInventoryBridge.open(player, menu);
        } finally {
            next.visit.changingPage = false;
            OpenPage current = openPage(player);
            if (current == null || current.screen().visit != next.visit) endVisit(next, false);
        }
    }

    private static boolean sameListingPage(Screen current, Screen next) {
        if (current.contents == null || next.contents == null) return false;
        var from = current.contents;
        var to = next.contents;
        return from.rows().index() == to.rows().index()
                && from.listing().options().equals(to.listing().options())
                && from.listing().view().accountId().equals(to.listing().view().accountId());
    }

    private static OpenPage openPage(Player player) {
        if (!(player.getOpenInventory() instanceof ActionMenu menu)) return null;
        ActionMenu logical = BedrockInventoryBridge.logical(menu);
        Screen screen = logical.getTag(SCREEN);
        return screen != null && screen.player == player ? new OpenPage(menu, logical, screen) : null;
    }

    private static ItemStack panel() {
        return GuiChrome.panelPane();
    }

    private static ItemStack processing(String label) {
        return themed("processing", control(Material.CLOCK, label, NamedTextColor.YELLOW));
    }
}
