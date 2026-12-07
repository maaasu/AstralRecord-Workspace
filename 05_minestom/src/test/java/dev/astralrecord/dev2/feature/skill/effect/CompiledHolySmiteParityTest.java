package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.HolySmiteProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledHolySmiteParityTest {
    private static final String JSON = """
            {"version":1,"operation":"holySmitePillar",
             "pillar":{"durationTicks":20,"impactIntervalTicks":20,"maxTargets":1,"radius":1.5,
                       "pillarHeight":5,"damageRatio":0.5,"slashRingRadius":1},
             "weakness":{"weaknessChance":5,"weaknessDurationTicks":100,"weaknessStrength":1},
             "cues":{"idleInterval":4,"idleSpacing":0.45,"idleRingHeight":0.08,"idleRingRadius":1.15,
                     "idleRingPoints":24,"hitSpacing":0.30,"slashRingPoints":20}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void resolvesMasterAndRejectsMalformedOrUnboundedGuestPlans() throws Exception {
        var program = HolySmiteProgram.parse(JSON);
        var master = new JsonObject();
        master.addProperty("weaknessChance",0);
        master.addProperty("radius",4.0);
        master.addProperty("maxTargets",1.5);
        var plan = program.resolve(master);
        assertEquals(new HolySmiteProgram.Pillar(20,20,1,4.0,5,.5,1), plan.pillar());
        assertEquals(new HolySmiteProgram.Weakness(0,100,1), plan.weakness());
        for (var bad : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("holySmitePillar","wrong"), JSON.replace("\"impactIntervalTicks\":20","\"impactIntervalTicks\":0"),
                JSON.replace("\"maxTargets\":1","\"maxTargets\":1.5"),
                JSON.replace("\"weaknessChance\":5","\"weaknessChance\":101"),
                JSON.replace("\"hitSpacing\":0.30","\"hitSpacing\":0"))) {
            assertThrows(IOException.class, () -> HolySmiteProgram.parse(bad));
        }
    }

    @Test(timeout = 30_000) public void comparesSmiteLifecycleIncludingWeaknessWithoutDamage() throws Exception {
        var program = HolySmiteProgram.parse(JSON);
        for (var scenario : List.of("normal","blocked","zeroChance","wall","cancel","master","shieldImpact")) {
            var current = run(program, scenario, false);
            assertEquals(scenario, run(null, scenario, false), current);
            if (scenario.equals("blocked")) {
                assertEquals(100, current.health(), .0001);
                assertTrue(current.weakened());
                assertEquals(0, current.chaserLookups());
            }
            if (scenario.equals("normal") || scenario.equals("master") || scenario.equals("shieldImpact")) {
                assertTrue(current.health() < 100);
                assertTrue(current.weakened());
                assertTrue(current.chaserLookups() > 0);
            }
            if (scenario.equals("shieldImpact")) assertEquals(.70, current.defenseMultiplier(), 1e-12);
            else assertEquals(1.0, current.defenseMultiplier(), 1e-12);
            if (scenario.equals("wall") || scenario.equals("cancel")) assertEquals(100, current.health(), .0001);
            if (scenario.equals("zeroChance") || scenario.equals("wall") || scenario.equals("cancel"))
                assertFalse(current.weakened());
        }
    }

    @Test(timeout = 15_000) public void existingPaladinShieldPillarNeverUsesSmiteWeaknessOrChaser() throws Exception {
        var shield = run(null, "normal", true);
        assertTrue(shield.health() < 100);
        assertFalse(shield.weakened());
        assertEquals(0, shield.chaserLookups());
    }

    @Test(timeout = 15_000) public void holyControlMovesTheSameCompiledPillarAndExposureEndsWithIt() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x=5;x<=15;x++) for (int z=6;z<=12;z++) world.setBlock(x,63,z,Block.STONE);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"SmiteControl"));
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        var near = new LivingEntity(EntityType.ZOMBIE);
        var far = new LivingEntity(EntityType.ZOMBIE);
        near.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        near.setHealth(100);
        far.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        far.setHealth(100);
        near.setInstance(world,AT.add(-1,0,0)).get(5,TimeUnit.SECONDS);
        var move = AT.add(4,0,0);
        far.setInstance(world,move.add(1,0,0)).get(5,TimeUnit.SECONDS);
        var active = new AtomicBoolean(true);
        try {
            var params = new JsonObject();
            params.addProperty("weaknessChance",0);
            params.addProperty("durationTicks",8);
            params.addProperty("impactIntervalTicks",2);
            assertTrue(CompiledHolySmiteEffect.execute(controlFixtureCast(player,world,params,active,near,far),
                    HolySmiteProgram.parse(JSON),PaladinFields::startCompiledHolySmite).accepted());
            // 初回着弾後、次の着弾を待つ前にホーリーコントロールを使う。
            world.scheduler().processTick();
            assertTrue(near.getHealth() < 100);
            assertEquals(100,far.getHealth(),.0001);
            float nearAfterFirst = near.getHealth();
            player.teleport(move).get(5,TimeUnit.SECONDS);
            // テスト用の生PlayerはHP 1で生成される。HPコストとは独立して柱の移動を検証する。
            player.setHealth(20f);
            assertEquals(20f, player.getHealth(), .0001);
            var control = new JsonObject();
            control.addProperty("hpCost",1);
            control.addProperty("effectRadius",2);
            control.addProperty("mobDamageTakenIncrease",5);
            assertTrue(PaladinFields.holyControl(controlFixtureCast(player,world,control,active,near,far)).accepted());
            assertEquals(19f, player.getHealth(), .0001);
            for (int i=0;i<4;i++) world.scheduler().processTick();
            assertEquals(nearAfterFirst,near.getHealth(),.0001);
            assertTrue(far.getHealth() < 100);
            assertEquals(1.05,PaladinFields.damageTakenMultiplier(far),.0001);
            for (int i=0;i<8;i++) world.scheduler().processTick();
            assertEquals(1.0,PaladinFields.damageTakenMultiplier(far),.0001);
        } finally {
            active.set(false);
            PaladinFields.clear(player);
            world.scheduler().processTick();
            near.remove();
            far.remove();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Cast controlFixtureCast(Player player, net.minestom.server.instance.InstanceContainer world,
            JsonObject params, AtomicBoolean active, LivingEntity near, LivingEntity far) {
        var feet=player.getPosition().asVec();
        return new SkillEffects.Cast(player,world,feet,feet.add(0,player.getEyeHeight(),0),new Vec(0,0,1),new Vec(1,0,0),
                params,Map.of("ATTACK",20d,"ACCURACY",100d,"CRITICAL_RATE",0d),ignored -> {},ignored -> {},
                active::get,ignored -> Map.of(),new SkillTargeting(mob -> mob == near || mob == far),Set.of(),
                SkillEffects.Resources.NONE,0,new MagicMigrationEffects(),"HAMMER",active::get);
    }

    private record Observation(float health, boolean weakened, int chaserLookups, double defenseMultiplier, List<List<ParticlePacket>> frames) {}

    private static Observation run(HolySmiteProgram program, String scenario, boolean shield) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x=5;x<=13;x++) for (int z=5;z<=13;z++) world.setBlock(x,63,z,Block.STONE);
        var events = net.minestom.server.event.EventNode.all("smite-shield-independence");
        PaladinDefenseDebuffs.install(events);
        MinecraftServer.getGlobalEventHandler().addChild(events);
        var packets = new ArrayList<ParticlePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"SmiteTester"));
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        var target = new LivingEntity(EntityType.ZOMBIE);
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        target.setHealth(100);
        target.setInstance(world, AT.add(scenario.equals("wall") ? 2 : 1,0,0)).get(5,TimeUnit.SECONDS);
        if (scenario.equals("wall"))
            for (int z=7;z<=9;z++) for (int y=64;y<=66;y++) world.setBlock(9,y,z,Block.STONE);
        var stats = Map.of("ATTACK",20d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
        var params = new JsonObject();
        params.addProperty("weaknessChance",scenario.equals("zeroChance") ? 0 : 100);
        if (scenario.equals("wall")) params.addProperty("radius",3);
        if (scenario.equals("master")) {
            params.addProperty("durationTicks",9);
            params.addProperty("impactIntervalTicks",3);
            params.addProperty("damageRatio",.8);
            params.addProperty("pillarHeight",4);
        }
        var active = new AtomicBoolean(true);
        var chases = new AtomicInteger();
        var resources = new SkillEffects.Resources() {
            @Override public Map<String, Double> targetStats(LivingEntity mob) {
                return scenario.equals("blocked") ? Map.of("DAMAGE_REDUCTION_RATE",100d) : Map.of();
            }
            @Override public dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved passive(Player owner, String id) {
                if ("paladin_divine_chaser".equals(id)) chases.incrementAndGet();
                return null;
            }
        };
        try {
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    new Vec(0,0,1),new Vec(1,0,0),params,stats,ignored -> {},ignored -> {},active::get,
                    ignored -> Map.of(),new SkillTargeting(mob -> mob == target),Set.of(),resources,0,
                    new MagicMigrationEffects(),"HAMMER",active::get);
            packets.clear();
            if (scenario.equals("shieldImpact")) {
                assertTrue(CompiledShieldImpactParityTest.executeBundled(cast));
                assertEquals(.70, PaladinDefenseDebuffs.multiplier(target), 1e-12);
                assertFalse(SkillConditions.has(target, SkillConditions.Type.WEAKNESS));
            }
            if (shield) PaladinFields.shieldPillar(cast,20);
            else if (program == null) oldHolySmite(cast);
            else assertTrue(CompiledHolySmiteEffect.execute(cast,program,PaladinFields::startCompiledHolySmite).accepted());
            if (scenario.equals("cancel")) active.set(false);
            var frames = new ArrayList<List<ParticlePacket>>();
            for (int i=0;i<24;i++) {
                world.scheduler().processTick();
                frames.add(List.copyOf(packets));
                packets.clear();
            }
            return new Observation(target.getHealth(), SkillConditions.has(target,SkillConditions.Type.WEAKNESS),
                    chases.get(),PaladinDefenseDebuffs.multiplier(target),List.copyOf(frames));
        } finally {
            player.remove();
            target.remove();
            manager.unregisterInstance(world);
            MinecraftServer.getGlobalEventHandler().removeChild(events);
        }
    }

    /** 旧聖撃の効果だけを保持する試験専用オラクル。複数候補の抽選や移動は本番ホストの検証を分ける。 */
    private static void oldHolySmite(SkillEffects.Cast cast) {
        var feet = cast.player().getPosition().asVec();
        var ground = SkillTargeting.blockHit(cast.instance(), feet.add(0, 3, 0), new Vec(0, -19, 0));
        var center = ground == null ? feet : ground.position().add(0, 0.05, 0);
        int duration = cast.positiveInt("durationTicks", 20);
        int interval = cast.positiveInt("impactIntervalTicks", 20);
        int limit = cast.positiveInt("maxTargets", 1);
        double radius = cast.positive("radius", 1.5);
        double height = cast.positive("pillarHeight", 5);
        double ratio = cast.positive("damageRatio", 0.5);
        double slashRadius = cast.positive("slashRingRadius", 1);
        cast.repeat(duration, frame -> {
            if (frame % 4 == 0) {
                SkillVisuals.line(cast.instance(), center, center.add(0, height, 0), 0.45, Particle.END_ROD);
                SkillVisuals.ring(cast.instance(), center.add(0, 0.08, 0), 1.15, 24, Particle.WAX_ON);
            }
            if (frame % interval != 0) return;
            var candidates = new ArrayList<>(cast.targeting().sphere(cast.instance(), center, radius, Integer.MAX_VALUE, true));
            java.util.Collections.shuffle(candidates);
            for (var target : candidates.subList(0, Math.min(candidates.size(), limit))) {
                var position = target.getPosition().asVec();
                SkillVisuals.line(cast.instance(), position.add(0, height, 0), position, 0.30, Particle.END_ROD);
                SkillVisuals.ring(cast.instance(), position.add(0, height, 0), slashRadius, 20, Particle.WAX_ON);
                var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
                if (hit.evaded()) continue;
                cast.condition(target, SkillConditions.Type.WEAKNESS, cast.nonnegative("weaknessChance", 5),
                        cast.positiveInt("weaknessDurationTicks", 100), cast.positive("weaknessStrength", 1),
                        SkillDamage.Attack.MELEE);
                if (hit.damaged()) DefensiveMigrationEffects.chaseHolyHit(cast, target);
            }
        });
    }
}
