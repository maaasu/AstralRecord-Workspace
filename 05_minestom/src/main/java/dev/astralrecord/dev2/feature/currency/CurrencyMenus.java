package dev.astralrecord.dev2.feature.currency;

import dev.astralrecord.dev2.feature.currency.GoldCurrency.Denomination;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 通貨の残高一覧と、ゴールドの額面を等価交換する画面。 */
public final class CurrencyMenus {
    @FunctionalInterface public interface Exchange {
        void accept(ActionMenu menu, Denomination source, boolean up, boolean all);
    }

    private static final int PAGE_SIZE = 45;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final List<Material> GOLD_ICONS = List.of(Material.GOLD_NUGGET, Material.RAW_GOLD,
            Material.GOLD_INGOT, Material.GOLD_BLOCK, Material.DIAMOND, Material.DIAMOND_BLOCK, Material.NETHER_STAR);
    private final MessageCatalog messages;

    public CurrencyMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    public ActionMenu list(String language, View view, MasterData.Snapshot masters, int page,
                           IntConsumer navigate, Runnable exchange, Runnable close) {
        var balances = new LinkedHashMap<String, Long>();
        for (var row : GoldCurrency.rows(view)) {
            if (row.itemId() == null || row.instanceId() != null) continue;
            String id = row.itemId().toLowerCase(Locale.ROOT);
            var denomination = GoldCurrency.denomination(id);
            if (denomination != null) id = denomination.itemId();
            if (id.equals("astrald")) id = "99a00008";
            balances.merge(id, row.quantity(), (a, b) -> b > Long.MAX_VALUE - a ? Long.MAX_VALUE : a + b);
        }
        var entries = new ArrayList<>(balances.entrySet());
        int last = Math.max(0, (entries.size() - 1) / PAGE_SIZE);
        int current = Math.clamp(page, 0, last);
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, text(language, "currency_title"));
        var items = entries.subList(current * PAGE_SIZE, Math.min((current + 1) * PAGE_SIZE, entries.size()));
        for (int slot = 0; slot < items.size(); slot++) {
            var item = items.get(slot);
            var icon = icon(language, masters, item.getKey()).withLore(
                    text(language, "currency_count", number(item.getValue())), text(language, "currency_view_only"));
            menu.setItemStack(slot, icon);
        }
        menu.setItemStack(47, total(language, view));
        if (current > 0) menu.button(45, button(language, Material.ARROW, "trash_previous"), () -> navigate.accept(current - 1));
        if (current < last) menu.button(53, button(language, Material.ARROW, "trash_next"), () -> navigate.accept(current + 1));
        if (GoldCurrency.count(view, Denomination.CORE) > 0)
            menu.button(51, button(language, Material.EMERALD, "currency_exchange_title"), exchange);
        menu.button(49, button(language, Material.BARRIER, "currency_close"), close);
        return menu;
    }

    public ActionMenu exchange(String language, View view, MasterData.Snapshot masters, Exchange action, Runnable close) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, text(language, "currency_exchange_title"));
        menu.setItemStack(4, total(language, view));
        for (var denomination : Denomination.values()) {
            var lore = new ArrayList<Component>();
            lore.add(text(language, "currency_value", number(denomination.value())));
            lore.add(text(language, "currency_count", number(GoldCurrency.count(view, denomination))));
            if (denomination.higher() != null)
                lore.add(text(language, "currency_up", name(language, masters, denomination.higher().itemId())));
            if (denomination.lower() != null)
                lore.add(text(language, "currency_down", name(language, masters, denomination.lower().itemId())));
            var icon = icon(language, masters, denomination.itemId()).withLore(lore);
            menu.buttonClick(10 + denomination.ordinal(), icon, click -> action.accept(menu, denomination,
                    click instanceof Click.Left || click instanceof Click.LeftShift,
                    click instanceof Click.LeftShift || click instanceof Click.RightShift));
        }
        menu.button(22, button(language, Material.BARRIER, "currency_close"), close);
        return menu;
    }

    private ItemStack total(String language, View view) {
        return button(language, Material.SUNFLOWER, "currency_total")
                .withLore(text(language, "currency_value_only", number(GoldCurrency.balance(view))));
    }

    private ItemStack icon(String language, MasterData.Snapshot masters, String id) {
        var master = masters.item(id);
        var denomination = GoldCurrency.denomination(id);
        ItemStack icon;
        if (master != null) icon = ItemAppearance.from(master).stack(1, false);
        else if (denomination != null) icon = ItemStack.of(GOLD_ICONS.get(denomination.ordinal()));
        else icon = ItemStack.of(id.equals("99a00008") ? Material.AMETHYST_SHARD : Material.PAPER);
        return icon.withCustomName(name(language, masters, id));
    }

    private Component name(String language, MasterData.Snapshot masters, String id) {
        var master = masters.item(id);
        if (master != null && master.has("name")) return COLORS.deserialize(master.get("name").getAsString().replace('§', '&'));
        var denom = GoldCurrency.denomination(id);
        if (denom != null) return text(language, "currency_name_" + denom.itemId());
        return id.equals("99a00008") ? text(language, "currency_name_astrald") : Component.text(id);
    }

    private ItemStack button(String language, Material material, String key) {
        return ItemStack.of(material).withCustomName(text(language, key));
    }

    private Component text(String language, String key, Component... values) {
        return messages.component(language, key, values);
    }

    private static Component number(long value) {
        return Component.text(NumberFormat.getIntegerInstance(Locale.JAPAN).format(value));
    }
}
