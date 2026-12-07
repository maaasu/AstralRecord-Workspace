package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.StormChainProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardStormChainPilot;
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
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledStormChainParityTest {
    private static final String JSON = """
            {"version":1,"operation":"aimedSequentialStormChain",
             "tuning":{"range":16,"hitRadius":0.5,"chainRadius":4,"damageRatio":2,
                       "conditionChance":70,"conditionTicks":120,"maxTargets":4},
             "cues":{"delayTicks":1,"missSpacing":0.30,"hopSpacing":0.25,"ringRadius":0.42,
                     "ringPoints":10,"hitVolume":0.55,"hitPitch":1.35}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = StormChainProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"range":"legacy-string","maxTargets":2.5,"chainRadius":6,"conditionChance":0,"conditionTicks":0}
            """).getAsJsonObject();
        assertEquals(new StormChainProgram.Tuning(16,.5,6,2,0,120,4), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("aimedSequentialStormChain","other"), JSON.replace("0.30","0"),
                JSON.replace("\"maxTargets\":4","\"maxTargets\":2.5"),
                JSON.replace("\"delayTicks\":1","\"delayTicks\":0"),
                JSON.replace("\"conditionChance\":70","\"conditionChance\":101"))) {
            assertThrows(IOException.class, () -> StormChainProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesDelayedChainAndMissToCurrentJava() throws Exception {
        var program = loadBundled();
        for (String scenario : List.of("chain","cap","zeroChance","wall","range","cancel","primaryGone","retainedAim")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            var expected = switch (scenario) {
                case "chain", "zeroChance" -> List.of("primary","second","third");
                case "retainedAim" -> List.of("primary","second","third");
                case "cap" -> List.of("primary","second");
                default -> List.of();
            };
            assertEquals(scenario, expected, candidate.hits());
            assertEquals(scenario, expected.size(), candidate.cues().stream().filter(Sound.class::isInstance).count());
            assertEquals(scenario, scenario.equals("zeroChance") ? List.of() : expected, candidate.shocks());
            if (scenario.equals("wall") || scenario.equals("range")) assertFalse(candidate.cues().isEmpty());
            if (scenario.equals("cancel") || scenario.equals("primaryGone")) assertTrue(candidate.cues().isEmpty());
        }
    }

    private static StormChainProgram loadBundled() throws Exception {
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(e -> e.id().equals(StormChainProgram.ID)).findFirst().orElseThrow();
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var load = new WizardStormChainPilot(engine, limits, ignored -> {});
            return worker.submit(() -> load.load(new ScriptBundle(bundle.fingerprint(), List.of(entry))))
                    .get(15, TimeUnit.SECONDS);
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, List<String> shocks, List<Object> cues, List<Float> health) {}

    private static Observation run(StormChainProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var shocks = new ArrayList<String>();
        var player = player(world,cues);
        var primary = target(world,AT.add(0,0,4));
        var second = target(world,AT.add(2.6,0,4.2));
        var third = target(world,AT.add(5.1,0,4.4));
        var names = Map.of(primary,"primary",second,"second",third,"third");
        try {
            if (scenario.equals("wall")) world.setBlock(8,65,10,Block.STONE);
            var params = new JsonObject();
            params.addProperty("conditionChance", scenario.equals("zeroChance") ? 0 : 100);
            if (scenario.equals("cap")) params.addProperty("maxTargets",2);
            if (scenario.equals("range")) params.addProperty("range",1);
            var stats = Map.of("ATTACK",20d,"INTELLIGENCE",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(names.get(target));
                }

                @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type type) {
                    assertEquals(SkillConditions.Type.SHOCKED, type);
                    shocks.add(names.get(target));
                }
            };
            cues.clear();
            var forward = player.getPosition().direction().normalize();
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(names::containsKey),Set.of(),resources,
                    0,new MagicMigrationEffects(),"",active::get);
            assertTrue(program == null ? WizardMigrationSpells.stormChain(cast) :
                    CompiledStormChainEffect.execute(cast,program).accepted());
            assertTrue(hits.isEmpty());
            assertTrue(cues.isEmpty());
            if (scenario.equals("cancel")) active.set(false);
            if (scenario.equals("primaryGone")) primary.remove();
            if (scenario.equals("retainedAim")) primary.teleport(AT.add(1.65,0,4)).get(5,TimeUnit.SECONDS);
            for (int i=0;i<3;i++) world.scheduler().processTick();
            return new Observation(List.copyOf(hits), List.copyOf(shocks), List.copyOf(cues),
                    List.of(primary.getHealth(),second.getHealth(),third.getHealth()));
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
