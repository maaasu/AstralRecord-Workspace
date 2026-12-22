package dev.astralrecord.server.feature.economy.currency;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency.Denomination;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 通貨の残高一覧と、ゴールドの額面を等価交換する画面。 */
public final class CurrencyMenus {
    public enum ExchangeMode {
        UP_ONE(true, false, "currency_mode_up_one"),
        UP_ALL(true, true, "currency_mode_up_all"),
        DOWN_ONE(false, false, "currency_mode_down_one"),
        DOWN_ALL(false, true, "currency_mode_down_all");

        final boolean up;
        final boolean all;
        final String key;

        ExchangeMode(boolean up, boolean all, String key) {
            this.up = up;
            this.all = all;
            this.key = key;
        }

        ExchangeMode next() {
            var values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    @FunctionalInterface public interface Exchange {
        void accept(ActionMenu menu, Denomination source, boolean up, boolean all);
    }

    private static final int PAGE_SIZE = 45;
    private static final int SUMMARY_SIZE = 10;
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final List<Material> GOLD_ICONS = List.of(Material.GOLD_NUGGET, Material.RAW_GOLD,
            Material.GOLD_INGOT, Material.GOLD_BLOCK, Material.DIAMOND, Material.DIAMOND_BLOCK, Material.NETHER_STAR);
    private final MessageCatalog messages;

    public CurrencyMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           boolean javaPack, boolean bedrock, boolean fromMenu,
                           IntConsumer navigate, Runnable exchange, Runnable back) {
        return list(language, view, masters, page, javaPack, bedrock, fromMenu,
                GuiQuantityMode.ONE, () -> {}, navigate, exchange, back);
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           boolean javaPack, boolean bedrock, boolean fromMenu,
                           GuiQuantityMode quantityMode, Runnable toggleQuantityMode,
                           IntConsumer navigate, Runnable exchange, Runnable back) {
        var balances = balances(view);
        if (!balances.containsKey(Denomination.NUGGET.itemId())) balances.putFirst(Denomination.NUGGET.itemId(), 0L);
        var entries = new ArrayList<>(balances.entrySet());
        int last = (entries.size() - 1) / PAGE_SIZE;
        int current = Math.clamp(page, 0, last);
        Component title = text(language, "currency_title").color(NamedTextColor.GOLD)
                .append(Component.text(" " + (current + 1) + "/" + (last + 1)));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        fill(menu);
        var items = entries.subList(current * PAGE_SIZE, Math.min((current + 1) * PAGE_SIZE, entries.size()));
        for (int slot = 0; slot < items.size(); slot++) {
            var item = items.get(slot);
            ItemStack icon = balanceIcon(language, masters, item.getKey(), item.getValue(), javaPack, bedrock);
            menu.setItemStack(slot, icon);
        }
        pageButton(language, menu, 45, "previous", current > 0, current, last + 1,
                () -> navigate.accept(current - 1));
        pageButton(language, menu, 53, "next", current < last, current + 2, last + 1,
                () -> navigate.accept(current + 1));
        menu.button(47, quantityMode.button(messages, language, true), toggleQuantityMode);
        if (GoldCurrency.count(view, Denomination.CORE) > 0) {
            ItemStack icon = button(language, Material.EMERALD, "currency_exchange_title", "currency_exchange_help");
            menu.button(51, icon, exchange);
        }
        ItemStack backIcon = fromMenu
                ? InventoryMenusPaperArt.navigation("back", ItemStack.of(Material.PLAYER_HEAD)
                        .withCustomName(text(language, "gui_back_to", text(language, "gui_main_menu")))
                        .withLore(text(language, "gui_back_help")))
                : closeButton(language);
        menu.button(49, backIcon, back);
        return menu;
    }

    /** メニューとクラフト枠のカレンシーアイコンに表示する、合計と通貨ごとの残高。 */
    public List<Component> summary(String language, View view, MasterData.Snapshot masters) {
        var balances = balances(view);
        var lines = new ArrayList<Component>();
        lines.add(text(language, "currency_summary_gold"));
        lines.add(text(language, "currency_value_only", number(GoldCurrency.balance(view))));
        lines.add(Component.empty());
        lines.add(text(language, "currency_summary_owned"));
        for (var balance : balances.entrySet().stream().limit(SUMMARY_SIZE).toList()) {
            String id = balance.getKey();
            Component name = id.equals(Denomination.NUGGET.itemId())
                    ? text(language, "currency_name_" + id).color(NamedTextColor.GOLD)
                    : name(language, masters, id);
            lines.add(name.append(Component.text(": ", NamedTextColor.YELLOW)
                    .append(number(balance.getValue()))));
        }
        if (balances.size() > SUMMARY_SIZE) lines.add(Component.text("…", NamedTextColor.GRAY));
        return List.copyOf(lines);
    }

    public ActionMenu exchange(String language, View view, MasterData.Snapshot masters, Exchange action, Runnable close) {
        return exchange(language, view, masters, ExchangeMode.UP_ONE, () -> {}, action, close);
    }

