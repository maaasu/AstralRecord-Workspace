package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.CrimsonDriveProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordmasterCrimsonDrivePilot;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.graalvm.polyglot.Engine;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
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

public class CompiledCrimsonDriveParityTest {
    private static final String JSON = """
            {"version":1,"operation":"safeDashWithFireLineAndKillReceipt",
             "tuning":{"range":6,"hitRadius":1.4,"maxTargets":6,"damageRatio":4,
                       "conditionChance":50,"conditionTicks":80},
             "cues":{"groundLift":0.9,"lineSpacing":0.25,"slashRadius":2.2,"slashHalfAngle":45,
                     "slashSteps":24,"slashHeight":-0.9,"killRingRadius":1.1,"killRingPoints":20,
                     "killVolume":0.9,"killPitch":1.8,"killCooldownTicks":1}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = CrimsonDriveProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"range":"bad","maxTargets":2.5,"hitRadius":0.75,"conditionChance":0,"conditionTicks":3}
            """).getAsJsonObject();
        assertEquals(new CrimsonDriveProgram.Tuning(6,.75,6,4,50,3), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("safeDashWithFireLineAndKillReceipt","other"), JSON.replace("\"slashSteps\":24","\"slashSteps\":0"),
                JSON.replace("\"killCooldownTicks\":1","\"killCooldownTicks\":0"),
                JSON.replace("\"maxTargets\":6","\"maxTargets\":2.5"),
                JSON.replace("\"conditionChance\":50","\"conditionChance\":0"))) {
            assertThrows(IOException.class, () -> CrimsonDriveProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesDashEndpointFireHitBurnCrestAndKillReceipt() throws Exception {
        var program = bundledProgram();
        for (String scenario : List.of("normal","cap","wall","noGround","bound","fireResistance","crest","resolved","kill")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            var expected = switch (scenario) {
                case "normal","fireResistance","kill" -> List.of("near","far");
                case "crest" -> List.of("near","far","near");
                case "cap","wall","resolved" -> List.of("near");
                default -> List.of();
            };
            assertEquals(scenario, expected, candidate.hits());
            assertEquals(scenario, scenario.equals("crest") ? 1 : 0, candidate.crestPayments());
            assertEquals(scenario, scenario.equals("kill") ? 1 : 0, candidate.result().cooldownOverrideTicks());
            if (scenario.equals("wall")) assertTrue(candidate.destination().z() < 12);
            if (scenario.equals("normal")) assertEquals(AT.z()+6,candidate.destination().z(),1e-8);
            if (scenario.equals("noGround") || scenario.equals("bound")) {
                assertFalse(candidate.result().accepted());
                assertEquals(AT.asVec(),candidate.destination());
                assertTrue(candidate.cues().isEmpty());
            } else assertTrue(candidate.result().accepted());
            if (scenario.equals("fireResistance")) assertEquals(80f, candidate.health().getFirst(), .001f);
            if (scenario.equals("normal")) assertEquals(List.of("near","far"), candidate.burns());
        }
    }

    /** 元のダッシュ、実着地からの攻撃、討伐時のCDを比較するテスト専用オラクル。 */
    private static SkillEffects.Execution oldCrimsonDrive(SkillEffects.Cast cast) {
        Vec from = cast.feet().add(0, 0.9, 0);
        Vec landing = SkillMovement.dash(cast, cast.positive("range", 6));
        if (landing == null) return SkillEffects.Execution.FAILED;
        Vec to = landing.add(0, 0.9, 0);
        Vec line = to.sub(from);
        Vec direction = line.normalize();
        boolean killed = false;
        for (var contact : cast.targeting().line(cast.instance(), from, direction, line.length(),
                cast.positive("hitRadius", 1.4), true).limit(cast.positiveInt("maxTargets", 6)).toList()) {
            var target = contact.entity();
            var hit = cast.strike(target,SkillDamage.Attack.MELEE,SkillDamage.Element.FIRE,cast.positive("damageRatio",4));
            if (hit.damaged()) cast.condition(target,SkillConditions.Type.BURNING,cast.positive("conditionChance",50),
                    cast.positiveInt("conditionTicks",80),1d,SkillDamage.Attack.MELEE);
            killed |= hit.killed();
        }
        SkillVisuals.line(cast.instance(), from, to, 0.25, Particle.FLAME);
        Vec horizontal = direction.withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i=0;i<=24;i++) {
            double step=i/24d;
            Vec arm=horizontal.rotateAroundY(Math.toRadians(-45+90*step)).mul(2.2);
            SkillVisuals.point(cast.instance(),to.add(arm).add(0,(step-0.5)*-0.9,0),Particle.FLAME);
        }
        if (!killed) return SkillEffects.Execution.ACCEPTED;
        cast.sound(to, "block.amethyst_block.chime", 0.9f, 1.8f);
        SkillVisuals.ring(cast.instance(), to, 1.1, 20, Particle.END_ROD);
        return new SkillEffects.Execution(true, 1);
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, List<String> burns, List<Object> cues, List<Float> health, int crestPayments,
                               Vec destination, SkillEffects.Execution result) {}

    private static Observation run(CrimsonDriveProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        if (!scenario.equals("noGround")) {
            for (int x=6;x<=12;x++) for (int z=6;z<=15;z++) world.setBlock(x,63,z,Block.STONE);
        }
        var player = player(world,cues);
        var near = target(world,AT.add(0,0,2));
        if (scenario.equals("kill")) near.setHealth(20);
        if (scenario.equals("bound")) player.setTag(SkillEffects.MOVEMENT_BLOCKED,true);
        var far = target(world,AT.add(0,0,5));
        var side = target(world,AT.add(2.2,0,4));
        var names = Map.of(near,"near",far,"far",side,"side");
        var chances = new ArrayList<String>();
        var payments = new AtomicInteger();
        var crest = new Resolved(JsonParser.parseString("""
                {"hitThreshold":1,"targetRange":10,"hitIntervalTicks":10,"damageRatio":0.35}
                """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        try {
            if (scenario.equals("wall")) for (int y=64;y<=66;y++) world.setBlock(8,y,12,Block.STONE);
            var params = new JsonObject();
            params.addProperty("conditionChance",100);
            if (scenario.equals("cap")) params.addProperty("maxTargets",1);
            if (scenario.equals("resolved")) {
                params.addProperty("range",2.5);
                params.addProperty("hitRadius",.4);
                params.addProperty("damageRatio",2.25);
                params.addProperty("conditionTicks",50);
            }
            var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(names.get(target));
                }
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    if (target != near) return Map.of();
                    if (scenario.equals("fireResistance")) return Map.of("FIRE_RESISTANCE",50d);
                    return Map.of();
                }
                @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type type) {
                    assertEquals(SkillConditions.Type.BURNING,type);
                    chances.add(names.get(target));
                }
                @Override public Resolved passive(Player owner, String id) {
                    return scenario.equals("crest") && id.equals("melee_dual_crest") ? crest : null;
                }
                @Override public boolean consume(Player owner, Map<Resource, Double> costs) {
                    payments.incrementAndGet();
                    return true;
                }
            };
            cues.clear();
            var forward = player.getPosition().direction().normalize();
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                    () -> true,ignored -> Map.of(),new SkillTargeting(names::containsKey),Set.of(),resources,
                    0,new MagicMigrationEffects(),"SWORD",() -> true);
            var result = program == null ? oldCrimsonDrive(cast) : CompiledCrimsonDriveEffect.execute(cast,program);
            assertEquals(0,payments.get());
            for (int i=0;i<4;i++) world.scheduler().processTick();
            return new Observation(List.copyOf(hits), List.copyOf(chances), List.copyOf(cues),
                    List.of(near.getHealth(),far.getHealth(),side.getHealth()),payments.get(),player.getPosition().asVec(),result);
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
    private static CrimsonDriveProgram bundledProgram() throws Exception {
        var name = "/dev/astralrecord/dev2/feature/scripting/seed/bundles/"
                + "e1263ab193e269affe8c434eff65c26a81a4c89d1337915bb6f4b5581ab09ddf.js";
        try (var stream = java.util.Objects.requireNonNull(CompiledCrimsonDriveParityTest.class.getResourceAsStream(name));
             var engine = Engine.create()) {
            byte[] bytes = stream.readAllBytes();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, CrimsonDriveProgram.ID, digest,
                    new String(bytes, StandardCharsets.UTF_8));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new SwordmasterCrimsonDrivePilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle("crimson-drive-parity", List.of(entry)));
        }
    }

}
