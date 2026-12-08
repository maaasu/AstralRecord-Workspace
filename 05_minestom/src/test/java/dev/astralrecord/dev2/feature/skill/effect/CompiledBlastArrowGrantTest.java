package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.DeferredSkillPayment;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.InheritanceMasteryProgram;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.util.concurrent.atomic.AtomicInteger;
import dev.astralrecord.dev2.feature.scripting.BlastArrowProgram;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.Test;

public class CompiledBlastArrowGrantTest {
    private static final String JSON = """
            {"version":1,"operation":"impactAndInheritedBlast",
             "parameters":{"range":{"key":"range","fallback":14},"speed":{"key":"projectileSpeed","fallback":1.35},
               "padding":{"key":"projectileHitRadius","fallback":0.45},"radius":{"key":"radius","fallback":4.5},
               "damage":{"key":"damageRatio","fallback":1.74},"limit":{"key":"maxTargets","fallback":6}},
             "launch":{"volume":1.15,"pitch":0.9},
             "direct":{"points":18,"hitVolume":0.9,"hitPitch":0.85,"blastVolume":0.55,"blastPitch":1.65},
             "inherited":{"points":24,"blastVolume":0.9,"blastPitch":1}}
            """;

    @Test(timeout = 20_000) public void onlyAcceptedCastsGrantPinnedBlastsToEligibleArrows() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPosition = origin.add(0, 0, 3.5);
        var impact = origin.asVec().add(0, 1.62, 3);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var target = mob(source, firstPosition);
        var mastery = new Resolved(JsonParser.parseString("""
                {"inheritedSkillDamageMultiplier":0.5,
                 "inheritanceBuffs":[{"sourceSkillId":"skill:adventurer_blast_arrow","durationConsumptionTicks":600}]}
                """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        var bound = new AtomicBoolean(true);
        var owner = new AtomicBoolean(true);
        var enough = new AtomicBoolean(false);
        var payments = new AtomicInteger();
        var pinnedCharges = new ArrayList<Map<Resource,Double>>();
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == target, new SkillEffects.Resources() {
            @Override public Resolved passive(Player player, String id) {
                return bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
            }

            @Override public boolean consume(Player player, Map<Resource,Double> costs) {
                assertSame(source, player);
                if (Map.of(Resource.ENERGY, 0d).equals(costs)) {
                    InheritanceBowTestFixture.assertPayment(source, player, costs);
                    payments.incrementAndGet();
                } else {
                    pinnedCharges.add(Map.copyOf(costs));
                }
                return enough.get();
            }
        });
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var master = StorageTransportFixture.masterData().refresh();
        var old = BlastArrowProgram.parse(JSON);
        var updated = BlastArrowProgram.parse(JSON.replace("\"points\":24", "\"points\":12")
                .replace("\"blastVolume\":0.9,\"blastPitch\":1", "\"blastVolume\":1,\"blastPitch\":1"));
        var wrong = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "blast-other", "other", "d".repeat(64), invocation -> invocation.executeBlastArrow(old));
        var skipped = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "blast-skipped", BlastArrowProgram.ID, "c".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
        var v1 = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "blast-a", BlastArrowProgram.ID, "a".repeat(64), invocation -> {
                    var first = invocation.executeBlastArrow(old);
                    assertFalse(invocation.executeBlastArrow(old).accepted());
                    return first;
                });
        var v2 = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "blast-b", BlastArrowProgram.ID, "b".repeat(64), invocation -> invocation.executeBlastArrow(updated));
        var p = new JsonObject();
        p.addProperty("inheritanceDurationTicks", 1200);
        p.addProperty("damageRatio", .20);
        var n = p.deepCopy();
        n.addProperty("damageRatio", .60);
        var eye = origin.add(0, 1.62, 0);
        var defaultPlan = InheritanceBowTestFixture.plan(BlastArrowProgram.ID, true, InheritanceBowTestFixture.ANY);
        java.util.function.Function<String, RangedNormalBow> prepare = weapon -> effects.prepareCompiledNormalBow(
                source, eye, stats, weapon, owner::get, () -> true, null, id -> bound.get() ? mastery : null, defaultPlan, false);
        var payment = InheritanceBowTestFixture.payment();
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, firstPosition).get(5, TimeUnit.SECONDS);
            packets.clear();
            assertFalse("old Java direct dispatch must not remain", effects.supports(BlastArrowProgram.ID));
            assertFalse(effects.executeActive(source, wrong, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    owner::get, "BOW", () -> true, true, false, id -> mastery, null, payment).accepted());
            assertFalse(effects.executeActive(source, skipped, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    owner::get, "BOW", () -> true, true, false, id -> mastery, null, payment).accepted());
            assertNull(RangedState.current(source));
            assertTrue(packets.isEmpty());

            assertTrue(effects.executeActive(source, v1, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    owner::get, "BOW", () -> true, true, false, id -> mastery, null, payment).accepted());
            assertEquals(List.of(new Sound("minecraft:entity.arrow.shoot", 1.15f, .9f)), packets);
            var grant = RangedState.current(source).inheritance.get(BlastArrowProgram.ID);
            long fullDuration = grant.expires;
            assertEquals(.20, grant.blastArrowPlan.explosion().damage(), .001);
            p.addProperty("damageRatio", .99);
            assertEquals(.20, grant.blastArrowPlan.explosion().damage(), .001);

            prepare.apply("SWORD").impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(0, payments.get());
            prepare.apply("BOW").impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(1, payments.get());
            assertEquals(fullDuration, grant.expires);

            enough.set(true);
            var unbound = prepare.apply("BOW");
            bound.set(false);
            unbound.impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(1, payments.get());
            bound.set(true);
            packets.clear();
            prepare.apply("BOW").impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(2, payments.get());
            assertEquals(fullDuration - 600, grant.expires);
            assertEquals(90f, target.currentHealth(), .01f);
            assertEquals(24, particles(packets));
            assertEquals(List.of(new Sound("minecraft:entity.generic.explode", .9f, 1f)),
                    packets.stream().filter(it -> it instanceof Sound sound && sound.id().equals("minecraft:entity.generic.explode")).toList());

            var oldArrow = prepare.apply("BOW");
            assertTrue(effects.executeActive(source, v2, n, stats, Set.of(), ignored -> {}, ignored -> {},
                    owner::get, "BOW", () -> true, true, false, id -> mastery, null, payment).accepted());
            var refreshed = RangedState.current(source).inheritance.get(BlastArrowProgram.ID);
            assertNotSame(grant, refreshed);
            assertEquals(.60, refreshed.blastArrowPlan.explosion().damage(), .001);
            packets.clear();
            oldArrow.impact(null, impact, new Vec(0, 0, 1), false);
            assertTrue(packets.isEmpty());
            assertEquals(2, payments.get());
            prepare.apply("BOW").impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(3, payments.get());
            assertEquals(60f, target.currentHealth(), .01f);
            assertEquals(12, particles(packets));
            assertEquals(List.of(new Sound("minecraft:entity.generic.explode", 1f, 1f)),
                    packets.stream().filter(it -> it instanceof Sound sound && sound.id().equals("minecraft:entity.generic.explode")).toList());

            var expired = prepare.apply("BOW");
            refreshed.expires = source.getAliveTicks();
            expired.impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(3, payments.get());
            assertEquals(60f, target.currentHealth(), .01f);

            var originalStats = new java.util.HashMap<>(stats);
            originalStats.put("MANA_COST_REDUCTION", 50d);
            var chargedSource = new Resolved(n, Map.of(), Set.of(), 0, 0,
                    Map.of(Resource.MANA, 16d, Resource.ENERGY, 7d));
            var pinned = SkillEffects.ConditionEvents.withDeferredPayment(null,
                    DeferredSkillPayment.capture(chargedSource, originalStats));
            assertTrue(effects.executeActive(source, v2, n, originalStats, Set.of(), ignored -> {}, ignored -> {},
                    owner::get, "BOW", () -> true, true, false, id -> mastery, null, pinned).accepted());
            var paidGrant=RangedState.current(source).inheritance.get(BlastArrowProgram.ID);
            long paidExpiry=paidGrant.expires;
            originalStats.put("MANA_COST_REDUCTION", 0d);
            originalStats.put("ENERGY_COST_REDUCTION", 100d);
            var plan = new InheritanceMasteryProgram.Plan(.625, .5, List.of(new InheritanceMasteryProgram.Rule(
                    "fixture", BlastArrowProgram.ID, 600, true, 0, 0, InheritanceMasteryProgram.ImpactGate.ANY_IMPACT)));
            java.util.function.Function<Boolean, RangedNormalBow> compiled = extraShot ->
                    effects.prepareCompiledNormalBow(source, eye, stats, "BOW", owner::get, () -> true,
                            null, id -> mastery, plan, extraShot);
            var onlyLivingHit = new InheritanceMasteryProgram.Plan(.625, .5, List.of(new InheritanceMasteryProgram.Rule(
                    "fixture", BlastArrowProgram.ID, 600, true, 0, 0, InheritanceMasteryProgram.ImpactGate.LIVE_TARGET)));
            var gated = effects.prepareCompiledNormalBow(source, eye, stats, "BOW", owner::get, () -> true,
                    null, id -> mastery, onlyLivingHit, false);
            gated.impact(null, impact, new Vec(0, 0, 1), false);
            assertTrue(pinnedCharges.isEmpty());
            var absent = effects.prepareCompiledNormalBow(source, eye, stats, "BOW", owner::get, () -> true,
                    null, id -> mastery, null, false);
            absent.impact(null, impact, new Vec(0, 0, 1), false);
            assertTrue(pinnedCharges.isEmpty());
            enough.set(false);
            compiled.apply(false).impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(paidExpiry, paidGrant.expires);
            assertEquals(60f, target.currentHealth(), .01f);
            enough.set(true);
            var paidArrow = compiled.apply(false);
            var extra = compiled.apply(true);
            assertEquals(0, extra.extraCount());
            extra.impact(null, impact, new Vec(0, 0, 1), false);
            extra.impact(target, impact, new Vec(0, 0, 1), true);
            assertEquals(paidExpiry, paidGrant.expires);
            assertEquals(60f, target.currentHealth(), .01f);
            assertEquals(1, pinnedCharges.size());
            paidArrow.impact(null, impact, new Vec(0, 0, 1), false);
            paidArrow.impact(null, impact, new Vec(0, 0, 1), false);
            assertEquals(paidExpiry - 600, paidGrant.expires);
            assertEquals(30f, target.currentHealth(), .01f);
            assertEquals(3, payments.get());
            assertEquals(List.of(Map.of(Resource.MANA,8d,Resource.ENERGY,7d),
                    Map.of(Resource.MANA,8d,Resource.ENERGY,7d)), pinnedCharges);
        } finally {
            owner.set(false);
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private record Sound(String id, float volume, float pitch) {}

    private static long particles(List<Object> packets) {
        return packets.stream().filter(p -> p instanceof ParticlePacket packet
                && packet.particle().equals(Particle.FLAME)).count();
    }

    private static CombatMob mob(Player source, Pos position) {
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, position, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "BlastTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

}
