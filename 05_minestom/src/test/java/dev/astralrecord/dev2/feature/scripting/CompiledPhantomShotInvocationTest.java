package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.effect.RangedMigrationEffects;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class CompiledPhantomShotInvocationTest {
    @Test(timeout = 20_000) public void onlyARealInvocationCanGrantAndTheDelayedVolleyStopsWithItsOwner() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sounds = new AtomicInteger();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound
                        && "minecraft:entity.arrow.shoot".equals(sound.soundEvent().key().asString())) sounds.incrementAndGet();
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "PhantomTester"));
        var position = new Pos(8.5, 64, 8.5);
        player.setRespawnPoint(position);
        connection.setPlayer(player);
        var active = new AtomicBoolean(true);
        try {
            player.setInstance(world, position).get(5, TimeUnit.SECONDS);
            var effects = new SkillEffects(ignored -> Map.of(), ignored -> false);
            var master = StorageTransportFixture.masterData().refresh();
            var policy = PhantomShotProgram.parse(PhantomShotProgramTest.DECLARATION);
            var mastery = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
            var params = JsonParser.parseString("""
                    {"range":12,"projectileSpeed":1.8,"projectileHitRadius":1.1,"damageRatio":1.70,
                     "shotCount":3,"shotIntervalTicks":5,"successiveHitWindowTicks":40,"resourceRecoveryRatio":0.1,
                     "inheritanceDurationTicks":2980}
                    """).getAsJsonObject();

            var fabricated = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "forged", PhantomShotProgram.ID, "a".repeat(64), call -> new SkillEffects.Execution(true, 0));
            assertFalse(effects.executeActive(player, fabricated, params, Map.of(), Set.of(), ignored -> {},
                    ignored -> {}, active::get, "BOW", active::get, true, id -> mastery).accepted());
            assertEquals(0, sounds.get());
            assertEquals(1d, RangedMigrationEffects.cooldownMultiplier(player, PhantomShotProgram.ID), 0);

            var accepted = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "phantom", PhantomShotProgram.ID, "b".repeat(64), call -> {
                        var first = call.executePhantomShot(policy);
                        assertFalse(call.executePhantomShot(policy).accepted());
                        return first;
                    });
            assertTrue(effects.executeActive(player, accepted, params, Map.of(), Set.of(), ignored -> {},
                    ignored -> {}, active::get, "BOW", active::get, true, id -> mastery).accepted());
            assertEquals(2d, RangedMigrationEffects.cooldownMultiplier(player, PhantomShotProgram.ID), 0);
            assertEquals(1, sounds.get());
            for (int tick = 0; tick < 4; tick++) world.scheduler().processTick();
            assertEquals(1, sounds.get());
            world.scheduler().processTick();
            assertEquals(2, sounds.get());
            active.set(false);
            for (int tick = 0; tick < 12; tick++) world.scheduler().processTick();
            assertEquals(2, sounds.get());
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }
}
