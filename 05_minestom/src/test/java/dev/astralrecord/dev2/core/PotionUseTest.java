package dev.astralrecord.dev2.core;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import dev.astralrecord.dev2.feature.item.PotionRecovery;
import net.minestom.server.entity.attribute.Attribute;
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
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PotionUseTest {
    @Rule public final TemporaryFolder root = new TemporaryFolder();

    @Test public void selectsAndConsumesOnlyAfterWaitingAndRecoversOnceAfterReceipt() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        fixture.addItem(Kind.HOTBAR, 1, StorageTransportFixture.ORE, 1);
        var api = fixture.connect(root.getRoot().toPath());
        var sessions = new PlayerSessions();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var tick = new AtomicLong();
        var clock = new AtomicLong();
        var testPosition = new AtomicReference<>(new Pos(8.5, 64, 8.5));
        var shows = new AtomicInteger();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "PotionFixture")) {
            @Override public long getAliveTicks() { return tick.get(); }
            @Override public Pos getPosition() { return testPosition.get(); }
            @Override public void showBossBar(BossBar bar) { shows.incrementAndGet(); }
            @Override public void hideBossBar(BossBar bar) {}
        };
        wire.setPlayer(player);
        player.setInstance(world, testPosition.get()).join();
        var session = sessions.begin(player);
        api.startCharacterRuntime();
        try {
            fixture.join(api);
            var master = JsonParser.parseString("""
                    {"schemaVersion":1,"id":"fixture-potion","category":"consumable","name":"小回復","maxStack":64,
                     "consumable":{"onUse":{"useTimeTicks":20,"cooldownTicks":40,"amount":1},
                     "effects":[{"type":"recover","status":"hp","value":35,"rate":50}]}}
                    """).getAsJsonObject();
            var catalogue = StorageTransportFixture.masterDataWithItems(List.of(master)).refresh();
            session.character = api.loadCharacter(player.getUuid(), catalogue).state();
            session.joining = false;
            var initial = new InventoryStore(api).load(fixture.playerId(), fixture.accountId(), catalogue);
            var hotbar = initial.container("HOTBAR");
            var row = hotbar.rows().getFirst();
            var stack = new InventoryStore.Entry(row.id(), "HOTBAR", 1, "fixture-potion", "consumable",
                    null, null, 2, null, row.updatedAt());
            var original = initial.withContainers(Map.of("HOTBAR", hotbar.withRows(List.of(stack))));
            session.inventory.initialize(original);
            var held = new AtomicReference<>(stack);
            var revised = new AtomicReference<InventoryStore.View>();
            var ack = new AtomicReference<Runnable>();
            var effects = new ArrayList<PotionRecovery.Effect>();
            var rolls = new AtomicInteger();
            var roller = new AtomicLong(90);
            var owner = new PotionUse(sessions, MessageCatalog.load(Path.of("."), ""), p -> held.get(),
                    s -> catalogue, (p, before, edit, success, fail) -> {
                        assertNull(ack.get());
                        try { revised.set(edit.apply(before, UUID.randomUUID())); }
                        catch (Exception e) { throw new AssertionError(e); }
                        ack.set(success);
                    }, p -> true, p -> .5, p -> 50, (p, selected) -> effects.addAll(selected),
                    () -> { rolls.incrementAndGet(); return roller.get(); }, clock::get);
            assertFalse(owner.use(player, PlayerHand.OFF));

            var beforeSpeed = player.getAttributeValue(Attribute.MOVEMENT_SPEED);
            assertTrue(owner.use(player, PlayerHand.MAIN));
            assertTrue(owner.use(player, PlayerHand.MAIN));
            assertEquals(1, shows.get());
            assertEquals(beforeSpeed * .5, player.getAttributeValue(Attribute.MOVEMENT_SPEED), .00001);
            tick.set(19);
            testPosition.set(testPosition.get().add(.51, 0, 0));
            owner.tick(player);
            assertEquals(beforeSpeed, player.getAttributeValue(Attribute.MOVEMENT_SPEED), .00001);
            assertEquals(0, rolls.get());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            held.set(null);
            owner.tick(player);
            held.set(stack);
            assertEquals(0, rolls.get());
            assertTrue(owner.use(player, PlayerHand.MAIN));
            tick.set(39);
            owner.tick(player);
            assertNull(ack.get());
            assertEquals(1, rolls.get()); // 発動率が外れたら消費なし
            roller.set(0);
            assertTrue(owner.use(player, PlayerHand.MAIN));
            tick.set(58);
            owner.tick(player);
            assertNull(ack.get());
            tick.set(59);
            owner.tick(player);
            owner.tick(player);
            assertEquals(2, rolls.get());
            assertTrue(effects.isEmpty());
            assertEquals(1L, revised.get().row(stack.id()).quantity());
            assertEquals(2L, original.row(stack.id()).quantity());
            var confirmed = ack.getAndSet(null);
            confirmed.run();
            confirmed.run();
            assertEquals(1, effects.size());
            assertEquals(35d, effects.getFirst().amount(100), 0d);
            assertTrue(owner.use(player, PlayerHand.MAIN));
            assertFalse(PotionUse.pending(player)); // 確定後のCT
            clock.set(2_000_000_000L);
            assertTrue(owner.use(player, PlayerHand.MAIN));
            assertTrue(PotionUse.pending(player));
            session.characterGeneration++;
            owner.tick(player);
            assertFalse(PotionUse.pending(player));
            assertNull(ack.get());
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }
}
