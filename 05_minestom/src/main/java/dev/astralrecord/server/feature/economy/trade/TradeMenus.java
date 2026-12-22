package dev.astralrecord.server.feature.economy.trade;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.economy.trade.TradeService.Item;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 上段に送る内容、下段のバッグ・ホットバーに送信元を表示する。 */
public final class TradeMenus {
    public static final int OFFER_SLOTS = 45, BACK = 45, MODE = 47, GOLD = 48, SEND = 50, CLOSE = 53;
    public static final int BACK_GOLD = 21, MULT_GOLD = 22, CONFIRM_GOLD = 23;
    private static final int GUIDE = 46;
    static final int CLEAR = 9, LOWER_STEP = 10, MINUS = 11, HALF = 12, AMOUNT = 13;
    static final int DOUBLE = 14, PLUS = 15, RAISE_STEP = 16, MAX = 17;
    private static final long STEP_MAXIMUM = 1_000_000_000_000_000_000L;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private final MessageCatalog messages;

    public TradeMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    /** 金額編集を確定するまで、送信内容の Gold は変えない。 */
    public record GoldInput(long amount, long maximum, long step) {
        public GoldInput adjust(int slot, Click click) {
            return adjust(slot, click, 1);
        }

        public GoldInput adjust(int slot, Click click, int selectedMultiplier) {
            boolean shortcutShift = click instanceof Click.LeftShift || click instanceof Click.RightShift;
            boolean shift = shortcutShift || click instanceof Click.Left && selectedMultiplier >= 10;
            int multiplier = shortcutShift ? 10 : click instanceof Click.Right ? 5 : Math.max(1, selectedMultiplier);
            return switch (slot) {
                case CLEAR -> new GoldInput(0, maximum, step);
                case LOWER_STEP -> new GoldInput(amount, maximum, changeStep(false, shift));
                case MINUS -> new GoldInput(step > amount / multiplier ? 0 : amount - step * multiplier,
                        maximum, step);
                case HALF -> new GoldInput(amount / 2, maximum, step);
                case DOUBLE -> new GoldInput(increase(amount, 1), maximum, step);
                case PLUS -> new GoldInput(increase(step, multiplier), maximum, step);
                case RAISE_STEP -> new GoldInput(amount, maximum, changeStep(true, shift));
                case MAX -> new GoldInput(maximum, maximum, step);
                default -> this;
            };
        }

        private long changeStep(boolean up, boolean shift) {
            long value = step;
            int digits = shift ? 3 : 1;
            for (int i = 0; i < digits; i++) {
                value = up ? 10 * Math.min(value, STEP_MAXIMUM / 10) : Math.max(1, value / 10);
            }
            return value;
        }

        private long increase(long delta, int multiplier) {
            return delta > (maximum - amount) / multiplier ? maximum : amount + delta * multiplier;
        }
    }

    public ActionMenu offer(View inventory, MasterData.Snapshot definitions, String language, String target,
                            Collection<Item> items, long gold, boolean sending, boolean javaPack, boolean bedrock) {
        return offer(inventory, definitions, language, target, items, gold, sending, javaPack, bedrock, GuiQuantityMode.ONE);
    }

