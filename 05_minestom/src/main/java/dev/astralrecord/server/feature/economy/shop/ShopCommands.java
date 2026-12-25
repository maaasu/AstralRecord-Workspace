package dev.astralrecord.server.feature.economy.shop;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.economy.shop.ShopCatalog.Product;
import dev.astralrecord.server.feature.economy.shop.ShopCatalog.Shop;
import dev.astralrecord.server.feature.economy.shop.ShopSettlement.Quote;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemLoreReference;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.core.PlayerProfiles;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import java.util.function.BiConsumer;

/** 公開コマンドと NPC から同じショップの決済へ接続する。 */
public final class ShopCommands {
    private static final int PRODUCTS_PER_PAGE = 28;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final EconomySettlement settlement;
    private final MasterData masters;
    private final PlayerProfiles profiles;
    private final BiConsumer<Player, String> onPurchased;

    private record Page(View view, MasterData.Snapshot definitions, Shop shop) {}

    public enum Weapon {
        SWORD(11, Material.IRON_SWORD),
        HAMMER(13, Material.IRON_AXE),
        SPEAR(15, Material.TRIDENT),
        BOW(20, Material.BOW),
        SHORTBOW(22, Material.BOW),
        LONGBOW(24, Material.BOW),
        WAND(29, Material.STICK),
        STAFF(31, Material.BLAZE_ROD),
        OFFHAND(33, Material.SHIELD);

        public final int slot;
        public final Material icon;

        Weapon(int slot, Material icon) {
            this.slot = slot;
            this.icon = icon;
        }

        public String iconRole() {
            return "weapon_category_" + name().toLowerCase(Locale.ROOT);
        }
    }

