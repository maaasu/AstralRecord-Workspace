package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

/** 実際の挑戦セッションを生成し、受付と戦闘の進行をテストする。 */
public final class DungeonRunFixture implements AutoCloseable {
    private final ServerProcess process = MinecraftServer.updateProcess();
    private final Instance lobby = process.instance().createInstanceContainer();
    public final ChallengeRuns runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
        @Override public boolean isCurrent(Player player) { return true; }

        @Override public CompletableFuture<Entity> spawn(Instance instance, String id, int level, Pos pos) {
            var mob = new Entity(EntityType.ZOMBIE);
            return mob.setInstance(instance, pos).thenApply(ignored -> mob);
        }

        @Override public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome, List<Player> eligible) {}
    });

    public DungeonRunFixture() {
        process.dispatcher().start();
    }

    public Player join(String name, UUID id) {
        return join(name, id, ignored -> {});
    }

    public Player join(String name, UUID id, Consumer<SendablePacket> packets) {
        return join(name, id, packets, Player::new);
    }

    public Player join(String name, UUID id, Consumer<SendablePacket> packets,
                       BiFunction<PlayerConnection, GameProfile, Player> makePlayer) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.accept(packet); }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = makePlayer.apply(connection, new GameProfile(id, name));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setHasPhysics(false);
        player.setNoGravity(true);
        player.setInstance(lobby, Pos.ZERO).join();
        return player;
    }

    public ChallengeRuns.Run start(int roomCount, long seed, Player... players) throws InterruptedException {
        var raw = JsonParser.parseString("""
                {"generation":{"area":{"width":192,"depth":192},"roomCount":{"min":%1$d,"max":%1$d},
                "roomTypes":[{"type":"ORE_CHAMBER"}]},"encounter":{"mobsPerRoom":{"min":1,"max":1},
                "normalMobPool":[{"mobId":"mob:test","level":1,"weight":1}],"bossMobId":"mob:boss"}}
                """.formatted(roomCount)).getAsJsonObject();
        var definition = new ChallengeCatalog.Definition(ChallengeType.DUNGEON, "test", "試験",
                new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5), null, null, null,
                1, 4, 900, 0, 5, 1, raw);
        var started = runs.start(definition, new UUID(0, seed), List.of(players), players[0]);
        await(started::isDone);
        return started.join();
    }

    public void startCombat(ChallengeRuns.Run run) {
        while (run.state() == ChallengeRuns.State.COUNTDOWN) runs.tick(run);
    }

    public void await(BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!done.getAsBoolean()) {
            assertTrue("処理が期限までに完了しませんでした", System.nanoTime() < deadline);
            pulse();
            Thread.sleep(2);
        }
    }

    public void pulse() { process.ticker().tick(System.nanoTime()); }

    @Override public void close() throws InterruptedException {
        try {
            await(runs.shutdown()::isDone);
        } finally {
            process.stop();
        }
    }
}
