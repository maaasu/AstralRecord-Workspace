package dev.astralrecord.dev2.feature.mob;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.sound.SoundEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class MobGroveCircleTest {
    @Test public void resolvesFirstCollidableBlockWithoutLoadingTerrainOrChangingTheBlock() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            var at = new Pos(8.9, 70, 8.1);
            world.loadChunk(at).join();
            assertNull(MobGroveCircle.ground(world, at));
            world.setBlock(8, 66, 8, Block.STONE);
            world.setBlock(8, 67, 8, Block.SHORT_GRASS);
            assertEquals(new Pos(8.5, 67, 8.5), MobGroveCircle.ground(world, at));
            assertEquals(Block.SHORT_GRASS, world.getBlock(8, 67, 8));
            var unloaded = at.add(512, 0, 0);
            assertFalse(world.isChunkLoaded(unloaded));
            assertNull(MobGroveCircle.ground(world, unloaded));
            assertFalse(world.isChunkLoaded(unloaded));
            assertNull(MobGroveCircle.ground(world, at.add(0, 3, 0)));
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void warningDoesNotFollowThePlayerAndTheTimedHitOnlyAffectsThoseInside() throws Exception {
        exercise("inside", true);
        exercise("sidestep", false);
        exercise("vertical", false);
    }

    @Test public void removedCasterDoesNotLeaveAnActiveHazard() throws Exception {
        exercise("despawn", false);
    }

    @Test public void guardianMasterCastsOnlyAfterItsTwentyTicksThenDamagesAfterTheWarning() throws Exception {
        wire(false);
    }

    @Test public void greenflameMasterKeepsEmberAndItsInstantGroveOnSeparateCooldowns() throws Exception {
        wire(true);
    }

    private static void wire(boolean combined) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var at = new Pos(8.5, 70, 8.5);
        world.loadChunk(at).join();
        for (int x = 1; x <= 14; x++) for (int z = 5; z <= 11; z++) world.setBlock(x, 69, z, Block.STONE);
        var reader = com.google.gson.JsonParser.parseString("""
                {"id":"grove_fixture","name":"fixture","category":"ENEMY","entityType":"GOAT",
                 "baseStats":[{"status":"MAGIC_ATTACK","value":20},{"status":"ATTACK","value":0},
                              {"status":"ACCURACY","value":100},{"status":"CRITICAL_RATE","value":0}],
                 "ai":{"targeting":{"aggroRange":24,"deaggroRange":32,"leashRange":34},
                 "combat":{"style":"%s","preferredRange":10,"skills":[%s
                    {"id":"mob_eriva_starhorn_grove_circle","activationRange":%d,"cooldownTicks":%d,"castTimeTicks":%d,
                    "params":{"radius":2.5,"damageRatio":%s}}]}}}
                """.formatted(combined ? "MAGIC" : "MELEE", combined ? """
                    {"id":"mob_savanna_witch_ember_bolt","activationRange":16,"cooldownTicks":60,"castTimeTicks":16,
                     "params":{"frozenChance":0,"burningChance":0}},
                    """ : "", combined ? 12 : 9, combined ? 140 : 100, combined ? 0 : 20,
                    combined ? "0.6" : "0.8")).getAsJsonObject();
        var parsed = MobMaster.lowestLevel("grove_fixture", path -> switch (path) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Mob/grove_fixture" -> reader;
            default -> throw new AssertionError(path);
        });
        var caster = new CombatMob(parsed, at.add(-4, 0, 0), ignored -> true,
                ignored -> dev.astralrecord.dev2.feature.combat.CombatDefense.NONE,
                ignored -> java.util.Map.of("FIRE_RESISTANCE", 75d));
        caster.setInstance(world, at.add(-4, 0, 0)).join();
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "GroveNative"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world, at).join();
        player.setGameMode(net.minestom.server.entity.GameMode.ADVENTURE);
        player.getAttribute(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(100);
        caster.setTarget(player);
        try {
            assertEquals(combined ? 0 : 20, parsed.mob().grove().castTicks());
            long now = System.currentTimeMillis();
            int charge = combined ? 16 : 20;
            for (int tick = 0; tick < charge; tick++) caster.tick(now + tick * 50L);
            assertEquals(0, sounds(packets, SoundEvent.ENTITY_WITCH_THROW));
            assertEquals(0, sounds(packets, SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME));
            var text = (net.minestom.server.entity.metadata.display.TextDisplayMeta)
                    caster.getPassengers().iterator().next().getEntityMeta();
            assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(text.getText()).contains(combined ? "灼氷弾" : "星角の樹光陣"));
            for (int tick = charge; tick < charge + 4; tick++) caster.tick(now + tick * 50L);
            assertEquals(combined ? 1 : 0, sounds(packets, SoundEvent.ENTITY_WITCH_THROW));
            assertEquals(1, sounds(packets, SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME));
            assertEquals(100, player.getHealth(), .001);
            for (int tick = 0; tick < 25; tick++) {
                world.scheduler().processTick();
                player.scheduler().processTick();
            }
            assertEquals(1, sounds(packets, SoundEvent.BLOCK_AZALEA_LEAVES_BREAK));
            assertEquals(combined ? 100 - 3.9375 - 12.6 : 83.2, player.getHealth(), .015);
            for (int tick = charge + 4; tick < 55; tick++) caster.tick(now + tick * 50L);
            assertEquals(1, sounds(packets, SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME));
            assertEquals(combined ? 1 : 0, sounds(packets, SoundEvent.ENTITY_WITCH_THROW));
        } finally {
            player.remove();
            caster.remove();
            manager.unregisterInstance(world);
        }
    }

    private static long sounds(List<SendablePacket> packets, SoundEvent effect) {
        return packets.stream().filter(p -> p instanceof SoundEffectPacket sound && sound.soundEvent().equals(effect)).count();
    }

    private static void exercise(String mode, boolean expectedHit) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var at = new Pos(8.5, 70, 8.5);
        world.loadChunk(at).join();
        world.setBlock(8, 69, 8, Block.STONE);
        var caster = FieldMobFixture.spawn(world, at.add(-4, 0, 0));
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "GroveFixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world, at).join();
        var hits = new AtomicInteger();
        try {
            assertTrue(MobGroveCircle.launch(caster, world, at, 2.5, candidate -> candidate == player,
                    candidate -> hits.incrementAndGet()));
            assertEquals(48, count(packets, 1));
            for (int tick = 0; tick < 19; tick++) {
                world.scheduler().processTick();
                player.scheduler().processTick();
            }
            assertEquals(0, hits.get());
            assertEquals(0, count(packets, 2));
            if ("sidestep".equals(mode)) player.teleport(at.add(3, 0, 0)).join();
            if ("vertical".equals(mode)) player.teleport(at.add(0, 3, 0)).join();
            if ("despawn".equals(mode)) caster.remove();
            for (int tick = 0; tick < 8; tick++) {
                world.scheduler().processTick();
                player.scheduler().processTick();
            }
            assertEquals(192, count(packets, 1));
            assertEquals(expectedHit ? 1 : 0, hits.get());
            long blooms = "despawn".equals(mode) ? 0 : 48;
            assertEquals(blooms, count(packets, 2));
            assertEquals(blooms > 0 ? 1 : 0, packets.stream().filter(p -> p instanceof SoundEffectPacket sound
                    && sound.soundEvent().equals(SoundEvent.BLOCK_AZALEA_LEAVES_BREAK)).count());
            if (blooms > 0) {
                var first = packets.stream().filter(p -> p instanceof ParticlePacket particle && particle.particleCount() == 2)
                        .map(ParticlePacket.class::cast).findFirst().orElseThrow();
                assertEquals(11, first.x(), .001);
                assertEquals(70.35, first.y(), .001);
                assertEquals(8.5, first.z(), .001);
            }
        } finally {
            player.remove();
            if (!caster.isRemoved()) caster.remove();
            manager.unregisterInstance(world);
        }
    }

    private static long count(List<SendablePacket> packets, int count) {
        return packets.stream().filter(p -> p instanceof ParticlePacket particle
                && particle.particleCount() == count).count();
    }
}