    public ShopCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement) {
        this(api, sessions, settlement, null, null);
    }

    public ShopCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement,
                        MasterData masters, PlayerProfiles profiles) {
        this(api, sessions, settlement, masters, profiles, (player, entryId) -> {});
    }

    public ShopCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement,
                        MasterData masters, PlayerProfiles profiles, BiConsumer<Player, String> onPurchased) {
        this.api = api;
        this.sessions = sessions;
        this.settlement = settlement;
        this.masters = masters;
        this.profiles = profiles;
        this.onPurchased = onPurchased == null ? (player, entryId) -> {} : onPurchased;
    }

    public void register() {
        var command = new Command("shop");
        var name = StringArray("shopId");
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) {
                api.messages().sendSystemColored(player,
                        settlement.language(player), "command_usage", "usage", "/shop <shopId>");
            } else sender.sendMessage(api.messages().system("ja", "player_only"));
        });
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player player) open(player, String.join(" ", ctx.get(name)), false, () -> true, true);
            else sender.sendMessage(api.messages().system("ja", "player_only"));
        }, name);
        name.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            var session = sessions.get(player);
            if (session == null || session.character == null || !session.character.gameplay()
                    || session.joining || session.reloading || session.transferring) return;
            String input = suggestion.getInput();
            int start = input.indexOf(' ') + 1;
            String partial = input.substring(start);
            if (partial.endsWith("\0")) partial = partial.substring(0, partial.length() - 1);
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            String prefix = ShopCatalog.lookup(partial);
            var definitions = masters != null ? masters.snapshot() : settlement.definitions(player);
            ShopCatalog.suggestions(definitions).stream()
                    .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
        MinecraftServer.getCommandManager().register(command);
    }

    public void openFromNpc(Player player, String shopId, BooleanSupplier nearby) {
        open(player, shopId, true, nearby, true);
    }

    private void open(Player player, String input, boolean npc, BooleanSupplier nearby, boolean allowReload) {
        var stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
        settlement.read(player, view -> {
            if (!stillVisiting.getAsBoolean() || !nearby.getAsBoolean()) return;
            var definitions = settlement.definitions(player);
            var latest = masters == null ? null : masters.snapshot();
            // ログイン後にマスターデータが自動更新された場合は、ItemCommands と同じくセッション定義を同期してから開く。
            if (allowReload && latest != null && definitions != latest && profiles != null) {
                var session = sessions.get(player);
                if (session != null && session.character != null && session.character.gameplay()
                        && !session.joining && !session.reloading && !session.transferring
                        && !session.inventoryOperationPending()) {
                    var account = session.character.accountId();
                    profiles.reloadForMasterUpdate(player, session, () -> {
                        var current = sessions.get(player);
                        if (current == session && sessions.isCurrent(player, current) && player.isOnline()
                                && current.character != null && current.character.gameplay()
                                && Objects.equals(account, current.character.accountId())
                                && !current.joining && !current.reloading && !current.transferring
                                && player.getOpenInventory() == null && nearby.getAsBoolean()) {
                            open(player, input, npc, nearby, false);
                        }
                    });
                    return;
                }
            }
            Shop shop;
            try {
                shop = npc ? ShopCatalog.npcShop(definitions, input) : ShopCatalog.commandShop(definitions, input);
            } catch (RuntimeException invalidDefinition) {
                ServerExceptions.report("ShopCommands#open", invalidDefinition);
                tell(player, "shop_item_unavailable");
                return;
            }
            if (shop == null) {
                tell(player, "P_5930", Component.text(input));
                return;
            }
            var page = new Page(view, definitions, shop);
            var opened = shop.id().equals("weapon_craftsman_shop") ? categories(player, page)
                    : browse(player, page, 1, null);
            if (opened) GuiSound.OPEN.play(player);
        }, failure -> {
            if (stillVisiting.getAsBoolean() && nearby.getAsBoolean()) tell(player, "inventory_retry");
        });
    }

    private boolean categories(Player player, Page page) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                title(page, true).append(Component.text(" / ")).append(message(player, "P_5936")));
        frame(menu);
        var available = page.shop().products().stream().filter(Product::available).toList();
        for (var weapon : Weapon.values()) {
            var names = available.stream().filter(product -> matches(page, product, weapon))
                    .map(product -> loreItemName(player, page, product.itemId())).toList();
            var lore = categoryPreview(api.messages(), settlement.language(player), names);
            menu.button(weapon.slot, categoryIcon(player, weapon, lore),
                    () -> cue(player, GuiSound.SELECT, browse(player, page, 1, weapon)));
        }
        GuiChrome.closeButton(menu, 49, player,
                message(player, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                message(player, "gui_close_help").color(NamedTextColor.GRAY));
        return BedrockInventoryBridge.open(player, menu) != null;
    }

    public static List<Component> categoryPreview(dev.astralrecord.server.shared.text.MessageCatalog messages, String language,
                                           List<Component> names) {
        var lore = new ArrayList<Component>();
        if (names.isEmpty()) {
            lore.add(messages.component(language, "shop_category_no_sales").color(NamedTextColor.GRAY));
        } else {
            lore.add(messages.component(language, "P_5939").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            names.forEach(name -> lore.add(name.colorIfAbsent(NamedTextColor.WHITE)));
        }
        lore.add(Component.empty());
        lore.add(messages.component(language, "P_5938").color(NamedTextColor.GRAY));
        return lore;
    }

    private ItemStack categoryIcon(Player player, Weapon weapon, List<Component> lore) {
        return InventoryMenusPaperArt.icon(weapon.iconRole(), control(weapon.icon,
                label(message(player, weaponKey(weapon))), lore.toArray(Component[]::new)));
    }

    private boolean browse(Player player, Page page, int requestedPage, Weapon weapon) {
        var products = page.shop().products();
        if (weapon != null) products = products.stream().filter(product -> matches(page, product, weapon)).toList();
        int pageCount = weapon == null
                ? products.stream().mapToInt(Product::page).max().orElse(1)
                : Math.max(1, Math.ceilDiv(products.size(), PRODUCTS_PER_PAGE));
        int activePage = Math.clamp(requestedPage, 1, pageCount);
        Component header = title(page, weapon != null);
        if (weapon != null) header = header.append(Component.text(" / ")).append(message(player, weaponKey(weapon)));
        if (pageCount > 1) header = header.append(Component.text(" (" + activePage + "/" + pageCount + ")")
                .color(weapon == null ? NamedTextColor.GRAY : null));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, header);
        frame(menu);
        if (weapon == null) {
            for (var product : products) {
                if (product.page() == activePage && product.slot() >= 0 && product.slot() < PRODUCTS_PER_PAGE
                        && page.definitions().item(product.itemId()) != null)
                    productButton(player, page, menu, product, product.slot(), activePage, null);
            }
            GuiChrome.closeButton(menu, 49, player,
                    message(player, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                    message(player, "gui_close_help").color(NamedTextColor.GRAY));
        } else {
            menu.setItemStack(4, categoryIcon(player, weapon, List.of()));
            if (products.isEmpty())
                menu.setItemStack(22, control(Material.PAPER, label(message(player, "P_5937"))));
            int first = (activePage - 1) * PRODUCTS_PER_PAGE;
            for (int i = first; i < Math.min(first + PRODUCTS_PER_PAGE, products.size()); i++)
                productButton(player, page, menu, products.get(i), i - first, activePage, weapon);
            menu.button(49, GuiChrome.backItem(message(player, "gui_back_to", message(player, "P_5936")),
                    message(player, "gui_back_help")),
                    () -> cue(player, GuiSound.SELECT, categories(player, page)));
        }
        if (weapon == null || pageCount > 1) {
            pageButton(player, page, weapon, menu, 45, activePage - 1, pageCount, false);
            pageButton(player, page, weapon, menu, 53, activePage + 1, pageCount, true);
        }
        return BedrockInventoryBridge.open(player, menu) != null;
    }

    private void pageButton(Player player, Page page, Weapon weapon, ActionMenu menu, int slot,
                            int destination, int pageCount, boolean forward) {
        if (destination < 1 || destination > pageCount) {
            menu.button(slot, GuiChrome.pageItem(forward, false,
                    message(player, "gui_page_disabled"), List.of(message(player, "gui_page_disabled_help"))),
                    () -> GuiSound.DENY.play(player));
            return;
        }
        var icon = GuiChrome.pageItem(forward, true,
                label(message(player, forward ? "trash_next" : "trash_previous")),
                List.of(Component.text(destination + " / " + pageCount, NamedTextColor.GRAY)));
        menu.button(slot, icon, () -> cue(player, GuiSound.PAGE, browse(player, page, destination, weapon)));
    }

    public static void frame(ActionMenu menu) {
        GuiChrome.fillFrame(menu, false);
    }

    private static void cue(Player player, GuiSound sound, boolean opened) {
        if (opened) sound.play(player);
    }

    private void productButton(Player player, Page page, ActionMenu menu, Product product,
                               int logical, int previous, Weapon weapon) {
        int slot = (logical / 7 + 1) * 9 + logical % 7 + 1;
        var icon = item(player, page, product, product.amount());
        try {
            var quote = ShopSettlement.preview(page.view(), product, page.definitions().item(product.itemId()), 1);
            icon = addLore(icon, listingLore(api.messages(), settlement.language(player), page.shop().exchange(),
                    product.amount(), quote, id -> loreItemName(player, page, id),
                    id -> "currency".equalsIgnoreCase(ShopCatalog.text(page.definitions().item(id), "category"))));
        } catch (IOException | RuntimeException invalid) {
            ServerExceptions.report("ShopCommands#productButton", invalid);
            icon = addLore(icon, listingLore(api.messages(), settlement.language(player), page.shop().exchange(),
                    product.amount(), null, id -> loreItemName(player, page, id), ignored -> false));
        }
        menu.button(slot, icon, () -> cue(player, GuiSound.SELECT, confirm(player, page, product, 1, previous, weapon)));
    }

    public static List<Component> listingLore(dev.astralrecord.server.shared.text.MessageCatalog messages, String language,
                                       boolean exchange, int amount, Quote quote, Function<String, Component> names,
                                       Predicate<String> currency) {
        var lore = new ArrayList<Component>();
        lore.add(Component.empty());
        lore.add(messages.component(language, exchange ? "shop_listing_exchange" : "shop_listing_sale"));
        lore.add(messages.component(language, exchange ? "shop_listing_received" : "shop_listing_amount",
                Component.text("×" + amount, NamedTextColor.AQUA, TextDecoration.BOLD)));
        if (quote == null || !quote.available()) {
            lore.add(messages.component(language, "shop_listing_invalid"));
            lore.add(messages.component(language, "shop_listing_contact"));
        } else {
            if (quote.gold() > 0) lore.add(messages.component(language, "shop_listing_gold", Component.text(quote.gold())));
            var costs = quote.costs();
            String section = exchange ? "shop_listing_source"
                    : !costs.isEmpty() && costs.stream().allMatch(cost -> currency.test(cost.itemId())) ? "shop_listing_currency"
                    : !costs.isEmpty() && costs.stream().noneMatch(cost -> currency.test(cost.itemId())) ? "shop_listing_materials"
                    : "shop_listing_cost";
            lore.add(messages.component(language, "shop_listing_divider", messages.component(language, section)));
            if (costs.isEmpty()) lore.add(messages.component(language, "shop_listing_none"));
            else for (var cost : costs) lore.add(messages.component(language, "shop_listing_ingredient",
                    names.apply(cost.itemId()), Component.text(cost.required()), Component.text(cost.owned())));
            lore.add(Component.empty());
            lore.add(messages.component(language, exchange ? "shop_listing_exchange_click" : "shop_listing_buy_click"));
        }
        return lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList();
    }

    private boolean confirm(Player player, Page page, Product product, int quantity, int previous, Weapon weapon) {
        Quote quote;
        try {
            quote = ShopSettlement.preview(page.view(), product, page.definitions().item(product.itemId()), quantity);
        } catch (IOException | RuntimeException invalid) {
            ServerExceptions.report("ShopCommands#confirm", invalid);
            tell(player, "shop_item_unavailable");
            GuiSound.DENY.play(player);
            return false;
        }
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, title(page, weapon != null).append(Component.text(" / "))
                .append(message(player, page.shop().exchange() ? "shop_exchange_title" : "shop_buy_title")));
        GuiChrome.fillPanel(menu);
        menu.setItemStack(13, item(player, page, product, quote.amount()));
        adjust(player, page, product, quantity, previous, weapon, menu, 9, -10);
        adjust(player, page, product, quantity, previous, weapon, menu, 10, -1);
        adjust(player, page, product, quantity, previous, weapon, menu, 16, 1);
        adjust(player, page, product, quantity, previous, weapon, menu, 17, 10);
        menu.button(18, back(player, Material.EMERALD, page.shop().exchange() ? "shop_exchange_list" : "shop_product_list"),
                () -> cue(player, GuiSound.CANCEL, browse(player, page, previous, weapon)));
        boolean exchange = page.shop().exchange();
        String error = error(quote);
        Predicate<String> currency = id -> "currency".equalsIgnoreCase(
                ShopCatalog.text(page.definitions().item(id), "category"));
        List<Component> lore = confirmationLore(api.messages(), settlement.language(player), exchange, quote, quantity,
                loreItemName(player, page, product.itemId()), id -> loreItemName(player, page, id), currency);
        Material button = error == null ? Material.LIME_CONCRETE : Material.RED_CONCRETE;
        String titleKey = !quote.available() ? "shop_confirm_disabled" : quote.inventoryFull() ? "P_5935"
                : !quote.hasFunds() ? (currencyOnly(exchange, quote, currency)
                        ? "shop_confirm_currency_short" : "shop_confirm_cost_short")
                : (exchange ? "shop_exchange" : "shop_buy");
        Component title = message(player, titleKey).color(error == null ? NamedTextColor.GREEN : NamedTextColor.RED)
                .decorate(TextDecoration.BOLD);
        ItemStack icon = InventoryMenusPaperArt.icon(error == null ? "confirm" : "cancel",
                control(button, title, lore.toArray(Component[]::new)));
        if (error != null) {
            menu.button(22, icon, () -> GuiSound.DENY.play(player));
        } else {
            menu.button(22, icon, () -> purchase(player, page, product, quantity, previous, weapon, quote));
        }
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current
                && current.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, current);
            return true;
        }
        return BedrockInventoryBridge.open(player, menu) != null;
    }

    private void adjust(Player player, Page page, Product product, int quantity, int previous, Weapon weapon,
                        ActionMenu menu, int slot, int delta) {
        int limit = Integer.MAX_VALUE / product.amount();
        int next = (int) Math.clamp((long) quantity + delta, 1L, limit);
        menu.button(slot, quantityControl(api.messages(), settlement.language(player), quantity, delta),
                () -> {
                    if (quantity == next) GuiSound.DENY.play(player);
                    else cue(player, GuiSound.SELECT, confirm(player, page, product, next, previous, weapon));
                });
    }

    public static ItemStack quantityControl(dev.astralrecord.server.shared.text.MessageCatalog messages,
                                     String language, int quantity, int delta) {
        Material material = switch (delta) {
            case -10, -1 -> Material.RED_CONCRETE;
            case 1, 10 -> Material.LIME_CONCRETE;
            default -> throw new IllegalArgumentException("Invalid shop quantity step");
        };
        String step = delta > 0 ? "+" + delta : Integer.toString(delta);
        var title = messages.component(language, "shop_adjust",
                        Component.text(step, delta > 0 ? NamedTextColor.GREEN : NamedTextColor.RED))
                .color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
        var lore = messages.component(language, "shop_adjust_current", Component.text(quantity, NamedTextColor.YELLOW))
                .color(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
        return InventoryMenusPaperArt.icon(delta > 0 ? "increase" : "decrease", control(material, title, lore));
    }

    private void purchase(Player player, Page page, Product product, int quantity, int previous, Weapon weapon,
                          Quote quote) {
        if (settlement.definitions(player) != page.definitions()) {
            GuiSound.DENY.play(player);
            tell(player, "inventory_retry");
            refreshConfirmAfterStale(player, page, product, quantity, previous, weapon);
            return;
        }
        var item = page.definitions().item(product.itemId());
        View updated;
        try {
            updated = settlement.mutateLocal(player, page.view(),
                    (view, operation) -> ShopSettlement.purchase(view, product, item, quantity, operation));
        } catch (ShopSettlement.Rejected rejected) {
            GuiSound.DENY.play(player);
            tell(player, rejected.key());
            return;
        } catch (InventoryStore.InvalidMove denied) {
            GuiSound.DENY.play(player);
            var reason = denied.denial();
            tell(player, reason.key(), reason.arguments().stream().map(Component::text).toArray(Component[]::new));
            return;
        } catch (IOException stale) {
            String msg = stale.getMessage();
            if (!"所持品の表示が更新されました".equals(msg) && !"所持品を変更できません".equals(msg)) {
                ServerExceptions.report("ShopCommands#purchase", stale);
            }
            GuiSound.DENY.play(player);
            tell(player, "inventory_retry");
            refreshConfirmAfterStale(player, page, product, quantity, previous, weapon);
            return;
        } catch (RuntimeException unexpected) {
            ServerExceptions.report("ShopCommands#purchase", unexpected);
            GuiSound.DENY.play(player);
            tell(player, "inventory_retry");
            return;
        }
        String name = itemName(player, item, product.itemId());
        tell(player, "shop_complete", COLORS.deserialize(name.replace('§', '&')), Component.text(quote.amount()));
        GuiSound.PURCHASE.play(player);
        onPurchased.accept(player, product.id());
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu) {
            confirm(player, new Page(updated, page.definitions(), page.shop()), product, quantity, previous, weapon);
        }
    }

    private void refreshConfirmAfterStale(Player player, Page page, Product product, int quantity,
                                          int previous, Weapon weapon) {
        var open = BedrockInventoryBridge.page(player.getOpenInventory());
        settlement.read(player, fresh -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) != open) return;
            var latestDefs = settlement.definitions(player);
            Shop latestShop = ShopCatalog.npcShop(latestDefs, page.shop().id());
            if (latestShop == null) latestShop = ShopCatalog.commandShop(latestDefs, page.shop().id());
            if (latestShop == null) {
                player.closeInventory();
                return;
            }
            Product latestProduct = latestShop.products().stream()
                    .filter(p -> p.id().equals(product.id()))
                    .findFirst().orElse(null);
            if (latestProduct == null) {
                browse(player, new Page(fresh, latestDefs, latestShop), previous, weapon);
            } else {
                confirm(player, new Page(fresh, latestDefs, latestShop), latestProduct, quantity, previous, weapon);
            }
        }, ignored -> {});
    }

    public static List<Component> confirmationLore(dev.astralrecord.server.shared.text.MessageCatalog messages, String language,
                                             boolean exchange, Quote quote, int quantity, Component product,
                                             Function<String, Component> names, Predicate<String> currency) {
        var lore = new ArrayList<Component>();
        if (!quote.available()) {
            lore.add(messages.component(language, "shop_listing_invalid"));
            lore.add(messages.component(language, "shop_listing_contact"));
        } else {
            lore.add(messages.component(language, exchange ? "shop_confirm_exchange" : "shop_confirm_buy"));
            lore.add(messages.component(language, exchange ? "shop_confirm_receive" : "shop_confirm_product",
                    product, Component.text(quote.amount())));
            lore.add(messages.component(language, exchange ? "shop_confirm_exchange_count" : "shop_confirm_buy_count",
                    Component.text(quantity)));
            if (quote.gold() > 0) lore.add(messages.component(language, "shop_confirm_gold",
                    Component.text(quote.gold()), Component.text(quote.ownedGold())));
            var costs = quote.costs();
            boolean onlyCurrency = !costs.isEmpty() && costs.stream().allMatch(cost -> currency.test(cost.itemId()));
            boolean onlyMaterials = !costs.isEmpty() && costs.stream().noneMatch(cost -> currency.test(cost.itemId()));
            String section = exchange ? "shop_listing_source" : onlyCurrency ? "shop_listing_currency"
                    : onlyMaterials ? "shop_listing_materials" : "shop_listing_cost";
            lore.add(messages.component(language, "shop_listing_divider", messages.component(language, section)));
            if (costs.isEmpty()) lore.add(messages.component(language, "shop_listing_none"));
            for (var cost : costs) lore.add(messages.component(language, "shop_listing_ingredient",
                    names.apply(cost.itemId()), Component.text(cost.required()), Component.text(cost.owned())));
            var missing = costs.stream().filter(cost -> cost.owned() < cost.required()).toList();
            boolean missingGold = quote.ownedGold() < quote.gold();
            if (missingGold || !missing.isEmpty()) {
                lore.add(messages.component(language, "shop_listing_divider", messages.component(language,
                        exchange ? "shop_confirm_missing_currency" : quote.gold() == 0 && onlyCurrency
                                ? "shop_confirm_missing_currency_specific" : quote.gold() == 0 && onlyMaterials
                                ? "shop_confirm_missing_material" : "shop_confirm_missing_cost")));
                if (missingGold) lore.add(messages.component(language, "shop_confirm_missing_gold",
                        Component.text(quote.gold() - quote.ownedGold())));
                for (var cost : missing) lore.add(messages.component(language, "shop_confirm_missing",
                        names.apply(cost.itemId()), Component.text(cost.required() - cost.owned())));
            } else if (!quote.inventoryFull()) {
                lore.add(messages.component(language, "shop_listing_divider", messages.component(language,
                        exchange ? "shop_confirm_exchange_ready" : "shop_confirm_buy_ready")));
                lore.add(messages.component(language, readyHint(exchange, quote, currency)));
            }
            lore.add(Component.empty());
            String hint = quote.inventoryFull() ? "P_5935" : !quote.hasFunds()
                    ? exchange ? "shop_confirm_exchange_denied" : currencyOnly(false, quote, currency)
                            ? "shop_confirm_currency_denied" : "shop_confirm_cost_denied"
                    : exchange ? "shop_confirm_exchange_click" : "shop_confirm_buy_click";
            lore.add(messages.component(language, hint)
                    .color(error(quote) == null ? NamedTextColor.GREEN : NamedTextColor.RED).decorate(TextDecoration.BOLD));
        }
        return lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList();
    }

    private static boolean currencyOnly(boolean exchange, Quote quote, Predicate<String> currency) {
        return exchange || quote.gold() == 0 && !quote.costs().isEmpty()
                && quote.costs().stream().allMatch(cost -> currency.test(cost.itemId()));
    }

    private static String readyHint(boolean exchange, Quote quote, Predicate<String> currency) {
        if (exchange) return "shop_confirm_ready_exchange";
        boolean materials = quote.costs().stream().anyMatch(cost -> !currency.test(cost.itemId()));
        if (quote.gold() > 0) {
            if (materials) return "shop_confirm_ready_materials_gold";
            return quote.costs().isEmpty() ? "shop_confirm_ready_gold" : "shop_confirm_ready_currency_gold";
        }
        if (materials) return "shop_confirm_ready_materials";
        return quote.costs().isEmpty() ? "shop_confirm_ready_free" : "shop_confirm_ready_currency";
    }

    private static String error(Quote quote) {
        if (!quote.available()) return "shop_item_unavailable";
        if (!quote.hasFunds()) return "P_5931";
        return quote.inventoryFull() ? "P_5935" : null;
    }

    private static boolean matches(Page page, Product product, Weapon weapon) {
        var item = page.definitions().item(product.itemId());
        if (item == null || !(item.get("equipment") instanceof com.google.gson.JsonObject gear)) return false;
        String slot = ShopCatalog.text(gear, "slot").strip();
        if (weapon == Weapon.OFFHAND)
            return "SUBWEAPON".equalsIgnoreCase(slot) || "OFFHAND".equalsIgnoreCase(slot);
        return "WEAPON".equalsIgnoreCase(slot) && weapon.name().equalsIgnoreCase(ShopCatalog.text(gear, "tag").strip());
    }

    private static String weaponKey(Weapon weapon) {
        return "shop_weapon_" + weapon.name().toLowerCase(Locale.ROOT);
    }

    private static Component title(Page page, boolean weaponShop) {
        var styled = COLORS.deserialize(page.shop().name().replace('§', '&'));
        return weaponShop ? Component.text(PlainTextComponentSerializer.plainText().serialize(styled)) : styled;
    }

    private String itemName(Player player, JsonObject master, String itemId) {
        String name = ShopCatalog.text(master, "name");
        if (!name.isBlank() && !name.equalsIgnoreCase(itemId)) return name;
        if ("99a00008".equals(itemId) || "astrald".equals(itemId)) return "アストラルド";
        return api.messages().text(settlement.language(player), "P_5748");
    }

    private Component loreItemName(Player player, Page page, String itemId) {
        var master = page.definitions().item(itemId);
        var display = COLORS.deserialize(itemName(player, master, itemId).replace('§', '&'));
        var session = sessions.get(player);
        return ItemLoreReference.name(master, display, session != null && session.guiPackReady,
                BedrockInventoryBridge.isBedrock(player));
    }

    private ItemStack item(Player player, Page page, Product product, long amount) {
        var master = page.definitions().item(product.itemId());
        var session = sessions.get(player);
        return ItemAppearance.shopDisplayStack(master, product.itemId(), itemName(player, master, product.itemId()),
                amount, "equipment".equals(product.category()), session != null && session.guiPackReady,
                BedrockInventoryBridge.isBedrock(player), page.definitions()::item, page.definitions()::characterClass);
    }

    private ItemStack back(Player player, Material material, String destination) {
        return InventoryMenusPaperArt.navigation("back", control(material,
                message(player, "gui_back_to", message(player, destination)), message(player, "gui_back_help")));
    }

    private static Component label(Component text) {
        return text.color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD);
    }

    private Component message(Player player, String key, Component... args) {
        return api.messages().component(settlement.language(player), key, args);
    }

    private void tell(Player player, String key, Component... args) {
        api.messages().sendSystem(player, settlement.language(player), key, args);
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material)
                .withCustomName(label.decoration(TextDecoration.ITALIC, false))
                .withLore(List.of(lore).stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList()));
    }

    private static ItemStack addLore(ItemStack item, List<Component> extra) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.addAll(extra);
        return item.withLore(lore);
    }
}
