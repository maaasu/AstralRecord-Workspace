package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaRoomCombatTest {
    @Test public void earlyTicksAndObserversDoNotTakeNativeDamageAndOneMemberTakesOneHit() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world=process.instance().createInstanceContainer();
            var other=process.instance().createInstanceContainer();
            var center=new Pos(16.5,64,16.5);
            for(int x=0;x<2;x++) for(int z=0;z<2;z++) world.loadChunk(x,z).join();
            other.loadChunk(center).join();
            for(int x=1;x<31;x++) for(int z=1;z<31;z++) world.setBlock(x,63,z,Block.STONE);
            var eligible=new Viewer("SeleneaHit").player;
            var stranger=new Viewer("SeleneaOther").player;
            var wrongWorld=new Viewer("SeleneaAway").player;
            var spectator=new Viewer("SeleneaWatch").player;
            eligible.setInstance(world,center.add(2,0,0)).join();
            stranger.setInstance(world,center.add(3,0,0)).join();
            wrongWorld.setInstance(other,center).join();
            spectator.setInstance(world,center.add(3,0,0)).join();
            spectator.setGameMode(GameMode.SPECTATOR);
            for(var p:List.of(eligible,stranger,wrongWorld,spectator)) {
                p.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
                p.setHealth(1000);
            }
            var master=JsonParser.parseString("""
                    {"id":"selenea_eclipse_witch","category":"BOSS","entityType":"WITCH","name":"Selenea",
                     "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":12},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss=CombatMob.challenge(master,5,center,p->p==eligible,ignored->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(world,center).join();
            var engine=new SeleneaRoomCombat(boss,world,center.asVec(),false,p->p!=stranger,p->Map.of());
            var roster=List.of(eligible,stranger,wrongWorld,spectator);
            var intro=engine.tick(0,center.asVec(),roster).started();
            assertNotNull(intro);
            engine.tick(intro.ends(),center.asVec(),roster);
            var recovery=engine.tick(intro.ends()+1,center.asVec(),roster).started();
            engine.tick(recovery.ends(),center.asVec(),roster);
            var fork=engine.tick(recovery.ends()+1,center.asVec(),roster).started();
            assertNotNull(fork);
            assertEquals(SeleneaCadence.Move.FORK,fork.move());
            engine.tick(fork.ends()-1,center.asVec(),roster);
            assertEquals(1000,eligible.getHealth(),0);
            assertEquals(1,engine.tick(fork.ends(),center.asVec(),roster).hits().size());
            float after=eligible.getHealth();
            assertTrue(after < 1000 && after > 0);
            assertEquals(Vec.ZERO,eligible.getVelocity());
            assertEquals(1000,stranger.getHealth(),0);
            assertEquals(1000,wrongWorld.getHealth(),0);
            assertEquals(1000,spectator.getHealth(),0);
            engine.tick(fork.ends(),center.asVec(),roster);
            assertEquals(after,eligible.getHealth(),0);
            boss.setHealth(boss.getHealth()*.5f);
            assertEquals(0,engine.incomingDamageFactor(),0);
            engine.close(fork.ends()+1);
            assertEquals(1,engine.incomingDamageFactor(),0);
            assertNull(engine.tick(fork.ends()+2,center.asVec(),roster).started());
            boss.remove();
            roster.forEach(Player::remove);
        } finally { process.stop(); }
    }

    @Test public void enteringUltimateDropsNativePressureBoltsAndPendingWaves() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world=process.instance().createInstanceContainer();
            var center=new Pos(16.5,64,16.5);
            for(int x=0;x<2;x++) for(int z=0;z<2;z++) world.loadChunk(x,z).join();
            for(int x=1;x<31;x++) for(int z=1;z<31;z++) world.setBlock(x,63,z,Block.STONE);
            var player=new Viewer("SeleneaPressure").player;
            player.setInstance(world,center.add(5,0,0)).join();
            player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
            player.setHealth(1000);
            var master=JsonParser.parseString("""
                    {"id":"selenea_eclipse_witch","category":"BOSS","entityType":"WITCH","name":"Selenea",
                     "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":10},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss=CombatMob.challenge(master,5,center,p->p==player,ignored->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(world,center).join();
            var fight=new SeleneaRoomCombat(boss,world,center.asVec(),false,p->p==player,p->Map.of());
            fight.enablePressure(0,1);
            int release=-1;
            for(int tick=0;tick<180;tick++) {
                fight.tick(tick,center.asVec(),List.of(player));
                if(fight.pressureFrame().released()) { release=tick;break; }
            }
            assertTrue("Normal pressure must release",release>60);
            assertEquals(3,fight.pressureFrame().bolts());
            boss.setHealth(boss.getHealth()*.5f);
            fight.tick(release+1,center.asVec(),List.of(player));
            assertEquals(SeleneaPressure.Frame.EMPTY,fight.pressureFrame());
            fight.close(release+2);
            boss.remove();
            player.remove();
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        Viewer(String name) {
            player=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        @Override public void sendPacket(SendablePacket packet) {}
    }
}
