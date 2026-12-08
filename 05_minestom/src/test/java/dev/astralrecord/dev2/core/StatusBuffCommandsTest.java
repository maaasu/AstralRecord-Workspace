package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.DiagnosticEffectApiFixture;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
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

public final class StatusBuffCommandsTest {
    private static final Map<String, Double> BASE = Map.of("DEFENSE", 10d, "HP_REGEN", 5d);
    private final Map<UUID, Integer> permissions = new ConcurrentHashMap<>();
    private final PlayerSessions sessions = new PlayerSessions();
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private InstanceContainer world;
    private Fixture admin;
    private Fixture target;

    @Before public void setUp() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        var api = DiagnosticEffectApiFixture.connect(root, permissions);
        var access = new AdminCommandAccess(api, sessions, new UserAccess(root, api));
        StatusBuffCommands.register(sessions, api.messages().withPackagedJapaneseFallback(), access);
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        admin = join("BuffAdmin", 99);
        target = join("BuffTarget", 0);
    }

    @After public void tearDown() {
        sessions.shutdown(player -> {
            sessions.remove(player);
            return CompletableFuture.completedFuture(null);
        });
        admin.player().remove();
        target.player().remove();
        MinecraftServer.getInstanceManager().unregisterInstance(world);
    }

    @Test public void appliesOnlyToTheChosenPlayerAndRefreshesWithoutStackingOrSaving() throws Exception {
        execute(admin, "statusbuff hp-regen 1000 1 BuffTarget");
        assertEquals(1005d, SkillBuffs.values(target.player(), BASE).get("HP_REGEN"), 0d);
        assertEquals(BASE, SkillBuffs.values(admin.player(), BASE));
        execute(admin, "statusbuff HP_REGEN 200 1 BuffTarget");
        assertEquals(205d, SkillBuffs.values(target.player(), BASE).get("HP_REGEN"), 0d);
        execute(admin, "statusbuff DEFENSE 200 2");
        assertEquals(210d, SkillBuffs.values(admin.player(), BASE).get("DEFENSE"), 0d);
        target.age().set(19);
        assertEquals(205d, SkillBuffs.values(target.player(), BASE).get("HP_REGEN"), 0d);
        target.age().set(20);
        assertEquals(BASE, SkillBuffs.values(target.player(), BASE));
    }

    @Test public void rejectsUnauthorizedAndInvalidInputsOrAChangedCharacter() throws Exception {
        assertFalse(MinecraftServer.getCommandManager().createDeclareCommandsPacket(target.player())
                .nodes().stream().anyMatch(node -> "statusbuff".equals(node.name())));
        execute(target, "statusbuff HP_REGEN 300 120");
        for (String invalid : List.of("statusbuff HP_REGEN NaN 120 BuffTarget", "statusbuff HP_REGEN Infinity 120 BuffTarget",
                "statusbuff HP_REGEN 1001 120 BuffTarget", "statusbuff DEFENSE -1 120 BuffTarget",
                "statusbuff HP_REGEN 1000 301 BuffTarget", "statusbuff ATTACK 1000 120 BuffTarget",
                "statusbuff DEFENSE 200 0 BuffTarget", "statusbuff DEFENSE 200 60 Missing")) {
            execute(admin, invalid);
        }
        assertEquals(BASE, SkillBuffs.values(target.player(), BASE));
        permissions.put(admin.player().getUuid(), 98);
        execute(admin, "statusbuff HP_REGEN 300 120 BuffTarget");
        assertEquals(BASE, SkillBuffs.values(target.player(), BASE));
        permissions.put(admin.player().getUuid(), 99);
        MinecraftServer.getCommandManager().execute(admin.player(), "statusbuff HP_REGEN 300 120 BuffTarget");
        sessions.get(target.player()).characterGeneration++;
        awaitResult(admin);
        assertEquals(BASE, SkillBuffs.values(target.player(), BASE));
        execute(admin, "statusbuff HP_REGEN 300 120 BuffTarget");
        assertTrue(SkillBuffs.values(target.player(), BASE).get("HP_REGEN") > BASE.get("HP_REGEN"));
    }

    private Fixture join(String username, int permission) throws Exception {
        var age = new AtomicLong();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), username)) {
            @Override public long getAliveTicks() { return age.get(); }
        };
        connection.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        session.character = new CharacterState(player.getUuid(), UUID.randomUUID(), username, 0, 0, 1, 0,
                "adventurer", "fixture", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(30, Map.of()));
        session.joining = false;
        permissions.put(player.getUuid(), permission);
        return new Fixture(player, age);
    }

    private void execute(Fixture fixture, String input) throws Exception {
        MinecraftServer.getCommandManager().execute(fixture.player(), input);
        awaitResult(fixture);
    }

    private void awaitResult(Fixture fixture) throws Exception {
        sessions.finish(sessions.get(fixture.player()), () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }

    private record Fixture(Player player, AtomicLong age) {}
}
