package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class FishingLoopbackPreviewTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void npcPriorityFollowsAVisibleNpcAndDoesNotBlockCastingThroughUnrelatedTargets() {
        var process = net.minestom.server.MinecraftServer.updateProcess();
        try {
            var world = process.instance().createInstanceContainer();
            var origin = new net.minestom.server.coordinate.Pos(8.5, 64, 8.5);
            world.loadChunk(0, 0).join();
            var player = new net.minestom.server.entity.Player(new net.minestom.server.network.player.PlayerConnection() {
                @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
                @Override public java.net.SocketAddress getRemoteAddress() {
                    return new java.net.InetSocketAddress("127.0.0.1", 0);
                }
            }, new net.minestom.server.network.player.GameProfile(java.util.UUID.randomUUID(), "FishingNpc"));
            player.setInstance(world, origin).join();
            var npc = new net.minestom.server.entity.Entity(net.minestom.server.entity.EntityType.VILLAGER);
            npc.setInstance(world, origin.add(0, 0, 2.2)).join();
            npc.addViewer(player);
            var priority = FishingLoopbackPreview.npcPriority(entity -> entity == npc);
            assertTrue(priority.test(player));
            assertFalse(FishingLoopbackPreview.npcPriority(entity -> false).test(player));

            world.setBlock(8, 65, 9, net.minestom.server.instance.block.Block.STONE);
            assertFalse(priority.test(player));
        } finally {
            process.stop();
        }
    }

    @Test public void slowSaveNotifiesOnceOnlyWhileTheSameConnectionIsCurrent() {
        var result = new java.util.concurrent.CompletableFuture<Object>();
        var current = new java.util.concurrent.atomic.AtomicBoolean(false);
        var notices = new java.util.concurrent.atomic.AtomicInteger();
        var action = FishingLoopbackPreview.pendingNotice(result, current::get, notices::incrementAndGet);
        action.run();
        assertEquals(0, notices.get());
        current.set(true);
        action.run();
        action.run();
        assertEquals(1, notices.get());

        var done = new java.util.concurrent.CompletableFuture<Object>();
        var staleAction = FishingLoopbackPreview.pendingNotice(done, current::get, notices::incrementAndGet);
        done.completeExceptionally(new java.io.IOException("fixture"));
        staleAction.run();
        assertEquals(1, notices.get());
    }

    @Test public void defaultOffAndWildcardBindCannotActivateThePreview() throws Exception {
        var api = new StorageTransportFixture().connect(temporary.getRoot().toPath());
        assertFalse(FishingLoopbackPreview.allowed(false, api, "127.0.0.1"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "0.0.0.0"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "::"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "localhost"));
        assertFalse(FishingLoopbackPreview.allowed(true, null, "127.0.0.1"));
        assertTrue(FishingLoopbackPreview.allowed(true, api, "127.0.0.1"));
        assertTrue(FishingLoopbackPreview.allowed(true, api, "::1"));
    }
}
