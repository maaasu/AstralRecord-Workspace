package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import static org.junit.Assert.assertTrue;

/** 実際の時計盤・個体イベント・スケジューラを使うメモリ内の挑戦。 */
public final class BossChallengeFixture implements AutoCloseable {
    public final ServerProcess process = MinecraftServer.updateProcess();
    public final Player player;
    public final Player ally;
    public final ChallengeRuns.Run run;
    public final ChallengeRuns runs;
    public CombatMob boss;
    public ChallengeRuns.Outcome outcome;
    public boolean current = true;
    public boolean failParticipants;
    public boolean failBar;

    public BossChallengeFixture() throws Exception {
        this(false);
    }

    public BossChallengeFixture(boolean party) throws Exception {
        process.dispatcher().start();
        var lobby = process.instance().createInstanceContainer();
        player = player("Member");
        player.setInstance(lobby, new Pos(1, 64, 1)).join();
        ally = party ? player("Ally") : null;
        if (party) ally.setInstance(lobby, player.getPosition()).join();
        var master = JsonParser.parseString("""
                {"id":"horologium_clockwork_sovereign","name":"&6時計","category":"BOSS","entityType":"IRON_GOLEM",
                 "baseStats":[{"status":"MAX_HEALTH","value":100000},{"status":"ATTACK","value":10}],
                 "ai":{"combat":{"style":"MAGIC"}}}
                """).getAsJsonObject();
        var definition = new ChallengeCatalog.Definition(ChallengeType.BOSS, master.get("id").getAsString(),
                "&6時計", new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 3), "horologium_clockwork_field",
                new Pos(.5, 64, -7.5), new Pos(5, 64, 5), 1, 4, 900, 3, 5, 1, master);
        runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
            public boolean isCurrent(Player p) { return true; }

            public CompletableFuture<? extends Entity> spawn(Instance instance, String id, int level, Pos pos) {
                boss = CombatMob.challenge(master, level, pos, p -> true, p -> CombatDefense.NONE, null, 1, 1, 0, 0);
                var encounter = new HorologiumEncounter(run, boss, master, pos, p -> {
                    if (failParticipants) throw new IllegalStateException("参加者解決のテスト");
                    return current;
                }, p -> CombatDefense.NONE, (viewer, key, args) -> key,
                        () -> runs.finish(run, ChallengeRuns.Outcome.FAILED));
                boss.eventNode().addListener(EntityDamageEvent.class, encounter::incoming);
                return boss.setInstance(instance, pos).thenApply(v -> boss);
            }

            public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome result, List<Player> members) {
                outcome = result;
            }
        });
        var started = runs.start(definition, UUID.randomUUID(), party ? List.of(player, ally) : List.of(player), player);
        await(started::isDone);
        run = started.join();
        while (run.state() == ChallengeRuns.State.COUNTDOWN) runs.tick(run);
        await(() -> boss != null && boss.getInstance() != null);
    }

    public Player player(String name) {
        var connection = new PlayerConnection() {
            public void sendPacket(SendablePacket packet) {}
            public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var member = new Player(connection, new GameProfile(UUID.randomUUID(), name)) {
            @Override public void showBossBar(BossBar bar) {
                if (failBar) throw new IllegalStateException("予兆バーのテスト");
                super.showBossBar(bar);
            }
            @Override public void sendMessage(Component message) { messages.add(message); }
        };
        member.setNoGravity(true);
        member.setHasPhysics(false);
        member.setHealth(20);
        return member;
    }

    public final List<Component> messages = new java.util.ArrayList<>();

    public Collection<BossBar> bars() {
        return MinecraftServer.getBossBarManager().getPlayerBossBars(player);
    }

    public void await(BooleanSupplier done) throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            process.ticker().tick(System.nanoTime());
            Thread.sleep(1);
        }
        if (!done.getAsBoolean()) throw new AssertionError("待機期限超過: player=" + player.getPosition()
                + ", hp=" + player.getHealth() + ", bossTick=" + (boss == null ? null : boss.getAliveTicks())
                + ", run=" + (run == null ? null : run.state()) + ", bars=" + bars() + ", messages=" + messages);
    }

    @Override public void close() {
        process.stop();
    }
}
