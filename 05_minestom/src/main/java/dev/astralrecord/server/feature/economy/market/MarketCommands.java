package dev.astralrecord.server.feature.economy.market;

import static dev.astralrecord.server.feature.economy.market.MarketMenus.number;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.economy.market.MarketMenus.BackDestination;
import dev.astralrecord.server.feature.economy.market.MarketService.Listing;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** マーケットの操作をキャラクターの保存キューに接続します。 */
public final class MarketCommands {
    private final AstralApi api;
    private final EconomySettlement economy;
    private final PlayerSessions sessions;
    private final MarketService market;
    private final MarketMenus menus;
    /** 保留がなかった接続は、次の Web 購入の確認をこの時間だけ遅らせる。 */
    private static final long WEB_IDLE_NANOS = TimeUnit.SECONDS.toNanos(20);
    /** 同じ時刻に参加した接続の確認が同じ周期に集まらないよう、待ち時間に足す最大幅。 */
    private static final long WEB_JITTER_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final ConcurrentHashMap<Player, Context> webInFlight = new ConcurrentHashMap<>();
    private static final Tag<Integer> PRICE_MULTIPLIER = Tag.Transient("astralrecord.market_price_mult");
    private static final Tag<Integer> QUANTITY_STEP = Tag.Transient("astralrecord.market_qty_step");
    /** 接続ごとの次回確認時刻。未登録、または別のキャラクター向けの時刻なら次の周期で確認する。 */
    private final ConcurrentHashMap<Player, WebDue> webDue = new ConcurrentHashMap<>();
    private Task webPolling;
    private volatile boolean closing;

    private record Context(Player player, PlayerSessions.Session session, UUID account, long generation, String language) {}

    /** {@code at} は {@link System#nanoTime()} 基準。同じ接続でキャラクターが替わった後は使わない。 */
    private record WebDue(UUID account, long generation, long at) {
        public boolean waiting(Context context, long now) {
            return account.equals(context.account()) && generation == context.generation() && now - at < 0;
        }
    }

    private static final class Denied extends IOException {
        private final String key;

        public Denied(String key) {
            super(key);
            this.key = key;
        }
    }

    public MarketCommands(AstralApi api, EconomySettlement economy, PlayerSessions sessions) throws IOException {
        this.api = api;
        this.economy = economy;
        this.sessions = sessions;
        market = new MarketService(api);
        menus = new MarketMenus(api.messages().withPackagedJapaneseFallback());
    }

