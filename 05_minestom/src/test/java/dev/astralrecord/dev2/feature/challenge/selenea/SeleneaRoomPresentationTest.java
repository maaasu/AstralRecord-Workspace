package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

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
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.BossBarPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaRoomPresentationTest {
    @Test public void nativeFightStartsLocalizedCueAndClosesNativeBarAndMarkerWithBoss() throws Exception {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            room.loadChunk(at).join();
            var player=new Viewer();
            player.actor.setInstance(room,at).join();
            var master=JsonParser.parseString("""
                    {"id":"selenea_eclipse_witch","category":"BOSS","entityType":"WITCH","name":"Selenea",
                     "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":10}]}
                    """).getAsJsonObject();
            var boss=CombatMob.challenge(master,5,at,p->p==player.actor,ignored->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(room,at).join();
            var combat=new SeleneaRoomCombat(boss,room,at.asVec(),false,p->p==player.actor,p->Map.of());
            Path root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
            var watch=new SeleneaRoomPresentation(room,combat,MessageCatalog.load(root,"selenea"),
                    p->"ja",p->SeleneaWarningPackets.Capability.JAVA);
            var players=List.of(player.actor);
            player.packets.clear();
            var started=watch.tick(0,at.asVec(),players,players).started();
            assertEquals(SeleneaCadence.Move.INTRO,started.move());
            assertTrue(player.has(SpawnEntityPacket.class));
            assertTrue(player.has(SoundEffectPacket.class));
            assertTrue(player.actions().stream().anyMatch(BossBarPacket.AddAction.class::isInstance));
            player.packets.clear();
            boss.remove();
            watch.tick(35,at.asVec(),players,players);
            assertTrue(player.has(DestroyEntitiesPacket.class));
            assertTrue(player.actions().stream().anyMatch(BossBarPacket.RemoveAction.class::isInstance));
            player.packets.clear();
            watch.tick(36,at.asVec(),players,players);
            assertTrue(player.packets.isEmpty());
            player.actor.remove();
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player actor;
        final List<ServerPacket> packets=new ArrayList<>();
        Viewer() {
            actor=new Player(this,new GameProfile(UUID.randomUUID(),"SeleneaRoomUI"));
            setPlayer(actor);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        boolean has(Class<?> type){return packets.stream().anyMatch(type::isInstance);}
        List<BossBarPacket.Action> actions(){
            return packets.stream().filter(BossBarPacket.class::isInstance).map(BossBarPacket.class::cast)
                    .map(BossBarPacket::action).toList();
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){
            var outgoing=SendablePacket.extractServerPacket(ConnectionState.PLAY,packet);
            if(outgoing!=null) packets.add(outgoing);
        }
    }
}