    public ActionMenu exchange(String language, View view, MasterData.Snapshot masters,
                               ExchangeMode mode, Runnable toggleMode, Exchange action, Runnable close) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, text(language, "currency_exchange_title"));
        fill(menu);
        menu.setItemStack(4, ActionMenu.control(InventoryMenusPaperArt.navigation("currency",
                button(language, Material.PLAYER_HEAD, "currency_total")
                        .withLore(text(language, "currency_value_only", number(GoldCurrency.balance(view)))))));
        for (var denomination : Denomination.values()) {
            var lore = new ArrayList<Component>();
            lore.add(text(language, "currency_value", number(denomination.value())));
            lore.add(text(language, "currency_count", number(GoldCurrency.count(view, denomination))));
            lore.add(Component.empty());
            lore.add(text(language, "currency_mode_title", text(language, mode.key)).color(NamedTextColor.YELLOW));
            if (denomination.higher() != null) {
                lore.add(text(language, "currency_up", name(language, masters, denomination.higher().itemId())));
                lore.add(text(language, "currency_shift_up"));
            }
            if (denomination.lower() != null) {
                lore.add(text(language, "currency_down", name(language, masters, denomination.lower().itemId())));
                lore.add(text(language, "currency_shift_down"));
            }
            var icon = ItemStack.of(GOLD_ICONS.get(denomination.ordinal()))
                    .withCustomName(name(language, masters, denomination.itemId())
                            .colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                    .withLore(lore);
            menu.buttonClick(10 + denomination.ordinal(), icon, click -> {
                boolean up = click instanceof Click.Left ? mode.up : click instanceof Click.LeftShift;
                boolean all = click instanceof Click.Left ? mode.all
                        : click instanceof Click.LeftShift || click instanceof Click.RightShift;
                action.accept(menu, denomination, up, all);
            });
        }
        ItemStack modeIcon = InventoryMenusPaperArt.icon("settings",
                ItemStack.of(Material.COMPARATOR)
                        .withCustomName(text(language, "currency_mode_title",
                                text(language, mode.key).color(NamedTextColor.YELLOW))
                                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                        .withLore(List.of(text(language, "currency_mode_cycle"),
                                text(language, "currency_mode_shortcuts"))));
        if (mode != ExchangeMode.UP_ONE) {
            modeIcon = modeIcon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        menu.button(20, modeIcon, toggleMode);
        menu.button(22, closeButton(language), close);
        return menu;
    }

    private static LinkedHashMap<String, Long> balances(View view) {
        var balances = new LinkedHashMap<String, Long>();
        GoldCurrency.rows(view).stream()
                .filter(row -> row.itemId() != null && row.instanceId() == null && row.quantity() > 0)
                .sorted(Comparator.comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::id))
                .forEach(row -> balances.merge(GoldCurrency.canonicalId(row.itemId()), row.quantity(),
                        (left, right) -> right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right));
        return balances;
    }

    private ItemStack balanceIcon(String language, MasterData.Snapshot masters, String id, long quantity,
                                  boolean javaPack, boolean bedrock) {
        var master = masters.item(id);
        ItemStack icon;
        if (master == null) {
            var denomination = GoldCurrency.denomination(id);
            Material material = denomination != null ? GOLD_ICONS.get(denomination.ordinal())
                    : id.equals("99a00008") ? Material.AMETHYST_SHARD : Material.PAPER;
            icon = ItemStack.of(material).withCustomName(name(language, masters, id));
            icon = ItemAppearance.hideVanillaTooltip(icon.withAmount(Math.clamp(quantity, 1, icon.maxStackSize())));
        } else {
            icon = ItemAppearance.displayStack(master, id, configuredName(master, id), quantity, false, javaPack, bedrock);
        }
        var lore = new ArrayList<>(icon.get(DataComponents.LORE, List.of()));
        lore.add(Component.empty());
        lore.add(text(language, "currency_quantity_heading"));
        lore.add(text(language, "currency_quantity", number(quantity)));
        lore.add(text(language, "currency_view_only"));
        return icon.withLore(lore);
    }

    private Component name(String language, MasterData.Snapshot masters, String id) {
        var master = masters.item(id);
        if (master != null) return COLORS.deserialize(configuredName(master, id).replace('§', '&'))
                .decoration(TextDecoration.ITALIC, false);
        var denom = GoldCurrency.denomination(id);
        if (denom != null) return text(language, "currency_name_" + denom.itemId());
        return id.equals("99a00008") ? text(language, "currency_name_astrald") : Component.text(id);
    }

    private static String configuredName(JsonObject master, String id) {
        return master.get("name") instanceof JsonPrimitive name ? name.getAsString() : id;
    }

    private void pageButton(String language, ActionMenu menu, int slot, String role, boolean enabled, int target,
                            int total, Runnable action) {
        ItemStack icon = enabled
                ? ItemStack.of(Material.PLAYER_HEAD)
                        .withCustomName(text(language, "party_page_" + role)
                                .color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                        .withLore(Component.text(target + " / " + total, NamedTextColor.GRAY)
                                .decoration(TextDecoration.ITALIC, false))
                : button(language, Material.PLAYER_HEAD, "gui_page_disabled", "gui_page_disabled_help");
        icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", icon);
        if (enabled) menu.button(slot, icon, action);
        else menu.setItemStack(slot, ActionMenu.control(icon));
    }

    private ItemStack closeButton(String language) {
        return InventoryMenusPaperArt.icon("close", button(language, Material.BARRIER, "currency_close", "gui_close_help")
                .withCustomName(text(language, "currency_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD)));
    }

    private static void fill(ActionMenu menu) {
        ItemStack panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private ItemStack button(String language, Material material, String key, String... loreKeys) {
        ItemStack icon = ItemStack.of(material).withCustomName(text(language, key));
        return icon.withLore(Arrays.stream(loreKeys).map(lore -> text(language, lore)).toList());
    }

    private Component text(String language, String key, Component... values) {
        return messages.component(language, key, values).decoration(TextDecoration.ITALIC, false);
    }

    private static Component number(long value) {
        return Component.text(NumberFormat.getIntegerInstance(Locale.JAPAN).format(value));
    }
}
