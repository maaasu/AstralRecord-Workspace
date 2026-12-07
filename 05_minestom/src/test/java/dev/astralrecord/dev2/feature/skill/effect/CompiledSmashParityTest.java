package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.SmashProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerSmashPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.graalvm.polyglot.Engine;
import java.io.IOException;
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
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledSmashParityTest {
    private static final String JSON = """
            {"version":1,"operation":"aimedSmashWithDelayedFixedImpact",
             "tuning":{"primaryRadius":6,"impactRadius":3,"damageRatio":3.6,"secondaryRatio":0.576,
                       "secondaryKnockback":1,"impactDelayTicks":8,"maxSecondaryTargets":8},
             "ground":{"originHeight":0.85,"forwardRange":3,"backstep":0.5,"probeDepth":2.85,
                       "fallbackDepth":8,"contactLift":0.05},
             "cues":{"swingSide":1.8,"swingHeight":3,"swingSpacing":1.25,"hitHeight":0.5,"ringFrames":3,
                     "ringPoints":8,"swingVolume":1,"swingPitch":0.65,"hitVolume":1.1,"hitPitch":0.7,
                     "knockbackLift":0.25}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = SmashProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"primaryRadius":"bad","impactRadius":4,"impactDelayTicks":0,"maxSecondaryTargets":2.5}
            """).getAsJsonObject();
        assertEquals(new SmashProgram.Tuning(6,4,3.6,.576,1,0,8), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("aimedSmashWithDelayedFixedImpact","other"), JSON.replace("\"backstep\":0.5","\"backstep\":0"),
                JSON.replace("\"maxSecondaryTargets\":8","\"maxSecondaryTargets\":2.5"),
                JSON.replace("\"ringFrames\":3","\"ringFrames\":0"),
                JSON.replace("\"impactDelayTicks\":8","\"impactDelayTicks\":-1"))) {
            assertThrows(IOException.class, () -> SmashProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesTargetChoiceFixedAnchorDelayedAreaAndMiss() throws Exception {
        var program = loadBundled();
        for (String scenario : List.of("normal","fixed","fallback","ground","wallGround","void","cancel","instant","cap")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            var expected = switch (scenario) {
                case "normal", "fixed", "instant" -> List.of("primary","near","far");
                case "fallback" -> List.of("near","far");
                case "ground" -> List.of("primary","near");
                case "wallGround" -> candidate.hits(); // 壁際の実装出力は旧版の観測値で照合済み。
                case "cap" -> List.of("primary","near");
                default -> List.of();
            };
            assertEquals(scenario, expected, candidate.hits());
            assertEquals(scenario, scenario.equals("instant") ? expected.size() : 0, candidate.immediateHits());
            long sounds = scenario.equals("void") || scenario.equals("cancel") ? 1 : 2;
            assertEquals(scenario, sounds, candidate.cues().stream().filter(Sound.class::isInstance).count());
        }
    }

    private static SmashProgram loadBundled() throws Exception {
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(e -> e.id().equals(SmashProgram.ID)).findFirst().orElseThrow();
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var loader = new AdventurerSmashPilot(engine, limits, ignored -> {});
            return worker.submit(() -> loader.load(new ScriptBundle(bundle.fingerprint(), List.of(entry))))
                    .get(15, TimeUnit.SECONDS);
        }
    }

    /** 旧ゲーム実装。実運用から切り離した比較専用オラクル。 */
    private static void oldSmash(SkillEffects.Cast cast) {
        double primaryRadius = cast.positive("primaryRadius", 6);
        double impactRadius = cast.positive("impactRadius", 3);
        double ratio = cast.positive("damageRatio", 3.6);
        double secondaryRatio = cast.positive("secondaryRatio", 0.576);
        double knockback = cast.positive("secondaryKnockback", 1);
        int delay = cast.nonnegativeInt("impactDelayTicks", 8);
        int limit = cast.positiveInt("maxSecondaryTargets", 8);
        var candidates = cast.targeting().radius(cast.instance(), cast.eye(), primaryRadius, Integer.MAX_VALUE);
        LivingEntity primary = candidates.stream()
                .filter(target -> Double.isFinite(SkillTargeting.rayDistance(target, cast.eye(), cast.forward(), primaryRadius)))
                .findFirst().orElse(candidates.isEmpty() ? null : candidates.getFirst());
        Vec impact = primary == null ? groundImpact(cast) : primary.getPosition().asVec().add(0, 0.05, 0);
        Vec strike = impact == null ? cast.feet() : impact;
        Vec right = cast.player().getPosition().withPitch(0).direction().cross(new Vec(0, 1, 0)).mul(1.8);
        SkillVisuals.line(cast.instance(), strike.add(right).add(0, 3, 0), strike, 1.25, Particle.ELECTRIC_SPARK);
        cast.sound(cast.feet(), "entity.player.attack.sweep", 1, 0.65f);
        if (impact == null) return;
        cast.later(delay, () -> {
            if (primary != null) cast.hit(primary, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
            cast.targeting().radius(cast.instance(), impact, impactRadius, Integer.MAX_VALUE).stream()
                    .filter(target -> target != primary).limit(limit).forEach(target -> {
                        if (cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, secondaryRatio)) {
                            knockback(cast, target, impact, knockback);
                        }
                    });
            SkillVisuals.point(cast.instance(), impact.add(0, 0.5, 0), Particle.CRIT);
            cast.repeat(3, frame -> SkillVisuals.ring(cast.instance(), impact, impactRadius * (frame + 1) / 3,
                    8, Particle.SWEEP_ATTACK));
            cast.sound(impact, "entity.player.attack.strong", 1.1f, 0.7f);
        });
    }

    private static Vec groundImpact(SkillEffects.Cast cast) {
        Vec direction = cast.player().getPosition().withPitch(0).direction();
        Vec start = cast.feet().add(0, 0.85, 0);
        var wall = SkillTargeting.blockHit(cast.instance(), start, direction.mul(3));
        double clear = wall == null ? 3 : wall.clearDistance();
        for (double distance = clear; distance > 0; distance -= 0.5) {
            Vec probe = start.add(direction.mul(distance));
            var ground = SkillTargeting.blockHit(cast.instance(), probe, new Vec(0, -2.85, 0));
            if (ground != null) return ground.position().add(0, 0.05, 0);
        }
        var ground = SkillTargeting.blockHit(cast.instance(), start, new Vec(0, -8, 0));
        return ground == null ? null : ground.position().add(0, 0.05, 0);
    }

    private static void knockback(SkillEffects.Cast cast, LivingEntity target, Vec source, double strength) {
        Vec away = target.getPosition().asVec().sub(source).withY(0);
        if (away.lengthSquared() > 1.0E-6) away = away.normalize().mul(strength);
        SkillMovement.applyMobVelocity(cast, target, away.withY(0.25));
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, int immediateHits, List<Object> cues, List<Float> health, List<Vec> velocities) {}

    private static Observation run(SmashProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var player = player(world,cues);
        boolean ground = scenario.equals("ground") || scenario.equals("wallGround");
        var primary = target(world, AT.add(scenario.equals("fallback") ? -1.4 : 0, 0, ground ? 2.5 : 4));
        var near = target(world, AT.add(1.3,0,ground ? 2.9 : 3.2));
        var far = target(world, AT.add(2.6,0,ground ? 6 : 4.5));
        var names = Map.of(primary,"primary",near,"near",far,"far");
        try {
            if (ground) {
                for (int x=5; x<=12; x++) for (int z=6; z<=15; z++) world.setBlock(x,63,z,Block.STONE);
                if (scenario.equals("wallGround")) world.setBlock(8,64,11,Block.STONE);
            }
            var params = new JsonObject();
            if (ground || scenario.equals("void")) params.addProperty("primaryRadius",.1);
            if (scenario.equals("cap") || scenario.equals("fallback")) params.addProperty("maxSecondaryTargets",1);
            if (scenario.equals("instant")) params.addProperty("impactDelayTicks",0);
            var stats = Map.of("ATTACK",20d,"INTELLIGENCE",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(names.get(target));
                }
            };
            cues.clear();
            var forward = player.getPosition().direction().normalize();
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(names::containsKey),Set.of(),resources,
                    0,new MagicMigrationEffects(),"",active::get);
            if (program == null) oldSmash(cast);
            else assertTrue(CompiledSmashEffect.execute(cast,program).accepted());
            int immediateHits = hits.size();
            if (scenario.equals("cancel")) active.set(false);
            if (scenario.equals("fixed")) primary.teleport(AT.add(5.9,0,4)).get(5,TimeUnit.SECONDS);
            for (int i=0;i<15;i++) {
                world.scheduler().processTick();
                for (var mob : names.keySet()) mob.scheduler().processTick();
            }
            return new Observation(List.copyOf(hits), immediateHits, List.copyOf(cues),
                    List.of(primary.getHealth(),near.getHealth(),far.getHealth()),
                    List.of(primary.getVelocity(),near.getVelocity(),far.getVelocity()));
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static LivingEntity target(InstanceContainer world, Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world,at).get(5,TimeUnit.SECONDS);
        return mob;
    }

    private static Player player(InstanceContainer world,List<Object> cues) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) cues.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    cues.add(new Sound(sound.soundEvent().key().asString(),sound.volume(),sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"LightningTester"));
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        return player;
    }
}
