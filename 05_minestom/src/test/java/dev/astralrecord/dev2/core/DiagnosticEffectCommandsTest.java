package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.DiagnosticEffectApiFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.listener.TabCompleteListener;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DiagnosticEffectCommandsTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5, -90, 0);
    private static final String PLING = "block_note_block_pling";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final Map<UUID, Integer> permissions = new ConcurrentHashMap<>();
    private final PlayerSessions sessions = new PlayerSessions();
    private final List<InstanceContainer> instances = new ArrayList<>();
    private final List<Viewer> viewers = new ArrayList<>();

    private AdminCommandAccess access;
    private InstanceContainer world;
    private Viewer admin;
    private Viewer nearby;

    @Before
    public void setUp() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        var api = DiagnosticEffectApiFixture.connect(root, permissions);
        access = new AdminCommandAccess(api, sessions, new UserAccess(root, api));
        DiagnosticEffectCommands.register(sessions, api, access);
        world = createInstance();
        admin = join(world, "Admin", ORIGIN);
        nearby = join(world, "Nearby", ORIGIN.add(1, 0, 1));
        permissions.put(admin.player().getUuid(), 99);
        permissions.put(nearby.player().getUuid(), 0);
        refreshAccess(admin);
        refreshAccess(nearby);
        assertEquals(2, admin.player().getPermissionLevel());
        assertEquals(0, nearby.player().getPermissionLevel());
    }

    @After
    public void tearDown() {
        sessions.shutdown(player -> {
            sessions.remove(player);
            return CompletableFuture.completedFuture(null);
        });
        viewers.forEach(viewer -> viewer.player().remove());
        instances.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test
    public void exposesTheAliasAndArgumentsOnlyToAdministrators() {
        var manager = MinecraftServer.getCommandManager();
        assertSame(manager.getCommand("particle"), manager.getCommand("p"));

        var adminTree = manager.createDeclareCommandsPacket(admin.player());
        var adminNames = adminTree.nodes().stream().map(node -> node.name).toList();
        assertTrue(adminNames.containsAll(List.of("particle", "p", "sound")));
        var regularTree = manager.createDeclareCommandsPacket(nearby.player());
        assertFalse(regularTree.nodes().stream().anyMatch(node -> "p".equals(node.name)
                || "particle".equals(node.name) || "sound".equals(node.name)));

        assertEquals(List.of("tutorial_waypoint"), suggestions(admin, "/p TUTORIAL-WAY"));
        assertEquals(List.of("1", "8", "16", "32", "64", "128", "256"), suggestions(admin, "/particle crit "));
        assertEquals(List.of("1", "5", "10", "30", "60", "300"), suggestions(admin, "/p crit 1 "));
        assertEquals(List.of("BLOCK_NOTE_BLOCK_PLING"), suggestions(admin, "/sound block_note_block_pli"));
        assertEquals(List.of(), suggestions(admin, "/p dust "));
        assertEquals(List.of(), suggestions(admin, "/particle crit 257 "));
        assertEquals(List.of(), suggestions(admin, "/sound " + PLING + " NaN "));
        assertEquals(List.of(), suggestions(nearby, "/p crit "));
        assertEquals(List.of(), suggestions(nearby, "/sound block_note_block_pli"));
    }

    @Test
    public void sendsEffectsFromTheCommandPositionOnlyWithinTheSameInstance() throws Exception {
        var outside = join(createInstance(), "Outside", ORIGIN);

        execute(admin, "p bedrock-warning");
        assertEquals(1, nearby.effects().size());
        var particle = (ParticlePacket) nearby.effects().getFirst();
        var dust = (Particle.Dust) particle.particle();
        assertEquals(255, dust.color().red());
        assertEquals(155, dust.color().green());
        assertEquals(45, dust.color().blue());
        assertEquals(1f, dust.scale(), 0);
        assertEquals(1, particle.particleCount());
        assertEquals(ORIGIN.x() + 3, particle.x(), 0.00001);
        assertEquals(ORIGIN.y() + admin.player().getEyeHeight(), particle.y(), 0.00001);
        assertEquals(ORIGIN.z(), particle.z(), 0.00001);

        execute(admin, "sound " + PLING + " 0.25 1.5");
        assertEquals(2, nearby.effects().size());
        var sound = (SoundEffectPacket) nearby.effects().getLast();
        assertSame(sound, admin.effects().getLast());
        assertEquals("minecraft:block.note_block.pling", sound.soundEvent().key().asString());
        assertEquals(Sound.Source.PLAYER, sound.source());
        assertEquals(0.25f, sound.volume(), 0);
        assertEquals(1.5f, sound.pitch(), 0);
        assertEquals(ORIGIN.x(), sound.origin().x(), 0);
        assertEquals(ORIGIN.y(), sound.origin().y(), 0);
        assertEquals(ORIGIN.z(), sound.origin().z(), 0);
        assertEquals(List.of(), outside.effects());
    }

    @Test
    public void repeatsParticlesAtTheInitialPointForTheRequestedDuration() throws Exception {
        execute(admin, "particle flame 1 1");
        assertEquals(1, nearby.effects().size());
        SendablePacket first = nearby.effects().getFirst();
        admin.player().setView(0, 0);
        for (int tick = 0; tick < 25; tick++) MinecraftServer.getSchedulerManager().processTick();
        assertEquals(List.of(first, first), nearby.effects());
    }

    @Test
    public void rejectsInvalidArgumentsAndRechecksRevokedOrUnavailableAccess() throws Exception {
        for (String input : List.of("p dust", "particle crit 0", "p crit 1 301", "p crit 1 1 extra",
                "sound unknown", "sound " + PLING + " NaN", "sound " + PLING + " 1 Infinity",
                "sound " + PLING + " 10.1", "sound " + PLING + " 1 0.49", "sound " + PLING + " 1 1 extra")) {
            execute(admin, input);
            assertTrue(input, nearby.effects().isEmpty());
        }

        execute(nearby, "p crit");
        assertTrue(nearby.effects().isEmpty());

        UUID adminId = admin.player().getUuid();
        permissions.put(adminId, 98);
        execute(admin, "p crit");
        assertTrue(nearby.effects().isEmpty());
        assertEquals(List.of(), suggestions(admin, "/p crit "));
        assertEquals(0, admin.player().getPermissionLevel());

        permissions.put(adminId, 99);
        execute(admin, "p crit");
        assertEquals(1, nearby.effects().size());
        assertEquals(2, admin.player().getPermissionLevel());
        permissions.remove(adminId);
        execute(admin, "sound " + PLING);
        assertEquals(1, nearby.effects().size());
        assertEquals(0, admin.player().getPermissionLevel());
        assertEquals(List.of(), suggestions(admin, "/sound block_note_block_pli"));
    }

    private InstanceContainer createInstance() throws Exception {
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instances.add(instance);
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        return instance;
    }

    private Viewer join(InstanceContainer instance, String name, Pos position) throws Exception {
        List<SendablePacket> effects = new ArrayList<>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket || packet instanceof SoundEffectPacket) effects.add(packet);
            }

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        var viewer = new Viewer(player, effects);
        viewers.add(viewer);
        player.setRespawnPoint(position);
        player.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        sessions.begin(player).joining = false;
        return viewer;
    }

    private void refreshAccess(Viewer viewer) throws Exception {
        var player = viewer.player();
        assertTrue(sessions.submit(sessions.get(player), () ->
                access.permissionError(player, "command_effect_denied", "command_effect_permission_unavailable")));
        awaitResult(viewer);
    }

    private void execute(Viewer viewer, String command) throws Exception {
        MinecraftServer.getCommandManager().execute(viewer.player(), command);
        awaitResult(viewer);
    }

    private void awaitResult(Viewer viewer) throws Exception {
        sessions.finish(sessions.get(viewer.player()), () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }

    private static List<String> suggestions(Viewer viewer, String input) {
        var result = TabCompleteListener.getSuggestion(viewer.player(), input);
        return result == null ? List.of() : result.getEntries().stream().map(SuggestionEntry::getEntry).toList();
    }

    private record Viewer(Player player, List<SendablePacket> effects) {}
}
