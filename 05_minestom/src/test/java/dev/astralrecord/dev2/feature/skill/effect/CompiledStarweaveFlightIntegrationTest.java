package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.StarweaveFollowupProgram;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledStarweaveFlightIntegrationTest {
    private static final StarweaveFollowupProgram.Plan PLAN =
            new StarweaveFollowupProgram.Plan(30, 6, .8, .4, 120);
    private static final SkillDefinition.Resolved BOUND =
            new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 120,
                    Map.of(SkillDefinition.Resource.ENERGY, 0d));

    @Test public void hitsTheOriginalLivingMobAtTickSixWithoutSecondarySkillHooks() {
        try (var scene = new Scenario()) {
            float before = scene.target.getHealth();
            assertTrue(scene.launch());
            scene.tick(5);
            assertEquals(before, scene.target.getHealth(), 0);
            scene.tick(1);
            assertTrue(scene.target.getHealth() < before);
            assertEquals(1, scene.hits);
            scene.tick(30);
            assertEquals(1, scene.hits);
            assertFalse(scene.launch());
        }
    }

    @Test public void wallOrInvalidatedEpochStopsRealDamageButDoesNotRefundCooldown() {
        for (boolean wall : new boolean[]{false, true}) {
            try (var scene = new Scenario()) {
                float before = scene.target.getHealth();
                assertTrue(scene.launch());
                scene.tick(2);
                if (wall) scene.wall(Block.STONE);
                else scene.epoch++;
                scene.tick(6);
                assertEquals(before, scene.target.getHealth(), 0);
                assertEquals(0, scene.hits);
                scene.wall(Block.AIR);
                scene.tick(111);
                assertFalse(scene.launch());
                scene.tick(1);
                assertTrue(scene.launch());
            }
        }
    }

    @Test public void ordinaryBowUsesOnlyThePinnedPlanWithoutJavaFallback() {
        try (var scene = new Scenario()) {
            float before = scene.target.getHealth();
            var noApproval = RangedNormalBow.prepare(scene.cast, id -> { throw new AssertionError(id); });
            noApproval.hit(scene.target, true);
            scene.tick(6);
            assertEquals(before, scene.target.getHealth(), 0);

            var missed = RangedNormalBow.prepare(scene.cast, id -> { throw new AssertionError(id); });
            missed.compiledStarweave(PLAN, () -> true, (owner, target, a, total, crit, dead) ->
                    { throw new AssertionError("A missed primary arrow launched a follow-up"); });
            missed.hit(scene.target, false);
            scene.tick(6);
            assertEquals(before, scene.target.getHealth(), 0);

            var approved = RangedNormalBow.prepare(scene.cast, id -> { throw new AssertionError(id); });
            approved.compiledStarweave(PLAN, () -> true, (owner, target, a, total, crit, dead) -> {
                assertSame(scene.owner, owner);
                assertSame(scene.target, target);
                assertTrue(a > 0);
                scene.hits++;
            });
            approved.hit(scene.target, true);
            scene.tick(5);
            assertEquals(before, scene.target.getHealth(), 0);
            scene.tick(1);
            assertTrue(scene.target.getHealth() < before);
            assertEquals(1, scene.hits);
        }
    }

    private static final class Scenario implements AutoCloseable {
        final AtomicLong tick = new AtomicLong();
        final InstanceContainer world;
        final Player owner;
        final CombatMob target;
        final SkillEffects.Cast cast;
        final RangedState state;
        long epoch;
        int hits;

        Scenario() {
            MinecraftServer.init();
            world = MinecraftServer.getInstanceManager().createInstanceContainer();
            world.loadChunk(0, 0).join();
            world.enableAutoChunkLoad(false);
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            owner = new Player(connection, new GameProfile(UUID.randomUUID(), "Followup")) {
                @Override public long getAliveTicks() { return tick.get(); }
            };
            connection.setPlayer(owner);
            var origin = new Pos(8.5,64,8.5);
            owner.setInstance(world,origin).join();
            var position = new Pos(8.5,64,14.5);
            target = CombatMob.challenge(JsonParser.parseString("""
                    {"id":"fixture","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                    "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                    """).getAsJsonObject(),1,position,p -> p==owner,
                    ignored -> CombatDefense.NONE,null,1,1,0,0);
            target.setInstance(world,position).join();
            var resources = new SkillEffects.Resources() {
                @Override public boolean consume(Player p,Map<SkillDefinition.Resource,Double> costs) {
                    throw new AssertionError("Follow-up cannot consume resources");
                }
                @Override public void hit(Player p, net.minestom.server.entity.LivingEntity mob, float applied,
                                           double total, boolean critical, boolean killed) {
                    throw new AssertionError("Follow-up cannot use ordinary hit callback");
                }
            };
            cast = new SkillEffects.Cast(owner,world,origin.asVec(),origin.asVec().add(0,owner.getEyeHeight(),0),
                    new Vec(0,0,1),new Vec(1,0,0),new JsonObject(),
                    Map.of("ATTACK", 20d,"ACCURACY", 100d,"CRITICAL_RATE",0d,"SUPER_CRITICAL_RATE",0d),
                    ignored -> {},ignored -> {},() -> true,ignored -> null,new SkillTargeting(enemy -> enemy==target),
                    Set.of(),resources,1,new MagicMigrationEffects(),"BOW",() -> true,
                    id -> StarweaveFollowupProgram.ID.equals(id) ? BOUND : null);
            state = RangedState.of(cast);
        }

        boolean launch() {
            long launchedEpoch=epoch;
            return CompiledStarweaveFollowupEffect.launch(PLAN,cast,state,target,() -> epoch==launchedEpoch,(mob,hit) -> {
                assertSame(target,mob);
                assertTrue(hit.damaged());
                hits++;
            });
        }

        void wall(Block block) {
            world.setBlock(8,64,12,block);
            world.setBlock(8,65,12,block);
        }

        void tick(int count) {
            for (int i=0;i<count;i++) {
                tick.incrementAndGet();
                world.scheduler().processTick();
            }
        }

        @Override public void close() {
            owner.remove();
            target.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
