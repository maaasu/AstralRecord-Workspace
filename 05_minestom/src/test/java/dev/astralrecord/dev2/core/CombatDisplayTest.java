package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ActionBarPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class CombatDisplayTest {
    private static final Pos SPAWN = new Pos(8.5, 70, 8.5);
    private final PlayerSessions sessions = new PlayerSessions();
    private final List<Player> players = new ArrayList<>();
    private InstanceContainer instance;
    private CombatDisplay display;
    private LivingEntity target;
    private long tick;

    @Before
    public void start() {
        MinecraftServer.init();
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        display = new CombatDisplay(sessions, ignored -> Component.text("討伐 2/10"));
        target = new LivingEntity(EntityType.PIG);
        target.setInstance(instance, SPAWN.add(2, 0, 0)).join();
        target.set(DataComponents.CUSTOM_NAME, Component.text("グラスボア"));
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(28);
        target.setHealth(19.5f);
    }

    @After
    public void stop() {
        for (Player player : players) {
            display.reset(player);
            sessions.remove(player);
            player.remove();
        }
        target.remove();
        MinecraftServer.getInstanceManager().unregisterInstance(instance);
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test
    public void javaUsesThePackAfterLoadAndOnlyTheAttackerSeesTheNumber() {
        Viewer owner = viewer("attacker");
        Viewer nearby = viewer("nearby");

        display.tick(owner.player());
        assertEquals("HP 31.5/45  討伐 2/10", plain(owner.lastBar()));
        assertNull(owner.lastBar().font());

        owner.session().guiPackReady = true;
        display.hit(owner.player(), target, 8.5f, true);
        owner.player().scheduler().processTick();
        display.tick(owner.player());
        Entity number = numbers().getFirst();
        assertTrue(number.getViewers().contains(owner.player()));
        assertFalse(number.getViewers().contains(nearby.player()));
        Component text = ((TextDisplayMeta) number.getEntityMeta()).getText();
        assertEquals("✦ −8.5", plain(text));
        assertEquals(Key.key("astralrecord", "damage_number"), text.font());
        assertEquals(Key.key("astralrecord", "combat_hud"), owner.lastBar().children().getFirst().font());
        assertTrue(plain(owner.lastBar()).endsWith("グラスボア 19.5/28  討伐 2/10"));

        display.reset(owner.player());
        assertTrue(number.isRemoved());
        assertEquals(Component.empty(), owner.lastBar());
    }

    @Test
    public void bedrockReadsTheSameDamageAndHealthInTheActionBar() {
        Viewer owner = viewer(".bedrock");
        owner.session().guiPackReady = true;
        display.hit(owner.player(), target, 8.5f, true);
        owner.player().scheduler().processTick();
        display.tick(owner.player());

        assertEquals("HP 31.5/45  グラスボア 19.5/28 ★ −8.5  討伐 2/10", plain(owner.lastBar()));
        assertTrue(numbers().isEmpty());

        tick = 41;
        display.tick(owner.player());
        assertEquals("HP 31.5/45  グラスボア 19.5/28  討伐 2/10", plain(owner.lastBar()));
        tick = 81;
        display.tick(owner.player());
        assertEquals("HP 31.5/45  討伐 2/10", plain(owner.lastBar()));
    }

    @Test
    public void delayedHitsCannotAppearOnAnotherCharacter() {
        Viewer owner = viewer("attacker");
        display.tick(owner.player());
        display.hit(owner.player(), target, 8.5f, false);
        owner.session().character = character(owner.player());
        owner.player().scheduler().processTick();
        display.tick(owner.player());

        assertTrue(numbers().isEmpty());
        assertEquals("HP 31.5/45  討伐 2/10", plain(owner.lastBar()));
    }

    private Viewer viewer(String name) {
        List<SendablePacket> packets = new ArrayList<>();
        PlayerConnection connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        Player player = new Player(connection, new GameProfile(UUID.randomUUID(), name)) {
            @Override public long getAliveTicks() { return tick; }
        };
        players.add(player);
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, SPAWN).join();
        player.setGameMode(GameMode.ADVENTURE);
        PlayerSessions.Session session = sessions.begin(player);
        session.character = character(player);
        session.character.health().apply(player, true);
        player.setHealth(31.5f);
        session.joining = false;
        return new Viewer(player, session, packets);
    }

    private static CharacterState character(Player player) {
        return new CharacterState(player.getUuid(), UUID.randomUUID(), "試験", 0, 0, 1, 0,
                "adventurer", "冒険者", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(45, Map.of()));
    }

    private List<Entity> numbers() {
        return instance.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.TEXT_DISPLAY).toList();
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private record Viewer(Player player, PlayerSessions.Session session, List<SendablePacket> packets) {
        Component lastBar() {
            return packets.stream().filter(ActionBarPacket.class::isInstance).map(ActionBarPacket.class::cast)
                    .toList().getLast().text();
        }
    }
}
