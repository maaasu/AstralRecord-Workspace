package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.GaleReaperProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordmasterGaleReaperPilot;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.scripting.RiposteProgram;
import dev.astralrecord.dev2.feature.scripting.SereneMendProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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

public final class CompiledGaleReaperParityTest {
    private static final String JSON = """
            {"version":1,"operation":"safeDashWithNeutralLineAndDirectKillReceipt","strike":{"range":"range","padding":"hitRadius","limit":"maxTargets","damage":"damageRatio"},"track":{"height":0.9,"spacing":0.23},"slash":{"radius":2.2,"halfAngle":65,"segments":12,"bands":2,"bandHeight":0.14},"finish":{"policy":"directKill","cooldownTicks":1,"ringRadius":1.1,"ringPoints":24},"sound":{"arrivalVolume":0.85,"arrivalPitch":1.3,"slashVolume":0.8,"slashPitch":0.9,"killVolume":0.9,"killPitch":1.8}}
            """;
    private static final String SERENE = """
            {"version":1,"operation":"healAndPrepareRiposte",
             "recovery":{"health":"healHpRatio","bonusHealth":"riposteHealHpRatio","energy":"energyRecovery","gain":"riposteGain"},
             "rings":{"centerHeight":0.3,"frames":4,"interval":3,"heightStep":0.35,"baseRadius":1.2,"radiusStep":0.18,"points":28},
             "sound":{"volume":1,"reinforcedPitch":1.5,"normalPitch":0.9}}
            """;
    private static final String REVENGE = """
            {"version":1,"operation":"spendRiposteThenCone",
             "strike":{"range":"range","angle":"angle","limit":"maxTargets","damage":"damageRatio","multiplier":"riposteMultiplier"},
             "cooldown":{"policy":"onEmpoweredDamage","first":"swordmaster_gale_reaper","second":"swordmaster_crimson_drive"},
             "finish":{"radius":0.8,"points":16},"sound":{"volume":0.8,"empoweredPitch":1.6,"normalPitch":1.1}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);
    private static final Map<String, Double> STATS = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,
            "CRITICAL_RATE",0d,"MAX_ENERGY",40d);

    @Test public void validatesTypedPlanAndPreservesMasterResolution() throws Exception {
        var program = GaleReaperProgram.parse(JSON);
        var plan = program.resolve(JsonParser.parseString("""
             {"range":4.2,"hitRadius":0.6,"maxTargets":2,"damageRatio":4.4}
             """).getAsJsonObject());
        assertEquals(4.2,plan.range(),0);
        assertEquals(.6,plan.padding(),0);
        assertEquals(2,plan.limit());
        assertEquals(4.4,plan.damage(),0);
        assertEquals(1,plan.finish().cooldownTicks());
        var malformed = program.resolve(JsonParser.parseString("""
             {"range":0,"hitRadius":"1","maxTargets":2.5,"damageRatio":0}
             """).getAsJsonObject());
        assertEquals(7,malformed.range(),0);
        assertEquals(1.25,malformed.padding(),0);
        assertEquals(6,malformed.limit());
        assertEquals(3.4,malformed.damage(),0);
        for (var invalid : List.of(JSON+"{}",JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("\"cooldownTicks\":1","\"cooldownTicks\":2"),
                JSON.replace("\"policy\":\"directKill\"","\"policy\":\"anything\""),
                JSON.replace("\"segments\":12","\"segments\":0"))) {
            assertThrows(IOException.class,() -> GaleReaperProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void matchesPathNeutralHitTimingEnergyAndCooldownIntegration() throws Exception {
        var program = bundledProgram();
        for (var mode : List.of("normal","kill","crestKill","wall","noGround","bound","cancelled","cap",
                "resolved","resistance","noTarget","revenge","unheld")) {
            var result = run(program,mode);
            assertEquals(mode,run(null,mode),result);
            boolean failed = Set.of("noGround","bound","cancelled").contains(mode);
            assertEquals(mode,failed ? SkillCasting.Result.FAILED : SkillCasting.Result.ACCEPTED,result.casting());
            assertEquals(mode,failed ? 40 : 24,result.energy(),0);
            assertEquals(mode,failed ? 0 : mode.equals("kill") ? 1 : 100,result.cooldown());
            assertEquals(mode,mode.equals("kill") ? 1 : 0,result.receipt().cooldownOverrideTicks());
            var expected = switch (mode) {
                case "normal","kill","resistance","revenge","unheld" -> List.of("near","far");
                case "crestKill" -> List.of("near","far","near");
                case "wall","cap","resolved" -> List.of("near");
                default -> List.of();
            };
            assertEquals(mode,expected,result.hits().stream().map(Hit::target).toList());
            if (failed) {
                assertEquals(AT.asVec(),result.position());
                assertTrue(result.cues().isEmpty());
            }
            if (mode.equals("normal")) assertEquals(AT.z()+7,result.position().z(),1e-9);
            if (mode.equals("wall")) assertTrue(result.position().z() < 12);
            if (mode.equals("resistance")) assertEquals(83,result.nearHp(),.001);
            if (mode.equals("kill") || mode.equals("crestKill")) assertTrue(result.hits().getLast().defeated()
                    || result.hits().getFirst().defeated());
            if (mode.equals("revenge")) {
                assertEquals(List.of(GaleReaperProgram.ID,"swordmaster_crimson_drive"),result.resets());
                assertEquals(0,result.remainingAfterRevenge());
            }
        }
    }

    private record Hit(String target, boolean defeated) {}
    private record Sound(String key, float volume, float pitch) {}
    private record Observation(SkillCasting.Result casting, SkillEffects.Execution receipt, double energy, long cooldown,
                               Vec position, List<Hit> hits, List<Object> cues, float nearHp,
                               List<String> resets, long remainingAfterRevenge) {}

    private static Observation run(GaleReaperProgram program, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        if (!mode.equals("noGround")) for (int x=6;x<=12;x++) {
            for (int z=6;z<=15;z++) world.setBlock(x,63,z,Block.STONE);
        }
        if (mode.equals("wall")) for (int y=64;y<=66;y++) world.setBlock(8,y,12,Block.STONE);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<Hit>();
        var resets = new ArrayList<String>();
        var player = player(world,cues);
        var near = target(world,AT.add(0,0,2));
        var far = target(world,AT.add(0,0,5.5));
        var side = target(world,AT.add(2.2,0,4));
        var names = Map.of(near,"near",far,"far",side,"side");
        var casting = new SkillCasting();
        if (mode.equals("kill")) near.setHealth(20);
        if (mode.equals("crestKill")) near.setHealth(36);
        if (mode.equals("bound")) player.setTag(SkillEffects.MOVEMENT_BLOCKED,true);

        var seijaku = new Resolved(new JsonObject(),Map.of(),Set.of(),0,0,Map.of());
        try {
            var params = new JsonObject();
            if (mode.equals("cap")) params.addProperty("maxTargets",1);
            if (mode.equals("resolved")) {
                params.addProperty("range",2.5);
                params.addProperty("hitRadius",.4);
                params.addProperty("damageRatio",2.25);
            }
            var resources = new SkillEffects.Resources() {
                @Override public Map<String,Double> targetStats(LivingEntity target) {
                    return mode.equals("resistance") && target == near ? Map.of("NONE_RESISTANCE",50d) : Map.of();
                }
                @Override public void hit(Player source,LivingEntity target,float amount,double damage,boolean critical,boolean defeated) {
                    hits.add(new Hit(names.get(target),defeated));
                }
                @Override public Resolved passive(Player source,String id) {
                    if (mode.equals("revenge") && id.equals("swordmaster_seijaku_issen")) return seijaku;
                    return null;
                }
                @Override public boolean consume(Player source,Map<Resource,Double> cost) {
                    assertEquals(Map.of(Resource.ENERGY, 2d), cost);
                    return true;
                }
                @Override public void clearCooldown(Player source,String id) { resets.add(id); casting.clearCooldown(id); }
            };
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,0,1),new Vec(1,0,0),params,STATS,ignored -> {},ignored -> {},
                    () -> !mode.equals("cancelled"),ignored -> Map.of(),new SkillTargeting(victim ->
                    !mode.equals("noTarget") && names.containsKey(victim)),Set.of(),resources,1,
                    new MagicMigrationEffects(),"SWORD",() -> !mode.equals("unheld"),
                    id -> resources.passive(player, id), null, DualCrestParityFixture.events(player, mode.equals("crestKill")));
            DualCrestParityFixture.prime(cast, near);
            if (mode.equals("revenge")) {
                assertTrue(MeleeMigrationEffects.executeSereneMend(cast,SereneMendProgram.parse(SERENE)).accepted());
                casting.startCooldown("swordmaster_crimson_drive",80);
            }
            cues.clear();
            casting.tick(player,STATS,null);
            var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"swordmaster_gale_reaper","implementationId":"swordmaster_gale_reaper"}
                """).getAsJsonObject());
            var resolved = new Resolved(params,Map.of(),Set.of(),0,100,Map.of(Resource.ENERGY,16d));
            var receipt = new AtomicReference<SkillEffects.Execution>();
            var result = casting.start(player,definition,resolved,STATS,() -> true,() -> {
                var value = program == null ? oldGaleReaper(cast) : CompiledGaleReaperEffect.execute(cast,program);
                receipt.set(value);
                return value;
            },ignored -> {});
            long cooldown = casting.remaining(GaleReaperProgram.ID);
            var shown = List.copyOf(cues);
            var landing = player.getPosition().asVec();
            if (mode.equals("crestKill")) for (int i=0;i<4;i++) world.scheduler().processTick();
            var recorded = List.copyOf(hits);
            float nearHp = near.getHealth();
            if (mode.equals("revenge")) {
                var revenge = new SkillEffects.Cast(player,world,landing,landing.add(0,1.62,0),
                        new Vec(0,0,-1),new Vec(-1,0,0),new JsonObject(),STATS,ignored -> {},ignored -> {},
                        () -> true,ignored -> Map.of(),new SkillTargeting(victim -> victim == far),Set.of(),
                        resources,1,new MagicMigrationEffects(),"SWORD",() -> true);
                assertTrue(MeleeMigrationEffects.executeRiposte(revenge,
                        RiposteProgram.parse(RiposteProgram.REVENGE_ID,REVENGE)).accepted());
                assertEquals(0,casting.remaining("swordmaster_crimson_drive"));
            }
            return new Observation(result,receipt.get(),casting.vitals().energy(),cooldown,landing,recorded,shown,
                    nearHp,List.copyOf(resets),casting.remaining(GaleReaperProgram.ID));
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 旧実装が通常経路から外れた後も使用する比較専用オラクル。 */
    private static SkillEffects.Execution oldGaleReaper(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        Vec destination = SkillMovement.dash(cast,cast.positive("range",7));
        if (destination == null) return SkillEffects.Execution.FAILED;
        Vec start = cast.feet().add(0,.9,0);
        Vec end = destination.add(0,.9,0);
        Vec direction = end.sub(start).normalize();
        boolean defeated = false;
        for (var hit : cast.targeting().line(cast.instance(),start,direction,start.distance(end),
                cast.positive("hitRadius",1.25),false).limit(cast.positiveInt("maxTargets",6)).toList()) {
            defeated |= cast.strike(hit.entity(),SkillDamage.Attack.MELEE,SkillDamage.Element.NONE,
                    cast.positive("damageRatio",3.4)).killed();
        }
        SkillVisuals.line(cast.instance(),start,end,.23,Particle.SWEEP_ATTACK);
        cast.sound(end,"entity.player.attack.strong",.85f,1.3f);
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0,0,1);
        Vec right = new Vec(-forward.z(),0,forward.x());
        for (int band=0;band<2;band++) for (int sample=0;sample<=12;sample++) {
            double angle = Math.toRadians(-65 + sample * 130d / 12);
            Vec offset = forward.mul(Math.cos(angle) * 2.2).add(right.mul(Math.sin(angle) * 2.2));
            SkillVisuals.point(cast.instance(),end.add(offset).add(0,band * .14,0),Particle.SWEEP_ATTACK);
        }
        cast.sound(end,"entity.player.attack.sweep",.8f,.9f);
        if (!defeated) return SkillEffects.Execution.ACCEPTED;
        SkillVisuals.ring(cast.instance(),end,1.1,24,Particle.CRIT);
        cast.sound(end,"block.amethyst_block.chime",.9f,1.8f);
        return new SkillEffects.Execution(true,1);
    }

    private static LivingEntity target(InstanceContainer world,Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world,at).get(5,TimeUnit.SECONDS);
        return mob;
    }

    private static DualCrestParityFixture.TimedPlayer player(InstanceContainer world,List<Object> cues) throws Exception {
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
        var player = new DualCrestParityFixture.TimedPlayer(connection,new GameProfile(UUID.randomUUID(),"GaleTester"));
        player.setRespawnPoint(AT);
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        player.setHealth(20);
        return player;
    }
    private static GaleReaperProgram bundledProgram() throws Exception {
        var path = "/dev/astralrecord/dev2/feature/scripting/seed/bundles/"
                + "509966998ab25450941f27483e1ff768020f80f58caf3be1c8f01d04e32a20b0.js";
        try (var stream = java.util.Objects.requireNonNull(CompiledGaleReaperParityTest.class.getResourceAsStream(path));
             var engine = Engine.create()) {
            byte[] bytes = stream.readAllBytes();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, GaleReaperProgram.ID, digest,
                    new String(bytes, StandardCharsets.UTF_8));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new SwordmasterGaleReaperPilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle("gale-reaper-parity", List.of(entry)));
        }
    }

}
