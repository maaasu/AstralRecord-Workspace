package dev.astralrecord.dev2.infrastructure.api;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.DefenseChallenges;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.util.UUID;

import static org.junit.Assert.*;

public final class DefenseShutdownTransportTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test
    public void pollingAndRegistrationResumeAfterClose() throws Exception {
        var root = files.getRoot().toPath();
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
        var api = new AstralApi(root, request -> switch (request.uri().getPath()) {
            case "/api/defense/runtime/dev2" -> new AstralApi.Reply(200, "{\"missingSettings\":[]}");
            case "/api/defense/runtime/dev2/registration" -> new AstralApi.Reply(200, "{}");
            default -> throw new AssertionError(request);
        });
        var process = MinecraftServer.updateProcess();
        try (var defense = new DefenseChallenges(root, api, new ChallengeRuns(root, null, null),
                () -> null, new DefenseChallenges.Hooks() {
                    public UUID account(Player player) { return player.getUuid(); }
                    public CombatDefense defense(Player player) { return null; }
                    public void message(Player player, String key, Object... args) {}
                })) {
            var connection = new PlayerConnection() {
                public void sendPacket(SendablePacket packet) {}
                public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            var player = new Player(connection, new GameProfile(UUID.randomUUID(), "Defender"));

            defense.close();
            defense.join(player);
            assertFalse(defense.waiting(player));

            defense.reopen();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!defense.waiting(player) && System.nanoTime() < deadline) {
                MinecraftServer.getSchedulerManager().processTick();
                defense.join(player);
                Thread.sleep(2);
            }
            assertTrue("防衛戦の受付が再開しませんでした", defense.waiting(player));

            defense.close();
            defense.join(player);
            assertFalse(defense.waiting(player));
            defense.reopen();
            assertFalse(defense.waiting(player));
        } finally {
            process.stop();
        }
    }
}
