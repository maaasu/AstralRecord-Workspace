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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaChallengeFightTest {
    @Test public void optInCannotAffectOtherBossesOrOtherRooms() {
        assertFalse(SeleneaChallengeFight.enabled(false,"selenea_eclipse_witch","vanaheim_boss_selenea_field"));
        assertFalse(SeleneaChallengeFight.enabled(true,"selenea_eclipse_witch","astral_observatory"));
        assertFalse(SeleneaChallengeFight.enabled(true,"morgras","vanaheim_boss_selenea_field"));
        assertFalse(SeleneaChallengeFight.enabled(true,"selenea_eclipse_witch",null));
        assertTrue(SeleneaChallengeFight.enabled(true,"selenea_eclipse_witch","vanaheim_boss_selenea_field"));
    }

    @Test public void nativeMobHoldsPositionAndVetoesThresholdDamageOnlyWhileRoomOwnsFight() throws Exception {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var at=new Pos(7.5,64,7.5);
            room.loadChunk(at).join();
            room.setBlock(7,63,7,Block.STONE);
            var player=new Viewer().actor;
            player.setInstance(room,at).join();
            var master=JsonParser.parseString("""
                    {"id":"selenea_eclipse_witch","category":"BOSS","entityType":"WITCH","name":"Selenea",
                     "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":10}]}
                    """).getAsJsonObject();
            var boss=CombatMob.challenge(master,5,at,p->p==player,ignored->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(room,at).join();
            var nativeBox=boss.getBoundingBox();
            var active=new AtomicBoolean(true);
            Path root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
            boss.attachSeleneaFight(new SeleneaChallengeFight(boss,room,at,active::get,()->List.of(player),
                    p->p==player,p->Map.of(),MessageCatalog.load(root,"selenea"),p->"ja",1));
            boss.update(50);
            assertTrue(boss.hasNoGravity());
            assertEquals(1.25,boss.getAttributeValue(net.minestom.server.entity.attribute.Attribute.SCALE),0);
            assertEquals(nativeBox.width()*1.25,boss.getBoundingBox().width(),.00001);
            assertEquals(at.y()+2,boss.getPosition().y(),.01);
            assertTrue(boss.canBeAttackedBy(player));
            var outside=at.add(55,0,0);
            room.loadChunk(outside).join();
            room.setBlock(outside.sub(0,.05,0),Block.STONE);
            player.teleport(outside).join();
            assertFalse(boss.canBeAttackedBy(player));
            player.teleport(at).join();
            assertTrue(boss.canBeAttackedBy(player));
            boss.setHealth(boss.getHealth()*.5f);
            assertFalse(boss.canBeAttackedBy(player));
            assertEquals(0,boss.absorbShield(25,1).health(),0);
            float before=boss.getHealth();
            assertFalse(boss.damage(Damage.fromPlayer(player,10)));
            assertEquals(before,boss.getHealth(),0);
            active.set(false);
            boss.update(100);
            assertFalse(boss.hasNoGravity());
            assertSame(nativeBox,boss.getBoundingBox());
            assertEquals(1,boss.getAttributeValue(net.minestom.server.entity.attribute.Attribute.SCALE),0);
            assertTrue(boss.canBeAttackedBy(player));
            assertTrue(boss.damage(Damage.fromPlayer(player,10)));
            assertTrue(boss.getHealth()<before);
            boss.remove();
            player.remove();
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player actor;
        Viewer() {
            actor=new Player(this,new GameProfile(UUID.randomUUID(),"SeleneaOptIn"));
            setPlayer(actor);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){}
    }
}
