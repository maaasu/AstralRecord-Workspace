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
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaChallengeSupportTest {
    @Test public void supportFactorsAndFixedDeathCallbackAreScopedToTheEnabledNativeFight() throws Exception {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var center=new Pos(8.5,64,8.5);
            for(var cell:SeleneaSupportPreload.required(center.asVec())) room.loadChunk(cell.x(),cell.z()).join();
            room.setBlock(8,63,8,Block.STONE);
            var far=SeleneaSupportWaves.Role.WARD.anchor(center.asVec(),77,3);
            var participant=new Viewer("SupportOwn").actor;
            var stranger=new Viewer("SupportOther").actor;
            participant.setInstance(room,far.asPos()).join();
            stranger.setInstance(room,far.asPos()).join();
            var boss=CombatMob.challenge(master("selenea_eclipse_witch"),30,center,p->p==participant,
                    p->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(room,center).join();
            boss.setHealth(boss.getHealth()*.4f);
            Path root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
            var words=MessageCatalog.load(root,"selenea");
            var roster=List.of(participant,stranger);
            var fixed=new ArrayList<UUID>();
            var trial=new SeleneaChallengeFight(boss,room,center,()->true,()->roster,p->p==participant,
                    p->Map.of(),words,p->"ja",1);
            assertEquals(1,trial.defenseFactor(),0);
            trial.enableSupport(SeleneaChallengeSupportTest::master,p->CombatDefense.NONE,words,p->"ja",p->fixed.add(p.getUuid()));
            assertTrue(trial.tick(0));
            assertEquals(3,trial.defenseFactor(),0);
            assertEquals(2,trial.outgoingFactor(),0);
            assertEquals(0,trial.incomingDamageFactor(),0);
            assertTrue(trial.tick(3400));
            assertTrue(fixed.isEmpty());
            assertTrue(trial.tick(3600));
            assertTrue(trial.tick(3601));
            assertEquals(List.of(participant.getUuid()),fixed);
            trial.close();
            assertEquals(1,trial.defenseFactor(),0);
            assertEquals(1,trial.outgoingFactor(),0);
            boss.remove();
            for(var p:roster) p.remove();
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
        final Player actor;
        Viewer(String name) {
            actor=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(actor);setServerState(ConnectionState.PLAY);setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){}
    }
}
