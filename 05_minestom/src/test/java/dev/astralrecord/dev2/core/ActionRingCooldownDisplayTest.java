package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import dev.astralrecord.dev2.feature.combat.CombatDps;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.skill.hud.ActionRingCooldownGlyphs;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ActionRingCooldownDisplayTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void actionBarKeepsCastingAndRefreshesOverlayWithWeaponSlotSettingAndPack() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var javaHud = new ArrayList<Component>();
        var bedrockHud = new ArrayList<Component>();
        var javaPlayer = player(fixture.playerId(), "RingFixture", instance, javaHud);
        var bedrockPlayer = player(new UUID(0, 42), ".RingFixture", instance, bedrockHud);
        var connection = sessions.begin(javaPlayer);
        var bedrock = sessions.begin(bedrockPlayer);
        try {
            api.startCharacterRuntime();
            connection.character = api.loadCharacter(javaPlayer.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            bedrock.character = connection.character;
            connection.joining = bedrock.joining = false;
            var pack = new ServerResourcePack(com.google.gson.JsonParser.parseString("""
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","gui_theme":false}
                """).getAsJsonObject());
            assertFalse(SkillActions.javaRingReady(javaPlayer, true));
            pack.markApplied(javaPlayer, true);
            pack.markApplied(bedrockPlayer, true);
            assertFalse(connection.guiPackReady);
            assertTrue(SkillActions.javaRingReady(javaPlayer, true));
            assertFalse(SkillActions.javaRingReady(javaPlayer, false));
            assertFalse(SkillActions.javaRingReady(bedrockPlayer, true));
            var settings = new PlayerSettings(javaPlayer.getUuid(), new JsonArray());
            javaPlayer.setTag(PlayerSettings.TAG, settings);
            var cast = Component.text("Casting fixture");
            var dodge = DodgeChargeHud.display(new DodgeChargeHud.State(1, 3, 4), false, true);
            assertEquals(27, dodge.layout());
            var features = new ServerResourcePack.Features(false, false, false, 0, false, false, true, true);
            var ring = new CombatDisplay.ResourceHud(features, p -> Component.empty(), (p, s) -> Component.empty(),
                    (p, s, c, details) -> details, p -> cast, p -> dodge, (p, layout) -> {
                        assertEquals(dodge.layout(), layout.intValue());
                        var overlay = overlay(p.getHeldSlot() == 0, layout);
                        assertEquals(layout << 3, ((net.kyori.adventure.text.TextComponent) overlay.children().getFirst()).color().blue());
                        return overlay;
                    });
            var display = new CombatDisplay(sessions, p -> Component.empty(), ring, new CombatDps(() -> 0L));

            display.tick(javaPlayer);
            assertEquals(cast.append(overlay(true, dodge.layout())).append(dodge.glyphs()), javaHud.getLast());
            javaPlayer.setHeldItemSlot((byte) 1);
            display.tick(javaPlayer);
            assertEquals(cast.append(overlay(false, dodge.layout())).append(dodge.glyphs()), javaHud.getLast());
            settings.edit(Map.of(PlayerSettingKey.ACTION_RING_COOLDOWN_DISPLAY, "OFF"));
            display.tick(javaPlayer);
            assertEquals(cast.append(dodge.glyphs()), javaHud.getLast());
            settings.edit(Map.of(PlayerSettingKey.ACTION_RING_COOLDOWN_DISPLAY, "ON"));
            display.tick(javaPlayer);
            assertEquals(cast.append(overlay(false, dodge.layout())).append(dodge.glyphs()), javaHud.getLast());
            pack.markApplied(javaPlayer, false);
            assertFalse(SkillActions.javaRingReady(javaPlayer, true));
            display.tick(javaPlayer);
            assertEquals(cast, javaHud.getLast());

            display.tick(bedrockPlayer);
            assertEquals(cast, bedrockHud.getLast());
        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            javaPlayer.remove();
            bedrockPlayer.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    @Test public void delayedBedrockQuestPanelKeepsFallbackUntilSentAndClearsOnDisableOrTransfer() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var hud = new ArrayList<Component>();
        var bedrock = player(new UUID(0, 44), ".QuestFixture", instance, hud);
        var session = sessions.begin(bedrock);
        try {
            api.startCharacterRuntime();
            session.character = api.loadCharacter(fixture.playerId(), StorageTransportFixture.masterData().refresh()).state();
            session.joining = false;
            var settings = new PlayerSettings(bedrock.getUuid(), new JsonArray());
            bedrock.setTag(PlayerSettings.TAG, settings);
            var ready = new java.util.concurrent.atomic.AtomicBoolean();
            var network = new java.util.concurrent.atomic.AtomicBoolean();
            var received = new ArrayList<String>();
            var pane = new BedrockQuestPanel(p -> p == bedrock && ready.get(), p -> "§6森の調査", (p, wire) -> {
                if (!network.get()) return false;
                received.add(BedrockQuestPanelTest.decode(wire));
                return true;
            }, () -> 1);
            var resource = new CombatDisplay.ResourceHud(ServerResourcePack.Features.NONE, p -> Component.empty(),
                    (p, s) -> Component.empty(), (p, s, c, details) -> details, p -> Component.empty());
            var fallback = Component.text("Quest fallback");
            var display = new CombatDisplay(sessions, p -> fallback, resource, new CombatDps(() -> 0L),
                    p -> Map.of(), pane);
            var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
            display.tick(bedrock);
            assertTrue(plain.serialize(hud.getLast()).contains("Quest fallback"));
            assertTrue(received.isEmpty());
            ready.set(true);
            display.tick(bedrock);
            assertTrue(plain.serialize(hud.getLast()).contains("Quest fallback"));
            assertTrue(received.isEmpty());
            network.set(true);
            display.leaveInstance(bedrock);
            display.tick(bedrock);
            assertEquals(List.of("§6森の調査"), received);
            assertFalse(plain.serialize(hud.getLast()).contains("Quest fallback"));
            settings.edit(Map.of(PlayerSettingKey.QUEST_HUD_DISPLAY, "OFF"));
            display.tick(bedrock);
            assertEquals(List.of("§6森の調査", " "), received);
            settings.edit(Map.of(PlayerSettingKey.QUEST_HUD_DISPLAY, "ON"));
            display.tick(bedrock);
            display.leaveInstance(bedrock);
            assertEquals(List.of("§6森の調査", " ", "§6森の調査", " "), received);
        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            bedrock.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    private static Component overlay(boolean weaponAvailable, int layout) {
        return ActionRingCooldownGlyphs.render(List.of(
                new ActionRingCooldownGlyphs.Entry(0, weaponAvailable ? 15 : 0, weaponAvailable ? 30 : 0, weaponAvailable)), layout);
    }

    private static Player player(UUID id, String name, net.minestom.server.instance.Instance world, List<Component> hud) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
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