    public ActionMenu offer(View inventory, MasterData.Snapshot definitions, String language, String target,
                            Collection<Item> items, long gold, boolean sending, boolean javaPack, boolean bedrock,
                            GuiQuantityMode quantityMode) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, text(language, "trade_title", Component.text(target)));
        fill(menu);
        int slot = 0;
        for (Item item : items) menu.setItemStack(slot++, offered(inventory, definitions, language, item, javaPack, bedrock));
        menu.setItemStack(GUIDE, withArt("guide", icon(Material.KNOWLEDGE_BOOK, text(language, "trade_guide"),
                text(language, "trade_guide_add"), text(language, "trade_guide_remove")))
                .with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item"));
        menu.setItemStack(MODE, quantityMode.button(messages, language, true));
        menu.setItemStack(GOLD, InventoryMenusPaperArt.navigation("currency", icon(Material.PLAYER_HEAD, text(language, "trade_gold"),
                text(language, "trade_gold_amount", number(gold)))));
        menu.setItemStack(SEND, sending
                ? withArt("processing", icon(Material.CLOCK, text(language, "trade_saving")))
                : withArt("confirm", icon(Material.LIME_CONCRETE, text(language, "trade_send"),
                    text(language, "trade_recipient", Component.text(target)),
                    text(language, "trade_send_no_approval"))));
        var close = withArt("close", icon(Material.BARRIER, text(language, "trade_close")
                .color(NamedTextColor.RED).decorate(TextDecoration.BOLD), text(language, "gui_close_help")));
        menu.setItemStack(BACK, close);
        menu.setItemStack(CLOSE, close);
        return menu;
    }

    public ActionMenu gold(String language, GoldInput input) {
        return gold(language, input, 1);
    }

    public ActionMenu gold(String language, GoldInput input, int multiplier) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, text(language, "trade_gold_title"));
        fill(menu);
        Component step = text(language, "trade_gold_step", number(input.step()));
        Component stepHelp = text(language, "trade_gold_step_help");
        Component amountHelp = text(language, "trade_gold_multiply_help");
        menu.setItemStack(CLEAR, withArt("cancel", icon(Material.RED_CONCRETE, text(language, "trade_gold_clear"))));
        menu.setItemStack(LOWER_STEP, icon(Material.REDSTONE, text(language, "trade_gold_lower_step"), step, stepHelp));
        menu.setItemStack(MINUS, withArt("decrease", icon(Material.RED_CONCRETE,
                text(language, "trade_gold_decrease", number(input.step())), amountHelp)));
        menu.setItemStack(HALF, icon(Material.ORANGE_STAINED_GLASS_PANE, text(language, "trade_gold_half"),
                text(language, "trade_gold_amount", number(input.amount() / 2))));
        menu.setItemStack(AMOUNT, InventoryMenusPaperArt.navigation("currency", icon(Material.PLAYER_HEAD,
                text(language, "trade_gold_amount", number(input.amount())),
                text(language, "trade_gold_max", number(input.maximum())), step)));
        menu.setItemStack(DOUBLE, icon(Material.LIME_STAINED_GLASS_PANE, text(language, "trade_gold_double"),
                text(language, "trade_gold_amount", number(input.increase(input.amount(), 1)))));
        menu.setItemStack(PLUS, withArt("increase", icon(Material.LIME_CONCRETE,
                text(language, "trade_gold_increase", number(input.step())), amountHelp)));
        menu.setItemStack(RAISE_STEP, icon(Material.GLOWSTONE_DUST, text(language, "trade_gold_raise_step"), step, stepHelp));
        menu.setItemStack(MAX, icon(Material.EMERALD_BLOCK, text(language, "trade_gold_use_max"),
                text(language, "trade_gold_max", number(input.maximum()))));
        menu.setItemStack(BACK_GOLD, InventoryMenusPaperArt.navigation("back",
                icon(Material.CHEST, text(language, "trade_back")
                        .color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD), text(language, "gui_back_help"))));
        ItemStack multButton = withArt("settings", icon(Material.COMPARATOR,
                text(language, "gui_mult_title", Component.text(multiplier).color(NamedTextColor.YELLOW))
                        .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                text(language, "trade_gold_mult_cycle"), text(language, "gui_mult_shortcuts")));
        menu.setItemStack(MULT_GOLD, multiplier == 1 ? multButton
                : multButton.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true));
        menu.setItemStack(CONFIRM_GOLD, withArt("confirm", icon(Material.LIME_CONCRETE,
                text(language, "trade_confirm_amount"), text(language, "trade_gold_amount", number(input.amount())))));
        return menu;
    }

    private ItemStack offered(View view, MasterData.Snapshot definitions, String language, Item item,
                              boolean pack, boolean bedrock) {
        var row = item.entry();
        var master = definitions.item(row.itemId());
        String name = rawName(master, language);
        var stack = ItemAppearance.displayStack(master, row.itemId(), name, item.quantity(),
                row.instanceId() != null, pack, bedrock, view.equipmentInstance(row.instanceId()), definitions::item, definitions::characterClass);
        var lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.add(text(language, "trade_item_quantity", number(item.quantity())));
        return stack.withLore(lore);
    }

    public Component itemName(JsonObject master, String language) {
        return COLORS.deserialize(rawName(master, language));
    }

    private String rawName(JsonObject master, String language) {
        if (master != null && master.get("name") instanceof JsonPrimitive label && label.isString())
            return label.getAsString();
        return messages.text(language, "P_6212");
    }

    private Component text(String language, String key, Component... parameters) {
        return messages.component(language, key, parameters);
    }

    private static void fill(ActionMenu menu) {
        ItemStack panel = withArt("panel", ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .withCustomName(Component.space()));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private static ItemStack withArt(String role, ItemStack item) {
        return InventoryMenusPaperArt.icon(role, item);
    }

    private static ItemStack icon(Material material, Component name, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material)
                .withCustomName(name.colorIfAbsent(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false))
                .withLore(List.of(lore)));
    }

    public static Component number(long value) {
        return Component.text(String.format(Locale.ROOT, "%,d", value));
    }
}
