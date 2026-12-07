package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.AstralEdgeProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerAstralEdgePilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.graalvm.polyglot.Engine;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashSet;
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

public class CompiledAstralEdgeParityTest {
    private static final String JSON = """
            {"version":1,"operation":"sweepWithDelayedLiveThrust",
             "tuning":{"reach":5.5,"maxTargets":5,"sweepDamage":1.2,"thrustDamage":0.6,"energyRecoveryRatio":0.05},
             "sweep":{"frames":6,"halfAngle":55,"innerRadius":2.4,"middleRadius":3.9,"outerRadius":5.4,
                      "referenceReach":5.5,"points":5,"startVolume":1,"startPitch":1.05},
             "thrust":{"delayTicks":4,"spacing":0.38,"contactVolume":0.85,"contactPitch":1.2}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = AstralEdgeProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"reach":"bad","maxTargets":2.5,"damageRatios":[1.5,0],"energyRecoveryRatio":2}
            """).getAsJsonObject();
        assertEquals(new AstralEdgeProgram.Tuning(5.5,5,1.5,.6,1), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("sweepWithDelayedLiveThrust","other"), JSON.replace("\"frames\":6","\"frames\":0"),
                JSON.replace("\"innerRadius\":2.4","\"innerRadius\":4"),
                JSON.replace("\"delayTicks\":4","\"delayTicks\":0"))) {
            assertThrows(IOException.class, () -> AstralEdgeProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesSweepBudgetAndDelayedThrust() throws Exception {
        var program = loadBundled();
        for (String scenario : List.of("normal","cap","wall","policy","invulnerable","movedCaster","cancel","resolved")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            int expected = switch (scenario) {
                case "normal","movedCaster","resolved" -> 4;
                case "policy","invulnerable" -> 3;
                case "cap" -> 2;
                default -> 0;
            };
            assertEquals(scenario, expected, candidate.hits().size());
            assertEquals(scenario, expected, candidate.recovered().size());
            if (scenario.equals("resolved")) assertEquals(List.of(1d,1d,1d,1d), candidate.recovered());
            if (scenario.equals("normal")) assertEquals(List.of("other","primary","other","primary"), candidate.hits());
        }
    }

    private static AstralEdgeProgram loadBundled() throws Exception {
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(e -> e.id().equals(AstralEdgeProgram.ID)).findFirst().orElseThrow();
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var loader = new AdventurerAstralEdgePilot(engine, limits, ignored -> {});
            return worker.submit(() -> loader.load(new ScriptBundle(bundle.fingerprint(), List.of(entry))))
                    .get(15, TimeUnit.SECONDS);
        }
    }

    /** 現行Javaと完全比較する試験専用オラクル。 */
    private static void oldAstralEdge(SkillEffects.Cast cast) {
        double reach = cast.positive("reach", 5.5);
        int limit = cast.positiveInt("maxTargets", 5);
        double sweepDamage = cast.ratioAt("damageRatios", 0, 1.2);
        double thrustDamage = cast.ratioAt("damageRatios", 1, 0.6);
        double energyRecovery = Math.min(1, cast.positive("energyRecoveryRatio", 0.05));
        Set<UUID> hitIds = new HashSet<>();
        int frames = 6;
        double[] sweepRadii = {2.4, 3.9, 5.4};
        cast.repeat(frames, frame -> {
            double start = 55 - 110.0 * frame / frames;
            double end = 55 - 110.0 * (frame + 1) / frames;
            for (double radius : sweepRadii) {
                SkillVisuals.arc(cast.instance(), cast.eye(), cast.forward(), cast.right(), radius * reach / 5.5,
                        start, end, 5, Particle.CRIT);
            }
            List<LivingEntity> targets = cast.targeting().arc(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    reach, start, end, limit);
            for (LivingEntity target : targets) {
                if (hitIds.size() >= limit) break;
                if (!hitIds.add(target.getUuid())) continue;
                if (cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, sweepDamage)) {
                    cast.recoverEnergyRatio().accept(energyRecovery);
                }
                cast.sound(SkillTargeting.center(target), "entity.player.attack.crit", 0.85f, 1.2f);
                cast.later(4, () -> thrust(cast, target, thrustDamage, energyRecovery));
            }
        });
        cast.sound(cast.eye(), "entity.player.attack.sweep", 1, 1.05f);
    }

    private static void thrust(SkillEffects.Cast cast, LivingEntity target, double ratio, double energyRecovery) {
        if (!cast.targeting().canHit(cast.instance(), target)) return;
        Vec eye = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        Vec impact = SkillTargeting.center(target);
        SkillVisuals.line(cast.instance(), eye, impact, 0.38, Particle.SWEEP_ATTACK);
        if (cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio)) {
            cast.recoverEnergyRatio().accept(energyRecovery);
        }
        cast.sound(impact, "entity.player.attack.crit", 0.85f, 1.2f);
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, List<Double> recovered, List<Object> cues, List<Float> health) {}

    private static Observation run(AstralEdgeProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var player = player(world,cues);
        var primary = target(world, AT.add(0,0,3));
        var other = target(world, AT.add(-1.4,0,3));
        var outside = target(world, AT.add(0,0,-2.5));
        var names = Map.of(primary,"primary",other,"other",outside,"outside");
        var recovered = new ArrayList<Double>();
        var permitPrimary = new AtomicBoolean(true);
        try {
            if (scenario.equals("wall")) {
                for (int x=6;x<=9;x++) for (int y=64;y<=66;y++) world.setBlock(x,y,10,Block.STONE);
            }
            var params = new JsonObject();
            if (scenario.equals("cap")) params.addProperty("maxTargets",1);
            if (scenario.equals("resolved")) params = JsonParser.parseString("""
                    {"damageRatios":[1.5,0.75],"energyRecoveryRatio":2}
                    """).getAsJsonObject();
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
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,recovered::add,ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(target -> names.containsKey(target)
                            && (target != primary || permitPrimary.get())),Set.of(),resources,
                    0,new MagicMigrationEffects(),"",active::get);
            if (program == null) oldAstralEdge(cast);
            else assertTrue(CompiledAstralEdgeEffect.execute(cast,program).accepted());
            if (scenario.equals("cancel")) active.set(false);
            for (int i=0;i<16;i++) {
                if (i == 4) {
                    if (scenario.equals("policy")) permitPrimary.set(false);
                    if (scenario.equals("invulnerable")) primary.setInvulnerable(true);
                    if (scenario.equals("movedCaster")) player.teleport(AT.add(3,0,0)).get(5,TimeUnit.SECONDS);
                }
                world.scheduler().processTick();
            }
            return new Observation(List.copyOf(hits), List.copyOf(recovered), List.copyOf(cues),
                    List.of(primary.getHealth(),other.getHealth(),outside.getHealth()));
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
