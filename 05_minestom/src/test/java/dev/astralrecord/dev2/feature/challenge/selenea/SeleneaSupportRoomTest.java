package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaSupportRoomTest {
    @Test public void nativeSupportRoomTransfersOnceAndOnlyWarnsCurrentParticipantInRange() throws Exception {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            room.loadChunk(at).join();
            for(var role:SeleneaSupportWaves.Role.values()) {
                var inner=role.anchor(at.asVec(),26,0);
                var outer=role.anchor(at.asVec(),63,3);
                room.loadChunk(inner).join();
                room.setBlock(inner.sub(0,.05,0),Block.STONE);
                room.loadChunk(role.anchor(at.asVec(),77,3)).join();
                for(int x=-3;x<=3;x+=6) for(int z=-3;z<=3;z+=6) room.loadChunk(outer.add(x,0,z)).join();
            }
            var boss=CombatMob.challenge(master("selenea_eclipse_witch"),30,at,
                    p->true,p->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(room,at).join();
            boss.setHealth(boss.getHealth()*.4f);
            var support=new SeleneaNativeSupport(room,at.asVec(),boss,SeleneaSupportRoomTest::master,
                    p->true,p->CombatDefense.NONE);
            var outer=SeleneaSupportWaves.Role.WARD.anchor(at.asVec(),63,3);
            var entry=SeleneaSupportWaves.Role.WARD.anchor(at.asVec(),26,0);
            var accepted=new Viewer("PortalAccepted");
            accepted.player.setInstance(room,entry.asPos()).join();
            var stranger=new Viewer("PortalStranger");
            stranger.player.setInstance(room,outer.asPos()).join();
            Path root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
            var fight=new SeleneaSupportRoom(room,at.asVec(),support,MessageCatalog.load(root,"selenea"),p->"ja",p->p==accepted.player);
            var roster=List.of(accepted.player,stranger.player);
            assertEquals(4,fight.tick(0,roster).effects().alive());
            assertEquals(outer,accepted.player.getPosition().asVec());
            fight.tick(1,roster);
            assertEquals(outer,accepted.player.getPosition().asVec());
            accepted.packets.clear();
            stranger.packets.clear();
            fight.tick(3400,roster);
            assertTrue(accepted.packets.stream().anyMatch(SetTitleTextPacket.class::isInstance));
            assertFalse(stranger.packets.stream().anyMatch(SetTitleTextPacket.class::isInstance));
            var atRisk=fight.tick(3600,roster).blastTargets();
            assertEquals(java.util.Set.of(accepted.player.getUuid()),atRisk);
            fight.close();
            assertEquals(Block.AIR,room.getBlock(outer.sub(0,.05,0)));
            assertEquals(Block.STONE,room.getBlock(entry.sub(0,.05,0)));
            accepted.player.remove();
            stranger.player.remove();
            boss.remove();
        } finally {process.stop();}
    }

    private static JsonObject master(String id) {
        var data=JsonParser.parseString("""
                {"category":"BOSS","entityType":"WITCH","name":"Support",
                 "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":10}]}
                """).getAsJsonObject();
        data.addProperty("id",id);
        return data;
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        final List<SendablePacket> packets=new ArrayList<>();
        Viewer(String name) {
            player=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(player);setServerState(ConnectionState.PLAY);setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){packets.add(packet);}
    }
}
