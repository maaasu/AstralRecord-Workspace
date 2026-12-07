package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.LightningBoltProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerLightningBoltPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.time.Duration;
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

public class CompiledLightningBoltParityTest {
    private static final String JSON = """
            {"version":1,"operation":"lightningProjectileAndShockedChain",
             "tuning":{"range":14,"damageRatio":1.74,"chainRadius":5,"chainDamageRatio":0.48,
                       "maxChainTargets":2,"projectileSpeed":2.8,"projectileHitRadius":0.45},
             "cues":{"primaryVolume":0.75,"primaryPitch":1.15,"chainVolume":0.55,"chainPitch":1.55,"lineSpacing":0.22}}
            """;
    private static final Pos AT = new Pos(8,64,8);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = LightningBoltProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"range":"legacy-string","maxChainTargets":2.5,"chainRadius":6,"chainDamageRatio":0.7,"projectileSpeed":0}
            """).getAsJsonObject();
        assertEquals(new LightningBoltProgram.Tuning(14,1.74,6,0.7,2,2.8,.45), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("lightningProjectileAndShockedChain","other"), JSON.replace("0.22","0"),
                JSON.replace("\"maxChainTargets\":2","\"maxChainTargets\":2.5"),
                JSON.replace("\"range\":14","\"range\":1e400"))) {
            assertThrows(IOException.class, () -> LightningBoltProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesChainFilteringAndProjectileLifecycleToCurrentJava() throws Exception {
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(e -> e.id().equals(LightningBoltProgram.ID)).findFirst().orElseThrow();
        LightningBoltProgram program;
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            program = new AdventurerLightningBoltPilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle(bundle.fingerprint(), List.of(entry)));
        }
        for (String scenario : List.of("chain","one","noShock","wall","range","cancel","blockedChain")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            int count = switch (scenario) {
                case "chain" -> 3;
                case "one", "blockedChain" -> 2;
                case "noShock" -> 1;
                default -> 0;
            };
            assertEquals(scenario, count, candidate.hits().size());
            assertEquals(scenario, count, candidate.cues().stream().filter(Sound.class::isInstance).count());
            if (count > 0) assertEquals("primary", candidate.hits().getFirst());
            if (scenario.equals("chain")) assertEquals(List.of("primary","near","far"), candidate.hits());
            if (scenario.equals("one")) assertEquals(List.of("primary","near"), candidate.hits());
            if (scenario.equals("blockedChain")) assertEquals(List.of("primary","far"), candidate.hits());
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, List<Object> cues, List<Float> health) {}

    private static Observation run(LightningBoltProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var player = player(world,cues);
        var primary = target(world,AT.add(0,0,4),true);
        var unshocked = target(world,AT.add(-1.3,0,3.5),false);
        var near = target(world,AT.add(2.55,0,3.8),!scenario.equals("noShock"));
        var far = target(world,AT.add(-3,0,4.3),!scenario.equals("noShock"));
        var names = Map.of(primary,"primary",unshocked,"unshocked",near,"near",far,"far");
        try {
            if (scenario.equals("wall")) world.setBlock(8,65,10,Block.STONE);
            if (scenario.equals("blockedChain")) {
                for (int y=64;y<=66;y++) for (int z=10;z<=13;z++) world.setBlock(9,y,z,Block.STONE);
            }
            var params = new JsonObject();
            if (scenario.equals("one")) params.addProperty("maxChainTargets",1);
            if (scenario.equals("range")) params.addProperty("range",1);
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
            if (program == null) lightningBolt(cast);
            else assertTrue(CompiledLightningBoltEffect.execute(cast,program).accepted());
            if (scenario.equals("cancel")) active.set(false);
            for (int i=0;i<12;i++) world.scheduler().processTick();
            return new Observation(List.copyOf(hits), List.copyOf(cues),
                    List.of(primary.getHealth(),unshocked.getHealth(),near.getHealth(),far.getHealth()));
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void lightningBolt(SkillEffects.Cast cast) {
        double range = cast.positive("range", 14);
        double ratio = cast.positive("damageRatio", 1.74);
        double radius = cast.positive("chainRadius", 5);
        double chainRatio = cast.positive("chainDamageRatio", 0.48);
        int limit = cast.positiveInt("maxChainTargets", 2);
        double speed = cast.positive("projectileSpeed", 2.8);
        double padding = cast.positive("projectileHitRadius", 0.45);
        SkillEffects.projectile(cast, range, speed, padding, Particle.ELECTRIC_SPARK, Particle.ELECTRIC_SPARK,
                (primary, impact) -> {
                    cast.hit(primary, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING, ratio);
                    cast.sound(impact, "entity.lightning_bolt.impact", 0.75f, 1.15f);
                    cast.targeting().radius(cast.instance(), impact, radius, Integer.MAX_VALUE).stream()
                            .filter(target -> target != primary && Boolean.TRUE.equals(target.getTag(SkillEffects.SHOCKED)))
                            .limit(limit)
                            .forEach(target -> {
                                Vec center = SkillTargeting.center(target);
                                SkillVisuals.line(cast.instance(), impact, center, 0.22, Particle.ELECTRIC_SPARK);
                                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING, chainRatio);
                                cast.sound(center, "entity.lightning_bolt.impact", 0.55f, 1.55f);
                            });
                }, null);
    }

    private static LivingEntity target(InstanceContainer world, Pos at, boolean shocked) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        if (shocked) mob.setTag(SkillEffects.SHOCKED,true);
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