    public void register(AdminCommandAccess access) {
        var command = new Command("market");
        command.setCondition(access.condition(false));
        command.setDefaultExecutor((sender, input) -> {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(api.messages().system("ja", "player_only"));
                return;
            }
            var context = context(player);
            if (context == null) {
                unavailable(player);
                return;
            }
            var origin = BedrockInventoryBridge.page(player.getOpenInventory());
            access.run(player, "market_command_denied", "market_unavailable", session -> {
                if (shown(context, origin)) openMarket(context);
            });
        });
        MinecraftServer.getCommandManager().register(command);
    }

    public void openFromNpc(Player player) {
        var context = context(player);
        if (context == null) unavailable(player);
        else openMarket(context);
    }

    private void openMarket(Context context) {
        // マーケットを開いた接続は、待ち時間を打ち切って次の周期で Web 購入を確認する。
        webDue.remove(context.player());
        browse(context, false, 1);
        GuiSound.OPEN.play(context.player());
    }

    private Context context(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !character.gameplay() || session.joining || session.transferring || session.reloading)
            return null;
        return new Context(player, session, character.accountId(), session.characterGeneration, session.language);
    }

    private boolean current(Context context) {
        var session = context.session();
        var character = session.character;
        return !closing && sessions.isCurrent(context.player(), session) && context.player().isOnline()
                && session.characterGeneration == context.generation()
                && !session.joining && !session.transferring && !session.reloading && character != null
                && character.gameplay() && context.account().equals(character.accountId());
    }

    private boolean shown(Context context, AbstractInventory menu) {
        return current(context) && BedrockInventoryBridge.page(context.player().getOpenInventory()) == menu;
    }

    private boolean open(Context context, ActionMenu menu) {
        return current(context) && BedrockInventoryBridge.open(context.player(), menu) != null;
    }

    private void browse(Context context, boolean own, int page) {
        var loading = menus.loading(context.language());
        if (!open(context, loading)) return;
        economy.read(context.player(), view -> {
            if (!shown(context, loading)) return;
            economy.queryAfterFlush(context.player(), () -> market.listings(context.account(), own, page), result -> {
                if (!shown(context, loading)) return;
                var latest = context.session().inventory.view();
                var currentView = latest != null && context.account().equals(latest.accountId()) ? latest : view;
                if (page > 1 && result.listings().isEmpty()) browse(context, own, 1);
                else renderListings(context, currentView, own, page, result);
            }, failure -> closeOnFailure(context, loading, failure));
        }, failure -> closeOnFailure(context, loading, failure));
    }

    private void renderListings(Context context, View view, boolean own, int page, MarketService.Page result) {
        String lang = context.language();
        var menu = menus.listingPage(lang, own, page, result);
        if (own) control(context, menu, 4, Material.CHEST, "market_create", () -> selectSource(context, page, 1));
        else control(context, menu, 4, Material.CLOCK, "market_refresh", () -> browse(context, false, page));
        var definitions = economy.definitions(context.player());
        for (int i = 0; i < result.listings().size(); i++) {
            var listing = result.listings().get(i);
            menu.button(9 + i, menus.listing(context.player(), lang, definitions, context.session().guiPackReady,
                    listing, own), () -> chooseListing(context, listing, own, page, menu));
        }
        if (page > 1) pageButton(context, menu, 45, true, page - 1, () -> browse(context, own, page - 1));
        control(context, menu, 46, Material.COMPASS, "market_browse", () -> browse(context, false, 1));
        control(context, menu, 47, Material.WRITABLE_BOOK, "market_own", () -> browse(context, true, 1));
        GuiChrome.closeButton(menu, 49, context.player(),
                api.messages().component(lang, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                api.messages().component(lang, "gui_close_help").color(NamedTextColor.GRAY));
        menu.setItemStack(50, menus.summary(lang, GoldCurrency.balance(view), result));
        if (result.hasNext()) pageButton(context, menu, 53, false, page + 1, () -> browse(context, own, page + 1));
        open(context, menu);
    }

    private void chooseListing(Context context, Listing listing, boolean own, int page, ActionMenu origin) {
        if (!shown(context, origin)) return;
        if (!own && context.account().equals(listing.seller())) {
            GuiSound.DENY.play(context.player());
            send(context, "market_self");
            return;
        }
        economy.read(context.player(), view -> {
            if (!shown(context, origin)) return;
            if (!own) purchaseConfirmation(context, view, listing, page, 1);
            else if (listing.claimable()) claimConfirmation(context, view, listing, page);
            else if (listing.returnable()) cancelConfirmation(context, view, listing, page);
        }, failure -> {
            if (shown(context, origin)) failed(context, failure);
        });
    }

    private void selectSource(Context context, int ownPage, int page) {
        var loading = menus.loading(context.language());
        if (!open(context, loading)) return;
        economy.read(context.player(), view -> {
            if (!shown(context, loading)) return;
            var definitions = economy.definitions(context.player());
            var available = MarketInventory.candidates(view, definitions);
            int start = (page - 1) * MarketService.PAGE_SIZE;
            var menu = menus.menu(context.language(), "market_source_title", true);
            int end = Math.min(start + MarketService.PAGE_SIZE, available.size());
            for (int i = start; i < end; i++) {
                var row = available.get(i);
                var icon = menus.owned(context.player(), context.language(), definitions, row, view.equipmentInstance(row.instanceId()),
                        context.session().guiPackReady);
                menu.button(9 + i - start, icon, () -> quote(context, view, row.id(), ownPage, page));
            }
            if (available.isEmpty()) menu.setItemStack(22, menus.icon(context.language(), Material.PAPER, "market_no_items"));
            if (page > 1) pageButton(context, menu, 45, true, page - 1,
                    () -> selectSource(context, ownPage, page - 1));
            if (end < available.size()) pageButton(context, menu, 53, false, page + 1,
                    () -> selectSource(context, ownPage, page + 1));
            back(context, menu, 49, BackDestination.OWN_LISTINGS, () -> browse(context, true, ownPage));
            open(context, menu);
        }, failure -> closeOnFailure(context, loading, failure));
    }

    private void quote(Context context, View view, UUID source, int ownPage, int sourcePage) {
        var selection = MarketInventory.selection(view, economy.definitions(context.player()), source);
        if (selection == null) {
            GuiSound.DENY.play(context.player());
            send(context, "market_item_denied");
            return;
        }
        var loading = menus.loading(context.language());
        if (!open(context, loading)) return;
        economy.query(context.player(), () -> market.quote(context.account(), selection), quote -> {
            if (shown(context, loading)) listingConfirmation(context, view,
                    new Draft(selection, quote, ownPage, sourcePage, 1, Math.max(selection.minPrice(), quote.suggested())));
        }, failure -> {
            if (shown(context, loading)) listingConfirmation(context, view,
                    new Draft(selection, null, ownPage, sourcePage, 1, selection.minPrice()));
        });
    }

    private record Draft(MarketInventory.Selection selection, MarketService.Quote quote, int ownPage,
                         int sourcePage, long quantity, long price) {
        public long maximumPrice() {
            return Long.MAX_VALUE / quantity;
        }

        public Draft quantity(long amount) {
            return new Draft(selection, quote, ownPage, sourcePage, amount, Math.min(price, Long.MAX_VALUE / amount));
        }

        public Draft price(long value) {
            return new Draft(selection, quote, ownPage, sourcePage, quantity,
                    Math.clamp(value, selection.minPrice(), maximumPrice()));
        }
    }

    private void listingConfirmation(Context context, View view, Draft draft) {
        String lang = context.language();
        var menu = menus.menu(lang, "market_listing_title", false);
        var row = draft.selection().item();
        var definitions = economy.definitions(context.player());
        menu.setItemStack(13, menus.draft(context.player(), lang, definitions, row,
                view.equipmentInstance(row.instanceId()), context.session().guiPackReady, draft.quantity()));
        quantityControls(context, menu, draft.quantity(), draft.selection().maxQuantity(),
                amount -> listingConfirmation(context, view, draft.quantity(amount)));
        var price = menus.draftPrice(lang, draft.price(), draft.quantity(), draft.selection().minPrice(),
                draft.maximumPrice(), draft.quote(), true);
        menu.button(15, price, () -> editPrice(context, view, draft, 0));
        back(context, menu, 21, BackDestination.ITEM_SELECTION, GuiSound.CANCEL,
                () -> selectSource(context, draft.ownPage(), draft.sourcePage()));
        control(context, menu, 23, "confirm", Material.LIME_CONCRETE, "market_create_confirm", GuiSound.CONFIRM,
                () -> submit(context, view,
                (before, operation) -> {
                    var selection = MarketInventory.selection(before, definitions, row.id());
                    if (selection == null || draft.quantity() > selection.maxQuantity()
                            || draft.price() < selection.minPrice()) throw new Denied("market_item_denied");
                    return market.create(operation, before.accountId(), selection, selection.sources(draft.quantity()),
                            draft.quantity(), draft.price());
                }, "market_created", true, draft.ownPage()), number(draft.price() * draft.quantity()));
        open(context, menu);
    }

    private void editPrice(Context context, View view, Draft draft, int group) {
        String lang = context.language();
        var menu = menus.menu(lang, "market_price_title", false);
        long step = switch (group) {
            case 1 -> 100_000L;
            case 2 -> 10_000_000_000L;
            case 3 -> 1_000_000_000_000_000L;
            default -> 1L;
        };
        int digits = group == 3 ? 4 : 5;
        for (int i = 0; i < digits; i++) {
            long value = step;
            if (value > draft.maximumPrice()) break;
            priceControl(context, menu, i, false, value, draft, price -> editPrice(context, view, draft.price(price), group));
            priceControl(context, menu, 9 + i, true, value, draft, price -> editPrice(context, view, draft.price(price), group));
            if (i + 1 < digits) step *= 10;
        }
        menu.setItemStack(7, menus.draftPrice(lang, draft.price(), draft.quantity(), draft.selection().minPrice(),
                draft.maximumPrice(), draft.quote(), false));
        if (group > 0) pageButton(context, menu, 18, true, group,
                () -> editPrice(context, view, draft, group - 1));
        if (group < 3) pageButton(context, menu, 26, false, group + 2,
                () -> editPrice(context, view, draft, group + 1));
        control(context, menu, 20, Material.PAPER, "market_minimum",
                () -> editPrice(context, view, draft.price(draft.selection().minPrice()), group));
        int mult = priceMultiplier(context.player());
        var multIcon = InventoryMenusPaperArt.icon("settings",
                menus.icon(lang, Material.COMPARATOR, "gui_mult_title", Component.text(mult))
                        .withLore(List.of(menus.text(lang, "gui_mult_cycle"),
                                menus.text(lang, "gui_mult_shortcuts"))));
        if (mult != 1) multIcon = multIcon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        menu.button(21, multIcon, () -> {
            if (!shown(context, menu)) return;
            int next = switch (priceMultiplier(context.player())) {
                case 1 -> 5;
                case 5 -> 10;
                default -> 1;
            };
            context.player().setTag(PRICE_MULTIPLIER, next);
            GuiSound.TOGGLE.play(context.player());
            editPrice(context, view, draft, group);
        });
        if (draft.quote() != null) control(context, menu, 22, Material.GOLD_NUGGET, "market_suggested",
                () -> editPrice(context, view, draft.price(draft.quote().suggested()), group));
        var confirm = InventoryMenusPaperArt.icon("confirm", menus.icon(lang, Material.LIME_CONCRETE, "market_price_done"));
        menu.button(24, confirm, () -> {
            if (!shown(context, menu)) return;
            GuiSound.SELECT.play(context.player());
            listingConfirmation(context, view, draft);
        });
        open(context, menu);
    }

    private void priceControl(Context context, ActionMenu menu, int slot, boolean increase, long step, Draft draft,
                              LongConsumer change) {
        String lang = context.language();
        long gap = increase ? draft.maximumPrice() - draft.price() : draft.price() - draft.selection().minPrice();
        var button = InventoryMenusPaperArt.icon(increase ? "increase" : "decrease",
                menus.icon(lang, increase ? Material.LIME_CONCRETE : Material.RED_CONCRETE,
                        increase ? "market_add" : "market_subtract", number(step))
                        .withLore(menus.text(lang, "market_price_multiplier")));
        menu.buttonClick(slot, button, click -> {
            if (!shown(context, menu)) return;
            int selected = priceMultiplier(context.player());
            long multiplier = shift(click) ? 10 : click instanceof Click.Right ? 5 : selected;
            long delta = step > gap / multiplier ? gap : step * multiplier;
            change.accept(increase ? draft.price() + delta : draft.price() - delta);
        });
    }

    private void purchaseConfirmation(Context context, View view, Listing listing, int page, long quantity) {
        long max = listing.unitPrice() > 0
                ? Math.min(Math.min(listing.remaining(), Integer.MAX_VALUE), Long.MAX_VALUE / listing.unitPrice()) : 0;
        if (max < 1 || listing.expired()) {
            send(context, "market_stale");
            browse(context, false, page);
            return;
        }
        String lang = context.language();
        var menu = menus.menu(lang, "market_purchase_title", false);
        showListing(context, menu, listing, false);
        long total = listing.unitPrice() * quantity;
        var definitions = economy.definitions(context.player());
        menu.setItemStack(15, menus.icon(lang, Material.GOLD_INGOT, "market_unit_price", number(listing.unitPrice()))
                .withLore(menus.text(lang, "market_price_total", number(total)),
                        menus.text(lang, "market_balance", number(GoldCurrency.balance(view)))));
        quantityControls(context, menu, quantity, max,
                amount -> purchaseConfirmation(context, view, listing, page, amount));
        back(context, menu, 21, BackDestination.BROWSE, GuiSound.CANCEL, () -> browse(context, false, page));
        control(context, menu, 23, "confirm", Material.LIME_CONCRETE, "market_purchase_confirm", GuiSound.CONFIRM,
                () -> submit(context, view,
                (before, operation) -> {
                    if (GoldCurrency.balance(before) < total) throw new Denied("market_insufficient_gold");
                    if (!MarketInventory.canReceive(before, definitions, listing, quantity, true))
                        throw new Denied("market_full");
                    return market.purchase(listing, before.accountId(), operation, quantity);
                }, "market_purchased", false, page), number(total));
        open(context, menu);
    }

    private void cancelConfirmation(Context context, View view, Listing listing, int page) {
        boolean expired = listing.expired();
        var definitions = economy.definitions(context.player());
        var menu = menus.menu(context.language(), expired ? "market_expired_title" : "market_cancel_title", false);
        showListing(context, menu, listing, true);
        back(context, menu, 21, BackDestination.OWN_LISTINGS, GuiSound.CANCEL, () -> browse(context, true, page));
        control(context, menu, 23, "cancel", Material.RED_CONCRETE,
                expired ? "market_return_confirm" : "market_cancel_confirm", GuiSound.CANCEL,
                () -> {
                    if (listing.needsExpiryReconfirmation(expired, Instant.now())) {
                        cancelConfirmation(context, view, listing, page);
                        return;
                    }
                    submit(context, view, (before, operation) -> {
                        if (!MarketInventory.canReceive(before, definitions, listing, listing.remaining(), false))
                            throw new Denied("market_full");
                        return market.cancel(listing, before.accountId(), expired);
                    }, expired ? "market_returned" : "market_cancelled", true, page);
                });
        open(context, menu);
    }

    private void claimConfirmation(Context context, View view, Listing listing, int page) {
        var menu = menus.menu(context.language(), "market_claim_title", false);
        showListing(context, menu, listing, true);
        back(context, menu, 21, BackDestination.OWN_LISTINGS, GuiSound.CANCEL, () -> browse(context, true, page));
        control(context, menu, 23, "confirm", Material.LIME_CONCRETE, "market_claim_confirm", GuiSound.CONFIRM,
                () -> submit(context, view,
                (before, operation) -> market.claim(listing, before.accountId()), "market_claimed", true, page),
                number(listing.proceeds()));
        open(context, menu);
    }

    private void showListing(Context context, ActionMenu menu, Listing listing, boolean own) {
        menu.setItemStack(13, menus.listing(context.player(), context.language(), economy.definitions(context.player()),
                context.session().guiPackReady, listing, own));
    }

    private void quantityControls(Context context, ActionMenu menu, long quantity, long max, LongConsumer change) {
        String lang = context.language();
        int step = quantityStep(context.player());
        var qtyIcon = menus.icon(lang, Material.HOPPER, "market_quantity", number(quantity), number(max))
                .withLore(List.of(menus.text(lang, "gui_step_current", Component.text(step)),
                        menus.text(lang, "gui_step_cycle")));
        if (step != 1) qtyIcon = qtyIcon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        menu.button(11, qtyIcon, () -> {
            if (!shown(context, menu)) return;
            int next = quantityStep(context.player()) == 1 ? 16 : 1;
            context.player().setTag(QUANTITY_STEP, next);
            GuiSound.TOGGLE.play(context.player());
            change.accept(quantity);
        });
        if (quantity > 1) {
            quantityControl(context, menu, 10, false, quantity, max, change);
            control(context, menu, 9, "decrease", Material.RED_CONCRETE, "market_min_quantity", GuiSound.SELECT,
                    () -> change.accept(1));
        }
        if (quantity < max) {
            quantityControl(context, menu, 16, true, quantity, max, change);
            control(context, menu, 17, "increase", Material.LIME_CONCRETE, "market_max_quantity", GuiSound.SELECT,
                    () -> change.accept(max));
        }
    }

    private void quantityControl(Context context, ActionMenu menu, int slot, boolean increase, long quantity, long max,
                                 LongConsumer change) {
        var button = menus.quantityButton(context.language(), increase);
        menu.buttonClick(slot, button, click -> {
            if (!shown(context, menu)) return;
            int step = quantityStep(context.player());
            long delta = shift(click) ? 16 : step;
            change.accept(Math.clamp(increase ? quantity + delta : quantity - delta, 1, max));
        });
    }

    private static int priceMultiplier(Player player) {
        Integer value = player.getTag(PRICE_MULTIPLIER);
        return value == null ? 1 : value;
    }

    private static int quantityStep(Player player) {
        Integer value = player.getTag(QUANTITY_STEP);
        return value == null ? 1 : value;
    }

    private static boolean shift(Click click) {
        return click instanceof Click.LeftShift || click instanceof Click.RightShift;
    }

    private void back(Context context, ActionMenu menu, int slot, BackDestination destination, Runnable action) {
        back(context, menu, slot, destination, GuiSound.SELECT, action);
    }

    private void back(Context context, ActionMenu menu, int slot, BackDestination destination, GuiSound sound,
                      Runnable action) {
        menu.button(slot, menus.back(context.language(), destination), () -> {
            if (!shown(context, menu)) return;
            sound.play(context.player());
            action.run();
        });
    }

    private void pageButton(Context context, ActionMenu menu, int slot, boolean previous, int page, Runnable action) {
        menu.button(slot, menus.pageButton(context.language(), previous, page), () -> {
            if (!shown(context, menu)) return;
            GuiSound.PAGE.play(context.player());
            action.run();
        });
    }

    private void control(Context context, ActionMenu menu, int slot, Material type, String label, Runnable action,
                         Component... args) {
        var icon = menus.icon(context.language(), type, label, args);
        menu.button(slot, icon, () -> {
            if (shown(context, menu)) {
                GuiSound.SELECT.play(context.player());
                action.run();
            }
        });
    }

    private void control(Context context, ActionMenu menu, int slot, String role, Material type, String label,
                         GuiSound sound, Runnable action, Component... args) {
        var icon = InventoryMenusPaperArt.icon(role, menus.icon(context.language(), type, label, args));
        menu.button(slot, icon, () -> {
            if (shown(context, menu)) {
                sound.play(context.player());
                action.run();
            }
        });
    }

    private void submit(Context context, View view, EconomySettlement.ExternalChange<JsonObject> action,
                        String success, boolean own, int page) {
        var loading = menus.loading(context.language());
        if (!open(context, loading)) return;
        economy.external(context.player(), view, action, result -> {
            if (!current(context)) return;
            send(context, success);
            if ("market_purchased".equals(success)) {
                GuiSound.PURCHASE.play(context.player());
            } else GuiSound.SUCCESS.play(context.player());
            if (shown(context, loading)) browse(context, own, page);
        }, failure -> {
            if (!current(context)) return;
            failed(context, failure);
            if (shown(context, loading)) browse(context, own, page);
        });
    }

    public void startWebPurchasePolling() {
        if (webPolling != null) return;
        webPolling = MinecraftServer.getSchedulerManager().buildTask(this::pollWebPurchases)
                .delay(TaskSchedule.seconds(2)).repeat(TaskSchedule.seconds(2)).schedule();
    }

    public void shutdown() {
        closing = true;
        if (webPolling != null) webPolling.cancel();
        webInFlight.clear();
        webDue.clear();
    }

    /**
     * 2秒周期で呼ばれ、確認時刻を迎えた接続だけ保留中の Web 購入を照会する。
     * 参加・キャラクター切替の直後、マーケットを開いた直後、購入を処理した直後は次の周期で確認し、
     * 保留がなければ 20〜30 秒待つ。
     */
    public void pollWebPurchases() {
        if (closing) return;
        long now = System.nanoTime();
        webInFlight.values().removeIf(context -> !current(context));
        webDue.keySet().removeIf(player -> !player.isOnline());
        sessions.forEach((player, session) -> {
            var context = context(player);
            var view = session.inventory.view();
            if (context == null || view == null || !view.accountId().equals(context.account())) {
                webDue.remove(player);
                return;
            }
            var due = webDue.get(player);
            if (due != null && due.waiting(context, now) || webInFlight.putIfAbsent(player, context) != null) return;
            webDue.put(player, new WebDue(context.account(), context.generation(),
                    now + WEB_IDLE_NANOS + ThreadLocalRandom.current().nextLong(WEB_JITTER_NANOS)));
            economy.query(player, () -> market.pending(context.account()), pending -> {
                var purchase = pending.stream().filter(x -> context.account().equals(x.account()))
                        .findFirst().orElse(null);
                if (purchase == null || !ownsWebPoll(context)) {
                    clearWebPoll(context);
                    return;
                }
                var latest = session.inventory.view();
                if (latest == null || !context.account().equals(latest.accountId())) {
                    clearWebPoll(context);
                    return;
                }
                economy.external(player, latest, (before, operation) -> market.processWeb(purchase, before.playerId()),
                        ignored -> {
                            boolean show = ownsWebPoll(context);
                            // 残りの保留も続けて処理できるよう、次の周期で再確認する。
                            if (show) webDue.remove(player);
                            clearWebPoll(context);
                            if (show) send(context, "market_web_purchased");
                        }, failure -> clearWebPoll(context));
            }, failure -> clearWebPoll(context));
        });
    }

    private boolean ownsWebPoll(Context context) {
        return current(context) && webInFlight.get(context.player()) == context;
    }

    private void clearWebPoll(Context context) {
        webInFlight.computeIfPresent(context.player(), (player, active) -> active == context ? null : active);
    }

    private void unavailable(Player player) {
        api.messages().sendSystem(player, economy.language(player), "market_gameplay_required");
    }

    private void closeOnFailure(Context context, ActionMenu menu, Exception failure) {
        if (!shown(context, menu)) return;
        failed(context, failure);
        context.player().closeInventory();
    }

    private void failed(Context context, Exception failure) {
        GuiSound.DENY.play(context.player());
        if (failure instanceof Denied denied) send(context, denied.key);
        else if (failure instanceof AstralApi.CommerceRejected rejected) {
            String key = switch (rejected.code() == null ? "" : rejected.code()) {
                case "market.listing_slot_limit_exceeded" -> "market_limit";
                case "market.insufficient_gold" -> "market_insufficient_gold";
                case "market.price_guard_rejected" -> "market_price_too_low";
                case "market.listing_not_active", "market.listing_expired", "market.insufficient_listing_quantity",
                        "market.listing_not_found", "market.cancel_invalid_status" -> "market_stale";
                case "market.instance_protected", "market.quantity_shortage" -> "market_item_denied";
                default -> "market_rejected";
            };
            send(context, key);
        } else send(context, "market_unavailable");
    }

    private void send(Context context, String key) {
        api.messages().sendSystem(context.player(), context.language(), key);
    }
}
