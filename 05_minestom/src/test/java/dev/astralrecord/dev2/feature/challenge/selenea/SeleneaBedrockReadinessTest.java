package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaBedrockRetrack.Action.*;
import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaBedrockReadinessTest {
    @Test public void publicAcknowledgementRouteIsOffUnlessTrustedVelocityWasExplicitlySelected() {
        var signed = new net.minestom.server.Auth.Velocity("fixture-only");
        assertFalse(SeleneaBedrockReadiness.verifiedRoute(false,signed));
        assertFalse(SeleneaBedrockReadiness.verifiedRoute(true,null));
        assertTrue(SeleneaBedrockReadiness.verifiedRoute(true,signed));
    }

    @Test public void exactOldProxyAcknowledgementIsPresentationOnlyAndIsNotInheritedOnReconnect() throws Exception {
        MinecraftServer.init();
        UUID account=UUID.randomUUID();
        var first=new Client(account);
        var resumed=new Client(account);
        byte[] payload;
        try (var bytes=new ByteArrayOutputStream(); var writer=new DataOutputStream(bytes)) {
            writer.writeUTF("selenea_ready");
            payload=bytes.toByteArray();
        }
        var trusted=new AtomicBoolean();
        var ready=new SeleneaBedrockReadiness(p->trusted.get(),p->p==first.player);
        assertFalse(ready.accept(first.player,SeleneaBedrockReadiness.CHANNEL,payload));
        trusted.set(true);
        assertFalse(ready.accept(first.player,"other",payload));
        assertFalse(ready.accept(first.player,SeleneaBedrockReadiness.CHANNEL,java.util.Arrays.copyOf(payload,payload.length+1)));
        assertTrue(ready.accept(first.player,SeleneaBedrockReadiness.CHANNEL,payload));
        assertTrue(ready.ready(first.player));
        assertFalse(ready.ready(resumed.player));
        assertFalse(ready.accept(resumed.player,SeleneaBedrockReadiness.CHANNEL,payload));
        ready.clear(first.player);
        assertFalse(ready.ready(first.player));
    }

    @Test public void lateReadyReplaysTheCarrierBeforeCurrentPoseAndDoesNotChurnOnRepeatedNotice() {
        var trace=new ArrayList<String>();
        var track=new SeleneaBedrockRetrack();
        var delivery=new SeleneaBedrockRetrack.Delivery() {
            @Override public boolean replayCarrier(boolean packed) { trace.add("carrier:"+packed); return true; }
            @Override public boolean sendPose(long pose) { trace.add("pose:"+pose); return true; }
        };
        assertEquals(NONE,track.update(true,21,delivery));
        track.initial(false);
        assertEquals(NONE,track.update(false,21,delivery));
        assertEquals(POSE,track.update(true,22,delivery));
        assertEquals(NONE,track.update(true,22,delivery));
        assertEquals(POSE,track.update(true,23,delivery));
        assertEquals(NONE,track.update(false,24,delivery));
        assertEquals(List.of("carrier:true","pose:22","pose:23","carrier:false"),trace);
        track.untrack();
        assertEquals(NONE,track.update(true,29,delivery));
        track.initial(true);
        assertEquals(POSE,track.update(true,29,delivery));
        assertEquals("pose:29",trace.getLast());
    }

    private static final class Client extends PlayerConnection {
        final Player player;
        Client(UUID id) {
            player=new Player(this,new GameProfile(id,"BedrockMarker"));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){}
    }
}
