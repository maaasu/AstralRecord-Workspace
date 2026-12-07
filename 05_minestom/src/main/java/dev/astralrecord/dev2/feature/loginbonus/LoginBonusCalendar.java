package dev.astralrecord.dev2.feature.loginbonus;

import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.ChestGuiTitle;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class LoginBonusCalendar {
    private static final String[] WEEKDAYS = {"月", "火", "水", "木", "金", "土", "日"};

    private LoginBonusCalendar() {}

    public static ActionMenu render(YearMonth month, LocalDate today, Set<LocalDate> dates, int level,
                                    Function<String, Component> itemName, Consumer<YearMonth> page,
                                    Consumer<LocalDate> claim) {
        return render(month, today, dates, level, itemName, page, claim, false);
    }

    public static ActionMenu render(YearMonth month, LocalDate today, Set<LocalDate> dates, int level,
                                    Function<String, Component> itemName, Consumer<YearMonth> page,
                                    Consumer<LocalDate> claim, boolean themed) {
        return render(month, today, dates, level, itemName, page, claim, ignored -> {}, themed);
    }

    public static ActionMenu render(YearMonth month, LocalDate today, Set<LocalDate> dates, int level,
                                    Function<String, Component> itemName, Consumer<YearMonth> page,
                                    Consumer<LocalDate> claim, Consumer<LocalDate> unavailable, boolean themed) {
        return render(month, today, dates, level, itemName, page, claim, unavailable, themed, () -> today);
    }

    public static ActionMenu render(YearMonth month, LocalDate today, Set<LocalDate> dates, int level,
                                    Function<String, Component> itemName, Consumer<YearMonth> page,
                                    Consumer<LocalDate> claim, Consumer<LocalDate> unavailable, boolean themed,
                                    Supplier<LocalDate> currentDate) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, ChestGuiTitle.chest(6, month.getYear() + "年"
                + month.getMonthValue() + "月 ログイン報酬", themed));
        var filler = icon(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), 1, false);
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, filler);
        for (int day = 1; day <= month.lengthOfMonth(); day++) {
            var date = month.atDay(day);
            boolean received = dates.contains(date);
            boolean claimable = date.equals(today) && !received;
            boolean past = date.isBefore(today);
            var material = received ? Material.LIME_TERRACOTTA : past ? Material.GRAY_TERRACOTTA
                    : claimable ? Material.CLOCK : LoginBonusHoliday.isHolidayBonusDate(date) ? Material.MAP : Material.PAPER;
            var name = Component.text(day + "日", received ? NamedTextColor.GREEN : NamedTextColor.WHITE);
            var lore = new ArrayList<Component>();
            lore.add(Component.text(WEEKDAYS[date.getDayOfWeek().getValue() - 1], NamedTextColor.DARK_GRAY));
            for (var reward : LoginBonusRewards.forDay(date, level)) {
                lore.add(Component.text("報酬: ", NamedTextColor.GRAY)
                        .append(itemName.apply(reward.id()))
                        .append(Component.text(" ×" + reward.amount(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                        .decoration(TextDecoration.ITALIC, false));
            }
            lore.add(Component.empty());
            lore.add(Component.text(received ? "受け取り済み" : claimable ? "クリックで受け取り"
                            : past ? "受け取り期限切れ" : "未到達の報酬",
                    received ? NamedTextColor.GREEN : claimable ? NamedTextColor.YELLOW : NamedTextColor.GRAY));
            int slot = daySlot(date);
            var item = icon(material, name, lore, day, claimable);
            menu.button(slot, item, () -> {
                LocalDate now = currentDate.get();
                if (!today.equals(now)) {
                    page.accept(YearMonth.from(now));
                    return;
                }
                (claimable ? claim : unavailable).accept(date);
            });
        }
        menu.button(45, icon(Material.ARROW, Component.text("前の月", NamedTextColor.YELLOW),
                List.of(Component.text("クリックで前月へ移動", NamedTextColor.GRAY)), 1, false),
                () -> page.accept(month.minusMonths(1)));
        menu.button(53, icon(Material.ARROW, Component.text("次の月", NamedTextColor.YELLOW),
                List.of(Component.text("クリックで次月へ移動", NamedTextColor.GRAY)), 1, false),
                () -> page.accept(month.plusMonths(1)));
        return menu;
    }

    static int daySlot(LocalDate date) {
        int offset = date.withDayOfMonth(1).getDayOfWeek().getValue() % 7 + date.getDayOfMonth() - 1;
        return 9 * (offset / 7) + 1 + offset % 7;
    }

    private static ItemStack icon(Material material, Component name, List<Component> lore, int count, boolean glint) {
        var icon = ItemStack.builder(material).amount(count)
                .set(DataComponents.CUSTOM_NAME, name).set(DataComponents.LORE, lore);
        if (glint) icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return ItemAppearance.hideVanillaTooltip(ActionMenu.control(icon.build()));
    }
}
