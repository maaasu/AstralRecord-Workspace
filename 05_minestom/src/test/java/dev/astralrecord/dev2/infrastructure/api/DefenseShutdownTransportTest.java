package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.DefenseChallenges;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public final class DefenseShutdownTransportTest {
    private static final String RUNTIME = "/api/defense/runtime/dev2";
    @Rule public final TemporaryFolder files = new TemporaryFolder();
    private Path root;
    private ServerProcess process;

    @Before
    public void setUp() throws Exception {
        root = files.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config/lang")).getParent();
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/p.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        Files.writeString(config.resolve("defense-runtime.json"), """
                {"server_id":"dev2","runtime_key":"fixture"}
                """);
        process = MinecraftServer.updateProcess();
    }

    @After
    public void tearDown() {
        if (process != null) process.stop();
    }

    @Test
    public void pollingAndRegistrationResumeAfterClose() throws Exception {
        try (var defense = defense(request -> switch (request.uri().getPath()) {
            case RUNTIME -> new AstralApi.Reply(200, "{\"missingSettings\":[]}");
            case RUNTIME + "/registration" -> new AstralApi.Reply(200, "{}");
            default -> throw new AssertionError(request);
        })) {
            var player = player();
            tickUntil(() -> {
                defense.join(player);
                return defense.waiting(player);
            });

            defense.close();
            defense.join(player);
            assertFalse(defense.waiting(player));

            defense.reopen();
            defense.join(player);
            assertFalse(defense.waiting(player));
            tickUntil(() -> {
                defense.join(player);
                return defense.waiting(player);
            });
        }
    }

    @Test
    public void directiveFromBeforeCloseIsIgnoredAfterReopen() throws Exception {
        var oldPoll = new CompletableFuture<Thread>();
        var releaseResponse = new CompletableFuture<Void>();
        var polls = new AtomicInteger();
        UUID run = UUID.randomUUID();
        try (var defense = defense(request -> switch (request.uri().getPath()) {
            case RUNTIME -> {
                if (polls.incrementAndGet() != 1) {
                    yield new AstralApi.Reply(200, "{\"missingSettings\":[\"fixture\"]}");
                }
                oldPoll.complete(Thread.currentThread());
                releaseResponse.join();
                yield new AstralApi.Reply(200, """
                        {"missingSettings":[],"pendingRun":{"runId":"%s","status":"PENDING","configuration":{}}}
                        """.formatted(run));
            }
            case RUNTIME + "/registration" -> new AstralApi.Reply(200, "{}");
            default -> throw new AssertionError(request);
        })) {
            tickUntil(oldPoll::isDone);
            defense.close();
            defense.reopen();
            releaseResponse.complete(null);
            assertTrue(oldPoll.join().join(Duration.ofSeconds(5)));

            tickUntil(() -> polls.get() >= 2);
            // 古い開催指示を処理すると、設定エラーを報告する ABORTED がジャーナルに保存される。
            assertFalse(Files.exists(journalPath()));
        } finally {
            releaseResponse.complete(null);
        }
    }

    @Test
    public void rewardDeliveredWhileClosedIsAcknowledgedAndNotSentAgain() throws Exception {
        UUID run = UUID.randomUUID();
        Path journal = journalPath();
        Files.createDirectories(journal.getParent());
        Files.writeString(journal, """
                {"schemaVersion":1,"serverId":"dev2","outbox":[
                  {"runId":"%s","action":"rewards","body":{"operationId":"%s","instanceId":"%s"}}
                ]}
                """.formatted(run, UUID.randomUUID(), UUID.randomUUID()));
        var rewardPost = new CompletableFuture<Thread>();
        var releaseResponse = new CompletableFuture<Void>();
        var rewardPosts = new AtomicInteger();
        var registrations = new AtomicInteger();
        String rewardPath = RUNTIME + "/runs/" + run + "/rewards";
        try (var defense = defense(request -> {
            String path = request.uri().getPath();
            if (path.equals(rewardPath)) {
                rewardPosts.incrementAndGet();
                rewardPost.complete(Thread.currentThread());
                releaseResponse.join();
                return new AstralApi.Reply(200, "[]");
            }
            return switch (path) {
                case RUNTIME -> new AstralApi.Reply(200, "{\"missingSettings\":[]}");
                case RUNTIME + "/registration" -> {
                    registrations.incrementAndGet();
                    yield new AstralApi.Reply(200, "{}");
                }
                default -> throw new AssertionError(request);
            };
        })) {
            tickUntil(rewardPost::isDone);
            defense.close();
            releaseResponse.complete(null);
            assertTrue(rewardPost.join().join(Duration.ofSeconds(5)));
            tickUntil(() -> JsonParser.parseString(Files.readString(journal)).getAsJsonObject()
                    .getAsJsonArray("outbox").isEmpty());

            defense.reopen();
            tickUntil(() -> registrations.get() >= 2);
            assertEquals(1, rewardPosts.get());
        } finally {
            releaseResponse.complete(null);
        }
    }

    private DefenseChallenges defense(AstralApi.Transport transport) throws Exception {
        var api = new AstralApi(root, transport);
        return new DefenseChallenges(root, api, new ChallengeRuns(root, null, null),
                () -> null, new DefenseChallenges.Hooks() {
                    public UUID account(Player player) { return player.getUuid(); }
                    public CombatDefense defense(Player player) { return null; }
                    public boolean isAfk(Player player) { return false; }
                    public void message(Player player, String key, Object... args) {}
                });
    }

    private static Player player() {
        var connection = new PlayerConnection() {
            public void sendPacket(SendablePacket packet) {}
            public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "Defender"));
    }

    private Path journalPath() {
        return root.resolve("data/defense-runtime-state.json");
    }

    private static void tickUntil(Callable<Boolean> done) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!done.call()) {
            assertTrue("防衛戦の照会処理が時間内に完了しませんでした", System.nanoTime() < deadline);
            MinecraftServer.getSchedulerManager().processTick();
            Thread.sleep(2);
        }
    }
}
