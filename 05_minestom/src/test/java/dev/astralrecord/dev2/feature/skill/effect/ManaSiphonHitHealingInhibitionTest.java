package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.MANA;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardManaSiphonPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public final class ManaSiphonHitHealingInhibitionTest {
    private static final String HIT_SOUND = "minecraft:block.enchantment_table.use";
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MAX_MANA", 40d);

    private enum ConditionAtImpact { CASTER_INHIBITED, TARGET_INHIBITED, CASTER_CLEARED }

    @Test(timeout = 35_000) public void evaluatesCastersInhibitionAfterLaunchAndRetainsHitEffects() throws Exception {
        var candidate = compileBundled();
        assertEquals(new Observation(3d, 82f, List.of(18f), 0, List.of(HIT_SOUND)),
                run(candidate, ConditionAtImpact.CASTER_INHIBITED));
        assertEquals(new Observation(31d, 82f, List.of(18f), 1, List.of(HIT_SOUND)),
                run(candidate, ConditionAtImpact.TARGET_INHIBITED));
        assertEquals(new Observation(31d, 82f, List.of(18f), 1, List.of(HIT_SOUND)),
                run(candidate, ConditionAtImpact.CASTER_CLEARED));
    }

    private record Observation(double mana, float health, List<Float> report, int recoveryCalls, List<String> sounds) {}

    private static Observation run(ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> program,
                                   ConditionAtImpact caseName) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sounds = new ArrayList<String>();
        var player = player(world, sounds);
        var target = new LivingEntity(EntityType.ZOMBIE);
        var health = target.getAttribute(Attribute.MAX_HEALTH);
        health.setBaseValue(100);
        target.setHealth(100);
        target.setInstance(world, new Pos(8, 64, 11.1)).get(5, TimeUnit.SECONDS);
        try {
            var mana = new SkillCasting();
            mana.tick(player, STATS, null);
            assertTrue(mana.consume(Map.of(MANA, 37d)));
            var report = new ArrayList<Float>();
            var calls = new AtomicInteger();
            var effects = new SkillEffects(ignored -> Map.of(), candidate -> candidate == target, new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity enemy, float applied, double finish,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    assertSame(target, enemy);
                    assertEquals(caseName == ConditionAtImpact.CASTER_INHIBITED, SkillConditions.healingBlocked(player));
                    assertEquals(caseName == ConditionAtImpact.TARGET_INHIBITED, SkillConditions.healingBlocked(target));
                    report.add(applied);
                }
            });
            var params = new JsonObject();
            params.addProperty("range", 7);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("hitRadius", 0.3);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("manaRecovery", 28);
            assertFalse(SkillConditions.healingBlocked(player));
            assertTrue(effects.executeActive(player, program, params, STATS, Set.of(), ignored -> {},
                    amount -> { calls.incrementAndGet(); mana.recoverMana(amount); },
                    () -> true, "", () -> true, false, ignored -> null).accepted());
            world.scheduler().processTick();
            assertEquals(100f, target.getHealth(), 0);
            assertEquals(3d, mana.currentMana(), 0);

            var subject = caseName == ConditionAtImpact.TARGET_INHIBITED ? target : player;
            assertTrue(SkillConditions.apply(player, subject, SkillConditions.Type.HEALING_INHIBITION,
                    100d, 100, 0, SkillDamage.Attack.MAGIC, Map.of(), Map.of(), () -> true,
                    (entity, applied, unshielded) -> { }));
            assertTrue(SkillConditions.healingBlocked(subject));
            if (caseName == ConditionAtImpact.CASTER_CLEARED)
                assertTrue(SkillConditions.remove(player, SkillConditions.Type.HEALING_INHIBITION));
            for (int tick = 0; tick < 9; tick++) world.scheduler().processTick();

            return new Observation(mana.currentMana(), target.getHealth(), List.copyOf(report), calls.get(), List.copyOf(sounds));
        } finally {
            player.remove();
            target.remove();
            manager.unregisterInstance(world);
        }
    }

    private static Player player(InstanceContainer world, List<String> sounds) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound && HIT_SOUND.equals(sound.soundEvent().key().asString()))
                    sounds.add(sound.soundEvent().key().asString());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "ManaSiphon"));
        connection.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> compileBundled() throws Exception {
        var bundle = ScriptBundle.readBundled();
        var key = WizardManaSiphonPilot.KEY;
        var entry = bundle.entries().stream().filter(row -> row.id().equals(key.id())).findFirst().orElseThrow();
        var single = new ScriptBundle(bundle.fingerprint(), List.of(entry));
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var loader = new WizardManaSiphonPilot(engine, limits, ignored -> {});
            var plan = stage.submit(() -> loader.load(single)).get(15, TimeUnit.SECONDS);
            return new ActivePrograms.Program<>(StorageTransportFixture.masterData().refresh(),
                    bundle.fingerprint(), key.id(), entry.sha256(), invocation -> invocation.executeManaSiphon(plan));
        }
    }
}
