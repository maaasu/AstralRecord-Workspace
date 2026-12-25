package dev.astralrecord.server.feature.economy.currency;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.text.NumberFormat;
import java.util.ArrayList;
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
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 通貨の残高一覧画面。ゴールド系通貨はルーンの金片（99a00001）に統合して表示する。 */
public final class CurrencyMenus {
    private static final int PAGE_SIZE = 45;
    private static final int SUMMARY_SIZE = 10;
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private final MessageCatalog messages;

    public CurrencyMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           boolean javaPack, boolean bedrock, boolean fromMenu,
                           IntConsumer navigate, Runnable back) {
        return list(language, view, masters, page, javaPack, bedrock, fromMenu,
                GuiQuantityMode.ONE, () -> {}, navigate, back);
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           boolean javaPack, boolean bedrock, boolean fromMenu,
                           GuiQuantityMode quantityMode, Runnable toggleQuantityMode,
                           IntConsumer navigate, Runnable back) {
        return list(language, view, masters, page, javaPack, bedrock, fromMenu,
                quantityMode, toggleQuantityMode, navigate, back, () -> {});
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           boolean javaPack, boolean bedrock, boolean fromMenu,
                           GuiQuantityMode quantityMode, Runnable toggleQuantityMode,
                           IntConsumer navigate, Runnable back, Runnable denied) {
        var balances = balances(view);
        if (!balances.containsKey(GoldCurrency.GOLD_ITEM_ID)) balances.putFirst(GoldCurrency.GOLD_ITEM_ID, 0L);
        var entries = new ArrayList<>(balances.entrySet());
        int last = (entries.size() - 1) / PAGE_SIZE;
        int current = Math.clamp(page, 0, last);
        Component title = text(language, "currency_title").color(NamedTextColor.GOLD)
                .append(Component.text(" " + (current + 1) + "/" + (last + 1)));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        menu.useListActionPanel();
        GuiChrome.fillPanel(menu);
        var items = entries.subList(current * PAGE_SIZE, Math.min((current + 1) * PAGE_SIZE, entries.size()));
        for (int slot = 0; slot < items.size(); slot++) {
            var item = items.get(slot);
            ItemStack icon = balanceIcon(language, masters, item.getKey(), item.getValue(), javaPack, bedrock);
            menu.setItemStack(slot, icon);
        }
        pageButton(language, menu, 45, false, current > 0, current, last + 1,
                () -> navigate.accept(current - 1), denied);
        pageButton(language, menu, 53, true, current < last, current + 2, last + 1,
                () -> navigate.accept(current + 1), denied);
        menu.button(47, quantityMode.button(messages, language, true), toggleQuantityMode);
        ItemStack exitIcon = fromMenu
                ? GuiChrome.backItem(text(language, "gui_back_to", text(language, "gui_main_menu")),
                        text(language, "gui_back_help"))
                : GuiChrome.closeItem(text(language, "currency_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        text(language, "gui_close_help"));
        menu.button(49, exitIcon, back);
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
            Component name = name(language, masters, id);
            lines.add(name.append(Component.text(": ", NamedTextColor.YELLOW)
                    .append(number(balance.getValue()))));
        }
        if (balances.size() > SUMMARY_SIZE) lines.add(Component.text("…", NamedTextColor.GRAY));
        return List.copyOf(lines);
    }

    private static LinkedHashMap<String, Long> balances(View view) {
        var balances = new LinkedHashMap<String, Long>();
        GoldCurrency.rows(view).stream()
                .filter(row -> row.itemId() != null && row.instanceId() == null && row.quantity() > 0)
                .sorted(Comparator.comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::id))
                .forEach(row -> {
                    String canonical = GoldCurrency.canonicalId(row.itemId());
                    long amount;
                    if (GoldCurrency.GOLD_ITEM_ID.equals(canonical)) {
                        long unit = GoldCurrency.unitValue(row.itemId());
                        amount = row.quantity() > Long.MAX_VALUE / unit ? Long.MAX_VALUE : row.quantity() * unit;
                    } else {
                        amount = row.quantity();
                    }
                    balances.merge(canonical, amount,
                            (left, right) -> right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right);
                });
        return balances;
    }

    private ItemStack balanceIcon(String language, MasterData.Snapshot masters, String id, long quantity,
                                  boolean javaPack, boolean bedrock) {
        var master = masters.item(id);
        ItemStack icon;
        if (master == null) {
            Material material = id.equals(GoldCurrency.GOLD_ITEM_ID) ? Material.GOLD_NUGGET
                    : id.equals(GoldCurrency.ASTRALD_ITEM_ID) ? Material.AMETHYST_SHARD : Material.PAPER;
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
        if (id.equals(GoldCurrency.GOLD_ITEM_ID)) return text(language, "currency_name_99a00001").color(NamedTextColor.GOLD);
        return id.equals(GoldCurrency.ASTRALD_ITEM_ID) ? text(language, "currency_name_astrald") : Component.text(id);
    }

    private static String configuredName(JsonObject master, String id) {
        return master.get("name") instanceof JsonPrimitive name ? name.getAsString() : id;
    }

    private void pageButton(String language, ActionMenu menu, int slot, boolean next, boolean enabled, int target,
                            int total, Runnable action, Runnable denied) {
        String role = next ? "next" : "previous";
        Component label = enabled
                ? text(language, "party_page_" + role).color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD)
                : text(language, "gui_page_disabled");
        List<Component> lore = enabled
                ? List.of(Component.text(target + " / " + total, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false))
                : List.of(text(language, "gui_page_disabled_help"));
        menu.button(slot, GuiChrome.pageItem(next, enabled, label, lore), enabled ? action : denied);
    }

    private Component text(String language, String key, Component... values) {
        return messages.component(language, key, values).decoration(TextDecoration.ITALIC, false);
    }

    private static Component number(long value) {
        return Component.text(NumberFormat.getIntegerInstance(Locale.JAPAN).format(value));
    }
}
