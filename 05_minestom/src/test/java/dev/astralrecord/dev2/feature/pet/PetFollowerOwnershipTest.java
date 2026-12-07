package dev.astralrecord.dev2.feature.pet;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class PetFollowerOwnershipTest {
    @Test public void onlyTheCurrentLiveFollowerInTheSameWorldHasAnOwner() throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var other = MinecraftServer.getInstanceManager().createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var owner = new Player(connection, new GameProfile(UUID.randomUUID(), "PetOwner"));
        connection.setPlayer(owner);
        var followers = new PetFollowers((player, species) -> {});
        try {
            owner.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            var master = PetData.Master.parse(JsonParser.parseString("""
                    {"species":[{"id":"wolf","entityType":"WOLF"}]}
                    """).getAsJsonObject());
            var companion = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                    1d, 1d, false, "", "", 0d);
            followers.update(owner, master, companion);
            var follower = world.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.WOLF)
                    .findFirst().orElseThrow();
            assertNull(followers.ownerOf(follower)); // 初回の表示完了通知までは未確定
            MinecraftServer.getSchedulerManager().processTick();
            assertSame(owner, followers.ownerOf(follower));
            assertNull(followers.ownerOf(owner));

            owner.setInstance(other, origin).get(5, TimeUnit.SECONDS);
            assertNull(followers.ownerOf(follower));
            followers.remove(owner);
            assertNull(followers.ownerOf(follower));
        } finally {
            followers.close();
            owner.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
            MinecraftServer.getInstanceManager().unregisterInstance(other);
        }
    }
}
