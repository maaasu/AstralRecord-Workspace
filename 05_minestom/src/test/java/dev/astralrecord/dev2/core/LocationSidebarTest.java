package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.combat.CombatDps;
import dev.astralrecord.dev2.feature.skill.hud.EquippedSkillHud;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.play.DisplayScoreboardPacket;
import net.minestom.server.network.packet.server.play.ResetScorePacket;
import net.minestom.server.network.packet.server.play.ScoreboardObjectivePacket;
import net.minestom.server.network.packet.server.play.UpdateScorePacket;
import net.minestom.server.network.packet.server.play.TeamsPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocationSidebarTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void sidelineResolvesRowsWithoutCustomGlyphsOrUnsupportedClock() {
        var location = new EquippedSkillHud.Location("ミズガルズ", "森林", "12:00", 15);
        var rows = LocationSidebar.rows(location, new EquippedSkillHud.Performance(true, true, 1.2, 28));
        assertEquals(List.of("world", "area", "area_level", "mspt", "ping"), List.copyOf(rows.keySet()));
        assertEquals(List.of("ワールド: ミズガルズ", "エリア: 森林", "エリアレベル: Lv.15", "MSPT: 1.2", "PING: 28ms"),
                rows.values().stream().map(LocationSidebarTest::plain).toList());
        assertTrue(LocationSidebar.rows(new EquippedSkillHud.Location(null, null, null),
                new EquippedSkillHud.Performance(false, true, 9, -1)).isEmpty());
    }

    @Test public void performanceUsesThePaperColorBoundariesAndRejectsUnknownValues() {
        var low = LocationSidebar.rows(null, new EquippedSkillHud.Performance(true, true, 25, 49));
        var medium = LocationSidebar.rows(null, new EquippedSkillHud.Performance(true, true, 40, 50));
        var high = LocationSidebar.rows(null, new EquippedSkillHud.Performance(true, true, 40.01, 100));
        for (String key : List.of("mspt", "ping")) {
            assertEquals(NamedTextColor.GREEN, low.get(key).children().getLast().color());
            assertEquals(NamedTextColor.YELLOW, medium.get(key).children().getLast().color());
            assertEquals(NamedTextColor.RED, high.get(key).children().getLast().color());
        }
        assertTrue(LocationSidebar.rows(null, new EquippedSkillHud.Performance(true, true, Double.NaN, -1)).isEmpty());
    }

    @Test public void fallbackProfileUsesSharedValuesAndNeverInventsUnknownGoldOrExperience() {
        var performance = new EquippedSkillHud.Performance(false, false, 0, 0);
        var profile = new dev.astralrecord.dev2.feature.hud.StatusHud.Profile(18, "&b狩人", 5, 4512L, 63);
        var rows = LocationSidebar.rows(null, performance, false, profile);
        assertEquals(List.of("profile", "player_level", "class", "class_exp", "gold"), List.copyOf(rows.keySet()));
        assertEquals("レベル: Lv.18", plain(rows.get("player_level")));
        assertEquals("クラス: 狩人 Lv.5", plain(rows.get("class")));
        assertEquals("EXP " + "▰".repeat(10) + " 63%", plain(rows.get("class_exp")));
        assertEquals("Gold: 4,512 G", plain(rows.get("gold")));
        var missing = new dev.astralrecord.dev2.feature.hud.StatusHud.Profile(18, "狩人", 5, null, null);
        var partial = LocationSidebar.rows(null, performance, false, missing);
        assertFalse(partial.containsKey("gold"));
        assertFalse(partial.containsKey("class_exp"));
        assertTrue(LocationSidebar.rows(null, performance, false, null).isEmpty());
    }

    @Test public void nativeSidebarOnlyUpdatesChangedFieldsAndRemovesItself() {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var wire = new ArrayList<SendablePacket>();
        var sender = player(UUID.randomUUID(), "SidebarFixture", world, wire, new ArrayList<>());
        var sidebar = new LocationSidebar();
        try {
            wire.clear();
            var location = new EquippedSkillHud.Location("ワールドA", "地域A", null, 5);
            var perf = new EquippedSkillHud.Performance(true, false, 1.2, -1);
            sidebar.show(sender, LocationSidebar.rows(location, perf));
            assertTrue(hasMode(wire, 0));
            assertTrue(wire.stream().anyMatch(DisplayScoreboardPacket.class::isInstance));
            assertEquals(4, scores(wire).size());
            wire.clear();
            sidebar.show(sender, LocationSidebar.rows(location, perf));
            assertTrue(wire.isEmpty());
            sidebar.show(sender, LocationSidebar.rows(new EquippedSkillHud.Location("ワールドA", "地域B", null, 5), perf));
            assertEquals(List.of("エリア: 地域B"), wire.stream().filter(TeamsPacket.class::isInstance)
                    .map(TeamsPacket.class::cast).map(TeamsPacket::action).filter(TeamsPacket.UpdateTeamAction.class::isInstance)
                    .map(TeamsPacket.UpdateTeamAction.class::cast)
                    .map(action -> plain(action.settings().teamPrefix())).toList());
            wire.clear();
            sidebar.show(sender, Map.of());
            assertTrue(hasMode(wire, 1));
            assertTrue(wire.stream().anyMatch(ResetScorePacket.class::isInstance));
            wire.clear();
            sidebar.clear(sender);
            assertTrue(wire.isEmpty());
        } finally { sender.remove(); MinecraftServer.getInstanceManager().unregisterInstance(world); }
    }

    @Test public void realTickRouteSeparatesCustomJavaHudAndFallbackPackets() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var javaWire = new ArrayList<SendablePacket>();
        var bedrockWire = new ArrayList<SendablePacket>();
        var javaHud = new ArrayList<Component>();
        var bedrockHud = new ArrayList<Component>();
        var javaPlayer = player(fixture.playerId(), "SidebarJava", world, javaWire, javaHud);
        var bedrockPlayer = player(new UUID(0, 42), ".SidebarBedrock", world, bedrockWire, bedrockHud);
        var javaSession = sessions.begin(javaPlayer);
        var bedrock = sessions.begin(bedrockPlayer);
        try {
            api.startCharacterRuntime();
            javaSession.character = api.loadCharacter(javaPlayer.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            bedrock.character = javaSession.character;
            javaSession.joining = bedrock.joining = false;
            javaSession.guiPackReady = false;
            var pack = new ServerResourcePack(com.google.gson.JsonParser.parseString("""
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","gui_theme":false}
                """).getAsJsonObject());
            pack.markApplied(bedrockPlayer, true); // Java capabilities stay excluded for Floodgate connections.
            var features = new ServerResourcePack.Features(false, false, false, 6, false, false);
            var marker = Component.text("Java location overlay");
            var hud = new CombatDisplay.ResourceHud(features, p -> Component.empty(), (p, s) -> marker,
                    (p, s, c, details) -> details, p -> Component.empty());
            var display = new CombatDisplay(sessions, p -> Component.empty(), hud, new CombatDps(() -> 0L),
                    p -> LocationSidebar.rows(new EquippedSkillHud.Location("ミズガルズ", "森林", "12:00", 15),
                            new EquippedSkillHud.Performance(true, true, 1.2, 25),
                            LocationSidebar.clockAvailable(p, ignored -> false)));
            javaWire.clear(); bedrockWire.clear();
            display.tick(javaPlayer);
            assertTrue(hasMode(javaWire, 0));
            assertTrue(javaWire.stream().filter(TeamsPacket.class::isInstance).map(TeamsPacket.class::cast)
                    .flatMap(packet -> packet.components().stream()).map(LocationSidebarTest::plain)
                    .anyMatch(text -> text.contains("ミズガルズ 12:00")));
            assertFalse(plain(javaHud.getLast()).contains("Java location"));
            javaWire.clear();
            pack.markApplied(javaPlayer, true);
            assertFalse(javaSession.guiPackReady); // HUD support is independent of the chest theme.
            display.tick(javaPlayer);
            assertTrue(hasMode(javaWire, 1));
            assertTrue(plain(javaHud.getLast()).contains("Java location"));
            assertTrue(bedrockWire.isEmpty());
            javaWire.clear();
            pack.markApplied(javaPlayer, false);
            display.tick(javaPlayer);
            assertTrue(hasMode(javaWire, 0));
            assertFalse(plain(javaHud.getLast()).contains("Java location"));

            display.tick(bedrockPlayer);
            assertEquals(5, scores(bedrockWire).size());
            assertFalse(bedrockWire.stream().filter(TeamsPacket.class::isInstance).map(TeamsPacket.class::cast)
                    .flatMap(packet -> packet.components().stream()).map(LocationSidebarTest::plain)
                    .anyMatch(text -> text.contains("12:00")));
            assertTrue(LocationSidebar.clockAvailable(bedrockPlayer, ignored -> true));
            assertFalse(plain(bedrockHud.getLast()).contains("Java location"));
            bedrockWire.clear();
            bedrock.reloading = true;
            display.tick(bedrockPlayer);
            assertTrue(hasMode(bedrockWire, 1));
            bedrockWire.clear();
            bedrock.reloading = false;
            display.tick(bedrockPlayer);
            assertTrue(hasMode(bedrockWire, 0));
            bedrockWire.clear();
            display.leaveInstance(bedrockPlayer);
            assertTrue(hasMode(bedrockWire, 1));
            bedrockWire.clear();
            display.tick(bedrockPlayer);
            assertTrue(hasMode(bedrockWire, 0));
            bedrockWire.clear();
            display.reset(bedrockPlayer);
            assertTrue(hasMode(bedrockWire, 1));
        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            javaPlayer.remove();
            bedrockPlayer.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static boolean hasMode(List<SendablePacket> wire, int mode) {
        return wire.stream().anyMatch(p -> p instanceof ScoreboardObjectivePacket score && score.mode() == mode);
    }

    private static List<UpdateScorePacket> scores(List<SendablePacket> wire) {
        return wire.stream().filter(UpdateScorePacket.class::isInstance).map(UpdateScorePacket.class::cast)
                .toList();
    }

    private static Player player(UUID id, String name, Instance world, List<SendablePacket> wire, List<Component> hud) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                wire.add(packet instanceof CachedPacket cached ? cached.packet(ConnectionState.PLAY) : packet);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(id, name)) {
            @Override public void sendActionBar(Component message) { hud.add(message); }
        };
        connection.setPlayer(player);
        player.setPendingOptions(world, false);
        player.setRespawnPoint(new Pos(8, 65, 8));
        player.UNSAFE_init().join();
        return player;
    }
}
