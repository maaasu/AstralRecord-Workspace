package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.net.InetSocketAddress;
import java.nio.channels.SocketChannel;
import java.util.Collection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.PacketReading;
import net.minestom.server.network.packet.server.BufferedPacket;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityPositionAndRotationPacket;
import net.minestom.server.network.packet.server.play.EntityPositionSyncPacket;
import net.minestom.server.network.packet.server.play.EntityRotationPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerSocketConnection;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.utils.PacketViewableUtils;
import org.junit.Test;

/** Captures the ordered server egress and the physics position without any socket or client. */
public final class CombatMobWireCadenceTest {
    private record Wire(String kind, float yaw, boolean position, boolean teleport) {}
    private record Sample(int moving, int missingPosition, int turnThenOlderPosition, int extraViewerReversions,
                          int sync, int teleports, double height, int maxStoppedWhileFar,
                          double maxHorizontal, long positionTrace, double settledHeadError,
                          double settledPitchError, double stationaryHorizontal, int stationaryHeadUpdates) {}

    @Test public void movementAndTargetPoseKeepServerOrderForEachViewer() throws Exception {
        var flat = sample(false, false);
        var slab = sample(true, false);
        var fanout = sample(false, true);
        System.out.printf(Locale.ROOT, "mob-wire grouped=%s flat=%s slab=%s fanout=%s%n",
                ServerProperties.VIEWABLE_PACKET.get(), flat, slab, fanout);
        for (var trace : List.of(flat, slab, fanout)) {
            assertTrue(trace.moving() >= 5);
            assertEquals("every moving tick reaches the watcher", 0, trace.missingPosition());
            assertEquals("no navigation teleport", 0, trace.teleports());
            assertEquals("earlier position must not undo this tick's later body turn", 0, trace.turnThenOlderPosition());
            assertEquals("other viewers must get the same correct order", 0, trace.extraViewerReversions());
            assertTrue("at rest, keep facing the target horizontally", trace.settledHeadError() < 2);
            assertTrue("at rest, apply the target's pitch", trace.settledPitchError() < 2);
            assertEquals("looking at the nearby target does not move the mob", 0, trace.stationaryHorizontal(), .001);
            assertTrue("a watcher receives updates while the mob turns in place", trace.stationaryHeadUpdates() > 0);
        }
        assertTrue("bottom slab uses a low hop, not a full block", slab.height() >= .5 && slab.height() <= .9);
    }

    private static Sample sample(boolean slab, boolean fanout) throws Exception {
        MinecraftServer.init();
        int oldCompression = MinecraftServer.getCompressionThreshold();
        MinecraftServer.setCompressionThreshold(0);
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var origin = new Pos(6.5, 70, 8.5);
        var chunk = world.loadChunk(origin).join();
        for (int x = 2; x <= 14; x++) for (int z = 5; z <= 12; z++) {
            world.setBlock(x, 69, z, Block.STONE);
            if (slab && x >= 8) world.setBlock(x, 70, z, Block.STONE_SLAB.withProperty("type", "bottom"));
        }
        var connection = new RecordingConnection();
        var target = viewer(connection, world, "target", origin.add(5, slab ? .5 : 0, fanout ? 3 : 0));
        var otherConnection = fanout ? new RecordingConnection() : null;
        var observer = fanout ? viewer(otherConnection, world, "observer", origin.add(-3, 1, -3)) : null;
        if (observer != null) observer.setGameMode(GameMode.SPECTATOR);
        assertTrue("test represents chunk streaming for a connected viewer", chunk.getViewers().contains(target));
        if (observer != null) assertTrue(chunk.getViewers().contains(observer));
        var def = new MobMaster.Definition("wire_fixture", 1, EntityType.PIG, Component.text("fixture"),
                20, CombatDefense.NONE, new MobMaster.Behavior(10, 14, 16, false, 100),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 1.6, 0));
        var field = new MobMaster.FieldDefinition(def, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
        var mob = new CombatMob(field, origin, ignored -> true, ignored -> CombatDefense.NONE);
        try {
            mob.setInstance(world, origin).join();
            mob.setTarget(target);
            assertTrue("watcher is a real visibility recipient inside the loaded chunk", mob.getViewers().contains(target));
            if (observer != null) assertTrue(mob.getViewers().contains(observer));
            assertTrue("exercise Minestom chunk batching rather than manual viewer fallback", mob.hasPredictableViewers());
            PacketViewableUtils.flush();
            int moved = 0, missing = 0, reordered = 0, extraReordered = 0, sync = 0, teleports = 0, stopped = 0, longest = 0;
            double highest = origin.y(), maximumHorizontal = 0;
            long positionTrace = 1;
            long now = System.currentTimeMillis();
            for (int tick = 0; tick < 45; tick++) {
                connection.sent.clear();
                if (otherConnection != null) otherConnection.sent.clear();
                var before = mob.getPosition();
                mob.tick(now + 50L * tick);
                PacketViewableUtils.flush();
                var after = mob.getPosition();
                positionTrace = 31 * positionTrace + Double.doubleToLongBits(after.x());
                positionTrace = 31 * positionTrace + Double.doubleToLongBits(after.y());
                positionTrace = 31 * positionTrace + Double.doubleToLongBits(after.z());
                maximumHorizontal = Math.max(maximumHorizontal, Math.hypot(after.x() - before.x(), after.z() - before.z()));
                highest = Math.max(highest, after.y());
                var wire = connection.packets(mob.getEntityId());
                if (!before.samePoint(after)) {
                    moved++;
                    if (wire.stream().noneMatch(Wire::position)) missing++;
                    if (otherConnection != null &&
                            otherConnection.packets(mob.getEntityId()).stream().noneMatch(Wire::position)) missing++;
                }
                if (before.distanceSquared(after) < .000001 &&
                        after.distanceSquared(target.getPosition()) > 4) longest = Math.max(longest, ++stopped);
                else stopped = 0;
                sync += (int) wire.stream().filter(p -> p.kind().equals("SYNC")).count();
                teleports += (int) wire.stream().filter(Wire::teleport).count();
                if (reverts(wire)) reordered++;
                if (otherConnection != null && reverts(otherConnection.packets(mob.getEntityId()))) extraReordered++;
            }
            assertTrue("traverse the obstacle/flat floor rather than standing still", mob.getPosition().x() > 9);
            // Move the target inside melee reach to the opposite side; it is the target's teleport, not the mob's.
            var atRest = mob.getPosition();
            target.teleport(atRest.add(-.9, 0, .2)).join();
            int headUpdates = 0;
            for (int tick = 45; tick < 65; tick++) {
                connection.sent.clear();
                mob.tick(now + 50L * tick);
                PacketViewableUtils.flush();
                var wire = connection.packets(mob.getEntityId());
                headUpdates += (int) wire.stream().filter(p -> p.kind().equals("HEAD")).count();
                teleports += (int) wire.stream().filter(Wire::teleport).count();
            }
            var at = mob.getPosition();
            var aim = at.add(0,mob.getEyeHeight(),0).withLookAt(target.getPosition().add(0,target.getEyeHeight(),0));
            return new Sample(moved, missing, reordered, extraReordered, sync, teleports,
                    highest - origin.y(), longest, maximumHorizontal, positionTrace,
                    Math.abs(Math.IEEEremainder(mob.getHeadRotation() - aim.yaw(), 360)),
                    Math.abs(at.pitch() - aim.pitch()), Math.hypot(at.x() - atRest.x(), at.z() - atRest.z()), headUpdates);
        } finally {
            mob.remove();
            target.remove();
            connection.getChannel().close();
            if (observer != null) {
                observer.remove();
                otherConnection.getChannel().close();
            }
            MinecraftServer.getInstanceManager().unregisterInstance(world);
            PacketViewableUtils.flush();
            MinecraftServer.stopCleanly();
            MinecraftServer.setCompressionThreshold(oldCompression);
        }
    }

