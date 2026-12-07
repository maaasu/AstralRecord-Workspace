package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class FishingBedrockReadinessTest {
    private static Player player(UUID uuid, String name) {
        var source=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        source.setClientState(ConnectionState.PLAY);
        source.setServerState(ConnectionState.PLAY);
        return new Player(source,new GameProfile(uuid,name));
    }

    private static byte[] encoded(String message) throws Exception {
        try (var b = new ByteArrayOutputStream(); var out = new DataOutputStream(b)) {
            out.writeUTF(message);
            return b.toByteArray();
        }
    }

    @Test public void routeRequiresExplicitVerifiedModernForwarding() {
        var auth = new Auth.Velocity("fixture-only");
        assertTrue(FishingBedrockReadiness.safeRoute(true,auth));
        assertFalse(FishingBedrockReadiness.safeRoute(false,auth));
        assertFalse(FishingBedrockReadiness.safeRoute(true,null));
    }

    @Test public void separateCapabilitiesAreExactAndNeverTravelToAReconnectedPlayer() throws Exception {
        MinecraftServer.init();
        var id=UUID.randomUUID();
        var first=player(id,".FishBedrock");
        var next=player(id,".FishBedrock");
        var java=player(UUID.randomUUID(),"FishJava");
        var verified=new AtomicBoolean();
        try {
            var readiness=new FishingBedrockReadiness(p -> verified.get(),p -> p == first || p == java);
            var markers=encoded("fishing_ready");
            var audio=encoded("gameplay_sounds_ready");
            assertFalse(readiness.accept(first,FishingBedrockReadiness.CHANNEL,markers));
            verified.set(true);
            assertFalse(readiness.accept(first,"unknown",markers));
            assertFalse(readiness.accept(java,FishingBedrockReadiness.CHANNEL,markers));
            assertFalse(readiness.accept(first,FishingBedrockReadiness.CHANNEL,Arrays.copyOf(markers,markers.length+1)));
            assertFalse(readiness.accept(first,FishingBedrockReadiness.CHANNEL,encoded("selenea_ready")));
            assertTrue(readiness.accept(first,FishingBedrockReadiness.CHANNEL,audio));
            assertTrue(readiness.capabilities(first).gameplaySounds());
            assertFalse(readiness.capabilities(first).bedrockMarkers());
            assertTrue(readiness.accept(first,FishingBedrockReadiness.CHANNEL,markers));
            assertTrue(readiness.capabilities(first).bedrockMarkers());
            assertFalse(readiness.capabilities(next).bedrockMarkers());
            assertFalse(readiness.accept(next,FishingBedrockReadiness.CHANNEL,markers));
            readiness.clear(first);
            assertFalse(readiness.capabilities(first).bedrockMarkers());
            assertFalse(readiness.capabilities(first).gameplaySounds());
        } finally { first.remove(); next.remove(); java.remove(); }
    }
}
