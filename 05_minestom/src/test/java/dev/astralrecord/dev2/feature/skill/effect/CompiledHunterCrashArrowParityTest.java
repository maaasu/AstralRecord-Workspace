package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.CrashArrowProgram;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.feature.scripting.GraalBundleLoader;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledHunterCrashArrowParityTest {
    private static final String JSON = """
            {"version":1,"operation":"straightRangedShieldBreak",
             "parameters":{"range":{"key":"range","fallback":14},"speed":{"key":"projectileSpeed","fallback":1.35},
               "padding":{"key":"projectileHitRadius","fallback":0.45},"damage":{"key":"damageRatio","fallback":0.45},
               "shield":{"key":"shieldBreakMultiplier","fallback":3},"superCritical":{"key":"superStarCriticalChance","fallback":50}},
             "launch":{"volume":1.15,"pitch":0.75}}
            """;

    @Test public void strictDeclarationAndResolvedMasterValues() throws Exception {
        for (String bad : List.of(JSON.replace("straightRangedShieldBreak", "arbitrary"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("projectileSpeed", "other"),
                JSON.replace("\"fallback\":50", "\"fallback\":1e400"),
                JSON.replace("\"fallback\":50", "\"fallback\":101"), JSON + "{}")) {
            assertThrows(IOException.class, () -> CrashArrowProgram.parse(bad));
        }
        var program = CrashArrowProgram.parse(JSON);
        var p = JsonParser.parseString("""
                {"range":"never", "projectileSpeed":1.75, "projectileHitRadius":null, "damageRatio":0,
                 "shieldBreakMultiplier":5, "superStarCriticalChance":0}
                """).getAsJsonObject();
        assertEquals(new CrashArrowProgram.Values(14, 1.75, .45, .45, 5, 0), program.resolve(p));
    }

    @Test(timeout = 30_000) public void matchesSingleTargetProjectileShieldCriticalWallAndCancellation() throws Exception {
        // Optional path supplies the actual builder artifact while this skill is not yet in the approved catalog.
        String path = System.getProperty("astralrecord.crashArrowGuest");
        var program = path != null ? compile(Files.readString(Path.of(path))) : compile(ScriptBundle.readBundled().entries()
                .stream().filter(entry -> entry.id().equals(CrashArrowProgram.ID)).findFirst().orElseThrow().source());
        for (String scenario : List.of("hit", "critical", "wall", "short", "cancelled", "lateCancellation", "inheritanceHit")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            assertEquals(100f, result.second(), .01f);
            if (scenario.equals("inheritanceHit")) {
                assertTrue(result.hit());
                assertEquals(95f, result.first(), .01f);
                assertEquals(0, result.packets().size());
                continue;
            }
            if (scenario.equals("cancelled")) {
                assertTrue(result.packets().isEmpty());
                continue;
            }
            assertEquals(new Sound("minecraft:entity.arrow.shoot", 1.15f, .75f), result.packets().getFirst());
            boolean contact = scenario.equals("hit") || scenario.equals("critical");
            assertEquals(contact, result.hit());
            if (contact) {
                assertEquals(1L, result.packets().stream()
                        .filter(o -> o instanceof ParticlePacket p && p.particle().equals(Particle.CRIT)).count());
                assertEquals(scenario.equals("critical"), result.critical());
                assertEquals(scenario.equals("critical") ? 79f : 85f, result.first(), .01f);
            } else assertEquals(100f, result.first(), .01f);
        }
    }

    @Test(timeout = 20_000) public void acceptedShotPinsOnePlanAcrossNormalBowImpactAndRegrant() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var source = player(origin, packets);
        var mob = mob(source, origin.add(0, 0, 3.5));
        var other = mob(source, origin.add(0, 0, 5.2));
        var resolvedMastery = InheritanceBowTestFixture.bound();
        var bound = new AtomicBoolean(true);
        var payments = new AtomicInteger();
        var enough = new AtomicBoolean(false);
        var effects = new SkillEffects(ignored -> Map.of(), target -> target == mob, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<Resource, Double> costs) {
                InheritanceBowTestFixture.assertPayment(source, player, costs);
                payments.incrementAndGet();
                return enough.get();
            }
            @Override public Resolved passive(Player player, String id) {
                return bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? resolvedMastery : null;
            }
        });
        assertFalse("the retired Java runtime is not an available fallback", effects.supports(CrashArrowProgram.ID));
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var master = StorageTransportFixture.masterData().refresh();
        var oldPlan = CrashArrowProgram.parse(JSON);
        assertEquals(.45d, oldPlan.resolve(new JsonObject()).damage(), .0001);
        var newPlan = CrashArrowProgram.parse(JSON.replace("\"key\":\"damageRatio\",\"fallback\":0.45", "\"key\":\"damageRatio\",\"fallback\":0.60"));
        assertEquals(.60d, newPlan.resolve(new JsonObject()).damage(), .0001);
        var newMaster = StorageTransportFixture.masterData().refresh();
        var oldProgram = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "generation-a", CrashArrowProgram.ID, "a".repeat(64), invocation -> {
                    var first = invocation.executeCrashArrow(oldPlan);
                    assertFalse("same invocation cannot launch a second arrow", invocation.executeCrashArrow(oldPlan).accepted());
                    return first;
                });
        var newProgram = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                newMaster, "generation-b", CrashArrowProgram.ID, "b".repeat(64),
                invocation -> invocation.executeCrashArrow(newPlan));
        var skipped = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "generation-other", CrashArrowProgram.ID, "c".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
        var oldOwner = new AtomicBoolean(true);
        var newOwner = new AtomicBoolean(true);
        var firstParams = new JsonObject();
        firstParams.addProperty("damageRatio", .20);
        firstParams.addProperty("shieldBreakMultiplier", 4);
        firstParams.addProperty("superStarCriticalChance", 0);
        firstParams.addProperty("inheritanceDurationTicks", 1200);
        var nextParams = firstParams.deepCopy();
        nextParams.remove("damageRatio");
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            mob.setInstance(world, origin.add(0, 0, 3.5)).get(5, TimeUnit.SECONDS);
            other.setInstance(world, origin.add(0, 0, 5.2)).get(5, TimeUnit.SECONDS);
            packets.clear();
            assertFalse(effects.executeActive(source, skipped, firstParams, stats, Set.of(), ignored -> {},
                    ignored -> {}, oldOwner::get, "BOW", () -> true, true, id -> resolvedMastery).accepted());
            assertNull(RangedState.current(source));

            assertTrue(effects.executeActive(source, oldProgram, firstParams, stats, Set.of(), ignored -> {},
                    ignored -> {}, oldOwner::get, "BOW", () -> true, true, false,
                    id -> effectsMastery(bound, resolvedMastery, id), null,
                    InheritanceBowTestFixture.payment()).accepted());
            assertEquals(1, packets.stream().filter(Sound.class::isInstance).count());
            var oldGrant = RangedState.current(source).inheritance.get(CrashArrowProgram.ID);
            long firstExpiry = oldGrant.expires;
            assertEquals(.20d, oldGrant.crashArrowPlan.damage(), .0001);

            java.util.function.Supplier<RangedNormalBow> bow = () -> effects.prepareCompiledNormalBow(source,
                    origin.add(0, 1.62, 0), stats, "BOW", () -> true, () -> true, null,
                    id -> effectsMastery(bound, resolvedMastery, id),
                    InheritanceBowTestFixture.plan(CrashArrowProgram.ID, true, InheritanceBowTestFixture.LIVE), false);
            bow.get().impact(null, origin.asVec(), new Vec(0, 0, 1), false);
            bow.get().hit(other, true);
            assertEquals(0, payments.get());
            bow.get().hit(mob, true); // Insufficient resources: no duration consumed.
            assertEquals(firstExpiry, oldGrant.expires);
            assertEquals(100f, mob.currentHealth(), .01f);

            enough.set(true);
            var unboundShot = bow.get();
            bound.set(false);
            unboundShot.hit(mob, true);
            assertEquals(1, payments.get());
            assertEquals(firstExpiry, oldGrant.expires);
            bound.set(true);
            var firstBow = bow.get();
            firstParams.addProperty("damageRatio", .99); // Even mutation of the original JSON cannot retune the grant.
            assertEquals(.60d, newPlan.resolve(nextParams).damage(), .0001);
            firstBow.hit(mob, false); // Same legacy rule: valid living target, no requirement for the base hit damage.
            firstBow.hit(mob, true);
            assertEquals(2, payments.get());
            assertEquals(95f, mob.currentHealth(), .01f);
            assertEquals(firstExpiry - 600, oldGrant.expires);

            var replacedShot = bow.get();
            assertTrue(effects.executeActive(source, newProgram, nextParams, stats, Set.of(), ignored -> {},
                    ignored -> {}, newOwner::get, "BOW", () -> true, true, false,
                    id -> effectsMastery(bound, resolvedMastery, id), null,
                    InheritanceBowTestFixture.payment()).accepted());
            var refreshed = RangedState.current(source).inheritance.get(CrashArrowProgram.ID);
            assertNotSame(oldGrant, refreshed);
            assertEquals(firstExpiry, refreshed.expires);
            assertEquals(.60d, refreshed.crashArrowPlan.damage(), .0001);
            replacedShot.hit(mob, true);
            assertEquals(2, payments.get());
            bow.get().hit(mob, true);
            assertEquals(3, payments.get());
            assertEquals(65f, mob.currentHealth(), .01f);

            var staleShot = bow.get();
            newOwner.set(false);
            staleShot.hit(mob, true);
            assertEquals(3, payments.get());
            assertEquals(65f, mob.currentHealth(), .01f);
            newOwner.set(true); // Force the existing expiry check to the exact endpoint in the fixture.
            refreshed.expires = source.getAliveTicks();
            bow.get().hit(mob, true);
            assertEquals(3, payments.get());
            assertEquals(65f, mob.currentHealth(), .01f);
        } finally {
            oldOwner.set(false);
            newOwner.set(false);
            mob.remove();
            other.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static Resolved effectsMastery(AtomicBoolean bound, Resolved mastery, String id) {
        return bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
    }

    private record Observation(float first, float second, boolean hit, boolean critical, List<Object> packets) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(CrashArrowProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        CombatMob first = null;
        CombatMob second = null;
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first = mob(source, origin.add(0, 0, 3.5));
            second = mob(source, origin.add(0, 0, 5.2));
            first.setInstance(world, origin.add(0, 0, 3.5)).get(5, TimeUnit.SECONDS);
            second.setInstance(world, origin.add(0, 0, 5.2)).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("short") ? 1 : 10);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", .20);
            params.addProperty("shieldBreakMultiplier", 4);
            params.addProperty("superStarCriticalChance", scenario.equals("critical") ? 100 : 0);
            var active = new AtomicBoolean(!scenario.equals("cancelled"));
            var hits = new ArrayList<Boolean>();
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity target, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(source, player);
                    hits.add(critical);
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d,
                           "SUPER_CRITICAL_RATE", 100d, "SUPER_CRITICAL_DAMAGE", 30d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(), new SkillTargeting(target -> true),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            if (scenario.equals("inheritanceHit")) {
                if (program == null) oldCrashHit(cast, first, .5);
                else CompiledCrashArrowEffect.hit(cast, first, program.resolve(cast.params()), .5);
            } else {
                // The unchanged caller guards legacy direct entry; the candidate also refuses stale casts itself.
                var accepted = program == null ? cast.present() && oldCrashArrow(cast)
                        : CompiledCrashArrowEffect.execute(cast, program).accepted();
                assertEquals(active.get(), accepted);
                for (int tick = 0; tick < 15; tick++) {
                    if (tick == 1 && scenario.equals("lateCancellation")) active.set(false);
                    world.scheduler().processTick();
                }
            }
            assertTrue("only one hit is allowed", hits.size() <= 1);
            return new Observation(first.currentHealth(), second.currentHealth(), !hits.isEmpty(),
                    !hits.isEmpty() && hits.getFirst(), List.copyOf(packets));
        } finally {
            if (first != null) first.remove();
            if (second != null) second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 検証専用: 切替前の発射と盾/超星上書きを再現する。通常実行経路には存在しない。 */
    private static boolean oldCrashArrow(SkillEffects.Cast cast) {
        var shot = RangedProjectiles.shot(cast, 14, 1.35, .45, Particle.ELECTRIC_SPARK, Particle.CRIT);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> oldCrashHit(cast, target, 1), (block, visible) -> {});
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.15f, .75f);
        return true;
    }

    private static void oldCrashHit(SkillEffects.Cast cast, LivingEntity target, double multiplier) {
        var stats = new java.util.HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", cast.positive("shieldBreakMultiplier", 3));
        stats.put("SUPER_CRITICAL_RATE", cast.nonnegative("superStarCriticalChance", 50));
        RangedProjectiles.withStats(cast, stats).hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE,
                cast.positive("damageRatio", .45) * multiplier);
    }

    private static CombatMob mob(Player source, Pos at) {
        var spec = JsonParser.parseString("""
                {"id":"shielded","category":"BOSS","entityType":"ZOMBIE","name":"Shielded","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":20}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, at, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
    }

    private static Player player(Pos origin, List<Object> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "CrashArrowTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static CrashArrowProgram compile(String source) throws Exception {
        var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, CrashArrowProgram.ID);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("crash-arrow-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, CrashArrowProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            var loader = new GraalBundleLoader(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of(CrashArrowProgram.HOOK)),
                    ignored -> {});
            var runtime = loader.load(bundle);
            try {
                return CrashArrowProgram.parse(runtime.invoke(key, CrashArrowProgram.HOOK, "{}")
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
            } finally {
                runtime.close();
                runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            }
        }
    }
}
