package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.item.AdminItemCatalog.Entry;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** 公開済みのアイテムから取得する品を選ぶ、管理者用の一覧と絞り込み画面。 */
public final class ItemAdminMenu {
    private static final int CONTENT = 45;
    private static final int PREVIOUS = 45, GUIDE = 49, BACK = 49, MODE = 50, NEXT = 53;
    private static final Tag<Displayed> DISPLAYED = Tag.Transient("astralrecord.item_admin_page");
    private static final List<Choice> RARITIES = List.of(
            new Choice("common", "コモン", Material.QUARTZ),
            new Choice("uncommon", "アンコモン", Material.EMERALD),
            new Choice("rare", "レア", Material.DIAMOND),
            new Choice("epic", "エピック", Material.AMETHYST_SHARD),
            new Choice("legendary", "レジェンダリー", Material.GOLD_INGOT),
            new Choice("mythic", "ミシック", Material.NETHER_STAR));

    private enum Filter {
        CATEGORY(46, "item_admin_filter_category", Material.HOPPER, NamedTextColor.AQUA),
        RARITY(47, "item_admin_filter_rarity", Material.NETHER_STAR, NamedTextColor.LIGHT_PURPLE),
        TAG(48, "item_admin_filter_tag", Material.NAME_TAG, NamedTextColor.GREEN);

        final int slot;
        final String label;
        final Material icon;
        final NamedTextColor color;

        Filter(int slot, String label, Material icon, NamedTextColor color) {
            this.slot = slot;
            this.label = label;
            this.icon = icon;
            this.color = color;
        }
    }

    private record Choice(String value, String label, Material icon) {}
    private record Listed(Entry entry, String rarity, List<String> tags, int stackSize) {}
    private record Displayed(List<Listed> items, GuiQuantityMode mode, BiConsumer<Entry, Integer> grant) {}
    private record Page<T>(int index, int total, List<T> entries) {}

    private final Player player;
    private final MessageCatalog messages;
    private final String language;
    private final List<Listed> items;
    private final BiConsumer<Entry, Integer> grant;
    private GuiQuantityMode quantityMode = GuiQuantityMode.ONE;
    private final EnumMap<Filter, Choice> selected = new EnumMap<>(Filter.class);

    private ItemAdminMenu(Player player, MessageCatalog messages, String language, List<Entry> items,
                          BiConsumer<Entry, Integer> grant) {
        this.player = player;
        this.messages = messages;
        this.language = language;
        this.items = items.stream().sorted(Comparator.comparing(Entry::category).thenComparing(Entry::id))
                .map(ItemAdminMenu::listed).toList();
        this.grant = grant;
    }

    public static void open(Player player, MessageCatalog messages, String language, List<Entry> items,
                            BiConsumer<Entry, Integer> grant) {
        new ItemAdminMenu(player, messages, language, items, grant).showItems(0, GuiSound.OPEN);
    }

    /** 下段やカーソルへの移動を防ぎ、実際に表示した枠から配布対象と数量を解決する。 */
    public static boolean click(InventoryPreClickEvent event) {
        Player player = event.getPlayer();
        if (!(player.getOpenInventory() instanceof ActionMenu physical)) return false;
        var page = BedrockInventoryBridge.logical(physical).getTag(DISPLAYED);
        if (page == null) return false;
        if (event.isCancelled() || event.getInventory() != physical || !player.isOnline()
                || !player.getInventory().getCursorItem().isAir()) {
            event.setCancelled(true);
            return true;
        }
        int slot = event.getSlot();
        if (slot >= 0 && slot < page.items().size()) {
            event.setCancelled(true);
            Listed item = page.items().get(slot);
            int amount = (int) page.mode().resolve(event.getClick(), item.stackSize(), item.stackSize());
            if (amount > 0) {
                GuiSound.SELECT.play(player);
                page.grant().accept(item.entry(), amount);
            }
        } else ActionMenu.click(event);
        return true;
    }

