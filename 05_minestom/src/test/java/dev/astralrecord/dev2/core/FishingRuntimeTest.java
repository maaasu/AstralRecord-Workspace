package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.fishing.service.FishingEffects;
import dev.astralrecord.dev2.feature.fishing.service.FishingFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingService;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.fishing.service.NativeFishingCombat;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.Test;

public class FishingRuntimeTest {
    @Test public void explicitSandboxRuntimeConsumesPacketsAndReturnsOwnershipOnClose() throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var channel = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        channel.setClientState(ConnectionState.PLAY);
        channel.setServerState(ConnectionState.PLAY);
        var player = new Player(channel,new GameProfile(UUID.randomUUID(),"FishRuntime"));
        try {
            player.setInstance(world,new Pos(3,64,3)).get(5,TimeUnit.SECONDS);
            var rod = UUID.randomUUID();
            player.getInventory().setItemStack(0,ItemStack.of(Material.FISHING_ROD)
                    .withTag(Tag.String("astralrecord.instance"),rod.toString()));
            var identity = new FishingSession.Identity(player.getUuid(),UUID.randomUUID(),UUID.randomUUID(),
                    UUID.randomUUID(),rod);
            var context = new FishingService.Context(identity,FishingFixtures.catalog().find("fixture_world",1),5,10,true);
            var started = new AtomicInteger();
            var stopped = new AtomicInteger();
            var shutdown = new AtomicInteger();
            var effects = new FishingEffects() {
                @Override public boolean ownsCastDisplay() { return true; }
                @Override public void cast(Player actor, Pos at) { started.incrementAndGet(); }
                @Override public void castClosed(Player actor) { stopped.incrementAndGet(); }
                @Override public void shutdown() { shutdown.incrementAndGet(); }
            };
            EventNode<Event> events = EventNode.all("runtime-fixture");
            var packet = new ClientUseItemPacket(PlayerHand.MAIN,1,0,0);
            FishingPacketGate incoming;
            try (var runtime = new FishingRuntime(events, p -> context, new NativeFishingCombat(e -> null),
                    (p,caught) -> { throw new AssertionError("no catch without landing"); }, effects, p -> false, new Random(1))) {
                incoming = runtime.packets();
                var first = new PlayerPacketEvent(player,packet);
                var duplicate = new PlayerPacketEvent(player,packet);
                assertTrue(incoming.intercept(first));
                assertTrue(first.isCancelled());
                assertTrue(incoming.intercept(duplicate));
                assertEquals(1,started.get());
            }
            assertEquals(1,stopped.get());
            assertEquals(1,shutdown.get());
            var after = new PlayerPacketEvent(player,packet);
            assertFalse(incoming.intercept(after));
            assertFalse(after.isCancelled());
        } finally {
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
