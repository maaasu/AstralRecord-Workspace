package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class FishingPackCapabilityTest {
    private static final String A = "a".repeat(40), B = "b".repeat(40);

    private ServerResourcePack pack(String hash) throws java.io.IOException {
        var data = new JsonObject();
        data.addProperty("url","https://example.invalid/pack.zip");
        data.addProperty("sha1",hash);
        data.addProperty("force",false);
        data.addProperty("gameplay_sounds",true);
        return new ServerResourcePack(data);
    }

    private JsonObject manifest(String hash) {
        var result = new JsonObject();
        result.addProperty("sha1",hash);
        result.addProperty("fishingRodTip","1");
        return result;
    }

    private Player player(String name) {
        MinecraftServer.init();
        return new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        }, new GameProfile(UUID.randomUUID(),name));
    }

    @Test public void exactManifestAndSuccessfulLoadOfThisHashAreBothRequired() throws Exception {
        var p=player("FishJava");
        try {
            var pack=pack(A);
            var declared=ServerResourcePack.features(A,manifest(A));
            assertFalse(pack.fishingCapabilities(p,declared).javaRodTip());
            pack(B).markApplied(p,true);
            assertFalse(pack.fishingCapabilities(p,declared).javaRodTip());
            assertFalse(pack.fishingCapabilities(p,declared).gameplaySounds());
            pack.markApplied(p,true);
            assertFalse(pack.fishingCapabilities(p,ServerResourcePack.features(B,manifest(B))).javaRodTip());
            assertTrue(pack.fishingCapabilities(p,declared).javaRodTip());
            assertTrue(pack.fishingCapabilities(p,declared).gameplaySounds());
            pack.markApplied(p,false);
            assertFalse(pack.fishingCapabilities(p,declared).javaRodTip());
        } finally { p.remove(); }
    }

    @Test public void skillEffectsRequireSuccessfulLoadingForThisJavaConnection() throws Exception {
        var java = player("SkillSpriteJava");
        var bedrock = player(".SkillFxBedrock");
        try {
            var declared = manifest(A);
            declared.addProperty("skillEffects", "1");
            var features = ServerResourcePack.features(A, declared);
            var pack = pack(A);
            assertFalse(ServerResourcePack.javaSkillEffectsReady(java, features));
            pack(B).markApplied(java, true);
            assertFalse(ServerResourcePack.javaSkillEffectsReady(java, features));
            pack.markApplied(java, true);
            assertTrue(ServerResourcePack.javaSkillEffectsReady(java, features));
            pack.markApplied(bedrock, true);
            assertFalse(ServerResourcePack.javaSkillEffectsReady(bedrock, features));
            pack.markApplied(java, false);
            assertFalse(ServerResourcePack.javaSkillEffectsReady(java, features));
        } finally { java.remove(); bedrock.remove(); }
    }

    @Test public void malformedMarkerAndBedrockIdentityAloneDoNotEnableCustomAssets() throws Exception {
        var java=player("FishJava");
        var bedrock=player(".FishBedrock");
        try {
            var pack=pack(A);
            var invalid=manifest(A);
            invalid.addProperty("fishingRodTip",1);
            pack.markApplied(java,true);
            assertFalse(pack.fishingCapabilities(java,ServerResourcePack.features(A,invalid)).javaRodTip());
            pack.markApplied(bedrock,true);
            var declared=ServerResourcePack.features(A,manifest(A));
            assertFalse(pack.fishingCapabilities(bedrock,declared).javaRodTip());
            assertFalse(pack.fishingCapabilities(bedrock,declared).bedrockMarkers());
            assertFalse(pack.fishingCapabilities(bedrock,declared).gameplaySounds());
        } finally { java.remove(); bedrock.remove(); }
    }
}