    private void showItems(int index, GuiSound openSound) {
        Page<Listed> page = page(items.stream().filter(this::visible).toList(), index);
        var menu = menu(text("item_admin_title"), page.entries());
        for (int slot = 0; slot < page.entries().size(); slot++) {
            var listed = page.entries().get(slot);
            var item = listed.entry();
            JsonObject model = item.model();
            String name = model.get("name") instanceof JsonPrimitive raw ? raw.getAsString() : item.name();
            int size = listed.stackSize();
            var icon = ItemAppearance.displayStack(model, item.id(), name, size, false, false,
                    BedrockInventoryBridge.isBedrock(player));
            var lore = new ArrayList<>(icon.get(DataComponents.LORE, List.of()));
            int leftAmount = (int) quantityMode.resolve(size, size);
            lore.add(text("item_admin_grant", Component.text(leftAmount), Component.text(Math.ceilDiv(size, 2)),
                    Component.text(size)));
            menu.setItemStack(slot, icon.withLore(lore));
        }
        navigation(menu, page, next -> showItems(next, GuiSound.PAGE));
        for (Filter filter : Filter.values()) {
            Choice choice = selected.get(filter);
            var title = text("item_admin_filter_current", text(filter.label), choice == null
                    ? text("item_admin_all") : Component.text(choice.label())).colorIfAbsent(filter.color);
            var icon = control(filter.icon, title, text("option_select"));
            if (choice != null) icon = icon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            menu.button(filter.slot, icon, () -> showChoices(filter, choices(filter), 0, page.index(), GuiSound.SELECT));
        }
        menu.setItemStack(GUIDE, control(Material.PAPER, text("item_admin_guide"), text("item_admin_guide_steps")));
        menu.button(MODE, quantityMode.button(messages, language, false), () -> {
            quantityMode = quantityMode.next(false);
            showItems(page.index(), GuiSound.TOGGLE);
        });
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private void showChoices(Filter filter, List<Choice> choices, int index, int listIndex, GuiSound openSound) {
        var page = page(choices, index);
        var menu = menu(text("item_admin_filter_title", text(filter.label)).colorIfAbsent(filter.color), List.of());
        for (int slot = 0; slot < page.entries().size(); slot++) {
            Choice choice = page.entries().get(slot);
            Choice active = selected.get(filter);
            boolean current = choice.value() == null ? active == null : choice.equals(active);
            var label = Component.text((current ? "✔ " : "") + choice.label(),
                    current ? NamedTextColor.GREEN : filter.color).decoration(TextDecoration.ITALIC, false);
            var icon = control(choice.icon(), label, text(current ? "option_current" : "option_select"));
            if (current) icon = icon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            menu.button(slot, icon, () -> {
                if (choice.value() == null) selected.remove(filter);
                else selected.put(filter, choice);
                showItems(0, GuiSound.TOGGLE);
            });
        }
        navigation(menu, page, next -> showChoices(filter, choices, next, listIndex, GuiSound.PAGE));
        menu.button(BACK, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, text("item_admin_back"))), () -> showItems(listIndex, GuiSound.SELECT));
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private boolean visible(Listed item) {
        Choice category = selected.get(Filter.CATEGORY);
        Choice rarity = selected.get(Filter.RARITY);
        Choice tag = selected.get(Filter.TAG);
        return (category == null || category.value().equals(item.entry().category()))
                && (rarity == null || rarity.value().equals(item.rarity()))
                && (tag == null || item.tags().contains(tag.value()));
    }

    private List<Choice> choices(Filter filter) {
        var options = new ArrayList<Choice>();
        options.add(new Choice(null, messages.text(language, "item_admin_all"), Material.BARRIER));
        switch (filter) {
            case CATEGORY -> items.stream().map(Listed::entry)
                    .map(item -> new Choice(item.category(), item.categoryLabel(), categoryIcon(item.category())))
                    .distinct().forEach(options::add);
            case RARITY -> {
                var remaining = items.stream().map(Listed::rarity).filter(value -> !value.isBlank())
                        .collect(Collectors.toCollection(TreeSet::new));
                for (Choice choice : RARITIES) {
                    if (remaining.remove(choice.value())) options.add(choice);
                }
                remaining.forEach(value -> options.add(new Choice(value, value, Material.PAPER)));
            }
            case TAG -> items.stream().flatMap(item -> item.tags().stream()).distinct().map(ItemAdminMenu::tagChoice)
                    .sorted(Comparator.comparing(Choice::label).thenComparing(Choice::value)).forEach(options::add);
        }
        return List.copyOf(options);
    }