    private static Player viewer(RecordingConnection connection, net.minestom.server.instance.Instance world,
                                 String name, Pos position) {
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world, position).join();
        player.setGameMode(GameMode.ADVENTURE);
        return player;
    }

    private static boolean reverts(List<Wire> wire) {
        Float latestTurn = null;
        for (var p : wire) {
            if (p.kind().equals("ROT")) latestTurn = p.yaw();
            if (p.kind().equals("REL") && latestTurn != null &&
                    Math.abs(Math.IEEEremainder(p.yaw() - latestTurn, 360)) > 2.0) return true;
        }
        return false;
    }

    private static class RecordingConnection extends PlayerSocketConnection {
        // ViewableStorage emits BufferedPacket only to this connection type. Never bind/connect the channel.
        RecordingConnection() throws java.io.IOException {
            super(SocketChannel.open(),new InetSocketAddress("127.0.0.1",0),Thread.currentThread(),Thread.currentThread());
        }
        private final List<SendablePacket> sent = new ArrayList<>();
        @Override public void sendPacket(SendablePacket packet) { sent.add(packet); }
        @Override public void sendPackets(Collection<? extends SendablePacket> packets) { sent.addAll(packets); }

        List<Wire> packets(int id) throws java.util.zip.DataFormatException {
            var result=new ArrayList<Wire>();
            for (var packet : sent) {
                if (packet instanceof BufferedPacket batch) {
                    byte[] data=new byte[Math.toIntExact(batch.length())];
                    batch.buffer().copyTo(batch.index(),data,0,data.length);
                    var input=NetworkBuffer.wrap(data,0,data.length);
                    input.registries(MinecraftServer.process().registries());
                    while (input.readableBytes() > 0) {
                        long before=input.readIndex();
                        if (!(PacketReading.readServer(input,ConnectionState.PLAY,false)
                                instanceof PacketReading.Result.Success<?> success)) {
                            fail("Could not decode buffered PLAY packets");
                            return List.of();
                        }
                        for (var parsed : success.packets()) record(result,parsed.packet(),id);
                        assertTrue("decode consumed bytes",input.readIndex()>before);
                    }
                } else if (packet instanceof CachedPacket cache) record(result,cache.packet(ConnectionState.PLAY),id);
                else record(result,packet,id);
            }
            return result;
        }

        private void record(List<Wire> result,Object p,int id) {
            if(p instanceof EntityRotationPacket x && x.entityId()==id) result.add(new Wire("ROT",x.yaw(),false,false));
            if(p instanceof EntityHeadLookPacket x && x.entityId()==id) result.add(new Wire("HEAD",x.yaw(),false,false));
            if(p instanceof EntityPositionAndRotationPacket x && x.entityId()==id) result.add(new Wire("REL",x.yaw(),true,false));
            if(p instanceof EntityPositionSyncPacket x && x.entityId()==id) result.add(new Wire("SYNC",x.yaw(),true,false));
            if(p instanceof EntityTeleportPacket x && x.entityId()==id) result.add(new Wire("TELE",0,true,true));
        }
    }
}
