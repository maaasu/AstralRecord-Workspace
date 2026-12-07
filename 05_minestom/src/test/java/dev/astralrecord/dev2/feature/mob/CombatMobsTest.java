package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.MobHitKnockback;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.item.HotbarItems;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityStatusPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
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

    @Test public void queuedNormalHitIsCancelledIfTheTargetChangesBeforeImpact() throws IOException {
        var instance = world();
        var original = player(instance, ORIGIN.add(1, 0, 0));
        var replacement = player(instance, ORIGIN.add(0, 0, 1));
        var spec = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"),
                20d, CombatDefense.NONE, boar().mob().behavior(),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 5, 100, 0, 1, 2.5, 4));
        var definition = new MobMaster.FieldDefinition(spec, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
        var mob = new CombatMob(definition, ORIGIN, ignored -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.setTarget(original);
            float oldHealth = original.getHealth(), newHealth = replacement.getHealth();
            long now = System.currentTimeMillis();
            mob.tick(now);
            assertSame(original, mob.getTarget());
            mob.setTarget(replacement);
            for (int i = 0; i < 3; i++) original.scheduler().processTick();
            assertEquals(oldHealth, original.getHealth(), 0);
            for (int i = 1; i <= 6; i++) {
                mob.tick(now + i * 50L);
                replacement.scheduler().processTick();
            }
            assertEquals(oldHealth, original.getHealth(), 0);
            assertTrue("新しい標的への通常攻撃は継続する", replacement.getHealth() < newHealth);
        } finally {
            mob.remove();
        }
    }

    @Test public void forestSpiderOnlyAppliesWeaknessOnDamageAndRespectsResistance() throws IOException {
        assertWebShot(false, false, false, false);
        assertWebShot(true, false, false, false);
        assertWebShot(false, true, false, false);
        assertWebShot(false, false, true, false);
        assertWebShot(false, false, false, true);
    }

    private void assertWebShot(boolean wall, boolean resistant, boolean fullDefense, boolean absorbed) throws IOException {
        var instance = world();
        var victim = player(instance, ORIGIN.add(7, 0, 0));
        var spec = new MobMaster.Definition("spider", 7, EntityType.SPIDER, Component.text("Spider"), 100d,
                CombatDefense.NONE, boar().mob().behavior(),
                new MobMaster.Offense(NormalAttack.Kind.RANGED, 8, 100, 0, 1.5, 7, 0),
                Map.of(), "Spider", null, null, null, null, new MobWebSkill(9, 40, 10, .75, .90, .25, 100, 100));
        var mob = new CombatMob(new MobMaster.FieldDefinition(spec, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false), ORIGIN,
                ignored -> true, ignored -> fullDefense ? new CombatDefense(0, 1000, 0, 0, 0) : CombatDefense.NONE,
                ignored -> Map.of());
        mob.fieldConditionStats(ignored -> resistant ? Map.of("WEAKNESS_RESISTANCE", 100d) : Map.of());
        if (absorbed) victim.eventNode().addListener(net.minestom.server.event.entity.EntityDamageEvent.class, event -> {
            event.getDamage().setTag(dev.astralrecord.dev2.feature.combat.CombatLog.ABSORBED, 1d);
            event.setCancelled(true);
        });
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.retaliateAgainst(victim);
            long now = System.currentTimeMillis();
            float initial = victim.getHealth();
            for (int tick = 0; tick < 30; tick++) {
                if (tick == 11 && wall) {
                    instance.setBlock(ORIGIN.blockX() + 3, ORIGIN.blockY() + 1, ORIGIN.blockZ(), Block.STONE);
                    instance.setBlock(ORIGIN.blockX() + 3, ORIGIN.blockY() + 2, ORIGIN.blockZ(), Block.STONE);
                }
                mob.tick(now + 50L * tick);
                instance.scheduler().processTick();
                victim.scheduler().processTick();
                if (tick < 10) {
                    assertEquals(initial, victim.getHealth(), 0);
                    assertFalse(SkillConditions.has(victim, SkillConditions.Type.WEAKNESS));
                }
            }
            assertEquals(!wall && !fullDefense && !absorbed, victim.getHealth() < initial);
            assertEquals(!wall && !fullDefense && !resistant, SkillConditions.has(victim, SkillConditions.Type.WEAKNESS));
        } finally {
            SkillConditions.clear(victim);
            mob.remove();
        }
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
            if (path.equals("master-data/health")) return FieldMobFixture.health(1);
            if (path.equals("Mob")) return JsonParser.parseString("""
                    [{"id":"boar","name":"Boar","category":"ENEMY"},
                     {"id":"mayor","name":"Mayor","category":"NPC"}]
                    """);
            if (path.startsWith("master-data")) return response;
            if (path.startsWith("Loot/")) return new JsonArray();
            return JsonParser.parseString("""
                    {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar","level":1,
                     "baseStats":[{"status":"MAX_HEALTH","value":50}],"levels":[{"level":1},
                      {"level":2,"baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"EVASION","value":8},
                                              {"status":"RANGED_DEFENSE","value":20}]}]}
                    """);
        });
        assertEquals(List.of("master-data/health", "Mob", "master-data/runtime-filebase", "Mob/boar", "master-data/health"), received);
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
    public void explicitNullGoldIsNoRewardAndNotAnInvalidMasterWarning() throws Exception {
        var logger = java.util.logging.Logger.getLogger(MobMaster.class.getName());
        var warnings = new java.util.ArrayList<java.util.logging.LogRecord>();
        var handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord entry) {
                if (entry.getMessage().contains("ゴールド範囲")) warnings.add(entry);
            }
            @Override public void flush() {}
            @Override public void close() {}
        };
        logger.addHandler(handler);
        try {
            var mob = JsonParser.parseString("""
                    {"id":"warning-fixture","category":"ENEMY","entityType":"PIG",
                     "drops":{"exp":12,"money":null}}
                    """).getAsJsonObject();
            MasterData.Source source = path -> switch (path) {
                case "master-data/health" -> FieldMobFixture.health(1);
                case "Mob/warning-fixture" -> mob;
                default -> throw new AssertionError(path);
            };
            var omitted = MobMaster.lowestLevel("warning-fixture", source);
            assertEquals(12, omitted.experience());
            assertEquals(0, omitted.loot().goldMin());
            assertEquals(0, omitted.loot().goldMax());
            assertTrue(warnings.isEmpty());
            mob.getAsJsonObject("drops").add("money", JsonParser.parseString("{\"min\":2,\"max\":5}"));
            var configured = MobMaster.lowestLevel("warning-fixture", source);
            assertEquals(2, configured.loot().goldMin());
            assertEquals(5, configured.loot().goldMax());
            assertTrue(warnings.isEmpty());
            mob.getAsJsonObject("drops").add("money", JsonParser.parseString("{\"min\":-1,\"max\":5}"));
            var invalid = MobMaster.lowestLevel("warning-fixture", source);
            assertEquals(0, invalid.loot().goldMin());
            assertEquals(0, invalid.loot().goldMax());
            assertEquals(1, warnings.size());
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    public void spawnedFieldMobsKeepTheSelectedLevelsRewards() throws Exception {
        var instance = world();
        player(instance, ORIGIN);
        var master = JsonParser.parseString("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "drops":{"exp":-8,"money":{"min":2,"max":5},"lootTable":"loot_table:field"},
                 "equipment":{"mainHand":"BOW","helmet":"IRON_HELMET",
                    "trim":{"material":"EMERALD","pattern":"WILD"}},
                 "levels":[{"level":1},{"level":2,"category":"BOSS","equipment":{"mainHand":"CROSSBOW"},
                   "drops":{"exp":4294967297,"money":{"max":9},
                            "items":[{"itemId":"item:hide","rate":100}]}}]}
                """).getAsJsonObject();
        var filebase = JsonParser.parseString("""
                {"schemaVersion":1,"files":[{"path":"41.features.mob.spawner/v1.field.yml"}]}
                """).getAsJsonObject();
        filebase.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("content", """
                schemaVersion: 1
                id: field
                radiusMeters: 1
                spawnIntervalTicks: 20
                spawnGroundMaterials: [GRASS_BLOCK]
                spawnMobs: [{mobId: 'mob:boar', level: 2}]
                """);
        var tables = JsonParser.parseString("""
                [{"schemaVersion":1,"id":"field","type":"LOOT_TABLE","pools":["loot_pool:field"]}]
                """).getAsJsonArray();
        MasterData.Source source = path -> switch (path) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Mob" -> JsonParser.parseString("[{\"id\":\"boar\",\"category\":\"ENEMY\"}]");
            case "Mob/boar" -> master;
            case "master-data/runtime-filebase" -> filebase;
            case "Loot/pool" -> JsonParser.parseString("""
                    [{"schemaVersion":1,"id":"field","type":"LOOT_POOL",
                      "contents":[{"itemId":"item:gem","rate":100,"amount":"2"}]}]
                    """);
            case "Loot/table" -> tables;
            default -> throw new AssertionError(path);
        };
        var placements = JsonParser.parseString("""
                [{"placementId":"site","templateId":"field","worldId":"zone","x":8.5,"y":70,"z":8.5}]
                """).getAsJsonArray();
        var snapshot = new JsonObject();
        snapshot.addProperty("revision", 1);
        snapshot.add("placements", placements);
        try (var mobs = new CombatMobs(ignored -> instance, snapshot, source, ignored -> true, ignored -> CombatDefense.NONE,
                System::nanoTime)) {
            for (int tick = 0; tick < 10 && population(instance) == 0; tick++) mobs.update();
            var spawned = instance.getEntities().stream().filter(CombatMob.class::isInstance)
                    .map(CombatMob.class::cast).findFirst().orElseThrow();
            assertFalse(spawned.inChallenge());
            assertEquals(2, spawned.mobLevel());
            assertEquals("BOSS", spawned.mobCategory());
            assertEquals(Material.CROSSBOW, spawned.getItemInMainHand().material());
            var helmet = spawned.getEquipment(net.minestom.server.entity.EquipmentSlot.HELMET);
            assertEquals(Material.IRON_HELMET, helmet.material());
            assertEquals("minecraft:wild", ((net.minestom.server.registry.RegistryKey<?>)
                    helmet.get(net.minestom.server.component.DataComponents.TRIM).pattern()).key().asString());
            assertEquals(4_294_967_297L, spawned.experience());
            assertEquals(JsonParser.parseString("""
                    {"exp":4294967297,"money":{"min":2,"max":9},"lootTable":"loot_table:field",
                     "items":[{"itemId":"item:hide","rate":100}]}
                    """), spawned.drops());
            spawned.drops().remove("lootTable");
            assertTrue(spawned.drops().has("lootTable"));

            mobs.preparePlacementReload(snapshot).run();
            assertFalse(spawned.isRemoved());
            // 同じ報酬の ID 表記を変えても、配置の比較には解決後の値だけを使う。
            master.getAsJsonObject("drops").addProperty("lootTable", "field");
            mobs.preparePlacementReload(snapshot).run();
            assertFalse(spawned.isRemoved());
            master.getAsJsonObject("drops").addProperty("lootTable", "loot_table:field");
            var other = tables.get(0).deepCopy().getAsJsonObject();
            other.addProperty("id", "unrelated");
            tables.add(other);
            mobs.preparePlacementReload(snapshot).run();
            other.addProperty("rolls", 2);
            mobs.preparePlacementReload(snapshot).run();
            assertFalse(spawned.isRemoved());
            assertEquals(List.of(spawned.getUuid().toString()), mobs.instanceIds());

            var manual = mobs.spawn(MobMaster.lowestLevel("boar", source), instance, ORIGIN).join();
            assertEquals(1, manual.mobLevel());
            assertEquals("ENEMY", manual.mobCategory());
            assertEquals(0, manual.experience());
            master.getAsJsonObject("drops").remove("lootTable");
            assertEquals("loot_table:field", manual.drops().get("lootTable").getAsString());

            // 配信側が更新されても、生成済みのMobは定義とともに読み込んだ表で抽選する。
            tables.get(0).getAsJsonObject().addProperty("rolls", 2);
            var gem = new ChallengeLoot.Reward("gem", 2, 100d);
            assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 100d), gem),
                    spawned.rollFieldLoot(0, () -> 100, new Random(4)));
            assertEquals(List.of(gem), manual.rollFieldLoot(0, () -> 100, new Random(4)));
            master.getAsJsonObject("drops").addProperty("lootTable", "loot_table:field");
            mobs.preparePlacementReload(snapshot).run();
            assertTrue(spawned.isRemoved());
            assertEquals(List.of(manual.getUuid().toString()), mobs.instanceIds());
        }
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
        var definition = MobMaster.lowestLevel("boar", mobOnly("""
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
    public void manualSummonsOnlyRequireLootForTheSelectedLevel() throws Exception {
        for (String unavailable : List.of("Loot/pool", "Loot/table")) {
            var failure = new IOException(unavailable);
            MasterData.Source source = path -> {
                if (path.equals(unavailable)) throw failure;
                return switch (path) {
                    case "master-data/health" -> FieldMobFixture.health(1);
                    case "Loot/pool" -> new JsonArray();
                    case "Mob/boar" -> JsonParser.parseString("""
                            {"id":"boar","category":"ENEMY","entityType":"PIG","drops":{"lootTable":"table"}}
                            """);
                    default -> throw new AssertionError(path);
                };
            };
            assertSame(failure, assertThrows(IOException.class, () -> MobMaster.lowestLevel("boar", source)));
        }
        assertEquals(1, MobMaster.lowestLevel("boar", mobOnly("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","levels":[{"level":1},
                 {"level":2,"drops":{"lootTable":"field"}}]}
                """)).mob().level());
    }

    @Test
    public void spawnersAndSummonsDiscardMixedRevisionsAndStopAfterThreeReads() throws Exception {
        var instance = world();
        for (boolean manual : List.of(false, true)) {
            for (boolean keepsChanging : List.of(false, true)) {
                var healthReads = new AtomicInteger();
                var mobReads = new AtomicInteger();
                var poolReads = new AtomicInteger();
                MasterData.Source source = path -> switch (path) {
                    case "master-data/health" -> {
                        int read = healthReads.incrementAndGet();
                        yield FieldMobFixture.health(keepsChanging ? read : Math.min(2, read));
                    }
                    case "Mob/boar" -> JsonParser.parseString("""
                            {"id":"boar","category":"ENEMY","entityType":"PIG","drops":{"exp":%d,"lootTable":"field"}}
                            """.formatted(mobReads.incrementAndGet()));
                    case "Loot/pool" -> JsonParser.parseString("""
                            [{"schemaVersion":1,"id":"ore","type":"LOOT_POOL",
                              "contents":[{"itemId":"ore","amount":%d,"rate":100}]}]
                            """.formatted(poolReads.incrementAndGet()));
                    case "Loot/table" -> JsonParser.parseString("""
                            [{"schemaVersion":1,"id":"field","type":"LOOT_TABLE","pools":["ore"]}]
                            """);
                    default -> spawnerSource(path);
                };
                Callable<MobMaster.FieldDefinition> read = () -> manual
                        ? MobMaster.lowestLevel("boar", source)
                        : MobMaster.load(fieldPlacements().getAsJsonArray("placements"), ignored -> instance, source)
                                .locations().getFirst().spawner().candidates().getFirst().field();
                if (keepsChanging) {
                    assertThrows(IOException.class, read::call);
                } else {
                    var field = read.call();
                    assertEquals(2, field.experience());
                    assertEquals(2, field.loot().table().pools().getFirst().entries().getFirst().quantity().min());
                }
                int attempts = keepsChanging ? 3 : 2;
                assertEquals(attempts * 2, healthReads.get());
                assertEquals(attempts, mobReads.get());
                assertEquals(attempts, poolReads.get());
            }
        }
    }

    @Test public void manualMobsCountTowardTheNearbySpawnerCap() throws Exception {
        verifyManualMobCap(false);
    }

    @Test public void manualMobsCountTowardTheTypeCapAcrossWorlds() throws Exception {
        verifyManualMobCap(true);
    }

    private void verifyManualMobCap(boolean typeCap) throws Exception {
        var zone = world();
        var manualWorld = typeCap ? world() : zone;
        player(zone, ORIGIN);
        var placements = fieldPlacements();
        placements.getAsJsonArray("placements").remove(1);
        var filebase = spawnerSource("master-data/runtime-filebase").getAsJsonObject();
        var file = filebase.getAsJsonArray("files").get(0).getAsJsonObject();
        file.addProperty("content", file.get("content").getAsString()
                + (typeCap ? "spawnLimit: {maxAlivePerMob: 1}\n"
                           : "spawnLimit: {maxAlivePerSpawner: 1, maxNearbyMobs: 1}\n"));
        MasterData.Source source = path -> path.equals("master-data/runtime-filebase") ? filebase : spawnerSource(path);
        try (var mobs = new CombatMobs(id -> zone, placements, source, p -> true, p -> CombatDefense.NONE,
                System::nanoTime)) {
            var manual = mobs.spawn(boar(), manualWorld, ORIGIN).join();
            for (int i = 0; i < 16; i++) mobs.update();
            assertEquals("manual mob already uses the cap", typeCap ? 0 : 1, population(zone));
            manual.remove();
            for (int i = 0; i < 16; i++) mobs.update();
            assertEquals("natural spawning resumes when the mob is gone", 1, population(zone));
        }
    }

    @Test public void usesRpgWorldTypeForMobDayNightFiltersButKeepsExplicitSpawnWindows() throws Exception {
        verifyTimedSpawner(false, 18_000, new MobMaster.Window(0, 23_999), 1);
        verifyTimedSpawner(true, 18_000, new MobMaster.Window(0, 23_999), 0);
        verifyTimedSpawner(true, 1_000, new MobMaster.Window(0, 23_999), 1);
        verifyTimedSpawner(false, 18_000, new MobMaster.Window(0, 5_000), 0);
    }

    private void verifyTimedSpawner(boolean frontier, long time, MobMaster.Window window, long expected) throws Exception {
        var zone = world();
        zone.setTime(time);
        player(zone, ORIGIN);
        var definition = new MobMaster.Spawner(2, java.util.Set.of(Block.GRASS_BLOCK),
                List.of(new MobMaster.Candidate(boar(), 1, MobMaster.TimeOfDay.DAY)), List.of(window),
                20, 100, 1, 1, 0, 1);
        var placement = new MobMaster.Placement("timed-site", zone, ORIGIN, definition);
        try (var mobs = new CombatMobs(List.of(placement), p -> true, p -> CombatDefense.NONE, world -> frontier)) {
            for (int i = 0; i < 16; i++) mobs.update();
            assertEquals(expected, population(zone));
        }
    }

    private static JsonObject fieldPlacements() {
        return JsonParser.parseString("""
                {"revision":1,"placements":[
                  {"placementId":"a","templateId":"field","worldId":"zone","x":8.5,"y":70,"z":8.5},
                  {"placementId":"b","templateId":"direct","worldId":"zone","x":9.5,"y":70,"z":8.5}]}
                """).getAsJsonObject();
    }

    private static JsonElement spawnerSource(String path) {
        return switch (path) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Mob" -> JsonParser.parseString("""
                    [{"id":"boar","category":"ENEMY"},{"id":"pig","category":"ENEMY"}]
                    """);
            case "Mob/boar" -> JsonParser.parseString("""
                    {"id":"boar","category":"ENEMY","entityType":"PIG","drops":{"lootTable":"field"}}
                    """);
            case "Mob/pig" -> JsonParser.parseString("""
                    {"id":"pig","category":"ENEMY","entityType":"PIG","ai":{"targeting":{"deaggroRange":10}}}
                    """);
            case "Loot/pool" -> JsonParser.parseString("""
                    [{"schemaVersion":1,"id":"ore","type":"LOOT_POOL","contents":[{"itemId":"gem","rate":100}]}]
                    """);
            case "Loot/table" -> JsonParser.parseString("""
                    [{"schemaVersion":1,"id":"field","type":"LOOT_TABLE","pools":["ore"]}]
                    """);
            case "master-data/runtime-filebase" -> {
                var files = new JsonArray();
                for (String template : List.of("field", "direct")) {
                    var file = new JsonObject();
                    file.addProperty("path", "41.features.mob.spawner/v1." + template + ".yml");
                    file.addProperty("content", """
                            schemaVersion: 1
                            id: %s
                            radiusMeters: 2
                            spawnIntervalTicks: 20
                            spawnMobs: [{mobId: '%s'}]
                            """.formatted(template, template.equals("field") ? "boar" : "pig"));
                    files.add(file);
                }
                var result = new JsonObject();
                result.addProperty("schemaVersion", 1);
                result.add("files", files);
                yield result;
            }
            default -> throw new AssertionError(path);
        };
    }

    @Test
    public void tableOutageOnlyHoldsTheReferencingCandidateOfAMixedSpawner() throws Exception {
        var instance = world();
        var player = player(instance, ORIGIN);
        var placements = fieldPlacements();
        placements.getAsJsonArray("placements").remove(1);
        var filebase = spawnerSource("master-data/runtime-filebase").getAsJsonObject();
        var field = filebase.getAsJsonArray("files").get(0).getAsJsonObject();
        field.addProperty("content", field.get("content").getAsString()
                .replace("[{mobId: 'boar'}]", "[{mobId: 'boar'}, {mobId: 'pig'}]")
                + "spawnLimit: {maxAlivePerMob: 2, spawnPerPlayer: 4}\n");
        var outage = new AtomicBoolean();
        var boarMaster = spawnerSource("Mob/boar").getAsJsonObject();
        MasterData.Source source = path -> switch (path) {
            case "Loot/table" -> {
                if (outage.get()) throw new IOException("一時的な配信停止");
                yield spawnerSource(path);
            }
            case "master-data/runtime-filebase" -> filebase;
            case "Mob/boar" -> boarMaster;
            default -> spawnerSource(path);
        };
        var now = new AtomicLong();
        try (var mobs = new CombatMobs(id -> instance, placements, source, p -> true, p -> CombatDefense.NONE, now::get)) {
            for (int step = 0; step < 20; step++) mobs.update();
            var boars = fieldMobs(instance, "boar");
            var pigs = fieldMobs(instance, "pig");
            assertEquals(2, boars.size());
            assertEquals(2, pigs.size());
            boars.getLast().remove();
            pigs.getLast().remove();
            var boar = boars.getFirst();
            var pig = pigs.getFirst();
            var survivors = List.of(boar.getUuid().toString(), pig.getUuid().toString());
            pig.retaliateAgainst(player);
            assertTrue(pig.inCombat());
            assertFalse(boar.inCombat());

            outage.set(true);
            mobs.preparePlacementReload(placements).run();
            assertTrue(mobs.instanceIds().containsAll(survivors));
            mobs.update();
            assertEquals(1, fieldMobs(instance, "pig").size()); // 元の出現間隔の途中
            for (int step = 0; step < 20; step++) mobs.update();
            assertFalse(boar.isRemoved());
            assertFalse(pig.isRemoved());
            assertTrue(mobs.instanceIds().containsAll(survivors));
            assertEquals(List.of(boar), fieldMobs(instance, "boar"));
            assertEquals(2, fieldMobs(instance, "pig").size());
            assertEquals(List.of(new ChallengeLoot.Reward("gem", 1, 100d)),
                    boar.rollFieldLoot(0, () -> 100, new Random(1)));

            outage.set(false);
            now.set(TimeUnit.SECONDS.toNanos(30));
            awaitPopulation(mobs, instance, 4);
            assertFalse(boar.isRemoved());
            assertFalse(pig.isRemoved());
            assertTrue(mobs.instanceIds().containsAll(survivors));
            assertEquals(2, fieldMobs(instance, "boar").size());

            outage.set(true);
            boarMaster.getAsJsonObject("drops").addProperty("exp", 10);
            mobs.preparePlacementReload(placements).run();
            assertTrue(boar.isRemoved());
            assertTrue(pig.isRemoved());
            assertTrue(mobs.instanceIds().isEmpty());
        }
    }

    private static List<CombatMob> fieldMobs(Instance instance, String id) {
        return instance.getEntities().stream().filter(CombatMob.class::isInstance).map(CombatMob.class::cast)
                .filter(mob -> mob.mobId().equals(id)).toList();
    }

    private static void awaitPopulation(CombatMobs mobs, Instance instance, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (population(instance) < count && System.nanoTime() < deadline) {
            mobs.update();
            MinecraftServer.getSchedulerManager().processTick();
            Thread.sleep(1);
        }
        assertEquals(count, population(instance));
    }

    @Test
    public void retriesPendingLootAfterThirtySecondsAndKeepsTheOtherSite() throws Exception {
        var instance = world();
        player(instance, ORIGIN);
        for (String path : List.of("Loot/pool", "Loot/table")) {
            for (JsonElement malformed : new JsonElement[]{new JsonObject(), JsonNull.INSTANCE, null}) {
                checkLootRetry(instance, path, malformed);
            }
        }
    }

    private static void checkLootRetry(Instance instance, String invalidPath, JsonElement malformed) throws Exception {
        var reads = new AtomicInteger();
        assertThrows(IOException.class, () -> MobMaster.lowestLevel("boar",
                path -> path.equals(invalidPath) ? malformed : spawnerSource(path)));
        MasterData.Source source = path -> {
            if (path.equals(invalidPath) && reads.incrementAndGet() == 1) return malformed;
            return spawnerSource(path);
        };
        var now = new AtomicLong();
        try (var mobs = new CombatMobs(id -> instance, fieldPlacements(), source, p -> true, p -> CombatDefense.NONE, now::get)) {
            now.set(TimeUnit.SECONDS.toNanos(30) - 1);
            for (int step = 0; step < 10; step++) mobs.update();
            assertEquals(1, reads.get());
            assertEquals(1, population(instance));
            var pig = fieldMobs(instance, "pig").getFirst();
            now.incrementAndGet();
            awaitPopulation(mobs, instance, 2);
            assertEquals(2, reads.get());
            assertFalse(pig.isRemoved());
            assertEquals(List.of(new ChallengeLoot.Reward("gem", 1, 100d)),
                    fieldMobs(instance, "boar").getFirst().rollFieldLoot(0, () -> 100, new Random(1)));
        }
    }

    @Test
    public void stalePreparedPlacementDoesNotUndoLootRecoveryForTheSameRevision() throws Exception {
        var instance = world();
        player(instance, ORIGIN);
        var now = new AtomicLong();
        var outage = new AtomicBoolean(true);
        var placements = fieldPlacements();
        MasterData.Source source = path -> {
            if (path.equals("Loot/table") && outage.get()) throw new IOException("一時的な配信停止");
            return spawnerSource(path);
        };
        try (var mobs = new CombatMobs(id -> instance, placements, source, p -> true, p -> CombatDefense.NONE, now::get)) {
            var preparedDuringOutage = mobs.preparePlacementReload(placements);
            outage.set(false);
            now.set(TimeUnit.SECONDS.toNanos(30));
            awaitPopulation(mobs, instance, 2);
            preparedDuringOutage.run();
            fieldMobs(instance, "boar").getFirst().remove();
            awaitPopulation(mobs, instance, 2);

            // A fresh request after recovery must still apply, even on the same placement revision.
            outage.set(true);
            mobs.preparePlacementReload(placements).run();
            fieldMobs(instance, "boar").getFirst().remove();
            for (int step = 0; step < 20; step++) mobs.update();
            assertEquals(1, population(instance));
        }
    }

    @Test
    public void aNewPlacementPublicationSupersedesAnInFlightLootRetry() throws Exception {
        var instance = world();
        var reads = new AtomicInteger();
        var retryStarted = new CountDownLatch(1);
        var resume = new CompletableFuture<Void>();
        MasterData.Source source = path -> {
            if (path.equals("Loot/pool")) {
                if (reads.incrementAndGet() == 1) throw new IOException("一時的な配信停止");
                retryStarted.countDown();
                resume.join();
                return new JsonArray();
            }
            if (path.equals("Loot/table")) return new JsonArray();
            return spawnerSource(path);
        };
        var newer = fieldPlacements();
        newer.addProperty("revision", 2);
        newer.getAsJsonArray("placements").remove(0);
        var now = new AtomicLong();
        try (var mobs = new CombatMobs(id -> instance, fieldPlacements(), source, p -> true, p -> CombatDefense.NONE, now::get)) {
            try {
                now.set(TimeUnit.SECONDS.toNanos(30));
                mobs.update();
                assertTrue(retryStarted.await(5, TimeUnit.SECONDS));
                mobs.preparePlacementReload(newer).run();
                assertEquals(1, mobs.placementCount());
            } finally {
                resume.complete(null);
            }
            var next = mobs.refreshPlacements(() -> {
                // 直列化された次の読込の開始時点には、古い再試行の公開判定が終わっている。
                assertEquals(1, mobs.placementCount());
                return newer;
            });
            waitForDisplay(next.thenAccept(ignored -> {}));
            assertEquals(2, reads.get());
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
    public void missingTableKeepsTheMobsDirectDrops() throws Exception {
        var field = MobMaster.lowestLevel("boar", path -> switch (path) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Loot/pool", "Loot/table" -> new JsonArray();
            case "Mob/boar" -> JsonParser.parseString("""
                    {"id":"boar","category":"ENEMY","entityType":"PIG","drops":{
                      "lootTable":{"ref":"loot_table:missing"},"items":[{"itemId":"item:hide","rate":100}]}}
                    """);
            default -> throw new AssertionError(path);
        });
        var mob = new CombatMob(field, ORIGIN, ignored -> true, ignored -> CombatDefense.NONE);
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 100d)),
                mob.rollFieldLoot(0, () -> 100, new Random(4)));
    }

    @Test
    public void remembersAttackersInOrderAndOnlyOneCallerCanClaimDefeat() throws IOException {
        var mob = new CombatMob(boar(), ORIGIN, ignored -> true, ignored -> CombatDefense.NONE);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        mob.recordAttacker(first, 2);
        mob.recordAttacker(second, 3);
        mob.recordAttacker(first, 5);
        assertEquals(List.of(first, second), mob.attackers());
        assertEquals(1, IntStream.range(0, 32).parallel().filter(ignored -> mob.claimDefeat()).count());
        assertFalse(mob.claimDefeat());
    }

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

    private static MobMaster.FieldDefinition trackingBoar(double range) throws Exception {
        return MobMaster.lowestLevel("boar", mobOnly("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "ai":{"targeting":{"aggroRange":10,"deaggroRange":14,"leashRange":16},
                       "combat":{"normalAttack":{"range":%s,"intervalTicks":0}}}}
                """.formatted(Double.toString(range))));
    }

    private static double horizontalDistance(Pos a, Pos b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    private static MobMaster.FieldDefinition idleBoar(String mode) throws Exception {
        return MobMaster.lowestLevel("boar", mobOnly("""
                {"id":"boar","category":"ENEMY","entityType":"PIG","name":"Boar",
                 "baseStats":[{"status":"MAX_HEALTH","value":50},{"status":"MOVEMENT_SPEED","value":100}],
                 "ai":{"idle":{"behavior":"%s","wanderRadius":3,"speed":1.0}}}
                """.formatted(mode)));
    }

    @Test
    public void deletesOnlyTheSelectedManualSpawnAndCleansUpTheRestOnClose() throws IOException {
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
    public void challengeMobSendsBothHandItemsAndArmorToANewViewer() {
        var instance = world();
        var wire = new ArrayList<SendablePacket>();
        var participant = player(instance, ORIGIN.add(0, 0, 2), wire);
        // Same equipment configuration as the Charon world-boss master.
        var source = JsonParser.parseString("""
                {"id":"charon_ferryman","category":"BOSS","entityType":"BOGGED","level":20,
                 "baseStats":[{"status":"MAX_HEALTH","value":192000}],
                 "equipment":{"mainHand":"NETHERITE_SHOVEL","offHand":"SOUL_LANTERN",
                  "helmet":"NETHERITE_HELMET","chestplate":"NETHERITE_CHESTPLATE",
                  "leggings":"NETHERITE_LEGGINGS","boots":"NETHERITE_BOOTS",
                  "trim":{"material":"AMETHYST","pattern":"SILENCE"}}}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(source, 20, ORIGIN, player -> player == participant,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        try {
            mob.setInstance(instance, ORIGIN).join();
            var equipment = wire.stream().map(packet -> SendablePacket.extractServerPacket(ConnectionState.PLAY, packet))
                    .filter(net.minestom.server.network.packet.server.play.EntityEquipmentPacket.class::isInstance)
                    .map(net.minestom.server.network.packet.server.play.EntityEquipmentPacket.class::cast)
                    .filter(packet -> packet.entityId() == mob.getEntityId()).findFirst().orElseThrow().equipments();
            assertEquals(Material.NETHERITE_SHOVEL,
                    equipment.get(net.minestom.server.entity.EquipmentSlot.MAIN_HAND).material());
            assertEquals(Material.SOUL_LANTERN,
                    equipment.get(net.minestom.server.entity.EquipmentSlot.OFF_HAND).material());
            var helmet = equipment.get(net.minestom.server.entity.EquipmentSlot.HELMET);
            assertEquals(Material.NETHERITE_HELMET, helmet.material());
            assertEquals("minecraft:silence", ((net.minestom.server.registry.RegistryKey<?>)
                    helmet.get(net.minestom.server.component.DataComponents.TRIM).pattern()).key().asString());
            assertEquals(Material.NETHERITE_CHESTPLATE, equipment.get(net.minestom.server.entity.EquipmentSlot.CHESTPLATE).material());
            assertEquals(Material.NETHERITE_LEGGINGS, equipment.get(net.minestom.server.entity.EquipmentSlot.LEGGINGS).material());
            assertEquals(Material.NETHERITE_BOOTS, equipment.get(net.minestom.server.entity.EquipmentSlot.BOOTS).material());
            assertEquals(192_000, mob.maximumHealth(), .01);
        } finally {
            mob.remove();
        }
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

    private static MasterData.Source mobOnly(String mob) {
        return path -> switch (path) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Mob/boar" -> JsonParser.parseString(mob);
            default -> throw new AssertionError(path);
        };
    }

    private static MobMaster.FieldDefinition boar() throws IOException {
        var definition = new MobMaster.Definition("boar", 2, EntityType.PIG, Component.text("Boar"), 100d, CombatDefense.NONE,
                new MobMaster.Behavior(8, 10, 12, true, 100d),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 10d, 100d, 100d, 3d, 2d, 20));
        return new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
    }

    @Test
    public void fieldArcherWaitsForTheCastAndItsArrowCanBeBlockedAfterRelease() throws IOException {
        assertArcherShot(false);
        assertArcherShot(true);
    }

    private void assertArcherShot(boolean blocked) throws IOException {
        var instance = world();
        var victim = player(instance, ORIGIN.add(7, 0, 0));
        var base = boar().mob();
        var spec = new MobMaster.Definition("archer", 2, EntityType.SKELETON, Component.text("Archer"),
                100d, CombatDefense.NONE, base.behavior(),
                new MobMaster.Offense(NormalAttack.Kind.RANGED, 6, 100, 0, 1.5, 10, 0),
                Map.of(), "Archer", new MobBowSkill(14, 48, 16, 1, 1.25, .2));
        var mob = new CombatMob(new MobMaster.FieldDefinition(spec, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false), ORIGIN,
                ignored -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.retaliateAgainst(victim);
            long now = System.currentTimeMillis();
            float initial = victim.getHealth();
            for (int tick = 0; tick < 33; tick++) {
                if (tick == 17 && blocked) {
                    instance.setBlock(ORIGIN.blockX() + 3, ORIGIN.blockY() + 1, ORIGIN.blockZ(), Block.STONE);
                    instance.setBlock(ORIGIN.blockX() + 3, ORIGIN.blockY() + 2, ORIGIN.blockZ(), Block.STONE);
                }
                mob.tick(now + 50L * tick);
                instance.scheduler().processTick();
                victim.scheduler().processTick();
                if (tick < 16) assertEquals(initial, victim.getHealth(), 0);
                if (tick == 8 || tick == 18) {
                    var passenger = mob.getPassengers().stream().findFirst().orElseThrow();
                    var meta = (net.minestom.server.entity.metadata.display.TextDisplayMeta) passenger.getEntityMeta();
                    var shown = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                            .serialize(meta.getText()).contains("狙いを定める");
                    assertEquals(tick == 8, shown);
                }
            }
            if (blocked) assertEquals(initial, victim.getHealth(), 0);
            else assertTrue(victim.getHealth() < initial);
        } finally {
            mob.remove();
        }
    }

    @Test
    public void fieldMobOverheadUsesOccludedPassengerAndDisappearsOnRemoval() throws IOException {
        var instance = world();
        var mob = new CombatMob(boar(), ORIGIN, ignored -> true, ignored -> CombatDefense.NONE);
        mob.setInstance(instance, ORIGIN).join();
        try {
            mob.update(0L);
            var label = mob.getPassengers().stream().findFirst().orElseThrow();
            assertEquals(EntityType.TEXT_DISPLAY, label.getEntityType());
            var meta = (net.minestom.server.entity.metadata.display.TextDisplayMeta) label.getEntityMeta();
            assertFalse(meta.isSeeThrough());
            assertTrue(meta.isShadow());
            var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
            assertEquals("Lv.2 Boar\nHP [||||||||||||] 100/100", plain.serialize(meta.getText()));
            mob.setHealth(50.25f);
            mob.update(50L);
            assertEquals(1, mob.getPassengers().size());
            assertEquals("Lv.2 Boar\nHP [||||||||||||] 50/100", plain.serialize(meta.getText()));
            mob.remove();
            assertTrue(label.isRemoved());
            assertFalse(instance.getEntities().contains(label));
        } finally {
            if (!mob.isRemoved()) mob.remove();
        }
    }

    @Test
    public void normalMobKnockbackUsesPaperPowerResistanceAndSameWorldCooldown() throws IOException {
        var instance = world();
        var other = world();
        var attacker = player(instance, ORIGIN.add(1, 0, 0));
        var distant = player(other, ORIGIN.add(1, 0, 0));
        var base = boar();
        var spec = base.mob();
        var resisted = new MobMaster.Definition(spec.id(), spec.level(), spec.type(), spec.name(), spec.health(),
                spec.defense(), spec.behavior(), spec.offense(), Map.of("KNOCKBACK_RESISTANCE", 25d), spec.historyName());
        var mob = new CombatMob(new MobMaster.FieldDefinition(resisted, "ENEMY", 0, new JsonObject(),
                base.loot(), null, false), ORIGIN, p -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.setNoGravity(true);
            mob.setVelocity(new Vec(1, 0, 0));

            assertFalse(MobHitKnockback.normal(distant, mob, NormalAttack.Kind.MELEE));
            assertTrue(MobHitKnockback.normal(attacker, mob, NormalAttack.Kind.MELEE));
            double melee = .4 * .55 * .75 * 20;
            assertEquals(1 - melee, mob.getVelocity().x(), 1e-9);
            assertEquals(melee, mob.getVelocity().y(), 1e-9);
            assertFalse("A targeted impulse must not stack on the same hit window",
                    MobHitKnockback.apply(instance, mob, new Vec(0, 1, 0), 0));

            for (int tick = 1; tick <= 3; tick++) mob.tick(50L * tick);
            assertTrue("The server physics advances the hit displacement", mob.getPosition().x() < ORIGIN.x());
            assertFalse(MobHitKnockback.normal(attacker, mob, NormalAttack.Kind.RANGED));
            mob.tick(200L);

            assertFalse(MobHitKnockback.apply(instance, mob, new Vec(0, 1, 0), 100));
            double existingY = mob.getVelocity().y();
            assertTrue(MobHitKnockback.normal(attacker, mob, NormalAttack.Kind.MAGIC));
            assertEquals(.4 * .4 * .75 * 20, mob.getVelocity().y() - existingY, 1e-9);

            mob.kill();
            assertFalse(MobHitKnockback.normal(attacker, mob, NormalAttack.Kind.MELEE));
            assertFalse(MobHitKnockback.apply(instance, mob, new Vec(0, 1, 0), 0));
        } finally {
            mob.remove();
        }
    }

    @Test
    public void shieldOnlyHitSendsHurtButHpHitLetsNativeDamageSendItOnce() throws IOException {
        var world = world();
        var wire = new ArrayList<SendablePacket>();
        var attacker = player(world, ORIGIN.add(1, 0, 0), wire);
        var base = boar();
        var spec = base.mob();
        var shielded = new MobMaster.Definition(spec.id(), spec.level(), spec.type(), spec.name(), spec.health(),
                spec.defense(), spec.behavior(), spec.offense(), Map.of("MAX_SHIELD", 10d), spec.historyName());
        var mob = new CombatMob(new MobMaster.FieldDefinition(shielded, "ENEMY", 0, new JsonObject(),
                base.loot(), null, false), ORIGIN, p -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(world, ORIGIN).join();
            mob.addViewer(attacker);
            wire.clear();
            assertEquals(0d, mob.absorbShield(5, 1).health(), 0d);
            assertEquals(100f, mob.currentHealth(), 0f);
            assertEquals(1L, damagePackets(wire, mob));
            wire.clear();
            var partial = mob.absorbShield(6, 1);
            assertEquals(1d, partial.health(), 0d);
            assertEquals(0L, damagePackets(wire, mob));
            assertTrue(mob.damage(Damage.fromPlayer(attacker, (float) partial.health())));
            assertEquals(1L, damagePackets(wire, mob));
            assertEquals(99f, mob.currentHealth(), 0f);
            assertEquals(1, mob.getRemovalAnimationDelay());
            mob.kill();
            assertTrue(mob.isDead());
            assertFalse("命中・討伐コールバックは同tickで実体を参照できる", mob.isRemoved());
        } finally {
            mob.remove();
        }
    }

    @Test public void ordinaryNonlethalHitSendsPaperParticlesOnceWithoutDuplicatingNativeDamage() throws Exception {
        var world = world();
        var wire = new ArrayList<SendablePacket>();
        var attacker = player(world, ORIGIN.add(1, 0, 0), wire);
        var elsewhere = new ArrayList<SendablePacket>();
        player(world(), ORIGIN, elsewhere);
        var mob = new CombatMob(boar(), ORIGIN, p -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(world, ORIGIN).join();
            mob.addViewer(attacker);
            wire.clear();
            elsewhere.clear();
            assertTrue(mob.damage(Damage.fromPlayer(attacker, 5f)));
            assertFalse(mob.isDead());
            assertEquals(1L, damagePackets(wire, mob));
            var cue = wire.stream().filter(ParticlePacket.class::isInstance).map(ParticlePacket.class::cast).toList();
            assertEquals(1, cue.size());
            assertEquals(Particle.DAMAGE_INDICATOR, cue.getFirst().particle());
            assertEquals(6, cue.getFirst().particleCount());
            assertEquals(ORIGIN.y() + Math.max(.6, mob.getBoundingBox().height() * .5), cue.getFirst().y(), .00001);
            assertTrue(elsewhere.stream().noneMatch(ParticlePacket.class::isInstance));
        } finally {
            mob.remove();
        }
    }

    @Test
    public void lethalFieldHitPreservesDeathEventAndPlaysPaperCueWithoutNativeDeathPose() throws Exception {
        var world = world();
        var wire = new ArrayList<SendablePacket>();
        var attacker = player(world, ORIGIN.add(1, 0, 0), wire);
        var distantWire = new ArrayList<SendablePacket>();
        player(world, ORIGIN.add(25, 0, 0), distantWire);
        var otherInstanceWire = new ArrayList<SendablePacket>();
        player(world(), ORIGIN, otherInstanceWire);
        var mob = new CombatMob(boar(), ORIGIN, p -> true, ignored -> CombatDefense.NONE);
        var observedDeaths = new AtomicInteger();
        var deathSnapshotIntact = new AtomicBoolean();
        var listener = EventListener.of(EntityDeathEvent.class, event -> {
            if (event.getEntity() != mob) return;
            observedDeaths.incrementAndGet();
            deathSnapshotIntact.set(mob.getInstance() == world && mob.getLastDamageSource().getAttacker() == attacker
                    && mob.isDead() && mob.getHealth() == 0f && !mob.isRemoved());
        });
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(listener);
        try {
            mob.setInstance(world, ORIGIN).join();
            mob.addViewer(attacker);
            wire.clear();
            distantWire.clear();
            otherInstanceWire.clear();

            assertTrue(mob.damage(Damage.fromPlayer(attacker, 101f)));
            mob.kill(); // A repeat must not replay the effect or re-dispatch the death event.
            assertEquals(1, observedDeaths.get());
            assertTrue("Native death listener can still read the attacker and encounter instance", deathSnapshotIntact.get());
            assertTrue(mob.isDead());
            assertFalse(mob.isRemoved());
            assertEquals(1L, damagePackets(wire, mob));

            var packets = wire.stream().map(value -> SendablePacket.extractServerPacket(ConnectionState.PLAY, value))
                    .toList();
            assertFalse(packets.stream().anyMatch(packet -> packet instanceof EntityStatusPacket status
                    && status.entityId() == mob.getEntityId() && status.status() == 3));
            assertFalse(packets.stream().anyMatch(packet -> packet instanceof EntityMetaDataPacket meta
                    && meta.entityId() == mob.getEntityId()));
            var particles = packets.stream().filter(ParticlePacket.class::isInstance)
                    .map(ParticlePacket.class::cast).toList();
            assertEquals(List.of(Particle.POOF, Particle.CRIT), particles.stream().map(ParticlePacket::particle).toList());
            assertEquals(List.of(28, 18), particles.stream().map(ParticlePacket::particleCount).toList());
            assertEquals(ORIGIN.y() + .8, particles.getFirst().y(), 0d);
            assertEquals(ORIGIN.y() + .9, particles.getLast().y(), 0d);
            var sounds = packets.stream().filter(SoundEffectPacket.class::isInstance)
                    .map(SoundEffectPacket.class::cast)
                    .filter(sound -> sound.soundEvent().equals(SoundEvent.ENTITY_ARROW_HIT_PLAYER)).toList();
            assertEquals(1, sounds.size());
            assertEquals(.8f, sounds.getFirst().volume(), 0f);
            assertEquals(1.65f, sounds.getFirst().pitch(), 0f);

            assertEquals(2, distantWire.stream().filter(ParticlePacket.class::isInstance).count());
            assertFalse(distantWire.stream().anyMatch(SoundEffectPacket.class::isInstance));
            assertFalse(otherInstanceWire.stream().anyMatch(ParticlePacket.class::isInstance));
            assertFalse(otherInstanceWire.stream().anyMatch(SoundEffectPacket.class::isInstance));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (!mob.isRemoved() && System.nanoTime() < deadline) {
                Thread.sleep(5);
                mob.tick(System.currentTimeMillis());
            }
            assertTrue("Defeated mob is removed rather than keeping a rendered corpse", mob.isRemoved());
            assertTrue(wire.stream().map(value -> SendablePacket.extractServerPacket(ConnectionState.PLAY, value))
                    .anyMatch(packet -> packet instanceof DestroyEntitiesPacket destroy
                            && destroy.entityIds().contains(mob.getEntityId())));
        } finally {
            events.removeListener(listener);
            mob.remove();
        }
    }

    @Test
    public void challengeMobDeathKeepsExistingNativePresentation() {
        var instance = world();
        var wire = new ArrayList<SendablePacket>();
        var participant = player(instance, ORIGIN.add(0, 0, 1), wire);
        var definition = JsonParser.parseString("""
                {"id":"challenge_boss","category":"BOSS","entityType":"ZOMBIE","name":"Boss","level":50,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(definition, 50, ORIGIN, player -> player == participant,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        try {
            mob.setInstance(instance, ORIGIN).join();
            mob.addViewer(participant);
            wire.clear();
            assertTrue(mob.damage(Damage.fromPlayer(participant, 101f)));
            var packets = wire.stream().map(value -> SendablePacket.extractServerPacket(ConnectionState.PLAY, value))
                    .toList();
            assertTrue(packets.stream().anyMatch(packet -> packet instanceof EntityStatusPacket status
                    && status.entityId() == mob.getEntityId() && status.status() == 3));
            assertFalse(packets.stream().anyMatch(ParticlePacket.class::isInstance));
        } finally {
            mob.remove();
        }
    }

    private static long damagePackets(List<SendablePacket> wire, CombatMob mob) {
        return wire.stream().map(value -> SendablePacket.extractServerPacket(ConnectionState.PLAY, value))
                .filter(packet -> packet instanceof DamageEventPacket hit && hit.targetEntityId() == mob.getEntityId()).count();
    }

    @Test
    public void accumulatesThreatInOrderAndDecaysItEveryHundredTicks() throws IOException {
        var mob = new CombatMob(boar(), ORIGIN, player -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(world(), ORIGIN).join();
            mob.setNoGravity(true);
            UUID first = UUID.randomUUID(), second = UUID.randomUUID(), third = UUID.randomUUID();
            mob.recordAttacker(first, .51);
            mob.recordAttacker(second, 1);
            mob.recordAttacker(first, .51);
            mob.recordAttacker(third, 0);
            mob.recordAttacker(third, -1);
            assertEquals(List.of(first, second), mob.attackers());

            for (int tick = 1; tick <= 99; tick++) mob.tick(tick * 50L);
            assertEquals(List.of(first, second), mob.attackers());
            mob.tick(100 * 50L);
            assertEquals(List.of(first), mob.attackers());
            for (int tick = 101; tick <= 199; tick++) mob.tick(tick * 50L);
            assertEquals(List.of(first), mob.attackers());
            mob.tick(200 * 50L);
            assertTrue(mob.attackers().isEmpty());
        } finally {
            mob.remove();
        }
    }

    @Test
    public void keepsThreatUntilTheMobFinishesReturningHome() throws IOException {
        var instance = world();
        var mob = new CombatMob(boar(), ORIGIN, player -> true, ignored -> CombatDefense.NONE);
        var victim = player(instance, ORIGIN.add(0, 0, 3));
        UUID helper = UUID.randomUUID();
        try {
            mob.setInstance(instance, ORIGIN.add(0, 0, 2)).join();
            mob.setTarget(victim);
            mob.recordAttacker(victim.getUuid(), 20);
            mob.recordAttacker(helper, 30);
            victim.teleport(ORIGIN.add(0, 0, -4)).join();
            // 対象を発見できない状態で帰還を開始する。
            victim.setGameMode(GameMode.SPECTATOR);
            mob.tick(50);
            assertEquals(List.of(victim.getUuid(), helper), mob.attackers());
            mob.teleport(ORIGIN).join();
            mob.tick(100);
            assertTrue(mob.attackers().isEmpty());
        } finally {
            mob.remove();
        }
    }

    @Test
    public void deathClearsThePlayerFromMobsAcrossInstances() throws IOException {
        CombatMob.registerThreatCleanup(MinecraftServer.getGlobalEventHandler());
        var instance = world();
        var elsewhere = world();
        var victim = player(instance, ORIGIN);
        UUID helper = UUID.randomUUID();
        var local = new CombatMob(boar(), ORIGIN, player -> true, ignored -> CombatDefense.NONE);
        var alsoLocal = new CombatMob(boar(), ORIGIN, player -> true, ignored -> CombatDefense.NONE);
        var remote = new CombatMob(boar(), ORIGIN, player -> true, ignored -> CombatDefense.NONE);
        try {
            local.setInstance(instance, ORIGIN).join();
            alsoLocal.setInstance(instance, ORIGIN).join();
            remote.setInstance(elsewhere, ORIGIN).join();
            for (var mob : List.of(local, alsoLocal, remote)) mob.recordAttacker(victim.getUuid(), 20);
            local.recordAttacker(helper, 30);
            victim.kill();
            assertEquals(List.of(helper), local.attackers());
            assertTrue(alsoLocal.attackers().isEmpty());
            assertTrue(remote.attackers().isEmpty());
        } finally {
            local.remove();
            alsoLocal.remove();
            remote.remove();
        }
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
