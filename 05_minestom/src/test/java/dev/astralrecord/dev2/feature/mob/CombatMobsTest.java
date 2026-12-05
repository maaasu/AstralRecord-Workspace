package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class CombatMobsTest {
    private static final Pos ORIGIN = new Pos(8.5, 70, 8.5);
    private final List<InstanceContainer> worlds = new ArrayList<>();
    private final List<Player> players = new ArrayList<>();

    @Before public void init() { MinecraftServer.init(); }

    @After
    public void clear() {
        players.forEach(Player::remove);
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test
    public void readsPlacementMasterLevelAndWrappedTimeWindows() throws Exception {
        var instance = world();
        var spawner = new JsonObject();
        spawner.addProperty("path", "41.features.mob.spawner/v1.grassland.yml");
        spawner.addProperty("content", """
                schemaVersion: 1
                id: grassland
                type: MOB_SPAWNER
                radiusMeters: 18
                spawnGroundMaterials: [GRASS_BLOCK]
                spawnMobs:
                  - mobId: {ref: 'mob:boar'}
                    level: 2
                    weight: 50
                    timeOfDay: NIGHT
                spawnTimes: [{startTick: 23000, endTick: 500}]
                """);
        var files = new JsonArray();
        files.add(spawner);
        var response = new JsonObject();
        response.addProperty("schemaVersion", 1);
        response.add("files", files);
        JsonArray locations = JsonParser.parseString("""
                [{"kind":"spawner","enabled":true,"placementId":"active","templateId":"grassland","worldId":"zone","x":8,"y":70,"z":8},
                 {"kind":"spawner","enabled":false,"placementId":"off","templateId":"missing","worldId":"zone"},
                 {"kind":"spawner","enabled":true,"placementId":"distant","templateId":"missing","worldId":"other"}]
                """).getAsJsonArray();
        var received = new ArrayList<String>();
        var placements = MobMaster.load(locations, world -> world.equals("zone") ? instance : null, path -> {
            received.add(path);
            if (path.startsWith("master-data")) return response;
            return JsonParser.parseString("""
                    {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar","level":1,
                     "baseStats":[{"status":"MAX_HEALTH","value":50}],"levels":[{"level":1},
                      {"level":2,"baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"EVASION","value":8},
                                              {"status":"RANGED_DEFENSE","value":20}]}]}
                    """);
        });
        assertEquals(List.of("master-data/runtime-filebase", "Mob/boar"), received);
        assertEquals(1, placements.size());
        var loaded = placements.getFirst().spawner();
        assertTrue(loaded.candidatesAt(1_000, true).isEmpty());
        assertTrue(loaded.candidatesAt(250, true).isEmpty());
        var boar = loaded.candidatesAt(23_500, true).getFirst().mob();
        assertEquals(2, boar.level());
        assertEquals(100d, boar.health(), 0d);
        assertEquals(new CombatDefense(8, 0, 0, 20, 0), boar.defense());
    }

    @Test
    public void spawnsOnAllowedGroundOnlyWhilePlayersArePresentAndRespectsGlobalTypeLimit() {
        var firstOrigin = new Pos(-8.5d, 70d, -8.5d);
        var secondOrigin = ORIGIN.add(16, 0, 16);
        var first = world(firstOrigin);
        var second = world(secondOrigin);
        var spawner = new MobMaster.Spawner(2, java.util.Set.of(Block.GRASS_BLOCK),
                List.of(new MobMaster.Candidate(boar(), 1, MobMaster.TimeOfDay.ANY)),
                List.of(new MobMaster.Window(0, 23_999)), 20, 100d, 4, 4, 1, 2);
        try (var mobRuntime = new CombatMobs(List.of(new MobMaster.Placement("first", first, firstOrigin, spawner),
                new MobMaster.Placement("second", second, secondOrigin, spawner)), player -> true, player -> CombatDefense.NONE)) {
            update(mobRuntime);
            assertEquals(0, population(first) + population(second));
            var joiningFirst = player(first, firstOrigin);
            var joiningSecond = player(second, secondOrigin);
            update(mobRuntime);
            assertEquals(1, population(first) + population(second));
            var occupied = population(first) == 1 ? first : second;
            var empty = occupied == first ? second : first;
            var mob = occupied.getEntities().stream().filter(CombatMob.class::isInstance)
                    .map(CombatMob.class::cast).findFirst().orElseThrow();
            assertEquals("boar", mob.mobId());
            assertEquals(2, mob.mobLevel());
            assertEquals(70d, mob.getPosition().y(), 0d);
            assertEquals(100d, mob.getHealth(), 0d);
            (occupied == first ? joiningFirst : joiningSecond).remove();
            update(mobRuntime);
            assertTrue(mob.isRemoved());
            assertEquals(1, population(empty));
        }
        assertEquals(0, population(first) + population(second));
    }

    @Test
    public void challengeMobKeepsMasterHpAndRejectsDamageFromOutsideTheRun() {
        var instance = world();
        var participant = player(instance, ORIGIN.add(0, 0, 1));
        var spectator = player(instance, ORIGIN.add(0, 0, 2));
        var definition = JsonParser.parseString("""
                {"id":"challenge_boss","category":"BOSS","entityType":"ZOMBIE","name":"Boss","level":50,
                 "baseStats":[{"status":"MAX_HEALTH","value":50000}],"drops":{"exp":2000,"money":{"min":20,"max":20}}}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(definition, 50, ORIGIN, player -> player == participant,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        var core = CombatMob.defenseCore(ORIGIN, Component.text("Core"), 500, 40);
        try {
            mob.setInstance(instance, ORIGIN).join();
            core.setInstance(instance, ORIGIN).join();
            assertEquals(50_000, mob.maximumHealth(), .01);
            assertEquals(2_000, mob.experience());
            assertEquals(20, mob.drops().getAsJsonObject("money").get("min").getAsInt());
            assertFalse(mob.canBeAttackedBy(spectator));
            assertFalse(core.canBeAttackedBy(participant));
            assertFalse(mob.damage(Damage.fromPlayer(spectator, 10_000)));
            assertTrue(mob.damage(Damage.fromPlayer(participant, 10_000)));
            assertEquals(40_000, mob.currentHealth(), .05);
        } finally {
            mob.remove();
            core.remove();
        }
    }

    @Test
    public void retaliatingMobUsesPlayerDefenseOnThePlayerTick() {
        var instance = world();
        var player = player(instance, ORIGIN.add(0, 0, 1.4d));
        var mob = new CombatMob(boar(), ORIGIN, ignored -> true,
                ignored -> new CombatDefense(0, 4, 6, 0, 0));
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.update(0);
            player.scheduler().processTick();
            assertEquals(20d, player.getHealth(), 0d);

            mob.retaliateAgainst(player);
            mob.update(0);
            assertEquals(20d, player.getHealth(), 0d);
            player.scheduler().processTick();
            assertEquals(5d, player.getHealth(), 0.001d);
            assertFalse(mob.isDead());
        } finally {
            mob.remove();
        }
    }

    private static MobMaster.Definition boar() {
        return new MobMaster.Definition("boar", 2, EntityType.PIG, Component.text("Boar"), 100d, CombatDefense.NONE,
                new MobMaster.Behavior(8, 10, 12, true, 100d),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 10d, 100d, 100d, 3d, 2d, 20));
    }

    private InstanceContainer world() {
        return world(ORIGIN);
    }

    private InstanceContainer world(Pos center) {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(world);
        world.loadChunk(center).join();
        for (int x = center.blockX() - 4; x <= center.blockX() + 4; x++) {
            for (int z = center.blockZ() - 4; z <= center.blockZ() + 4; z++) {
                world.setBlock(x, center.blockY() - 1, z, Block.GRASS_BLOCK);
            }
        }
        return world;
    }

    private Player player(Instance world, Pos at) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
        players.add(player);
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world, at).join();
        player.setGameMode(GameMode.ADVENTURE);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);
        player.heal();
        return player;
    }

    private static long population(Instance world) {
        return world.getEntities().stream().filter(CombatMob.class::isInstance).count();
    }

    private static void update(CombatMobs mobs) {
        for (int tick = 0; tick < 8; tick++) mobs.update();
    }
}
