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
        var line = lore.get(1);
        assertEquals("報酬: ルーンの金片 ×1000",
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line));
        var count = line.children().getLast();
        assertEquals(net.kyori.adventure.text.format.NamedTextColor.YELLOW, count.color());
        assertEquals(net.kyori.adventure.text.format.TextDecoration.State.TRUE,
                count.decoration(net.kyori.adventure.text.format.TextDecoration.BOLD));
        assertEquals(net.kyori.adventure.text.format.TextDecoration.State.FALSE,
                line.decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC));
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(2))
                .contains("アストラルド"));
        assertNotNull(dateItem.get(DataComponents.TOOLTIP_DISPLAY));
        var plain = LoginBonusCalendar.render(month, day, Set.of(day), 6,
                Component::text, next -> {}, date -> {}, false);
        assertTrue(plain.getTitle().children().isEmpty());
        assertEquals(net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY, plain.getTitle().color());
    }
    @Test public void unavailableDaysRespondWithoutCallingClaim() {
        MinecraftServer.init();
        var month = YearMonth.of(2026, 12);
        var clicked = new java.util.ArrayList<LocalDate>();
        var claims = new java.util.ArrayList<LocalDate>();
        var pages = new java.util.ArrayList<YearMonth>();
        var connection = new net.minestom.server.network.player.PlayerConnection() {
            @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() {
                return new java.net.InetSocketAddress("127.0.0.1", 0);
            }
        };
        var player = new net.minestom.server.entity.Player(connection,
                new net.minestom.server.network.player.GameProfile(java.util.UUID.randomUUID(), "LoginCalendar"));
        var today = month.atDay(5);
        var calendar = LoginBonusCalendar.render(month, today, Set.of(today), 1, Component::text,
                pages::add, claims::add, clicked::add, false);
        player.openInventory(calendar);
        for (var date : java.util.List.of(month.atDay(4), today, month.atDay(6)))
            click(player, LoginBonusCalendar.daySlot(date));
        click(player, 45);
        click(player, 53);
        assertEquals(java.util.List.of(month.atDay(4), today, month.atDay(6)), clicked);
        assertEquals(java.util.List.of(month.minusMonths(1), month.plusMonths(1)), pages);
        assertTrue(claims.isEmpty());

        var fresh = LoginBonusCalendar.render(month, today, Set.of(), 1, Component::text,
                pages::add, claims::add, clicked::add, false);
        player.openInventory(fresh);
        click(player, LoginBonusCalendar.daySlot(today));
        assertEquals(java.util.List.of(today), claims);
        player.closeInventory();
    }

    @Test public void staleLoginRewardPageRefreshesToCurrentMonthWithoutSubmittingOldClaim() {
        MinecraftServer.init();
        var oldDate = LocalDate.of(2026, 12, 31);
        var current = new java.util.concurrent.atomic.AtomicReference<>(oldDate);
        var claims = new java.util.ArrayList<LocalDate>();
        var pages = new java.util.ArrayList<YearMonth>();
        var disabled = new java.util.ArrayList<LocalDate>();
        var connection = new net.minestom.server.network.player.PlayerConnection() {
            @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() {
                return new java.net.InetSocketAddress("127.0.0.1", 0);
            }
        };
        var player = new net.minestom.server.entity.Player(connection,
                new net.minestom.server.network.player.GameProfile(java.util.UUID.randomUUID(), "LoginDayChange"));
        var oldPage = LoginBonusCalendar.render(YearMonth.from(oldDate), oldDate, Set.of(), 1,
                Component::text, pages::add, claims::add, disabled::add, false, current::get);
        player.openInventory(oldPage);
        var newDate = oldDate.plusDays(1);
        current.set(newDate);
        click(player, LoginBonusCalendar.daySlot(oldDate));
        assertEquals(java.util.List.of(YearMonth.from(newDate)), pages);
        assertTrue(claims.isEmpty());
        assertTrue(disabled.isEmpty());
        var newPage = LoginBonusCalendar.render(YearMonth.from(newDate), newDate, Set.of(), 1,
                Component::text, pages::add, claims::add, disabled::add, false, current::get);
        player.openInventory(newPage);
        click(player, LoginBonusCalendar.daySlot(newDate));
        assertEquals(java.util.List.of(newDate), claims);
        player.closeInventory();
    }

    private static void click(net.minestom.server.entity.Player player, int slot) {
        var event = new net.minestom.server.event.inventory.InventoryPreClickEvent(player.getOpenInventory(),
                player, new net.minestom.server.inventory.click.Click.Left(slot));
        dev.astralrecord.dev2.shared.gui.ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }
}
