package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.BlastArrowProgram.*;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.Test;

public final class BlastArrowWallPresentationTest {
    @Test public void wallImpactSuppressesOneStandardPointForOnlyTheReportedViewer() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var source = new Viewer("PackViewer");
        var plain = new Viewer("PlainViewer");
        Pos origin = new Pos(8.5, 64, 8.5);
        var calls = new ArrayList<Vec>();
        try {
            world.loadChunk(0, 0).join();
            source.player.setInstance(world, origin).join();
            plain.player.setInstance(world, origin.add(0, 0, 1)).join();
            world.setBlock(8, 65, 10, Block.STONE);
            var resources = new SkillEffects.Resources() {
                @Override public Set<Player> showBlastArrowWallImpact(Player caster, Vec center) {
                    assertSame(source.player, caster);
                    calls.add(center);
                    return Set.of(source.player);
                }
            };
            var cast = new SkillEffects.Cast(source.player, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), new JsonObject(), Map.of(),
                    ignored -> {}, ignored -> {}, () -> true, ignored -> Map.of(),
                    new SkillTargeting(ignored -> false), Set.of(), resources,
                    1, new MagicMigrationEffects(), "BOW", () -> true);
            var blast = new Presentation(18, new Sound(.55f, 1.65f));
            var explosion = new Explosion(4.5, 1.74, 6);
            var direct = new DirectPlan(14, 1.35, .45, new Sound(1.15f, .9f), new Sound(.9f, .85f), explosion, blast);
            assertTrue(CompiledBlastArrowEffect.execute(cast, direct).accepted());
            for (int frame = 0; frame < 6; frame++) world.scheduler().processTick();
            assertEquals(1, calls.size());
            assertEquals(10, calls.getFirst().z(), .001);
            assertEquals(0, source.count(Particle.EXPLOSION));
            assertEquals(1, plain.count(Particle.EXPLOSION));
            assertTrue(source.count(Particle.FLAME) > 0);
            assertEquals(source.particles.stream().filter(p -> p.particle() == Particle.FLAME).toList(),
                    plain.particles.stream().filter(p -> p.particle() == Particle.FLAME).toList());
            assertEquals(List.of("minecraft:entity.arrow.shoot", "minecraft:entity.arrow.hit", "minecraft:entity.generic.explode"),
                    source.sounds);
            assertEquals(source.sounds, plain.sounds);
            CompiledBlastArrowEffect.inherited(cast, calls.getFirst(), .5, new InheritedPlan(explosion, blast));
            assertEquals(1, calls.size());
        } finally {
            source.player.remove();
            plain.player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        final List<ParticlePacket> particles = new ArrayList<>();
        final List<String> sounds = new ArrayList<>();

        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public void sendPacket(SendablePacket packet) {
            if (packet instanceof ParticlePacket p) particles.add(p);
            if (packet instanceof SoundEffectPacket s) sounds.add(s.soundEvent().key().asString());
        }

        long count(Particle particle) { return particles.stream().filter(p -> p.particle() == particle).count(); }
    }
}
