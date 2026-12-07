package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.ConditionStrikePilot;
import dev.astralrecord.dev2.feature.scripting.ConditionStrikeProgram;
import dev.astralrecord.dev2.feature.scripting.ConditionStrikeProgram.Trigger;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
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

import static org.junit.Assert.*;

public final class CompiledConditionStrikeParityTest {
    private static final Pos SOURCE = new Pos(1.5, 64, 2.5);
    private static final Pos IMPACT = new Pos(7.5, 64, 2.5);
    private static final Map<String, Double> STATS = Map.of("MAGIC_ATTACK", 10d,
            "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MANA_COST_REDUCTION", 25d);

    @Test(timeout = 60_000) public void evaluatesConditionStrikesOutsideTheCombatThreadAndMatchesTheLegacyEvent() throws Exception {
        var edition = new ArrayList<GraalScriptRuntime>();
        ConditionStrikeProgram.Pair program;
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(10), Duration.ofSeconds(3),
                    100_000, 2048, 2048);
            var seed = ScriptBundle.readBundled();
            var burn = load(seed, Trigger.BURNING, engine, limits, edition);
            var lightning = load(seed, Trigger.SHOCKED, engine, limits, edition);
            assertEquals(2, edition.size());
            for (var runtime : edition) {
                assertTrue(runtime.state().closed());
                assertEquals(1, runtime.state().successfulCalls());
            }
            program = new ConditionStrikeProgram.Pair(burn, lightning);
        }
        for (var trigger : Trigger.values()) {
            for (String mode : List.of("normal", "unbound", "noMana", "failedCondition", "unrelatedCondition",
                    "beyondRange", "cancelled", "targetMoved", "targetRemoved", "wall", "update",
                    "customMaster", "customRatio", "malformedMaster", "otherWorld", "sourceLeaves", "losesTarget", "rangeBoundary", "copied")) {
                var actual = exercise(program, trigger, mode);
                assertEquals(trigger + "/" + mode, exercise(null, trigger, mode), actual);
                if (mode.equals("normal")) {
                    assertEquals(List.of(trigger == Trigger.BURNING ? 21d : 42d), actual.payments());
                    assertEquals(List.of(trigger.name()), actual.conditions());
                    assertEquals(trigger == Trigger.BURNING ? List.of("primary", "adjacent") : List.of("primary"),
                            actual.hits().stream().map(Hit::who).sorted((a, b) -> b.compareTo(a)).toList());
                    assertEquals(trigger == Trigger.BURNING ? 21 : 0, actual.hits().getFirst().tick());
                    assertEquals(trigger == Trigger.BURNING ? "minecraft:entity.generic.explode"
                            : "minecraft:entity.lightning_bolt.impact", actual.sounds().getFirst().key());
                }
                if (mode.equals("failedCondition") || mode.equals("unrelatedCondition")) assertTrue(actual.payments().isEmpty());
                if (trigger == Trigger.SHOCKED && mode.equals("customRatio")) {
                    assertEquals(42, actual.payments().getFirst(), 0);
                    assertTrue(actual.hits().getFirst().amount() > exercise(program, trigger, "normal").hits().getFirst().amount());
                }
                if (mode.equals("update")) {
                    assertEquals(2, actual.payments().size());
                    assertEquals(2, actual.conditions().size());
                }
            }
        }
    }

    private static ConditionStrikeProgram load(ScriptBundle seed, Trigger trigger, Engine engine, GraalScriptRuntime.Limits limits,
                                               List<GraalScriptRuntime> captured) throws Exception {
        var entry = seed.entries().stream().filter(e -> e.id().equals(trigger.id())).findFirst().orElseThrow();
        return new ConditionStrikePilot(trigger, engine, limits, captured::add)
                .load(new ScriptBundle(seed.fingerprint(), List.of(entry)));
    }

    @Test(timeout = 30_000) public void rejectsMalformedGuestPlanBeforePublication() throws Exception {
        var source = ScriptBundle.readBundled().entries().stream()
                .filter(e -> e.id().equals(Trigger.BURNING.id())).findFirst().orElseThrow();
        try (var engine = Engine.create()) {
            var loader = new ConditionStrikePilot(Trigger.BURNING, engine, new GraalScriptRuntime.Limits(1,
                    Duration.ofSeconds(10), Duration.ofSeconds(3), 100_000, 2048, 2048), ignored -> {});
            for (String malformed : List.of(source.source().replace("delayTicks: 20", "delayTicks: 21"),
                    source.source().replace("delayTicks: 20", "delayTicks: 2"),
                    source.source().replace("radius: 2.5", "radius: 90"),
                    source.source().replace("radius: 2.5", "radius: 2.5, unexpected: 1"),
                    source.source().replace("\"BURNING\"", "\"SHOCKED\""))) {
                assertNotEquals(source.source(), malformed);
                assertThrows(IOException.class, () -> loader.load(new ScriptBundle("fixture",
                        List.of(new ScriptBundle.Entry(source.kind(), source.id(), source.sha256(), malformed)))));
            }
            assertThrows(IOException.class, () -> loader.load(new ScriptBundle("fixture",
                    List.of(new ScriptBundle.Entry(source.kind(), Trigger.SHOCKED.id(), source.sha256(), source.source())))));
        }
    }

    private record Hit(String who, int tick, float amount) {}
    private record Cue(String key, int tick, float volume, float pitch, int x, int y, int z) {}
    private record Observation(List<Double> payments, List<String> conditions, List<Hit> hits, List<Cue> sounds,
                               List<Integer> telegraphTicks, long remainingDisplays) {}

    private static Observation exercise(ConditionStrikeProgram.Pair program, Trigger trigger, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var elsewhere = manager.createInstanceContainer();
        for (int x = -1; x <= 2; x++) for (int z = -1; z <= 1; z++)
            world.loadChunk(x, z).get(5, TimeUnit.SECONDS);
        elsewhere.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        elsewhere.enableAutoChunkLoad(false);
        var clock = new AtomicInteger();
        var payments = new ArrayList<Double>();
        var conditions = new ArrayList<String>();
        var hits = new ArrayList<Hit>();
        var wire = new ArrayList<SendablePacket>();
        var sounds = new ArrayList<Cue>();
        var telegraph = new ArrayList<Integer>();
        var active = new AtomicBoolean(true);
        var source = player(world, SOURCE, null, 1);
        var viewer = player(world, IMPACT.add(0, 0, 3), wire, 2);
        var primary = mob(world, switch (mode) {
            case "beyondRange" -> SOURCE.add(30.5, 0, 0);
            case "rangeBoundary" -> SOURCE.add(30, 0, 0);
            default -> IMPACT;
        }, 3);
        var adjacent = mob(world, IMPACT.add(1, 0, 0), 4);
        var far = mob(world, IMPACT.add(5, 0, 0), 5);
        var legacy = new WizardMeteorEffects(new MagicCircles());
        var resources = new SkillEffects.Resources() {
            @Override public Resolved passive(Player player, String id) {
                return id.equals(trigger.id()) && !mode.equals("unbound") ? bound(trigger, mode) : null;
            }
            @Override public boolean consume(Player p, Map<Resource, Double> costs) {
                assertSame(source, p);
                assertEquals(Set.of(Resource.MANA), costs.keySet());
                payments.add(costs.get(Resource.MANA));
                return !mode.equals("noMana");
            }
            @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type condition) {
                conditions.add(condition.name());
                if (mode.equals("losesTarget")) target.setInvulnerable(true);
            }
            @Override public void hit(Player p, LivingEntity t, float applied, double total, boolean critical, boolean dead) {
                hits.add(new Hit(t == primary ? "primary" : t == adjacent ? "adjacent" : "far", clock.get(), applied));
            }
        };
        try {
            if (mode.equals("wall"))
                for (int y = 64; y <= 67; y++) world.setBlock(8, y, 2, Block.STONE);
            var cast = new SkillEffects.Cast(source, world, SOURCE.asVec(), SOURCE.asVec().add(0, 1.62, 0),
                    new Vec(1, 0, 0), new Vec(0, 0, 1), new JsonObject(), STATS, ignored -> {}, ignored -> {},
                    active::get, ignored -> null, new SkillTargeting(t -> t == primary || t == adjacent || t == far),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "STAFF", () -> true,
                    id -> resources.passive(source, id), null,
                    program == null ? null : new SkillEffects.ConditionEvents(program, () -> null));
            // 照準再取得・武器固定による副産物にも元の状態異常計画を残す。
            if (mode.equals("copied")) cast = RangedProjectiles.retainWeapon(RangedProjectiles.liveAim(cast));
            var type = mode.equals("unrelatedCondition") ? SkillConditions.Type.CHILLED
                    : SkillConditions.Type.valueOf(trigger.name());
            wire.clear();
            if (mode.equals("otherWorld")) primary.setInstance(elsewhere, SOURCE).get(5, TimeUnit.SECONDS);
            dispatch(cast, legacy, primary, type, mode.equals("failedCondition") ? 0 : 100, program);
            if (mode.equals("update")) dispatch(cast, legacy, primary, type, 100, program);
            collect(wire, clock.get(), sounds, telegraph);
            for (int tick = 1; tick <= 30; tick++) {
                clock.set(tick);
                if (tick == 2) {
                    if (mode.equals("cancelled")) active.set(false);
                    if (mode.equals("targetMoved")) primary.refreshPosition(IMPACT.add(5, 0, 0));
                    if (mode.equals("targetRemoved")) primary.remove();
                    if (mode.equals("sourceLeaves")) source.setInstance(elsewhere, SOURCE).get(5, TimeUnit.SECONDS);
                }
                world.scheduler().processTick();
                collect(wire, tick, sounds, telegraph);
            }
            return new Observation(payments, conditions, hits, sounds, telegraph,
                    world.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY).count());
        } finally {
            primary.remove();
            adjacent.remove();
            far.remove();
            source.remove();
            viewer.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(elsewhere);
        }
    }

    private static void dispatch(SkillEffects.Cast cast, WizardMeteorEffects legacy, LivingEntity target,
                                 SkillConditions.Type type, double chance, ConditionStrikeProgram.Pair program) {
        if (cast.condition(target, type, chance, 60, 1) && program == null)
            legacyApplication(cast, legacy, target, type);
    }

    // 移植前の枝をテストだけに固定する。既存の隕石エンジンは双方で利用する。
    private static void legacyApplication(SkillEffects.Cast cast, WizardMeteorEffects meteors, LivingEntity target,
                                          SkillConditions.Type type) {
        if (!cast.present() || target.getInstance() != cast.instance()) return;
        Vec position = target.getPosition().asVec();
        if (type == SkillConditions.Type.BURNING) {
            var skill = cast.passive("wizard_burn_meteor_strike");
            if (skill != null && cast.player().getPosition().distanceSquared(position) <= 900 && cast.consume(skill))
                meteors.compactStrike(cast, position, 2.5, 1.5, 20, 0.75);
        }
        if (type == SkillConditions.Type.SHOCKED && cast.targeting().canHit(cast.instance(), target)) {
            var skill = cast.passive("wizard_lightning_strike");
            if (skill == null) return;
            double range = legacyValue(skill, "range", 30);
            if (cast.player().getPosition().distanceSquared(position) <= range * range && cast.consume(skill)) {
                var random = ThreadLocalRandom.current();
                Vec above = position.add(0, 6, 0);
                for (int index = 1; index <= 8; index++) {
                    double age = index / 8.0;
                    Vec below = index == 8 ? position : position.add(random.nextDouble(-0.65, 0.65),
                            (1 - age) * 6, random.nextDouble(-0.65, 0.65));
                    SkillVisuals.line(cast.instance(), above, below, 0.23, Particle.ELECTRIC_SPARK);
                    above = below;
                }
                SkillVisuals.ring(cast.instance(), position, 0.65, 14, Particle.ELECTRIC_SPARK);
                cast.sound(position, "entity.lightning_bolt.impact", 0.65f, 1.35f);
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING,
                        legacyValue(skill, "damageRatio", 1.5));
            }
        }
    }

    private static double legacyValue(Resolved definition, String key, double fallback) {
        var raw = definition.params().get(key);
        if (!(raw instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return fallback;
        double value = number.getAsDouble();
        return Double.isFinite(value) && value > 0 ? value : fallback;
    }

    private static void collect(List<SendablePacket> wire, int tick, List<Cue> sounds, List<Integer> telegraph) {
        if (wire.stream().anyMatch(p -> p instanceof ParticlePacket particle && particle.particle() == Particle.ELECTRIC_SPARK))
            telegraph.add(tick);
        wire.stream().filter(SoundEffectPacket.class::isInstance).map(SoundEffectPacket.class::cast)
                .forEach(p -> sounds.add(new Cue(p.soundEvent().key().asString(), tick, p.volume(), p.pitch(), p.origin().blockX(), p.origin().blockY(), p.origin().blockZ())));
        wire.clear();
    }

    private static Resolved bound(Trigger trigger, String mode) {
        var def = new JsonObject();
        def.addProperty("id", trigger.id());
        def.addProperty("implementationId", trigger.id());
        def.addProperty("resourceType", "MANA");
        def.addProperty("resourceCost", trigger == Trigger.BURNING ? 28 : 56);
        def.addProperty("cooldownTicks", 0);
        def.add("passive", JsonParser.parseString("{\"bindRequired\":true}"));
        if (trigger == Trigger.SHOCKED) def.add("params", JsonParser.parseString(switch (mode) {
            case "customMaster" -> "{\"range\":5,\"damageRatio\":3.2}";
            case "customRatio" -> "{\"range\":30,\"damageRatio\":3.2}";
            case "malformedMaster" -> "{\"range\":-1,\"damageRatio\":\"invalid\"}";
            default -> "{\"range\":30,\"damageRatio\":1.5}";
        }));
        return new SkillDefinition(def).resolve(new CharacterState.Skill(trigger.id(), 1, UUID.randomUUID(), 0, List.of()), ignored -> null);
    }

    private static LivingEntity mob(InstanceContainer instance, Pos position, int slot) throws Exception {
        var result = new LivingEntity(EntityType.ZOMBIE, new UUID(0, slot));
        result.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        result.setHealth(100);
        result.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        return result;
    }

    private static Player player(InstanceContainer instance, Pos at, List<SendablePacket> wire, int slot) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire != null && (packet instanceof SoundEffectPacket || packet instanceof ParticlePacket)) wire.add(packet);
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, slot), "Condition" + slot));
        player.setRespawnPoint(at);
        connection.setPlayer(player);
        player.setInstance(instance, at).get(5, TimeUnit.SECONDS);
        player.setHealth(20);
        return player;
    }
}
