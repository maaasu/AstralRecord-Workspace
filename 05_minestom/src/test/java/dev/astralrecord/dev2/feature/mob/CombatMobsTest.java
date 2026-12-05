package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.shared.item.HotbarItems;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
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
        var snapshot = MobMaster.load(locations, world -> world.equals("zone") ? instance : null, path -> {
            received.add(path);
            if (path.equals("Mob")) return JsonParser.parseString("""
                    [{"id":"boar","name":"Boar","category":"ENEMY"},
                     {"id":"mayor","name":"Mayor","category":"NPC"}]
                    """);
            if (path.startsWith("master-data")) return response;
            return JsonParser.parseString("""
                    {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar","level":1,
                     "baseStats":[{"status":"MAX_HEALTH","value":50}],"levels":[{"level":1},
                      {"level":2,"baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"EVASION","value":8},
                                              {"status":"RANGED_DEFENSE","value":20}]}]}
                    """);
        });
        assertEquals(List.of("Mob", "master-data/runtime-filebase", "Mob/boar"), received);
        assertEquals("Boar", snapshot.tools().get("grassland").label());
        assertFalse(snapshot.mobs().get("mayor").spawnable());
        var placements = snapshot.locations();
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
    public void configuredWanderMovesOnFlatTerrainWhileStationaryMobStaysPut() throws Exception {
        var instance = world();
        try (var mobs = new CombatMobs(List.of(), player -> true, player -> CombatDefense.NONE)) {
            var wandering = mobs.spawn(idleBoar("WANDER"), instance, ORIGIN).join();
            var anchor = ORIGIN.add(0, 0, 2);
            var stationary = mobs.spawn(idleBoar("STATIONARY"), instance, anchor).join();
            long now = System.currentTimeMillis();
            double maxDistance = 0;
            for (int tick = 0; tick < 240; tick++) {
                wandering.tick(now + 50L * tick);
                stationary.tick(now + 50L * tick);
                maxDistance = Math.max(maxDistance, horizontalDistance(wandering.getPosition(), ORIGIN));
            }
            assertTrue("徘徊設定があるMobは追跡対象がいなくても歩く", maxDistance > .35);
            assertTrue("徘徊はマスターの半径を大きく超えない", maxDistance <= 3.75);
            assertEquals(0, horizontalDistance(stationary.getPosition(), anchor), .001);
        }
    }

    @Test
    public void aggressiveMobClosesTheDistanceAfterDetectingAPlayer() throws Exception {
        var instance = world();
        var learner = player(instance, ORIGIN.add(3.5, 0, 0));
        var definition = MobMaster.lowestLevel("boar", path -> JsonParser.parseString("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "ai":{"targeting":{"aggroRange":8,"deaggroRange":10,"leashRange":12},
                       "combat":{"normalAttack":{"range":1.5,"intervalTicks":20}}}}
                """));
        try (var mobs = new CombatMobs(List.of(), player -> true, player -> CombatDefense.NONE)) {
            var mob = mobs.spawn(definition, instance, ORIGIN).join();
            long now = System.currentTimeMillis();
            double nearest = horizontalDistance(mob.getPosition(), learner.getPosition());
            for (int tick = 0; tick < 100; tick++) {
                mob.tick(now + 50L * tick);
                nearest = Math.min(nearest, horizontalDistance(mob.getPosition(), learner.getPosition()));
            }
            assertTrue("索敵後は実座標がプレイヤーに近づく", nearest < 2.0);
        }
    }

    @Test
    public void pathfinderRoutesAroundSolidWall() throws Exception {
        var instance = world();
        var player = player(instance, ORIGIN.add(3.6, 0, 0));
        for (int z = 7; z <= 9; z++)
            for (int y = ORIGIN.blockY(); y <= ORIGIN.blockY() + 2; y++)
                instance.setBlock(10, y, z, Block.STONE);
        var definition = trackingBoar(1.3);
        try (var mobs = new CombatMobs(List.of(), ignored -> true, ignored -> CombatDefense.NONE)) {
            var mob = mobs.spawn(definition, instance, ORIGIN).join();
            long now = System.currentTimeMillis();
            double maxDetour = 0;
            for (int tick = 0; tick < 200; tick++) {
                mob.tick(now + 50L * tick);
                Pos at = mob.getPosition();
                maxDetour = Math.max(maxDetour, Math.abs(at.z() - ORIGIN.z()));
                assertFalse("壁の中は通過しない", at.blockX() == 10 && at.blockZ() >= 7 && at.blockZ() <= 9
                        && at.y() < ORIGIN.y() + 3);
            }
            assertTrue("壁の端を回る", maxDetour > 1.5);
            assertTrue("壁を回った後に対象へ到達", horizontalDistance(mob.getPosition(), player.getPosition()) <= 1.5);
        }
    }

    @Test
    public void followsTargetWithGradualHeadTurnsWithoutWaitingForAnAttack() throws Exception {
        var instance = world();
        var target = player(instance, ORIGIN.add(1.5, 0, 0));
        try (var mobs = new CombatMobs(List.of(), ignored -> true, ignored -> CombatDefense.NONE)) {
            var mob = mobs.spawn(trackingBoar(2.5), instance, ORIGIN).join();
            mob.setTarget(target);
            long now = System.currentTimeMillis();
            float previous = mob.getHeadRotation();
            for (int tick = 0; tick < 24; tick++) {
                mob.tick(now + 50L * tick);
                float current = mob.getHeadRotation();
                assertTrue("頭を1tickで大きく振らない", Math.abs(Math.IEEEremainder(current - previous, 360)) <= 12.01);
                previous = current;
            }
            assertEquals(-90, Math.IEEEremainder(mob.getHeadRotation(), 360), 1);
            assertEquals(0, horizontalDistance(mob.getPosition(), ORIGIN), .05);
        }
    }

    private static MobMaster.Definition trackingBoar(double range) throws Exception {
        return MobMaster.lowestLevel("boar", path -> JsonParser.parseString("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "ai":{"targeting":{"aggroRange":10,"deaggroRange":14,"leashRange":16},
                       "combat":{"normalAttack":{"range":%s,"intervalTicks":0}}}}
                """.formatted(Double.toString(range))));
    }

    private static double horizontalDistance(Pos a, Pos b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    private static MobMaster.Definition idleBoar(String mode) throws Exception {
        return MobMaster.lowestLevel("boar", path -> JsonParser.parseString("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "baseStats":[{"status":"MAX_HEALTH","value":50},{"status":"MOVEMENT_SPEED","value":100}],
                 "ai":{"idle":{"behavior":"%s","wanderRadius":3,"speed":1.0}}}
                """.formatted(mode)));
    }

    @Test
    public void deletesOnlyTheSelectedManualSpawnAndCleansUpTheRestOnClose() {
        var instance = world();
        try (var mobs = new CombatMobs(List.of(), player -> true, player -> CombatDefense.NONE)) {
            var first = mobs.spawn(boar(), instance, ORIGIN).join();
            var second = mobs.spawn(boar(), instance, ORIGIN.add(.5, 0d, .5)).join();
            assertEquals(2, population(instance));
            assertEquals(1, mobs.delete(first.getUuid().toString()));
            assertEquals(0, mobs.delete(first.getUuid().toString()));
            assertTrue(first.isRemoved());
            assertFalse(second.isRemoved());
        }
        assertEquals(0, population(instance));
    }

    @Test
    public void mobCommandChecksPermissionAndRejectsExtraArgumentsBeforeDeleting() throws Exception {
        var instance = world();
        var admin = player(instance, ORIGIN);
        var other = player(instance, ORIGIN);
        var npcDeletes = new AtomicInteger();
        var nested = new AtomicInteger();
        var npc = new Command("npc");
        npc.setCondition((sender, ignored) -> sender == admin);
        npc.setDefaultExecutor((sender, ignored) -> nested.incrementAndGet());
        var commands = MinecraftServer.getCommandManager();
        try (var mobs = new CombatMobs(List.of(), player -> true, player -> CombatDefense.NONE)) {
            var first = mobs.spawn(boar(), instance, ORIGIN).join();
            var second = mobs.spawn(boar(), instance, ORIGIN.add(.5, 0d, .5)).join();
            var command = MobCommands.mob(mobs, () -> JsonParser.parseString("{\"revision\":\"0\",\"placements\":[]}")
                    .getAsJsonObject(), player -> player == other, player -> player == admin,
                    (player, action) -> {
                        if (player == admin) action.run();
                    }, npc, ignored -> { npcDeletes.incrementAndGet(); return 0; }, List::of,
                    MessageCatalog.load(Path.of("."), "mob"), ignored -> "ja");
            commands.register(command);
            try {
                commands.execute(other, "mob delete " + first.getUuid());
                commands.execute(admin, "mob delete " + first.getUuid() + " extra");
                assertEquals(0, npcDeletes.get());
                assertFalse(first.isRemoved());
                commands.execute(admin, "mob delete " + first.getUuid());
                assertTrue(first.isRemoved());
                assertFalse(second.isRemoved());
                assertEquals(0, npcDeletes.get());
                commands.execute(admin, "mob delete village-mayor");
                assertEquals(1, npcDeletes.get());
                commands.execute(admin, "mob npc");
                assertEquals(1, nested.get());
            } finally {
                commands.unregister(command);
            }
        }
    }

    @Test
    public void spawnerItemsAreGrantedToUsableSlotsOnlyAndLeaveNoPartialStackWhenFull() {
        var inventory = new PlayerInventory();
        var spawner = ItemStack.of(Material.SPAWNER);
        for (int slot = 0; slot < 8; slot++) inventory.setItemStack(slot, ItemStack.of(Material.STONE));
        inventory.setItemStack(8, spawner.withAmount(63));
        assertFalse(HotbarItems.add(inventory, spawner, 2));
        assertEquals(63, inventory.getItemStack(8).amount());
        assertTrue(inventory.getItemStack(9).isAir());
        assertTrue(HotbarItems.add(inventory, spawner, 1));
        assertEquals(64, inventory.getItemStack(8).amount());
        var placeholder = ItemStack.builder(Material.GRAY_STAINED_GLASS_PANE)
                .set(Tag.Boolean("astralrecord.bag_display"), true).build();
        inventory.setItemStack(0, placeholder);
        assertTrue(HotbarItems.add(inventory, spawner, 1));
        assertEquals(spawner, inventory.getItemStack(0));
        assertEquals(ItemStack.of(Material.STONE), inventory.getItemStack(1));
    }

    @Test
    public void displayTransitionsAreSavedAndOnlySendEntitiesToTheAuthorizedViewer() throws Exception {
        var instance = world();
        var ownPackets = new ArrayList<SendablePacket>();
        var otherPackets = new ArrayList<SendablePacket>();
        var admin = player(instance, ORIGIN, ownPackets);
        player(instance, ORIGIN, otherPackets);
        ownPackets.clear();
        otherPackets.clear();
        var modes = new ArrayList<SpawnerDisplays.Mode>();
        var first = new SpawnerDisplays.Site(instance, ORIGIN, Material.SPAWNER, Component.text("Boar"));
        var second = new SpawnerDisplays.Site(instance, ORIGIN.add(.5, 0d, .5), Material.IRON_BLOCK, Component.text("Herb"));
        try (var displays = new SpawnerDisplays(() -> List.of(first), () -> List.of(second), player -> player == admin,
                new SpawnerDisplays.ModeStore() {
                    @Override public SpawnerDisplays.Mode read(Player player) { return modes.isEmpty() ? SpawnerDisplays.Mode.NORMAL : modes.getLast(); }
                    @Override public CompletableFuture<Void> save(Player player, SpawnerDisplays.Mode mode) {
                        assertEquals(admin, player);
                        modes.add(mode);
                        return CompletableFuture.completedFuture(null);
                    }
                })) {
            waitForDisplay(displays.changeMode(admin, SpawnerDisplays.Mode.LIGHT));
            assertEquals(2, sentEntities(ownPackets, EntityType.BLOCK_DISPLAY));
            assertEquals(0, sentEntities(ownPackets, EntityType.TEXT_DISPLAY));
            waitForDisplay(displays.changeMode(admin, SpawnerDisplays.Mode.NORMAL));
            assertEquals(2, sentEntities(ownPackets, EntityType.BLOCK_DISPLAY));
            assertEquals(2, sentEntities(ownPackets, EntityType.TEXT_DISPLAY));
            waitForDisplay(displays.changeMode(admin, SpawnerDisplays.Mode.OFF));
            assertEquals(4, ownPackets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                    .map(DestroyEntitiesPacket.class::cast).mapToInt(packet -> packet.entityIds().size()).sum());
            assertTrue(otherPackets.isEmpty());
            assertEquals(List.of(SpawnerDisplays.Mode.LIGHT, SpawnerDisplays.Mode.NORMAL, SpawnerDisplays.Mode.OFF), modes);
        }
    }

    @Test
    public void keepsSavedModeWhenEligibilityReturnsAfterAProfileReload() throws Exception {
        var instance = world();
        var packets = new ArrayList<SendablePacket>();
        var admin = player(instance, ORIGIN, packets);
        var eligible = new AtomicBoolean(true);
        var resumeSave = new CompletableFuture<Void>();
        var site = new SpawnerDisplays.Site(instance, ORIGIN, Material.SPAWNER, Component.text("Boar"));

        try (var displays = new SpawnerDisplays(() -> List.of(site), List::of, viewer -> eligible.get(),
                new SpawnerDisplays.ModeStore() {
                    private SpawnerDisplays.Mode saved = SpawnerDisplays.Mode.NORMAL;
                    @Override public SpawnerDisplays.Mode read(Player player) { return saved; }
                    @Override public CompletableFuture<Void> save(Player player, SpawnerDisplays.Mode mode) {
                        var ready = mode == SpawnerDisplays.Mode.OFF ? resumeSave : CompletableFuture.<Void>completedFuture(null);
                        return ready.thenRun(() -> saved = mode);
                    }
                })) {
            waitForDisplay(displays.changeMode(admin, SpawnerDisplays.Mode.LIGHT));
            packets.clear();
            var off = displays.changeMode(admin, SpawnerDisplays.Mode.OFF);
            assertFalse(off.isDone());
            eligible.set(false);
            resumeSave.complete(null);
            waitForDisplay(off);

            eligible.set(true);
            displays.refresh(List.of(admin));
            assertEquals(1, packets.stream().filter(DestroyEntitiesPacket.class::isInstance).count());
        }
    }

    private static long sentEntities(List<SendablePacket> packets, EntityType type) {
        return packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                .filter(packet -> packet.type() == type).count();
    }

    private static void waitForDisplay(CompletableFuture<Void> applied) throws Exception {
        long stop = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!applied.isDone() && System.nanoTime() < stop) {
            MinecraftServer.getSchedulerManager().processTick();
            Thread.sleep(1L);
        }
        applied.get(10L, TimeUnit.MILLISECONDS);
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
        return player(world, at, new ArrayList<>());
    }

    private Player player(Instance world, Pos at, List<SendablePacket> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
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
}
