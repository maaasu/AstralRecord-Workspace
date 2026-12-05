package dev.astralrecord.dev2.feature.storage.gui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Amount;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Entry;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportTest;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class StorageMenusTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    @Test
    public void suppressesInputWhileLoadingAndIgnoresAReplyAfterChangingBedrockPage() {
        MinecraftServer.init();
        Player player = player(new UUID(0, 825), ".StorageFixture");
        var requests = new AtomicInteger();
        var fail = new AtomicReference<Consumer<Exception>>();
        var menus = new StorageMenus((who, transfer, success, failure) -> {
            requests.incrementAndGet();
            fail.set(failure);
        }, (who, slot) -> {
            throw new AssertionError("読込中に所持行が参照されました");
        }, (who, key, args) -> {}, who -> {});

        menus.open(player, false, () -> true);
        var physical = (ActionMenu) player.getOpenInventory();
        assertNotNull(physical);
        assertEquals(Material.CLOCK, physical.getItemStack(22).material());
        for (Click click : List.of(new Click.Left(0), new Click.LeftShift(0), new Click.Middle(0),
                new Click.Double(0), new Click.HotbarSwap(0, 0), new Click.DropSlot(0, true),
                new Click.LeftDrag(List.of(0, 1)))) {
            assertClaimed(menus, player, physical, click);
        }
        assertClaimed(menus, player, player.getInventory(), new Click.RightShift(2));
        menus.open(player, false, () -> true);
        assertEquals(1, requests.get());

        var otherPage = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別画面"));
        assertSame(physical, BedrockInventoryBridge.open(player, otherPage));
        assertSame(otherPage, BedrockInventoryBridge.logical(physical));
        fail.get().accept(new IOException("古い応答"));
        assertSame(physical, player.getOpenInventory());
        assertSame(otherPage, BedrockInventoryBridge.logical(physical));
        assertFalse(menus.click(new InventoryPreClickEvent(physical, player, new Click.Left(0))));
    }

    @Test
    public void selectsTheShownUpperAndLowerEntriesAndRejectsOldVersions() throws IOException {
        MinecraftServer.init();
        var view = StorageTransportTest.menuView(temporary.getRoot().toPath());
        Entry stored = view.entries(Kind.STORAGE).getFirst();
        Entry bag = view.entries(Kind.BAG).getFirst();
        var nativeRow = new AtomicReference<>(projected(bag, bag.updatedAt()));
        var pending = new AtomicReference<Consumer<StorageMenus.Result>>();
        var requests = new ArrayList<StorageMenus.Transfer>();
        Player player = player(UUID.randomUUID(), "StorageFixture");
        var menus = new StorageMenus((who, transfer, success, failure) -> {
            assertSame(player, who);
            if (transfer == null) {
                success.accept(new StorageMenus.Result(view, 0));
            } else {
                requests.add(transfer);
                pending.set(success);
            }
        }, (who, slot) -> {
            assertSame(player, who);
            assertEquals(9, slot);
            return nativeRow.get();
        }, (who, key, args) -> {}, who -> {});
        menus.open(player, false, () -> true);

        var screen = player.getOpenInventory();
        var untouched = screen.getItemStack(StorageMenuLayout.BACK);
        assertClaimed(menus, player, player.getOpenInventory(), new Click.Right(0));
        assertEquals(untouched, screen.getItemStack(StorageMenuLayout.BACK));
        assertClaimed(menus, player, player.getOpenInventory(), new Click.Left(0));
        assertClaimed(menus, player, player.getInventory(), new Click.LeftShift(9));
        assertEquals(1, requests.size());
        var withdrawal = requests.getFirst();
        assertSame(view, withdrawal.shown());
        assertEquals(Kind.STORAGE, withdrawal.source());
        assertEquals(stored.id(), withdrawal.entryId());
        assertEquals(Amount.HALF, withdrawal.amount());
        pending.getAndSet(null).accept(new StorageMenus.Result(view, 1));

        assertClaimed(menus, player, player.getInventory(), new Click.LeftShift(9));
        assertEquals(2, requests.size());
        var deposit = requests.getLast();
        assertSame(view, deposit.shown());
        assertEquals(Kind.BAG, deposit.source());
        assertEquals(bag.id(), deposit.entryId());
        assertEquals(Amount.STACK, deposit.amount());
        pending.getAndSet(null).accept(new StorageMenus.Result(view, 2));

        nativeRow.set(projected(bag, "別の版"));
        assertClaimed(menus, player, player.getInventory(), new Click.Left(9));
        assertEquals(2, requests.size());
        assertNull(player.getOpenInventory());
    }

    @Test
    public void cachedOpenAndPagingKeepTheSameBedrockWindow() throws IOException {
        MinecraftServer.init();
        var view = StorageTransportTest.menuView(temporary.getRoot().toPath(), 46);
        Player player = player(new UUID(0, 826), ".StorageFixture");
        var requests = new AtomicInteger();
        var menus = new StorageMenus((who, transfer, success, failure) -> {
            assertNull(transfer);
            requests.incrementAndGet();
            success.accept(new StorageMenus.Result(view, 0));
        }, (who, slot) -> null, (who, key, args) -> {}, who -> {});
        var otherPage = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別画面"));
        var physical = BedrockInventoryBridge.open(player, otherPage);

        menus.open(player, false, () -> true);
        assertSame(physical, player.getOpenInventory());
        assertEquals(3, physical.getItemStack(0).amount());
        assertClaimed(menus, player, physical, new Click.Left(StorageMenuLayout.NEXT));
        assertSame(physical, player.getOpenInventory());
        assertStorageQuantity(physical, 48);
        assertClaimed(menus, player, physical, new Click.Left(StorageMenuLayout.Filter.CATEGORY.slot));
        assertSame(physical, player.getOpenInventory());
        assertClaimed(menus, player, physical, new Click.Left(StorageMenuLayout.BACK));
        assertSame(physical, player.getOpenInventory());
        assertStorageQuantity(physical, 48);
        assertClaimed(menus, player, physical, new Click.Left(StorageMenuLayout.PREVIOUS));
        assertEquals(3, physical.getItemStack(0).amount());
        assertEquals(1, requests.get());
    }

    private static void assertStorageQuantity(ActionMenu inventory, int quantity) {
        assertTrue(inventory.getItemStack(0).get(DataComponents.LORE, List.of()).stream()
                .map(PlainTextComponentSerializer.plainText()::serialize)
                .anyMatch(line -> line.equals("スタック: " + quantity)));
    }

    private static InventoryStore.Entry projected(Entry row, String version) {
        return new InventoryStore.Entry(row.id(), row.kind().name(), row.slot(), row.itemId(), row.category(),
                row.instanceId(), row.instanceType(), row.quantity(), row.metadataJson(), version);
    }

    private static void assertClaimed(StorageMenus menus, Player player, AbstractInventory inventory, Click click) {
        var event = new InventoryPreClickEvent(inventory, player, click);
        assertTrue(menus.click(event));
        assertTrue(event.isCancelled());
    }

    private static Player player(UUID id, String name) {
        var connection = new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(id, name));
    }
}
