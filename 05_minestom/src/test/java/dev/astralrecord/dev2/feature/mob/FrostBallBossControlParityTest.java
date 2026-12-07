package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.MageFrostBallPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardRimeNovaPilot;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.BeforeClass;
import org.junit.Test;

/** 同梱技とMinestomの状態ホストを実行し、Paperのカテゴリ・丸め契約を確認する。 */
public final class FrostBallBossControlParityTest {
    private static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> frost;
    private static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> rime;
    private static final Pos CASTER = new Pos(8, 64, 8);
    private static final Pos TARGET = CASTER.add(0, 0, 3.1);
    private static final Map<String, Double> BASE = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);

    private record Outcome(double health, long frozenTicks, long movementBlockedTicks, int hits, int applied) {}

    @BeforeClass public static void compileExactBundledSkill() throws Exception {
        MinecraftServer.init();
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(e -> e.id().equals(MageFrostBallPilot.KEY.id())).findFirst().orElseThrow();
        var single = new ScriptBundle(bundle.fingerprint(), List.of(entry));
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var loader = new MageFrostBallPilot(engine, limits, ignored -> {});
            var plan = stage.submit(() -> loader.load(single)).get(15, TimeUnit.SECONDS);
            var master = StorageTransportFixture.masterData().refresh();
            frost = new ActivePrograms.Program<>(master, bundle.fingerprint(),
                    entry.id(), entry.sha256(), invocation -> invocation.executeFrostBall(plan));
            var rimeEntry = bundle.entries().stream().filter(e -> e.id().equals(WizardRimeNovaPilot.KEY.id()))
                    .findFirst().orElseThrow();
            var rimeBundle = new ScriptBundle(bundle.fingerprint(), List.of(rimeEntry));
            var rimeLoader = new WizardRimeNovaPilot(engine, limits, ignored -> {});
            var rimePlan = stage.submit(() -> rimeLoader.load(rimeBundle)).get(15, TimeUnit.SECONDS);
            rime = new ActivePrograms.Program<>(master, bundle.fingerprint(), rimeEntry.id(), rimeEntry.sha256(),
                    invocation -> invocation.executeRimeNova(rimePlan));
        }
    }

    @Test public void usesMasterBossCategoryRatherThanChallengeFlag() throws Exception {
        for (boolean inChallenge : List.of(false, true)) {
            assertEquals(new Outcome(82, 40, 40, 1, 1), run("ENEMY", inChallenge, 40, 0, 0, true));
            assertEquals(new Outcome(82, 10, 10, 1, 1), run("BOSS", inChallenge, 40, 0, 0, true));
        }
        assertEquals(new Outcome(82, 10, 10, 1, 1), run("boss", true, 40, 0, 0, true));
        assertEquals(40, paperEffective("ENEMY", true, 40, 0));
        assertEquals(10, paperEffective("BOSS", true, 40, 0));
        assertEquals(40, paperEffective("BOSS", false, 40, 0)); // 対照: DOT・AMPLIFIERはCONTROLではない。
    }

    @Test public void appliesSecondRoundingAfterDurationBoostAndRejectsZero() throws Exception {
        assertEquals(new Outcome(82, 13, 13, 1, 1), run("BOSS", true, 41, 25, 0, true));
        assertEquals(13, paperEffective("BOSS", true, 41, 25));
        assertEquals(new Outcome(82, 1, 1, 1, 1), run("BOSS", true, 3, 50, 0, true));
        assertEquals(1, paperEffective("BOSS", true, 3, 50));
        assertEquals(new Outcome(82, 0, 0, 1, 0), run("BOSS", true, 1, 0, 0, true));
        assertEquals(0, paperEffective("BOSS", true, 1, 0));
        assertEquals(1, paperEffective("BOSS", true, 2, 0));
        assertEquals(new Outcome(82, 1, 1, 1, 1), run("BOSS", true, 2, 0, 0, true));
    }

    @Test public void chanceResistanceAndIneligibleDamageKeepTheirSeparateGuards() throws Exception {
        assertEquals(new Outcome(82, 0, 0, 1, 0), run("BOSS", true, 40, 0, 100, true));
        assertEquals(new Outcome(100, 0, 0, 0, 0), run("BOSS", true, 40, 0, 0, false));
        assertEquals(new Outcome(100, 0, 0, 0, 0), run("BOSS", true, 40, 0, 0, true, true));
    }

    @Test public void otherColdSkillKeepsNormalDurationPolicyOnBoss() throws Exception {
        assertEquals(new Outcome(82, 40, 40, 1, 1), run("BOSS", true, 40, 0, 0, true, false, true));
    }

    private static long paperEffective(String category, boolean control, long duration, double increase) {
        long adjusted = Math.round(duration * (1d + Math.max(0d, increase) / 100d));
        return "BOSS".equalsIgnoreCase(category) && control ? Math.round(adjusted * 0.25d) : adjusted;
    }

    private static Outcome run(String category, boolean challenge, int duration, double boost, double resistance,
                               boolean eligible) throws Exception {
        return run(category, challenge, duration, boost, resistance, eligible, false);
    }

    private static Outcome run(String category, boolean challenge, int duration, double boost, double resistance,
                               boolean eligible, boolean invulnerable) throws Exception {
        return run(category, challenge, duration, boost, resistance, eligible, invulnerable, false);
    }

    private static Outcome run(String category, boolean challenge, int duration, double boost, double resistance,
                               boolean eligible, boolean invulnerable, boolean rimeNova) throws Exception {
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 5; x <= 12; x++) for (int z = 5; z <= 14; z++) world.setBlock(x, 63, z, Block.STONE);
        var player = player(world);
        var mob = combatMob(category, challenge, player, resistance, eligible);
        mob.setInstance(world, TARGET).get(5, TimeUnit.SECONDS);
        mob.setInvulnerable(invulnerable);
        try {
            assertEquals(category, mob.mobCategory());
            assertEquals(challenge, mob.inChallenge());
            var hits = new AtomicInteger();
            var conditions = new AtomicInteger();
            var effect = new SkillEffects(ignored -> Map.of(), target -> target == mob,
                    new SkillEffects.Resources() {
                        @Override public Map<String, Double> targetStats(LivingEntity target) { return mob.skillStats(); }
                        @Override public void hit(Player source, LivingEntity target, float applied, double beforeMitigation,
                                                  boolean critical, boolean defeated) {
                            assertSame(mob, target);
                            assertEquals(18f, applied, 0); // current shared health scale
                            hits.incrementAndGet();
                        }
                        @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type type) {
                            assertSame(mob, target);
                            if (type == SkillConditions.Type.FROZEN) conditions.incrementAndGet();
                            else {
                                assertTrue(rimeNova);
                                assertEquals(SkillConditions.Type.CHILLED, type);
                            }
                        }
                    });
            var params = new JsonObject();
            params.addProperty("range", 7);
            params.addProperty("radius", 2);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("projectileHitRadius", 0.3);
            params.addProperty("freezeChance", 100);
            params.addProperty("freezeDurationTicks", duration);
            var stats = new HashMap<>(BASE);
            stats.put("CONDITION_DURATION_INCREASE", boost);
            if (rimeNova) {
                params.addProperty("radius", 8);
                params.addProperty("conditionChance", 100);
                params.addProperty("frozenTicks", duration);
                assertTrue(effect.executeActive(player, rime, params, stats, Set.of(), ignored -> {},
                        ignored -> {}, () -> true, "", () -> true, false, ignored -> null).accepted());
            } else {
                assertTrue(effect.executeActive(player, frost, params, stats, Set.of(), ignored -> {},
                        ignored -> {}, () -> true, "", () -> true, false, ignored -> null).accepted());
            }
            for (int i = 0; i < 10; i++) world.scheduler().processTick();
            assertEquals(rimeNova, SkillConditions.has(mob, SkillConditions.Type.CHILLED));
            long first = mob.getAliveTicks();
            long frozen = 0;
            long blocked = 0;
            for (int i = 0; i <= 90; i++) {
                assertEquals(first + i, mob.getAliveTicks());
                if (SkillConditions.has(mob, SkillConditions.Type.FROZEN)) frozen++;
                if (SkillConditions.movementBlocked(mob)) blocked++;
                mob.tick(50L * (i + 1));
                world.scheduler().processTick();
            }
            return new Outcome(mob.currentHealth(), frozen, blocked, hits.get(), conditions.get());
        } finally {
            mob.remove();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static CombatMob combatMob(String category, boolean challenge, Player eligiblePlayer, double resistance,
                                       boolean eligible) {
        if (challenge) {
            var row = new JsonObject();
            row.addProperty("id", "frost_audit");
            row.addProperty("category", category);
            row.addProperty("entityType", "ZOMBIE");
            row.addProperty("level", 1);
            row.addProperty("name", "Frost audit");
            row.add("baseStats", com.google.gson.JsonParser.parseString("""
                [{"status":"MAX_HEALTH","value":100},{"status":"FROZEN_RESISTANCE","value":%s}]
                """.formatted(resistance)));
            return CombatMob.challenge(row, 1, TARGET, player -> eligible && player == eligiblePlayer,
                    ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        }
        var spec = new MobMaster.Definition("frost_audit", 1, EntityType.ZOMBIE, Component.text("Frost audit"), 100,
                CombatDefense.NONE, new MobMaster.Behavior(0, 0, 16, true, 0),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 0, 0),
                Map.of("FROZEN_RESISTANCE", resistance), "Frost audit");
        return new CombatMob(new MobMaster.FieldDefinition(spec, category, 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false), TARGET,
                player -> eligible && player == eligiblePlayer, ignored -> CombatDefense.NONE);
    }

    private static Player player(InstanceContainer world) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "FrostAudit"));
        connection.setPlayer(player);
        player.setInstance(world, CASTER).get(5, TimeUnit.SECONDS);
        return player;
    }
}
