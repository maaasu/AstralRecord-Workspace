package io.github.maaasu.astralRecord.shared.gui;

import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionTransitionService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GuiOpenSupportTransitionTest {
    /**
     * 統合版の既存コンテナは明示closeの後にtargetを開き、同tickの成功で旧close候補を無効にする。
     */
    @Test
    void bedrockReplacementClosesBeforeOpeningAndPreservesSession() {
        Fixture f = new Fixture(true, false);
        GuiSessionTransitionService sessions = new GuiSessionTransitionService();
        sessions.registerOpened(f.player.getUniqueId(), f.source);
        AtomicReference<GuiSessionTransitionService.CloseToken> close = new AtomicReference<>();
        doAnswer(call -> {
            close.set(sessions.beginClose(f.player.getUniqueId(), f.source));
            f.current.set(f.neutral);
            return null;
        }).when(f.player).closeInventory(InventoryCloseEvent.Reason.OPEN_NEW);
        try (var title = mockStatic(GuiResourcePackTitle.class)) {
            title.when(() -> GuiResourcePackTitle.open(f.player, f.target)).thenAnswer(call -> {
                assertSame(f.neutral, f.current.get());
                assertNotNull(close.get());
                f.current.set(f.target);
                sessions.registerOpened(f.player.getUniqueId(), f.target);
                return f.view;
            });
            assertTrue(f.open(f.target));
            verify(f.player, times(1)).closeInventory(InventoryCloseEvent.Reason.OPEN_NEW);
            assertNull(sessions.finishClose(f.player.getUniqueId(), close.get()));
        }
    }

    /**
     * 統合版の対応メニューは一度だけ開き、ページを切り替えても同じ上段に表示します。
     */
    @Test
    void bedrockMenuPagesKeepTheSameContainerAndTheirOwnState() {
        Fixture f = new Fixture(true, true);
        ItemStack editedItem = mock(ItemStack.class);
        ItemStack nextItem = mock(ItemStack.class);
        when(editedItem.clone()).thenReturn(editedItem);
        when(nextItem.clone()).thenReturn(nextItem);
        ItemStack[] firstItems = new ItemStack[54];
        ItemStack[] secondItems = new ItemStack[27];
        secondItems[1] = nextItem;
        Inventory first = menuPage(firstItems);
        Inventory second = menuPage(secondItems);
        Inventory displayed = mock(Inventory.class);
        PluginManager plugins = mock(PluginManager.class);
        AtomicReference<InventoryHolder> displayHolder = new AtomicReference<>();
        AtomicReference<ItemStack[]> displayItems = new AtomicReference<>();
        when(displayed.getSize()).thenReturn(54);
        when(displayed.getHolder()).thenAnswer(call -> displayHolder.get());
        when(displayed.getHolder(false)).thenAnswer(call -> displayHolder.get());
        when(displayed.getContents()).thenAnswer(call -> displayItems.get().clone());
        doAnswer(call -> {
            displayItems.set(call.getArgument(0));
            return null;
        }).when(displayed).setContents(any(ItemStack[].class));
        when(f.player.openInventory(displayed)).thenAnswer(call -> {
            f.current.set(displayed);
            return f.view;
        });

        try (var bukkit = mockStatic(Bukkit.class); var title = mockStatic(GuiResourcePackTitle.class)) {
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), any(Component.class)))
                .thenAnswer(call -> {
                    displayHolder.set(call.getArgument(0));
                    return displayed;
                });
            bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);

            assertTrue(f.open(first));
            assertSame(displayed, BedrockMenuInventory.displayed(f.player, first));
            displayItems.get()[53] = editedItem;

            assertTrue(GuiOpenSupport.openIfSourceIsCurrent(f.player, displayed, second, true, ignored -> false, gui -> gui == second));

            assertSame(displayed, f.current.get());
            assertSame(second, BedrockMenuInventory.page(displayed));
            assertSame(second.getHolder(), BedrockMenuInventory.holder(displayed));
            assertNull(BedrockMenuInventory.displayed(f.player, first));
            assertSame(displayed, BedrockMenuInventory.displayed(f.player, second));
            assertSame(nextItem, displayItems.get()[1]);
            assertNull(displayItems.get()[53]);
            var savedPage = ArgumentCaptor.forClass(ItemStack[].class);
            verify(first).setContents(savedPage.capture());
            assertSame(editedItem, savedPage.getValue()[53]);
            var pageChange = ArgumentCaptor.forClass(BedrockMenuPageChangeEvent.class);
            verify(plugins).callEvent(pageChange.capture());
            assertSame(first, pageChange.getValue().getPreviousPage());
            assertSame(displayed, pageChange.getValue().getInventory());

            verify(f.player).openInventory(any(Inventory.class));
            verify(f.player, never()).closeInventory(any(InventoryCloseEvent.Reason.class));
            verify(f.player, never()).updateInventory();
            title.verifyNoInteractions();
        }
    }

    /**
     * Java 版は対応メニューでも元の Inventory をそのまま表示します。
     */
    @Test
    void javaMenuPageUsesTheOriginalInventory() {
        Fixture f = new Fixture(false, false);
        Inventory page = menuPage(new ItemStack[27]);
        try (var bukkit = mockStatic(Bukkit.class); var title = mockStatic(GuiResourcePackTitle.class)) {
            title.when(() -> GuiResourcePackTitle.open(f.player, page)).thenAnswer(call -> {
                f.current.set(page);
                return f.view;
            });

            assertTrue(f.open(page));

            assertSame(page, f.current.get());
            title.verify(() -> GuiResourcePackTitle.open(f.player, page));
            bukkit.verifyNoInteractions();
            verify(f.player, never()).closeInventory(any(InventoryCloseEvent.Reason.class));
        }
    }

    /**
     * Java版の画面置換では追加の明示closeを送らず、成功したtargetを保持する。
     */
    @Test
    void javaReplacementDoesNotAddAnExplicitClose() {
        assertOpensWithoutClose(new Fixture(false, false));
    }

    /**
     * 統合版の通常インベントリからの初回表示では追加closeを送らない。
     */
    @Test
    void bedrockInitialOpenDoesNotCloseThePlayerInventory() {
        assertOpensWithoutClose(new Fixture(true, true));
    }

    /**
     * 遷移元が既に変わった場合とログアウト済みの場合は、旧要求で画面を閉じたり開いたりしない。
     */
    @Test
    void obsoleteSourceAndOfflinePlayerCannotCloseOrOpenInventories() {
        for (boolean offline : new boolean[]{false, true}) {
            Fixture f = new Fixture(true, false);
            if (offline) when(f.player.isOnline()).thenReturn(false);
            else f.current.set(f.neutral);
            try (var title = mockStatic(GuiResourcePackTitle.class)) {
                assertFalse(f.open(f.target));
                verify(f.player, never()).closeInventory(any(InventoryCloseEvent.Reason.class));
                title.verifyNoInteractions();
            }
        }
    }

    /**
     * 明示close中に別GUIへ遷移した場合または切断した場合は、予約していたtargetで上書きしない。
     */
    @Test
    void closeHandlerRedirectAndDisconnectCannotBeOverwritten() {
        for (boolean offline : new boolean[]{false, true}) {
            Fixture f = new Fixture(true, false);
            Inventory redirected = mock(Inventory.class);
            doAnswer(call -> {
                f.current.set(offline ? f.neutral : redirected);
                if (offline) when(f.player.isOnline()).thenReturn(false);
                return null;
            }).when(f.player).closeInventory(InventoryCloseEvent.Reason.OPEN_NEW);
            try (var title = mockStatic(GuiResourcePackTitle.class)) {
                assertFalse(f.open(f.target));
                title.verifyNoInteractions();
                assertSame(offline ? f.neutral : redirected, f.current.get());
            }
        }
    }

    /**
     * 明示close後にtarget表示が拒否された場合、遷移を成功として扱わない。
     */
    @Test
    void rejectedTargetDoesNotReportAnOpenedTransition() {
        Fixture f = new Fixture(true, false);
        try (var title = mockStatic(GuiResourcePackTitle.class)) {
            assertFalse(f.open(f.target));
            assertSame(f.neutral, f.current.get());
            title.verify(() -> GuiResourcePackTitle.open(f.player, f.target), times(1));
        }
    }

    /**
     * 統合版でも同じinventoryインスタンスの再表示に追加closeを送らない。
     */
    @Test
    void sameInventoryRefreshDoesNotAddAnExplicitClose() {
        Fixture f = new Fixture(true, false);
        try (var title = mockStatic(GuiResourcePackTitle.class)) {
            assertTrue(f.open(f.source));
            verify(f.player, never()).closeInventory(any(InventoryCloseEvent.Reason.class));
            title.verify(() -> GuiResourcePackTitle.open(f.player, f.source), times(1));
        }
    }

    /**
     * close中に後続の表示予約が作られた場合は旧targetを開かず、後続予約を保持する。
     */
    @Test
    void newerRequestCreatedDuringCloseSupersedesTheTarget() throws Exception {
        Fixture f = new Fixture(true, false);
        var field = GuiOpenSupport.class.getDeclaredField("PENDING_TRANSITIONS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<UUID, Object> pending = (java.util.Map<UUID, Object>) field.get(null);
        Class<?> type = Class.forName(GuiOpenSupport.class.getName() + "$PendingTransition");
        var constructor = type.getDeclaredConstructor(Runnable.class, Runnable.class);
        constructor.setAccessible(true);
        Object newer = constructor.newInstance(mock(Runnable.class), mock(Runnable.class));
        doAnswer(call -> {
            f.current.set(f.neutral);
            pending.put(f.player.getUniqueId(), newer);
            return null;
        }).when(f.player).closeInventory(InventoryCloseEvent.Reason.OPEN_NEW);
        try (var title = mockStatic(GuiResourcePackTitle.class)) {
            assertFalse(f.open(f.target));
            assertSame(newer, pending.get(f.player.getUniqueId()));
            title.verifyNoInteractions();
        } finally {
            pending.remove(f.player.getUniqueId());
        }
    }

    private static Inventory menuPage(ItemStack[] items) {
        Inventory inventory = mock(Inventory.class);
        BedrockMenuInventory.Page holder = mock(BedrockMenuInventory.Page.class);
        when(inventory.getHolder()).thenReturn(holder);
        when(inventory.getHolder(false)).thenReturn(holder);
        when(inventory.getSize()).thenReturn(items.length);
        when(inventory.getContents()).thenReturn(items);
        return inventory;
    }

    private static void assertOpensWithoutClose(Fixture f) {
        try (var title = mockStatic(GuiResourcePackTitle.class)) {
            title.when(() -> GuiResourcePackTitle.open(f.player, f.target)).thenAnswer(call -> {
                f.current.set(f.target);
                return f.view;
            });
            assertTrue(f.open(f.target));
            verify(f.player, never()).closeInventory(any(InventoryCloseEvent.Reason.class));
        }
    }

    /** 疑似サーバーを起動せず、共通画面遷移の状態とAPI境界だけを再現します。 */
    private static final class Fixture {
        private final Player player = mock(Player.class);
        private final Inventory source = mock(Inventory.class);
        private final Inventory target = mock(Inventory.class);
        private final Inventory neutral = mock(Inventory.class);
        private final InventoryView view = mock(InventoryView.class);
        private final AtomicReference<Inventory> current = new AtomicReference<>(source);

        private final boolean bedrock;
        private final boolean playerInventory;

        private Fixture(boolean bedrock, boolean playerInventory) {
            this.bedrock = bedrock;
            this.playerInventory = playerInventory;
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.isOnline()).thenReturn(true);
            when(player.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenAnswer(call -> current.get());
            doAnswer(call -> {
                current.set(neutral);
                return null;
            }).when(player).closeInventory(InventoryCloseEvent.Reason.OPEN_NEW);
        }

        private boolean open(Inventory destination) {
            return GuiOpenSupport.openIfSourceIsCurrent(player, source, destination, bedrock,
                inventory -> inventory == neutral || (inventory == source && playerInventory),
                inventory -> inventory.getHolder() instanceof BedrockMenuInventory.Page);
        }
    }
}
