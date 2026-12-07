package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.HealAuraProgram;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.MageHealAuraPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledHealAuraEffectTest {
    private static final String DECLARATION = """
        {schemaVersion:1,phase:'healAuraBeforeSettlement',targeting:'inclusiveCylinder',
         order:'uuidLexicographic',baseAmount:'maxFlatOrCurrentHpPercent',
         parameters:{radius:{key:'radius',fallback:4},height:{key:'height',fallback:3},
         minimum:{key:'healAmount',fallback:5},percent:{key:'healPercent',fallback:1}},
         before:[{visual:'ringAtCasterFeet',particle:'end_rod',points:32,radius:'resolvedRadius'},
         {visual:'pointAboveCaster',particle:'heart',height:1}],
         afterApplied:{visual:'pointAboveTarget',particle:'heart',height:1}}
        """;

    @Test(timeout = 35_000) public void compiledPlanMatchesLegacyOrderedHealingAndAuthoritativeCastCues() throws Exception {
        String built = System.getProperty("astralrecord.healAuraArtifact");
        var program = compile(built == null ? fixture(DECLARATION) : ScriptBundle.read(Path.of(built)));
        for (boolean effective : List.of(true, false)) {
            var legacy = run(null, effective);
            var migrated = run(program, effective);
            assertEquals(legacy, migrated);
            assertEquals(effective ? List.of("self", "edge") : List.of(), migrated.healed());
            assertEquals(effective ? List.of(12f, 15f) : List.of(), migrated.applied());
            assertEquals(effective ? List.of(52f, 35f, 100f, 10f, 10f, 10f)
                    : List.of(100f, 100f, 100f, 10f, 10f, 10f), migrated.health());
            assertEquals(94, migrated.mana(), 0);
            assertEquals(40, migrated.cooldown());
            assertEquals(effective ? 3 : 1, migrated.wire().stream()
                    .filter(x -> x instanceof ParticlePacket packet && packet.particle().equals(Particle.HEART)).count());
            assertEquals(32, migrated.wire().stream()
                    .filter(x -> x instanceof ParticlePacket packet && packet.particle().equals(Particle.END_ROD)).count());
            assertEquals(List.of("minecraft:block.beacon.power_select"),
                    migrated.wire().stream().filter(String.class::isInstance).toList());
        }
    }

    @Test(timeout = 35_000) public void rejectsUnsafeDeclarationsAndKeepsLegacyResolvedNumericBehavior() throws Exception {
        for (var malformed : List.of(DECLARATION.replace("inclusiveCylinder", "sphere"),
                DECLARATION.replace("points:32", "points:32,extra:32"),
                DECLARATION.replace("points:32", "points:129"),
                DECLARATION.replace("key:'healPercent'", "key:'maxHealth'"),
                DECLARATION.replace("baseAmount:'maxFlatOrCurrentHpPercent'", "baseAmount:'maxFlatOrMaxHpPercent'"))) {
            assertThrows(ExecutionException.class, () -> compile(fixture(malformed)));
        }
        var program = compile(fixture(DECLARATION));
        var values = new JsonObject();
        values.addProperty("radius", "12");
        values.addProperty("healPercent", 120);
        var result = program.resolve(values);
        assertEquals(4, result.radius(), 0);
        assertEquals(12, result.baseAmount(10), 0);
        assertTrue(result.contains(0, 3, 4));
        assertFalse(result.contains(0, 3.001, 4));
    }

    private record Observation(List<Float> health, List<String> healed, List<Float> applied, List<Object> wire,
                               double mana, long cooldown) {}

    private static Observation run(HealAuraProgram program, boolean effective) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var center = new Pos(8, 64, 8);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        try {
            // Deliberately allocate the higher UUID before the caster.
            var edge = join(world, center.add(3, 3, 4), 2, null, players);
            var player = join(world, center, 1, wire, players);
            var full = join(world, center.add(1, 0, 0), 3, null, players);
            var blocked = join(world, center.add(0, -3, -5), 4, null, players);
            var noStats = join(world, center.add(1, 0, 0), 5, null, players);
            var beyond = join(world, center.add(3, 3.0001, 4), 6, null, players);
            player.setHealth(effective ? 40 : 100);
            edge.setHealth(effective ? 50 : 100);
            full.setHealth(100);
            for (var target : List.of(blocked, noStats, beyond)) target.setHealth(10);
            blocked.setTag(SkillEffects.HEALING_BLOCKED, true);

            var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"mage_heal_aura","implementationId":"mage_heal_aura","resourceType":"MANA",
                 "resourceCost":6,"castTimeTicks":0,"cooldownTicks":40,
                 "params":{"radius":5,"height":3,"healAmount":5,"healPercent":19},
                 "levels":[{"level":2,"paramDeltas":{"healPercent":1}}],
                 "onCast":{"sound":"block.beacon.power_select"}}
                """).getAsJsonObject());
            var skill = new CharacterState.Skill(definition.id(), 2, UUID.randomUUID(), 0, List.of());
            var resolved = definition.resolve(skill, ignored -> null);
            var stats = Map.of("MAX_MANA", 100d, "SUPPORT_POWER", 50d);
            var lookup = new HashMap<UUID, String>(Map.of(player.getUuid(), "self", edge.getUuid(), "edge"));
            var applied = new ArrayList<Float>();
            var healed = new ArrayList<String>();
            var casting = new SkillCasting();
            casting.tick(player, stats, null);
            var resources = new SkillEffects.Resources() {
                @Override public void healed(Player source, Player target, float amount) {
                    assertSame(player, source);
                    assertEquals(100, casting.currentMana(), 0);
                    assertEquals(0, casting.remaining(definition.cooldownId()));
                    healed.add(lookup.getOrDefault(target.getUuid(), "unexpected"));
                    applied.add(amount);
                    if (target == player) edge.setHealth(20);
                }
            };
            var cast = new SkillEffects.Cast(player, world, center.asVec(), center.asVec().add(0, 1.6, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), resolved.params(), stats,
                    ignored -> {}, ignored -> {}, () -> true,
                    target -> target == noStats ? null : target == edge ? Map.of("HEALING_INCREASE", 100d) : Map.of(),
                    new SkillTargeting(ignored -> false), Set.of(), resources, 1d, new MagicMigrationEffects(),
                    "", () -> true);
            wire.clear();
            var effects = new SkillEffects(cast.supportTargetStats(), ignored -> false, resources);
            var prepared = program == null ? null : new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.masterData().refresh(),
                    "fixture-generation", "mage_heal_aura", "a".repeat(64), invocation -> invocation.executeHealAura(program));
            var result = casting.start(player, definition, resolved, stats, () -> true,
                    () -> prepared == null ? SkillEffects.Execution.of(legacyHealAura(cast))
                            : effects.executeActive(player, prepared, resolved.params(), stats, Set.of(), ignored -> {},
                                    ignored -> {}, () -> true, "", () -> true, false, ignored -> null), ignored -> {});
            assertEquals(SkillCasting.Result.ACCEPTED, result);
            return new Observation(List.of(player, edge, full, blocked, noStats, beyond).stream().map(Player::getHealth).toList(),
                    List.copyOf(healed), List.copyOf(applied), List.copyOf(wire), casting.currentMana(),
                    casting.remaining(definition.cooldownId()));
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
        }
    }

    /** 比較専用の旧版スナップショット。通常発動の経路から呼ばない。 */
    private static boolean legacyHealAura(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 4), height = cast.positive("height", 3);
        double minimum = cast.positive("healAmount", 5), percent = cast.positive("healPercent", 1);
        SkillVisuals.ring(cast.instance(), cast.feet(), radius, 32, Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, 1, 0), Particle.HEART);
        cast.instance().getPlayers().stream().filter(target -> target.isOnline() && !target.isDead())
                .filter(target -> {
                    var delta = target.getPosition().asVec().sub(cast.feet());
                    return delta.withY(0).lengthSquared() <= radius * radius && Math.abs(delta.y()) <= height;
                }).sorted(java.util.Comparator.comparing(target -> target.getUuid().toString())).forEach(target -> {
                    var stats = target == cast.player() ? cast.stats() : cast.supportTargetStats().apply(target);
                    if (stats == null) return;
                    if (MagicSkillEffects.heal(cast, target, Math.max(minimum, target.getHealth() * percent / 100), stats))
                        SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                });
        return true;
    }

    private static Player join(InstanceContainer world, Pos position, long id, List<Object> wire, List<Player> players) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
                if (packet instanceof EntitySoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "HealAura" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        return player;
    }

    private static HealAuraProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new MageHealAuraPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static ScriptBundle fixture(String declaration) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "mage_heal_aura",
                "a".repeat(64), "({id:'mage_heal_aura',compileHealAura(){return " + declaration + ";}})")));
    }
}
