package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.shop.ShopCatalog;
import dev.astralrecord.dev2.feature.shop.ShopCatalog.Product;
import dev.astralrecord.dev2.feature.shop.ShopCatalog.Shop;
import dev.astralrecord.dev2.feature.shop.ShopSettlement;
import dev.astralrecord.dev2.feature.shop.ShopSettlement.Quote;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.ChestGuiTitle;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 公開コマンドと NPC から同じショップの決済へ接続する。 */
final class ShopCommands {
    private static final int PRODUCTS_PER_PAGE = 28;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final EconomySettlement settlement;

    private record Page(View view, MasterData.Snapshot definitions, Shop shop) {}

    private enum Weapon {
        SWORD(11, Material.IRON_SWORD),
        HAMMER(13, Material.IRON_AXE),
        SPEAR(15, Material.TRIDENT),
        BOW(20, Material.BOW),
        SHORTBOW(22, Material.BOW),
        LONGBOW(24, Material.BOW),
        WAND(29, Material.STICK),
        STAFF(31, Material.BLAZE_ROD),
        OFFHAND(33, Material.SHIELD);

        final int slot;
        final Material icon;

        Weapon(int slot, Material icon) {
            this.slot = slot;
            this.icon = icon;
        }
    }

    ShopCommands(AstralApi api, PlayerSessions sessions, EconomySettlement settlement) {
        this.api = api;
        this.sessions = sessions;
        this.settlement = settlement;
    }

