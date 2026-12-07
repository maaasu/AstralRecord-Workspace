package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class EconomyIntegrationTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private final AtomicInteger profileReloads = new AtomicInteger();
    private AstralApi api;
    private InstanceContainer instance;
    private Player player;
    private PlayerSessions.Session session;
    private InventoryActions inventories;
    private EconomySettlement settlement;
    private UUID item;
    private final java.util.ArrayList<String> sounds = new java.util.ArrayList<>();

    @Before
    public void setup() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        item = fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        settlement = new EconomySettlement(api, sessions, inventories, ignored -> profileReloads.incrementAndGet());
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound)
                    sounds.add(sound.soundEvent().key().asString());
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "EconomyFixture"));
        player.setInstance(instance, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.accountId(), definitions));
    }

    @After
    public void cleanup() {
        sessions.shutdown(connection -> {
            var connected = sessions.remove(connection);
            if (connected != null) connected.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void currencyExchangePlaysOpenAndOneOutcomeCueWithoutRepeatingOpenOnRefresh() throws Exception {
        var credited = new AtomicReference<Exception>();
        settlement.local(player, session.inventory.view(),
                (before, id) -> GoldCurrency.change(before, 10, id),
                () -> {}, credited::set);
        finishTick();
        assertNull(credited.get());
        assertEquals(10, GoldCurrency.balance(session.inventory.view()));
        var commands = new CurrencyCommands(api, settlement, sessions, inventories.menus);
        GuiSound.applied(player, true);
        sounds.clear();
        commands.exchange(player);
        finishTick();
        var opened = player.getOpenInventory();
        assertNotNull(opened);
        var good = new InventoryPreClickEvent(opened, player,
                new Click.Right(11));
        ActionMenu.click(good);
        finishTick();
        finishTick();
        assertTrue(good.isCancelled());
        assertEquals(10, GoldCurrency.count(session.inventory.view(),
                GoldCurrency.Denomination.NUGGET));
        var denied = new InventoryPreClickEvent(player.getOpenInventory(),
                player, new Click.Right(10));
        ActionMenu.click(denied);
        finishTick();
        finishTick();
        assertTrue(denied.isCancelled());
        assertEquals(List.of("astralrecord:gui.open", "astralrecord:gui.success", "astralrecord:gui.deny"), sounds);
    }

    @Test
    public void newerCurrencyWindowRequestWinsWhileTheFirstReadIsPending() throws Exception {
        session.inventory.initialize(null, false);
        var commands = new CurrencyCommands(api, settlement, sessions, inventories.menus);
        var before = fixture.postCount();
        commands.open(player);
        commands.exchange(player);
        finishTick();
        assertNotNull(player.getOpenInventory());
        assertEquals("ゴールド両替所",
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(((ActionMenu) player.getOpenInventory()).getTitle()));
        assertEquals(List.of("minecraft:block.chest.open"), sounds);
        assertEquals(before, fixture.postCount());
    }

    @Test
    public void sellCanReplaceAnEarlierPendingCurrencyOpen() throws Exception {
        session.inventory.initialize(null, false);
        var currency = new CurrencyCommands(api, settlement, sessions, inventories.menus);
        var sell = new SellCommands(api, sessions, settlement, (owner, slot) -> null);
        var before = fixture.postCount();
        currency.open(player);
        sell.open(player);
        finishTick();
        var title = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((ActionMenu) player.getOpenInventory()).getTitle());
        assertTrue(title, title.contains("売却"));
        assertEquals(before, fixture.postCount());
    }

    @Test
    public void trashCanReplaceAnEarlierPendingCurrencyOpen() throws Exception {
        session.inventory.initialize(null, false);
        var currency = new CurrencyCommands(api, settlement, sessions, inventories.menus);
        var trash = new TrashActions(api, sessions, inventories);
        var before = fixture.postCount();
        currency.open(player);
        trash.open(player);
        finishTick();
        assertTrue(trash.isOpen(player));
        assertEquals(before, fixture.postCount());
    }

    @Test
    public void economyNpcMenusDoNotOpenIfPlayerMovesAwayWhileReadingInventory() throws Exception {
        var currency = new CurrencyCommands(api, settlement, sessions, inventories.menus);
        var sell = new SellCommands(api, sessions, settlement, (owner, slot) -> null);
        var reachable = new java.util.concurrent.atomic.AtomicBoolean(true);
        var before = fixture.postCount();
        session.inventory.initialize(null, false);
        currency.exchangeFromNpc(player, reachable::get);
        reachable.set(false);
        finishTick();
        assertNull(player.getOpenInventory());

        session.inventory.initialize(null, false);
        reachable.set(true);
        sell.openFromNpc(player, reachable::get);
        reachable.set(false);
        finishTick();
        assertNull(player.getOpenInventory());
        assertTrue(sounds.isEmpty());
        assertEquals(before, fixture.postCount());
    }

    @Test
    public void loginBonusNpcCanExpireWithoutBlockingAutomaticLoginCalendar() throws Exception {
        player.setGameMode(net.minestom.server.entity.GameMode.ADVENTURE);
        var bonus = new LoginBonusActions(api, sessions, inventories, null);
        var reachable = new java.util.concurrent.atomic.AtomicBoolean(true);
        var reads = new AtomicInteger();
        var posts = fixture.postCount();
        fixture.onLoginBonusRead(() -> {
            reads.incrementAndGet();
            reachable.set(false);
        });

        bonus.openFromNpc(player, reachable::get);
        finishTick();
        assertEquals(1, reads.get());
        assertNull(player.getOpenInventory());

        bonus.open(player);
        finishTick();
        assertEquals(2, reads.get());
        assertNotNull(player.getOpenInventory());
        assertEquals(posts, fixture.postCount());
    }

    @Test
    public void unknownOutcomeKeepsTheAccountReservedAndRetriesTheSameOperation() throws Exception {
        var firstOperation = new AtomicReference<UUID>();
        var result = new AtomicReference<String>();
        var failure = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            if (firstOperation.compareAndSet(null, id)) throw new AstralApi.CommerceUncertain("応答喪失");
            assertEquals(firstOperation.get(), id);
            fixture.updateQuantityOutsideSession(item, 1);
            return "確定";
        }, result::set, failure::set);
        finishTick();

        assertTrue(session.economyBusy);
        assertNull(result.get());
        assertNull(failure.get());
        assertTrue(inventories.external.submit(player, fixture.accountId(), true, view -> {
            throw new AssertionError("決済の保留中は別の所持品操作を確定できません");
        }).isCompletedExceptionally());
        settlement.local(player, session.inventory.view(), (view, id) -> view,
                () -> fail("保留中に別の決済を受理しました"), failure::set);
        assertNotNull(failure.get());
        failure.set(null);

        settlement.retryPending();
        finishTick();
        assertEquals("確定", result.get());
        assertNull(failure.get());
        assertFalse(session.economyBusy);
        assertEquals(1, session.inventory.view().row(item).quantity());
    }

    @Test
    public void confirmedIncomingStackIsSplitAndSavedBeforeTheAccountIsReleased() throws Exception {
        var error = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            fixture.updateQuantityOutsideSession(item, 127);
            return true;
        }, ignored -> {}, error::set);
        finishTick();

        assertNull(error.get());
        assertFalse(session.economyBusy);
        var fresh = inventories.store.load(player.getUuid(), fixture.accountId(), session.inventoryDefinitions);
        var quantities = fresh.container("BAG").rows().stream().map(row -> row.quantity()).sorted().toList();
        assertEquals(List.of(63L, 64L), quantities);
    }

    @Test
    public void confirmedPaymentDoesNotKeepThePreviousCharacterReserved() throws Exception {
        var error = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            fixture.switchCharacter();
            return true;
        }, ignored -> {}, error::set);
        finishTick();

        assertNull(error.get());
        assertFalse(session.economyBusy);
        assertNull(session.inventory.view());
        assertEquals(1, profileReloads.get());
    }

    @Test
    public void sellStagesFromPlayerInventoryAndOnlyConsumesAfterConfirmation() throws Exception {
        var sell = new SellCommands(api, sessions, settlement,
                (owner, slot) -> owner == player && slot == 10 ? session.inventory.view().row(item) : null);
        var ore = net.minestom.server.item.ItemStack.of(net.minestom.server.item.Material.IRON_INGOT, 3);
        player.getInventory().setItemStack(10, ore);
        sell.open(player);
        finishTick();
        var open = player.getOpenInventory();
        assertNotNull(open);
        assertEquals(54, open.getSize());
        assertEquals(net.minestom.server.item.Material.GRAY_STAINED_GLASS_PANE, open.getItemStack(0).material());
        assertEquals(net.minestom.server.item.Material.GOLD_INGOT, open.getItemStack(49).material());
        assertEquals(List.of("minecraft:block.chest.open"), sounds);

        sellClick(player.getInventory(), 10);
        assertSame(open, player.getOpenInventory());
        assertEquals(1, open.getItemStack(0).amount());
        assertEquals(3, session.inventory.view().row(item).quantity());
        assertEquals(ore, player.getInventory().getItemStack(10));
        sellClick(open, 49);
        var confirmation = player.getOpenInventory();
        assertEquals(27, confirmation.getSize());
        assertEquals(net.minestom.server.item.Material.EMERALD, confirmation.getItemStack(26).material());
        assertEquals(net.minestom.server.item.Material.GOLD_INGOT, confirmation.getItemStack(4).material());
        sellClick(confirmation, 22);
        var returned = player.getOpenInventory();
        assertEquals(1, returned.getItemStack(0).amount());
        assertEquals(3, session.inventory.view().row(item).quantity());
        sellClick(returned, 0);
        assertEquals(net.minestom.server.item.Material.GRAY_STAINED_GLASS_PANE, returned.getItemStack(0).material());

        sellClick(player.getInventory(), 10);
        sellClick(returned, 49);
        confirmation = player.getOpenInventory();
        sellClick(confirmation, 26);
        sellClick(confirmation, 26);
        finishTick();
        assertEquals(2, session.inventory.view().row(item).quantity());
        assertEquals(List.of("minecraft:block.chest.open", "minecraft:ui.button.click",
                "minecraft:block.note_block.pling", "minecraft:ui.button.click",
                "minecraft:ui.button.click", "minecraft:block.note_block.pling",
                "minecraft:entity.villager.trade"), sounds);
    }

    @Test public void sellPreviewCompactsAndClicksTheMovedItemWithoutTouchingRealSlots() throws Exception {
        var second = fixture.addItem(Kind.BAG, 2, "fixture-herb", 1);
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.accountId(), session.inventoryDefinitions));
        var sell = new SellCommands(api, sessions, settlement,
                (owner, slot) -> slot == 9 ? session.inventory.view().row(item)
                        : slot == 10 ? session.inventory.view().row(second) : null,
                (owner, slot) -> switch (slot) { case 9 -> 1; case 10 -> 2; default -> null; });
        var original = net.minestom.server.item.ItemStack.of(net.minestom.server.item.Material.IRON_INGOT, 3);
        player.getInventory().setItemStack(9, original);
        sell.open(player);
        finishTick();
        var menu = player.getOpenInventory();
        assertNotNull(menu);
        for (int click = 0; click < 4; click++) sellClick(player.getInventory(), 9);
        assertNotEquals(net.minestom.server.item.Material.GRAY_STAINED_GLASS_PANE, menu.getItemStack(0).material());
        assertNotEquals(net.minestom.server.item.Material.GRAY_STAINED_GLASS_PANE, menu.getItemStack(1).material()); // 4回目は手前へ詰まった別品に対する操作
        assertEquals(3, session.inventory.view().row(item).quantity());
        assertEquals(1, session.inventory.view().row(second).quantity());
        assertEquals(original, player.getInventory().getItemStack(9));
        sellClick(menu, 49);
        var confirmation = player.getOpenInventory();
        sellClick(confirmation, 26);
        finishTick();
        assertNull(session.inventory.view().row(item));
        assertNull(session.inventory.view().row(second));
    }

    private void sellClick(net.minestom.server.inventory.AbstractInventory view, int slot) {
        var click = new net.minestom.server.event.inventory.InventoryPreClickEvent(
                view, player, new net.minestom.server.inventory.click.Click.Left(slot));
        dev.astralrecord.dev2.shared.gui.ActionMenu.click(click);
        assertTrue(click.isCancelled());
    }

    @Test
    public void delayedWebMarketReadNeverPostsInAReopenedGenerationOfTheSameCharacter() throws Exception {
        var market = new MarketCommands(api, settlement, sessions);
        var started = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        fixture.onWebMarketRead(() -> {
            started.complete(null);
            release.join();
        });
        try {
            market.pollWebPurchases();
            started.get(5, TimeUnit.SECONDS);
            session.characterGeneration++;
            release.complete(null);
            for (int i = 0; i < 4; i++) finishTick();
            assertEquals("古い照会は購入を確定しない", 0, fixture.webMarketPosts());

            market.pollWebPurchases();
            for (int i = 0; i < 4; i++) finishTick();
            assertEquals("読み直し後の新しい照会では購入できる", 1, fixture.webMarketPosts());
        } finally {
            release.complete(null);
            market.shutdown();
        }
    }

    private void finishTick() throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
