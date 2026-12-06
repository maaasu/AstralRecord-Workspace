package dev.astralrecord.dev2.feature.loginbonus;

import static org.junit.Assert.*;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.Test;

public class LoginBonusCalendarTest {
    @Test public void largestMonthDoesNotOverwriteArrowsOrReuseCalendarCells() {
        var month = YearMonth.of(2026, 8);
        var slots = new HashSet<Integer>();
        for (int day = 1; day <= month.lengthOfMonth(); day++)
            assertTrue(slots.add(LoginBonusCalendar.daySlot(month.atDay(day))));
        assertEquals(7, LoginBonusCalendar.daySlot(month.atDay(1)));
        assertEquals(47, LoginBonusCalendar.daySlot(month.atDay(31)));
        assertFalse(slots.contains(45));
        assertFalse(slots.contains(53));
    }

    @Test public void rendersReceivedExpiredAndClaimableDaysSeparately() {
        MinecraftServer.init();
        var month = YearMonth.of(2026, 8);
        var menu = LoginBonusCalendar.render(month, month.atDay(3), Set.of(month.atDay(1)), 6,
                Component::text, next -> {}, day -> {});
        assertEquals(Material.LIME_TERRACOTTA, menu.getItemStack(7).material());
        assertEquals(Material.GRAY_TERRACOTTA, menu.getItemStack(10).material());
        assertEquals(Material.CLOCK, menu.getItemStack(11).material());
        assertTrue(menu.getItemStack(11).get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false));
        assertEquals(Material.ARROW, menu.getItemStack(45).material());
        assertEquals(Material.ARROW, menu.getItemStack(53).material());
    }
    @Test public void onlyAppliedJavaThemeGetsSixRowHeaderAndVisibleRewardNames() {
        MinecraftServer.init();
        var month = YearMonth.of(2026, 12);
        var day = month.atDay(6);
        var menu = LoginBonusCalendar.render(month, day, Set.of(day), 6,
                id -> Component.text(id.equals("99a00001") ? "ルーンの金片" : "アストラルド"),
                next -> {}, date -> {}, true);
        var title = menu.getTitle();
        assertEquals(net.kyori.adventure.key.Key.key("astralrecord:gui"), title.children().getFirst().font());
        assertEquals("\uea00\uea15\uea01",
                ((net.kyori.adventure.text.TextComponent) title.children().getFirst()).content());
        assertEquals("2026年12月 ログイン報酬",
                ((net.kyori.adventure.text.TextComponent) title.children().getLast()).content());
        var dateItem = menu.getItemStack(LoginBonusCalendar.daySlot(day));
        var lore = dateItem.get(DataComponents.LORE);
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(1))
                .contains("ルーンの金片"));
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(2))
                .contains("アストラルド"));
        assertNotNull(dateItem.get(DataComponents.TOOLTIP_DISPLAY));
        var plain = LoginBonusCalendar.render(month, day, Set.of(day), 6,
                Component::text, next -> {}, date -> {}, false);
        assertTrue(plain.getTitle().children().isEmpty());
        assertEquals(net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY, plain.getTitle().color());
    }
}
