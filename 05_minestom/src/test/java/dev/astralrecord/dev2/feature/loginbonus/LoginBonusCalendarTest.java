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
}
