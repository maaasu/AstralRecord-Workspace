package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.HolySmashProgram;
import dev.astralrecord.dev2.feature.scripting.PaladinHolySmashPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ScriptCapabilityCompiler;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public final class CompiledHolySmashParityTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private static final String ID = "paladin_holy_smash";
    private static final Map<String, Double> STATS = Map.of("ATTACK", 20d, "STRENGTH", 0d,
            "DEFENSE", 20d, "CRITICAL_RATE", 0d, "ACCURACY", 100d, "COOLDOWN_REDUCTION", 37d);
    private static final Map<String, Double> ENEMY = Map.of("DEFENSE", 8d);
    private static final String PLAN = """
            {"version":1,"operation":"meleeConeWithOwnFieldBonus","target":"nearestVisibleHostiles",
            "hit":"meleeNoneWithDivineChaserOnDamage","fieldBonus":"ownFieldNonEvadedEachRecoverOnceAndOverrideCooldown",
            "parameters":{"range":{"key":"range","fallback":6},"angle":{"key":"targetAngle","fallback":60},
            "limit":{"key":"maxTargets","fallback":5},"hitRatio":{"key":"damageRatio","fallback":0.025},
            "defense":{"key":"defenseReductionRatio","fallback":30},
            "defenseTicks":{"key":"defenseDebuffDurationTicks","fallback":20},
            "energy":{"key":"energyRecoveryAmount","fallback":35},"cooldown":{"key":"reducedCooldownTicks","fallback":60}},
            "slash":{"height":-0.25,"rangeScale":0.9,"angleScale":0.42,"points":22,"particle":"endRod"},
            "defenseRing":{"radius":0.7,"points":16,"particle":"smoke"}}
            """;
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(
            1, Duration.ofSeconds(8), Duration.ofSeconds(3), 100_000, 4096, 4096);

    private enum Mode { OUTSIDE, OWN, FOREIGN, CANCELLED_HIT, ZERO_DAMAGE, OWNER_INVALID, OWN_STALE, NO_TARGET, WALL }
    private record Hit(int tick, int target, float amount) {}
    private record Outcome(boolean accepted, long cooldown, List<Hit> hits, List<Double> energy, List<Integer> manaAt,
                           long slash, long smoke, float hurtWithDebuff, float hurtAfterDebuff) {}

    @Test(timeout = 30_000) public void compiledArtifactExactlyMatchesCurrentCombatAndHostLifetime() throws Exception {
        MinecraftServer.init();
        var program = artifact();
        for (var mode : Mode.values()) {
            var baseline = run(null, mode);
            var actual = run(program, mode);
            assertEquals(mode.toString(), baseline, actual);
            if (mode == Mode.OWNER_INVALID) {
                assertFalse(actual.accepted());
                assertEquals(0, actual.slash());
                assertTrue(actual.hits().isEmpty());
                continue;
            }
            assertTrue(actual.accepted());
            assertEquals(22, actual.slash());
            if (mode == Mode.OWN || mode == Mode.OWN_STALE || mode == Mode.ZERO_DAMAGE || mode == Mode.WALL) {
                assertEquals(List.of(27d), actual.energy());
                assertEquals(7, actual.cooldown()); // ceil(11 * (1 - 37/100)).
                assertEquals(mode == Mode.WALL ? 16 : 32, actual.smoke());
            } else {
                assertEquals(0, actual.cooldown());
                assertTrue(actual.energy().isEmpty());
                assertEquals(0, actual.smoke());
            }
            if (mode == Mode.OWN) {
                assertEquals(List.of(0, 1), actual.hits().stream().filter(h -> h.tick() == 0).map(Hit::target).toList());
                assertEquals(List.of(1, 1), actual.manaAt());
                assertEquals(2, actual.hits().stream().filter(h -> h.tick() > 0).count());
                assertTrue(actual.hurtWithDebuff() > actual.hurtAfterDebuff());
            } else if (mode == Mode.OWN_STALE) {
                assertEquals(2, actual.hits().size());
                assertTrue(actual.manaAt().isEmpty());
            } else if (mode == Mode.CANCELLED_HIT || mode == Mode.ZERO_DAMAGE || mode == Mode.NO_TARGET) {
                assertTrue(actual.hits().isEmpty());
                assertTrue(actual.manaAt().isEmpty());
            } else if (mode == Mode.WALL) {
                assertEquals(List.of(1), actual.hits().stream().filter(h -> h.tick() == 0).map(Hit::target).toList());
            } else {
                assertEquals(List.of(0, 1), actual.hits().stream().filter(h -> h.tick() == 0).map(Hit::target).toList());
            }
        }
    }

    @Test(timeout = 25_000) public void exactManifestAndPlanValidationAndExistingMasterFallbacks() throws Exception {
        try (var engine = Engine.create()) {
            var ended = new AtomicReference<GraalScriptRuntime>();
            var loader = new PaladinHolySmashPilot(engine, LIMITS, ended::set);
            var capability = ScriptCapabilityCompiler.Capability.inert(PaladinHolySmashPilot.KEY,
                    HolySmashProgram.class, loader);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            assertThrows(IOException.class, () -> compiler.prepare(bundle(PLAN), "b".repeat(64)));
            assertNull(ended.get());
            for (var bad : List.of(PLAN.replace("endRod", "explosion"),
                    PLAN.replace("nearestVisibleHostiles", "allPlayers"), PLAN.replace("OnDamage", "OnAttempt"),
                    PLAN.replace("\"version\":1", "\"version\":1,\"extra\":1"),
                    PLAN.replace("\"fallback\":5}", "\"fallback\":1.5}"),
                    PLAN.replace("reducedCooldownTicks", "cooldownReduction"))) {
                assertThrows(IOException.class, () -> compiler.prepare(bundle(bad), fingerprint()));
                assertTrue(ended.get().termination().toCompletableFuture().isDone());
            }
            var built = compiler.prepare(bundle(PLAN), fingerprint()).required(capability);
            assertTrue(ended.get().termination().toCompletableFuture().isDone());
            var invalid = JsonParser.parseString("""
                    {"range":"6","targetAngle":-1,"maxTargets":4.5,"damageRatio":0,
                      "defenseReductionRatio":0,"defenseDebuffDurationTicks":0,
                      "energyRecoveryAmount":null,"reducedCooldownTicks":-1}
                    """).getAsJsonObject();
            assertEquals(new HolySmashProgram.Resolved(6, 60, 5, .025, 30, 20, 35, 60), built.resolve(invalid));
            invalid.addProperty("range", 7);
            invalid.addProperty("maxTargets", 2);
            invalid.addProperty("defenseDebuffDurationTicks", 8);
            assertEquals(new HolySmashProgram.Resolved(7, 60, 2, .025, 30, 8, 35, 60), built.resolve(invalid));
        }
    }

    @Test(timeout = 20_000) public void actualHolyAndShieldAppearTogetherAndExpireSeparately() throws Exception {
        MinecraftServer.init();
        var compiled = artifact();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var events = net.minestom.server.event.EventNode.all("holy-shield-composition");
        PaladinDefenseDebuffs.install(events);
        MinecraftServer.getGlobalEventHandler().addChild(events);
        var player = join(world,new ArrayList<>());
        var target = mob(world,ORIGIN.add(0,0,2));
        var active = new AtomicBoolean(true);
        var targeting = new SkillTargeting(entity -> entity == target);
        var magic = new MagicMigrationEffects();
        var resources = new SkillEffects.Resources() {
            @Override public Map<String,Double> targetStats(LivingEntity mob) { return ENEMY; }
        };
        try {
            var field = JsonParser.parseString("{\"durationTicks\":200}").getAsJsonObject();
            assertTrue(PaladinFields.holyField(cast(player,world,field,STATS,active,targeting,resources,magic)));
            var shield = JsonParser.parseString("{\"defenseReductionRatio\":30,\"defenseDebuffDurationTicks\":16}").getAsJsonObject();
            assertTrue(CompiledShieldImpactParityTest.executeBundled(cast(player,world,shield,STATS,active,targeting,resources,magic)));
            assertEquals(.7,PaladinDefenseDebuffs.multiplier(target),1e-12);
            var holy = JsonParser.parseString("{\"defenseReductionRatio\":30,\"defenseDebuffDurationTicks\":6}").getAsJsonObject();
            assertTrue(CompiledHolySmashEffect.execute(cast(player,world,holy,STATS,active,targeting,resources,magic),compiled).accepted());
            assertEquals(.49,PaladinDefenseDebuffs.multiplier(target),1e-12);
            for(int i=0;i<9;i++)world.scheduler().processTick();
            assertEquals(.7,PaladinDefenseDebuffs.multiplier(target),1e-12);
            for(int i=0;i<12;i++)world.scheduler().processTick();
            assertEquals(1d,PaladinDefenseDebuffs.multiplier(target),1e-12);
        } finally {
            active.set(false);
            PaladinFields.clear(player);
            world.scheduler().processTick();
            target.remove();
            player.remove();
            manager.unregisterInstance(world);
            MinecraftServer.getGlobalEventHandler().removeChild(events);
        }
    }

    private static Outcome run(HolySmashProgram program, Mode mode) throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var particles = new ArrayList<Particle>();
        var player = join(world, particles);
        var fieldOwner = mode == Mode.FOREIGN ? join(world, new ArrayList<>()) : player;
        var visits = net.minestom.server.event.EventNode.all("holy-smash-debuff-visits");
        PaladinDefenseDebuffs.install(visits);
        MinecraftServer.getGlobalEventHandler().addChild(visits);
        var enemies = List.of(mob(world, ORIGIN.add(0, 0, 2)), mob(world, ORIGIN.add(.7, 0, 2.4)),
                mob(world, ORIGIN.add(0, 0, 4.25)), mob(world, ORIGIN.add(4, 0, 1)),
                mob(world, ORIGIN.add(0, 0, -2)));
        var hits = new ArrayList<Hit>();
        var energy = new ArrayList<Double>();
        var manaAt = new ArrayList<Integer>();
        var tick = new AtomicInteger();
        var active = new AtomicBoolean(true);
        var magic = new MagicMigrationEffects();
        var targeting = new SkillTargeting(e -> mode != Mode.NO_TARGET && enemies.contains(e));
        var resources = new SkillEffects.Resources() {
            @Override public Map<String, Double> targetStats(LivingEntity target) { return ENEMY; }
            @Override public double recover(Player who, Resource resource, double amount) {
                assertSame(player, who);
                assertEquals(Resource.ENERGY, resource);
                energy.add(amount);
                return amount;
            }
            @Override public boolean consume(Player who, Map<Resource, Double> costs) {
                assertSame(player, who);
                assertEquals(Map.of(Resource.MANA, 2d), costs);
                manaAt.add(tick.get());
                return true;
            }
            @Override public void hit(Player who, LivingEntity target, float applied, double computed,
                                      boolean critical, boolean defeated) {
                assertSame(player, who);
                assertFalse(critical || defeated);
                hits.add(new Hit(tick.get(), enemies.indexOf(target), applied));
            }
            @Override public Resolved passive(Player who, String id) {
                return id.equals("paladin_divine_chaser") ? new Resolved(new JsonObject(), Map.of(), Set.of(),
                        0, 0, Map.of(Resource.MANA, 2d)) : null;
            }
        };
        try {
            if (mode == Mode.WALL) for (int y = 64; y <= 67; y++) world.setBlock(8, y, 10, Block.STONE);
            if (mode == Mode.CANCELLED_HIT)
                enemies.forEach(e -> e.eventNode().addListener(EntityDamageEvent.class, event -> event.setCancelled(true)));
            if (mode != Mode.OUTSIDE && mode != Mode.OWNER_INVALID) {
                var field = new JsonObject();
                field.addProperty("durationTicks", 200);
                assertTrue(PaladinFields.holyField(cast(fieldOwner, world, field, STATS, active, targeting, resources, magic)));
            }
            if (mode == Mode.OWNER_INVALID) active.set(false);
            var params = JsonParser.parseString("""
                    {"range":6,"targetAngle":60,"maxTargets":2,"damageRatio":1,
                     "defenseReductionRatio":30,"defenseDebuffDurationTicks":8,"energyRecoveryAmount":27,
                     "reducedCooldownTicks":11}""").getAsJsonObject();
            // In the wall fixture only test the occluded center target and the visible side target.
            if (mode == Mode.WALL) { enemies.get(1).teleport(ORIGIN.add(1.05, 0, 2.4)).join(); params.addProperty("targetAngle", 75); }
            var stats = mode == Mode.ZERO_DAMAGE ? withZeroDamage() : STATS;
            var invocation = cast(player, world, params, stats, active, targeting, resources, magic)
                    .withDivineChaser(CompiledDivineChaserParityTest.fixtureProgram());
            particles.clear();
            var result = program == null ? legacyHolySmash(invocation)
                    : CompiledHolySmashEffect.execute(invocation, program);
            long slash = particles.stream().filter(x -> x == Particle.END_ROD).count();
            long smoke = particles.stream().filter(x -> x == Particle.SMOKE).count();
            if (mode == Mode.OWN_STALE) active.set(false);
            float debuffed = mode == Mode.OWN ? rawProbe(targeting, player, enemies.getFirst()) : 0f;
            for (int i = 1; i <= 25; i++) {
                tick.set(i);
                world.scheduler().processTick();
            }
            float after = mode == Mode.OWN ? rawProbe(targeting, player, enemies.getFirst()) : 0f;
            return new Outcome(result.accepted(), result.cooldownOverrideTicks(), List.copyOf(hits), List.copyOf(energy),
                    List.copyOf(manaAt), slash, smoke, debuffed, after);
        } finally {
            active.set(false);
            PaladinFields.clear(player);
            PaladinFields.clear(fieldOwner);
            world.scheduler().processTick();
            enemies.forEach(LivingEntity::remove);
            MinecraftServer.getGlobalEventHandler().removeChild(visits);
            if (fieldOwner != player) fieldOwner.remove();
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static float rawProbe(SkillTargeting targeting, Player player, LivingEntity target) {
        return SkillDamage.hit(targeting, player, target, STATS, SkillDamage.Attack.MELEE,
                Map.of(SkillDamage.Element.NONE, 1d), ENEMY).applied();
    }

    private static Map<String, Double> withZeroDamage() {
        var copy = new java.util.HashMap<>(STATS);
        copy.put("FINAL_DAMAGE_MULTIPLIER", 0d);
        return Map.copyOf(copy);
    }

    private static SkillEffects.Cast cast(Player player, InstanceContainer world, JsonObject params,
            Map<String, Double> stats, AtomicBoolean active, SkillTargeting targets,
            SkillEffects.Resources resources, MagicMigrationEffects magic) {
        return new SkillEffects.Cast(player, world, ORIGIN.asVec(), ORIGIN.asVec().add(0, 1.62, 0),
                new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {}, active::get,
                ignored -> stats, targets, Set.of("fixture-retained"), resources, 1, magic, "", () -> true);
    }

    private static Player join(InstanceContainer world, List<Particle> particles) throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket p) particles.add(p.particle());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "HolySmashPilot"));
        wire.setPlayer(player);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static LivingEntity mob(InstanceContainer world, Pos position) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000);
        mob.setHealth(1000);
        mob.setInstance(world, position).get(5, TimeUnit.SECONDS);
        return mob;
    }

    static HolySmashProgram artifact() throws Exception {
        String path = System.getProperty("astralrecord.holySmashArtifact");
        var source = path == null ? bundle(PLAN) : ScriptBundle.read(Path.of(path));
        String expected = path == null ? fingerprint() : System.getProperty("astralrecord.holySmashFingerprint");
        var caller = Thread.currentThread();
        var allocated = new AtomicReference<GraalScriptRuntime>();
        try (var engine = Engine.create(); var worker = Executors.newSingleThreadExecutor()) {
            var loader = new PaladinHolySmashPilot(engine, LIMITS, allocated::set);
            var capability = ScriptCapabilityCompiler.Capability.inert(PaladinHolySmashPilot.KEY,
                    HolySmashProgram.class, loader);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            var plan = worker.submit(() -> {
                assertNotSame(caller, Thread.currentThread());
                return compiler.prepare(source, expected).required(capability);
            }).get(15, TimeUnit.SECONDS);
            assertTrue(allocated.get().termination().toCompletableFuture().isDone());
            return plan;
        }
    }

    private static String fingerprint() { return "a".repeat(64); }

    private static ScriptBundle bundle(String tape) throws Exception {
        String guest = "({id:'" + ID + "',compileHolySmash(){return " + tape + ";}})";
        return new ScriptBundle(fingerprint(), List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ID,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(guest.getBytes(StandardCharsets.UTF_8))), guest)));
    }
    /** 比較専用の旧実装。通常発動経路からは呼ばない。 */
    private static SkillEffects.Execution legacyHolySmash(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        double range = cast.positive("range", 6);
        double angle = cast.positive("targetAngle", 60);
        double ratio = cast.positive("damageRatio", 0.025);
        boolean field = PaladinFields.withinOwnField(cast.player());
        boolean rewarded = false;
        SkillVisuals.arc(cast.instance(), cast.eye().add(0, -0.25, 0), cast.forward(), cast.right(),
                range * 0.9, -angle * 0.42, angle * 0.42, 22, Particle.END_ROD);
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range,
                angle, cast.positiveInt("maxTargets", 5))) {
            var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
            if (hit.damaged()) DefensiveMigrationEffects.chaseHolyHit(cast, target);
            if (!field || hit.evaded()) continue;
            SkillDamage.shieldImpactDefenseDown(target, cast.positive("defenseReductionRatio", 30),
                    cast.positiveInt("defenseDebuffDurationTicks", 20));
            SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 0.7, 16, Particle.SMOKE);
            if (!rewarded) {
                cast.recoverEnergy(cast.player(), cast.positive("energyRecoveryAmount", 35));
                rewarded = true;
            }
        }
        if (!rewarded) return SkillEffects.Execution.ACCEPTED;
        long reduced = cast.positiveInt("reducedCooldownTicks", 60);
        double reduction = Math.clamp(SkillDamage.value(cast.stats(), "COOLDOWN_REDUCTION", 0), 0, 50);
        return new SkillEffects.Execution(true, (long) Math.ceil(reduced * (1 - reduction / 100)));
    }


}
