package dev.astralrecord.dev2.core;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.bossbar.BossBar;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class BundleOpeningTest {
    @Rule public final TemporaryFolder root = new TemporaryFolder();

    @Test public void buildsPaperMasterParticleCueAndIgnoresAnUnknownParticle() {
        MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"bundle":{"onUse":{"particle":{"particle":"TOTEM_OF_UNDYING","count":24,
                "originOffsetY":1.0,"offsetX":0.4,"offsetY":0.5,"offsetZ":0.4}}}}
                """).getAsJsonObject();
        var burst = BundleOpening.burst(master);
        assertNotNull(burst);
        assertEquals("minecraft:totem_of_undying", burst.particle().key().asString());
        assertEquals(24, burst.count());
        assertEquals(1d, burst.offset().y(), 0d);
        master.getAsJsonObject("bundle").getAsJsonObject("onUse").getAsJsonObject("particle")
                .addProperty("particle", "unknown_bundle_particle");
        assertNull(BundleOpening.burst(master));
    }

    @Test public void waitsCancelsUnsafeAttemptsAndSignalsGuideAfterOneConfirmedSettlement() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        fixture.addItem(Kind.HOTBAR, 1, StorageTransportFixture.ORE, 1);
        var api = fixture.connect(root.getRoot().toPath());
        var sessions = new PlayerSessions();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var now = new AtomicLong();
        var testPosition = new AtomicReference<>(new Pos(8.5, 64, 8.5));
        var shown = new AtomicInteger();
        var hidden = new AtomicInteger();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "BundleFixture")) {
            @Override public long getAliveTicks() { return now.get(); }
            @Override public Pos getPosition() { return testPosition.get(); }
            @Override public void showBossBar(BossBar bar) { shown.incrementAndGet(); }
            @Override public void hideBossBar(BossBar bar) { hidden.incrementAndGet(); }
        };
        wire.setPlayer(player);
        player.setInstance(world, testPosition.get()).join();
        var session = sessions.begin(player);
        api.startCharacterRuntime();
        try {
            fixture.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            session.character = api.loadCharacter(player.getUuid(), masters).state();
            session.joining = false;
            var initial = new InventoryStore(api).load(fixture.playerId(), fixture.accountId(), masters);
            var hotbar = initial.container("HOTBAR");
            var bundle = new InventoryStore.Entry(hotbar.rows().getFirst().id(), "HOTBAR", 1, "fixture-bundle", "bundle",
                    null, null, 1, null, hotbar.rows().getFirst().updatedAt());
            var original = initial.withContainers(Map.of("HOTBAR", hotbar.withRows(List.of(bundle))));
            session.inventory.initialize(original);
            var held = new AtomicReference<>(bundle);
            var revised = new AtomicReference<InventoryStore.View>();
            var ack = new AtomicReference<Runnable>();
            var messages = new ArrayList<String>();
            var guide = new ArrayList<String>();
            var owner = new BundleOpening(sessions, MessageCatalog.load(Path.of("."), ""), p -> held.get(),
                    (s,id) -> JsonParser.parseString("""
                            {"name":"試験バンドル","category":"bundle","bundle":{"gold":1500}}
                            """).getAsJsonObject(), (p, before, edit, success, fail) -> {
                        assertNull(ack.get());
                        try { revised.set(edit.apply(before, UUID.randomUUID())); }
                        catch (Exception e) { throw new AssertionError(e); }
                        ack.set(success);
                    }, (p,id) -> guide.add(id), (p,key) -> messages.add(key));

            assertFalse(owner.use(player, PlayerHand.OFF));
            var rewardChest = new PlayerBlockInteractEvent(player, PlayerHand.MAIN, world, Block.CHEST,
                    new BlockVec(8, 63, 8), Vec.ZERO, BlockFace.TOP);
            rewardChest.setCancelled(true);
            owner.onBlock(rewardChest);
            assertEquals(0, shown.get());
            var openOnBlock = new PlayerBlockInteractEvent(player, PlayerHand.MAIN, world, Block.STONE,
                    new BlockVec(8, 63, 8), Vec.ZERO, BlockFace.TOP);
            owner.onBlock(openOnBlock);
            assertTrue(openOnBlock.isCancelled());
            assertTrue(openOnBlock.isBlockingItemUse());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            assertEquals(1, shown.get());
            now.set(19);
            owner.tick(player);
            assertNull(ack.get());
            testPosition.set(testPosition.get().add(.21, 0, 0));
            owner.tick(player);
            assertEquals(List.of("bundle_cancelled"), messages);
            assertEquals(1, hidden.get());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            held.set(null);
            owner.tick(player);
            held.set(bundle);
            assertEquals(2, hidden.get());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            session.characterGeneration++;
            owner.tick(player);
            assertNull(ack.get());
            assertEquals(3, hidden.get());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            now.set(39);
            owner.tick(player);
            owner.tick(player);
            assertNotNull(ack.get());
            assertTrue(guide.isEmpty());
            assertNull(revised.get().row(bundle.id()));
            assertEquals(1500, GoldCurrency.balance(revised.get()));
            assertNotNull(original.row(bundle.id()));
            ack.get().run();
            assertEquals(List.of("fixture-bundle"), guide);
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }
}