    void register() {
        var command = new Command("shop");
        var name = StringArray("shopId");
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) {
                player.sendMessage(Component.text(api.messages().format(
                        settlement.language(player), "command_usage", "usage", "/shop <shopId>")));
            } else sender.sendMessage(Component.text(api.message("ja", "player_only")));
        });
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player player) open(player, String.join(" ", ctx.get(name)), false, () -> true);
            else sender.sendMessage(Component.text(api.message("ja", "player_only")));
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
            ShopCatalog.suggestions(settlement.definitions(player)).stream()
                    .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .map(SuggestionEntry::new).forEach(suggestion::addEntry);
        });
        MinecraftServer.getCommandManager().register(command);
    }

    void openFromNpc(Player player, String shopId, BooleanSupplier nearby) {
        open(player, shopId, true, nearby);
    }

    private void open(Player player, String input, boolean npc, BooleanSupplier nearby) {
        var stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
        settlement.read(player, view -> {
            if (!stillVisiting.getAsBoolean() || !nearby.getAsBoolean()) return;
            var definitions = settlement.definitions(player);
            Shop shop;
            try {
                shop = npc ? ShopCatalog.npcShop(definitions, input) : ShopCatalog.commandShop(definitions, input);
            } catch (RuntimeException invalidDefinition) {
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
        var menu = ChestGuiTitle.menu(InventoryType.CHEST_6_ROW, 6,
                title(page).append(Component.text(" / ")).append(message(player, "P_5936")), themed(player));
        boolean any = false;
        for (var weapon : Weapon.values()) {
            var products = page.shop().products().stream().filter(product -> matches(page, product, weapon)).toList();
            if (products.isEmpty()) continue;
            any = true;
            var label = message(player, weaponKey(weapon));
            menu.button(weapon.slot, control(weapon.icon, label, message(player, "P_5938")),
                    () -> cue(player, GuiSound.SELECT, browse(player, page, 1, weapon)));
        }
        if (!any) menu.setItemStack(22, control(Material.BARRIER, message(player, "P_5937")));
        return BedrockInventoryBridge.open(player, menu) != null;
    }

    private boolean browse(Player player, Page page, int requestedPage, Weapon weapon) {
        var products = page.shop().products().stream()
                .filter(product -> weapon == null || matches(page, product, weapon)).toList();
        int pageCount = weapon == null
                ? products.stream().mapToInt(Product::page).max().orElse(1)
                : Math.max(1, Math.ceilDiv(products.size(), PRODUCTS_PER_PAGE));
        int activePage = Math.clamp(requestedPage, 1, pageCount);
        Component header = title(page);
        if (weapon != null) header = header.append(Component.text(" / ")).append(message(player, weaponKey(weapon)));
        if (pageCount > 1) header = header.append(Component.text(" " + activePage + "/" + pageCount));
        var menu = ChestGuiTitle.menu(InventoryType.CHEST_6_ROW, 6, header, themed(player));
        menu.setItemStack(4, control(Material.BOOK, message(player, "P_5939")));
        if (weapon == null) {
            for (var product : products) {
                if (product.page() == activePage && product.slot() >= 0 && product.slot() < PRODUCTS_PER_PAGE)
                    productButton(player, page, menu, product, product.slot(), activePage, null);
            }
        } else {
            int first = (activePage - 1) * PRODUCTS_PER_PAGE;
            for (int i = first; i < Math.min(first + PRODUCTS_PER_PAGE, products.size()); i++)
                productButton(player, page, menu, products.get(i), i - first, activePage, weapon);
            menu.button(49, back(player), () -> cue(player, GuiSound.SELECT, categories(player, page)));
        }
        if (activePage > 1) menu.button(45, control(Material.ARROW, message(player, "trash_previous")),
                () -> cue(player, GuiSound.PAGE, browse(player, page, activePage - 1, weapon)));
        if (activePage < pageCount) menu.button(53, control(Material.ARROW, message(player, "trash_next")),
                () -> cue(player, GuiSound.PAGE, browse(player, page, activePage + 1, weapon)));
        return BedrockInventoryBridge.open(player, menu) != null;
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
                    product.amount(), quote, id -> itemName(page, id),
                    id -> "currency".equalsIgnoreCase(ShopCatalog.text(page.definitions().item(id), "category"))));
        } catch (IOException | RuntimeException invalid) {
            icon = addLore(icon, listingLore(api.messages(), settlement.language(player), page.shop().exchange(),
                    product.amount(), null, id -> itemName(page, id), ignored -> false));
        }
        menu.button(slot, icon, () -> cue(player, GuiSound.SELECT, confirm(player, page, product, 1, previous, weapon)));
    }

    static List<Component> listingLore(dev.astralrecord.dev2.shared.text.MessageCatalog messages, String language,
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
            tell(player, "shop_item_unavailable");
            GuiSound.DENY.play(player);
            return false;
        }
        var menu = ChestGuiTitle.menu(InventoryType.CHEST_3_ROW, 3, title(page).append(Component.text(" / "))
                .append(message(player, page.shop().exchange() ? "shop_exchange_title" : "shop_buy_title")), themed(player));
        menu.setItemStack(13, item(player, page, product, quote.amount()));
        adjust(player, page, product, quantity, previous, weapon, menu, 9, -10);
        adjust(player, page, product, quantity, previous, weapon, menu, 10, -1);
        adjust(player, page, product, quantity, previous, weapon, menu, 16, 1);
        adjust(player, page, product, quantity, previous, weapon, menu, 17, 10);
        menu.button(18, back(player),
                () -> cue(player, GuiSound.SELECT, browse(player, page, previous, weapon)));
        boolean exchange = page.shop().exchange();
        String error = error(quote);
        List<Component> lore = confirmationLore(api.messages(), settlement.language(player), exchange, quote, quantity,
                itemName(page, product.itemId()), id -> itemName(page, id),
                id -> "currency".equalsIgnoreCase(ShopCatalog.text(page.definitions().item(id), "category")));
        Material button = error == null ? Material.GREEN_TERRACOTTA : Material.RED_TERRACOTTA;
        String titleKey = !quote.available() ? "shop_confirm_disabled" : quote.inventoryFull() ? "P_5935"
                : !quote.hasFunds() ? exchange ? "shop_confirm_currency_short" : "shop_confirm_cost_short"
                : exchange ? "shop_exchange" : "shop_buy";
        Component title = message(player, titleKey).color(error == null ? NamedTextColor.GREEN : NamedTextColor.RED)
                .decorate(TextDecoration.BOLD);
        ItemStack icon = control(button, title, lore.toArray(Component[]::new));
        if (error != null) {
            menu.button(22, icon, () -> GuiSound.DENY.play(player));
        } else {
            var submitting = new AtomicBoolean();
            menu.button(22, icon, () -> {
                if (!submitting.compareAndSet(false, true)) return;
                var pending = InventoryMenusPaperArt.icon("processing", control(Material.CLOCK,
                        message(player, "shop_processing"), message(player, "shop_processing_wait")));
                purchaseIcon(player, menu, pending);
                purchase(player, page, product, quantity, previous, weapon, menu, quote, submitting, icon);
            });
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

    static ItemStack quantityControl(dev.astralrecord.dev2.shared.text.MessageCatalog messages,
                                     String language, int quantity, int delta) {
        Material material = switch (delta) {
            case -10 -> Material.REDSTONE;
            case -1 -> Material.REDSTONE_TORCH;
            case 1 -> Material.LIME_DYE;
            case 10 -> Material.EMERALD;
            default -> throw new IllegalArgumentException("Invalid shop quantity step");
        };
        String step = delta > 0 ? "+" + delta : Integer.toString(delta);
        var title = messages.component(language, "shop_adjust",
                        Component.text(step, delta > 0 ? NamedTextColor.GREEN : NamedTextColor.RED))
                .color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
        var lore = messages.component(language, "shop_adjust_current", Component.text(quantity, NamedTextColor.YELLOW))
                .color(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
        return control(material, title, lore);
    }

    private static void purchaseIcon(Player player, ActionMenu menu, ItemStack icon) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
        menu.setItemStack(22, ActionMenu.control(icon));
        BedrockInventoryBridge.refresh(player, menu);
    }

    private void purchase(Player player, Page page, Product product, int quantity, int previous, Weapon weapon,
                          ActionMenu menu, Quote quote, AtomicBoolean submitting, ItemStack idleIcon) {
        var item = page.definitions().item(product.itemId());
        settlement.local(player, page.view(),
                (view, operation) -> ShopSettlement.purchase(view, product, item, quantity, operation), () -> {
                    tell(player, "shop_complete", itemName(page, product.itemId()), Component.text(quote.amount()));
                    GuiSound.PURCHASE.play(player);
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
                    purchaseIcon(player, menu, control(Material.EMERALD,
                            message(player, page.shop().exchange() ? "shop_exchange_completed" : "shop_purchase_completed")));
                    settlement.read(player, view -> {
                        if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu)
                            confirm(player, new Page(view, page.definitions(), page.shop()), product, quantity, previous, weapon);
                    }, failure -> tell(player, "inventory_retry"));
                }, failure -> {
                    submitting.set(false);
                    purchaseIcon(player, menu, idleIcon);
                    tell(player, failure instanceof ShopSettlement.Rejected rejected ? rejected.key() : "inventory_retry");
                });
    }

    static List<Component> confirmationLore(dev.astralrecord.dev2.shared.text.MessageCatalog messages, String language,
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
            if (!missing.isEmpty()) {
                lore.add(messages.component(language, "shop_listing_divider", messages.component(language,
                        exchange || onlyCurrency ? "shop_confirm_missing_currency"
                                : onlyMaterials ? "shop_confirm_missing_material" : "shop_confirm_missing_cost")));
                for (var cost : missing) lore.add(messages.component(language, "shop_confirm_missing",
                        names.apply(cost.itemId()), Component.text(cost.required() - cost.owned())));
            }
            lore.add(Component.empty());
            String hint = quote.inventoryFull() ? "P_5935" : !quote.hasFunds()
                    ? exchange || onlyCurrency && quote.gold() == 0 ? "shop_confirm_currency_short" : "shop_confirm_cost_short"
                    : exchange ? "shop_confirm_exchange_click" : "shop_confirm_buy_click";
            lore.add(messages.component(language, hint)
                    .color(error(quote) == null ? NamedTextColor.GREEN : NamedTextColor.RED).decorate(TextDecoration.BOLD));
        }
        return lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList();
    }

    private static String error(Quote quote) {
        if (!quote.available()) return "shop_item_unavailable";
        if (!quote.hasFunds()) return "P_5931";
        return quote.inventoryFull() ? "P_5935" : null;
    }

    private static boolean matches(Page page, Product product, Weapon weapon) {
        var item = page.definitions().item(product.itemId());
        if (item == null || !(item.get("equipment") instanceof com.google.gson.JsonObject gear)) return false;
        String slot = ShopCatalog.text(gear, "slot");
        if (weapon == Weapon.OFFHAND)
            return "SUBWEAPON".equalsIgnoreCase(slot) || "OFFHAND".equalsIgnoreCase(slot);
        return "WEAPON".equalsIgnoreCase(slot) && weapon.name().equalsIgnoreCase(ShopCatalog.text(gear, "tag"));
    }

    private static String weaponKey(Weapon weapon) {
        return "shop_weapon_" + weapon.name().toLowerCase(Locale.ROOT);
    }

    private static Component title(Page page) {
        return COLORS.deserialize(page.shop().name().replace('§', '&'));
    }

    private static Component itemName(Page page, String itemId) {
        var master = page.definitions().item(itemId);
        if (master == null && ("99a00008".equals(itemId) || "astrald".equals(itemId)))
            return Component.text("アストラルド");
        String name = ShopCatalog.text(master, "name");
        return name.isEmpty() ? Component.text(itemId) : COLORS.deserialize(name.replace('§', '&'));
    }

    private ItemStack item(Player player, Page page, Product product, long amount) {
        var master = page.definitions().item(product.itemId());
        String name = ShopCatalog.text(master, "name");
        var session = sessions.get(player);
        return ItemAppearance.shopDisplayStack(master, product.itemId(), name.isEmpty() ? product.itemId() : name,
                amount, "equipment".equals(product.category()), session != null && session.guiPackReady,
                BedrockInventoryBridge.isBedrock(player), page.definitions()::item, page.definitions()::characterClass);
    }

    private boolean themed(Player player) {
        var session = sessions.get(player);
        return session != null && session.guiPackReady && !BedrockInventoryBridge.isBedrock(player);
    }

    private ItemStack back(Player player) {
        return InventoryMenusPaperArt.navigation("back", control(Material.EMERALD, message(player, "trash_back")));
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

    private static ItemStack addLore(ItemStack item, List<Component> extra) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.addAll(extra);
        return item.withLore(lore);
    }
}
