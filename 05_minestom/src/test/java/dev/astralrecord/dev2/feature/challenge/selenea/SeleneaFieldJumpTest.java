package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;
import org.junit.Test;

public class SeleneaFieldJumpTest {
    @Test public void emeraldBoostSurvivesFlightThenRestoresOnlyUnexpiredPriorEffect() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var arena=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            arena.loadChunk(at).join();
            arena.setBlock(8,63,8,Block.EMERALD_BLOCK);
            arena.setBlock(9,63,8,Block.STONE);
            var viewer=new Viewer();
            var player=viewer.actor;
            player.setInstance(arena,at).join();
            var use=new SeleneaFieldJump(arena);
            viewer.ticks=20;
            player.addEffect(new Potion(PotionEffect.JUMP_BOOST,2,100));
            viewer.ticks=30;
            use.tick(List.of(player));
            assertEquals(20,player.getEffect(PotionEffect.JUMP_BOOST).potion().amplifier());
            assertEquals(80,player.getEffect(PotionEffect.JUMP_BOOST).potion().duration());
            viewer.onFloor=false;
            player.teleport(at.add(0,9,0)).join();
            viewer.ticks=70;
            use.tick(List.of(player));
            assertEquals(70,player.getEffect(PotionEffect.JUMP_BOOST).startingTicks());
            viewer.onFloor=true;
            player.teleport(at.add(1,0,0)).join();
            viewer.ticks=90;
            use.tick(List.of(player));
            assertEquals(2,player.getEffect(PotionEffect.JUMP_BOOST).potion().amplifier());
            assertEquals(30,player.getEffect(PotionEffect.JUMP_BOOST).potion().duration());
            use.close();
            assertEquals(2,player.getEffect(PotionEffect.JUMP_BOOST).potion().amplifier());
            player.remove();
        } finally { process.stop(); }
    }

    @Test public void normalFloorNeverGetsBoostAndExternalReplacementIsNotCleared() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var arena=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            arena.loadChunk(at).join();
            arena.setBlock(8,63,8,Block.STONE);
            var player=new Viewer().actor;
            player.setInstance(arena,at).join();
            var use=new SeleneaFieldJump(arena);
            use.tick(List.of(player));
            assertNull(player.getEffect(PotionEffect.JUMP_BOOST));
            arena.setBlock(8,63,8,Block.EMERALD_BLOCK);
            use.tick(List.of(player));
            assertEquals(20,player.getEffect(PotionEffect.JUMP_BOOST).potion().amplifier());
            player.addEffect(new Potion(PotionEffect.JUMP_BOOST,22,80));
            use.close();
            assertEquals(22,player.getEffect(PotionEffect.JUMP_BOOST).potion().amplifier());
            player.remove();
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player actor;
        boolean onFloor=true;
        long ticks;
        Viewer() {
            actor=new Player(this,new GameProfile(UUID.randomUUID(),"JumpFixture")) {
                @Override public boolean isOnGround() { return onFloor; }
                @Override public long getAliveTicks() { return ticks; }
            };
            setPlayer(actor);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){}
    }
}