    private ActionMenu menu(Component title, List<Listed> displayed) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        var items = new ItemStack[menu.getSize()];
        Arrays.fill(items, InventoryMenusPaperArt.icon("panel",
                control(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "))));
        menu.copyContents(items);
        menu.setTag(DISPLAYED, new Displayed(displayed, quantityMode, grant));
        return menu;
    }

    private void navigation(ActionMenu menu, Page<?> page, IntConsumer select) {
        navigationButton(menu, PREVIOUS, "previous", page.index() - 1, page.total(), select);
        navigationButton(menu, NEXT, "next", page.index() + 1, page.total(), select);
    }

    private void navigationButton(ActionMenu menu, int slot, String role, int index, int total, IntConsumer select) {
        var label = text("item_admin_" + role);
        if (index < 0 || index >= total) {
            menu.setItemStack(slot, InventoryMenusPaperArt.navigation("disabled", control(Material.PLAYER_HEAD,
                    label.colorIfAbsent(NamedTextColor.GRAY), text("item_admin_no_page"))));
            return;
        }
        var number = Component.text((index + 1) + " / " + total, NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false);
        menu.button(slot, InventoryMenusPaperArt.navigation(role, control(Material.PLAYER_HEAD, label, number)),
                () -> select.accept(index));
    }

    private Component text(String key, Component... values) {
        return messages.component(language, key, values).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack control(Material material, Component title, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(title).withLore(lore));
    }

    private static <T> Page<T> page(List<T> items, int index) {
        int total = Math.max(1, Math.ceilDiv(items.size(), CONTENT));
        index = Math.clamp(index, 0, total - 1);
        int start = index * CONTENT;
        return new Page<>(index, total, items.subList(start, start + Math.min(CONTENT, items.size() - start)));
    }

    private static Listed listed(Entry entry) {
        JsonObject model = entry.model();
        String rarity = model.get("rarity") instanceof JsonPrimitive value
                ? value.getAsString().strip().toLowerCase(Locale.ROOT) : "";
        List<String> tags = model.get("tags") instanceof JsonArray values ? values.asList().stream()
                .filter(JsonElement::isJsonPrimitive).map(JsonElement::getAsString).filter(tag -> !tag.isBlank()).toList()
                : List.of();
        int maxStack = model.get("maxStack") instanceof JsonPrimitive size && size.isNumber()
                ? Math.clamp(size.getAsInt(), 1, 64) : 64;
        return new Listed(entry, rarity, tags, maxStack);
    }

    private static Material categoryIcon(String category) {
        return switch (category) {
            case "bundle" -> Material.BUNDLE;
            case "currency" -> Material.GOLD_INGOT;
            case "equipment" -> Material.DIAMOND_CHESTPLATE;
            case "pet" -> Material.SADDLE;
            case "pet_egg" -> Material.EGG;
            case "material" -> Material.IRON_INGOT;
            case "orb" -> Material.END_CRYSTAL;
            case "consumable" -> Material.APPLE;
            case "rune" -> Material.ENCHANTED_BOOK;
            case "sigil" -> Material.FIREWORK_STAR;
            default -> Material.BARRIER;
        };
    }

    private static Choice tagChoice(String tag) {
        return switch (tag) {
            case "skill_gem" -> new Choice(tag, "スキルジェム", Material.AMETHYST_SHARD);
            case "orb" -> new Choice(tag, "オーブ", Material.END_CRYSTAL);
            case "enchant" -> new Choice(tag, "エンチャント", Material.ENCHANTED_BOOK);
            case "equipment_enhance" -> new Choice(tag, "装備強化", Material.SMITHING_TABLE);
            case "repair" -> new Choice(tag, "修復", Material.ANVIL);
            case "transcendence" -> new Choice(tag, "状態変化", Material.BREWING_STAND);
            case "rune" -> new Choice(tag, "ルーン", Material.PRISMARINE_SHARD);
            case "sigil" -> new Choice(tag, "シジル", Material.FIREWORK_STAR);
            case "pet_revive" -> new Choice(tag, "ペット復活", Material.TOTEM_OF_UNDYING);
            case "nexus_fusion" -> new Choice(tag, "聖典合成", Material.WRITABLE_BOOK);
            default -> new Choice(tag, tag, Material.NAME_TAG);
        };
    }
}
