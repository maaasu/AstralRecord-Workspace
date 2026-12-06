package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SunbirdArenaFightTest {
    @Test public void chargeBlocksHealthAndShieldThenClearsOnFightClosureWithoutSendingAcrossInstances() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var arena = process.instance().createInstanceContainer();
            var elsewhere = process.instance().createInstanceContainer();
            var home = new Pos(2, 70, 2);
            arena.loadChunk(home).join();
            elsewhere.loadChunk(home).join();
            var member = new Observer(".SunFixture");
            var outside = new Observer("OtherWorld");
            var beyondRing = new Observer("BeyondRing");
            var spectator = new Observer("Spectator");
            member.player.setInstance(arena, home.add(3, 0, 0)).join();
            outside.player.setInstance(elsewhere, home).join();
            beyondRing.player.setInstance(arena, home.add(19, 0, 0)).join();
            spectator.player.setInstance(arena, home).join();
            spectator.player.setGameMode(GameMode.SPECTATOR);
            var json = JsonParser.parseString("""
                    {"id":"midgard_savanna_sunbird","category":"BOSS","entityType":"PARROT","name":"Sunbird",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":100},
                                  {"status":"ACCURACY","value":1000},{"status":"CRITICAL_RATE","value":0}],
                     "shield":{"enabled":true,"max":70,"rechargeTimeSeconds":30,"rechargeAmount":70},
                     "ai":{"combat":{"style":"MAGIC"}}}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(json, 10, home, ignored -> true, ignored -> CombatDefense.NONE,
                    null, 1, 1, 0, 0);
            boss.setInstance(arena, home).join();
            assertEquals(100d, boss.skillStats().get("ATTACK"), .0001);
            boss.setHealth((float)(boss.getAttributeValue(Attribute.MAX_HEALTH) * .29d));
            var active = new AtomicBoolean(true);
            var fight = new SunbirdArenaFight(boss, arena, home, active::get,
                    () -> List.of(member.player, outside.player, spectator.player, beyondRing.player), ignored -> true,
                    ignored -> Map.of(), new Random(3));
            var artworkAttempted = new AtomicBoolean();
            fight.enablePackEffects(player -> {
                artworkAttempted.set(true);
                throw new IllegalStateException("fixture: pack pipeline unavailable");
            });
            boss.attachSunbirdFight(fight);
            member.wire.clear();
            outside.wire.clear();
            spectator.wire.clear();
            float beyondHealth = beyondRing.player.getHealth();
            float insideHealth = member.player.getHealth();
            assertTrue(fight.tick(0));
            assertTrue(artworkAttempted.get());
            assertEquals(beyondHealth, beyondRing.player.getHealth(), 0f);
            assertEquals(2, fight.motion(0, false));
            assertTrue(boss.isInvulnerable());
            assertEquals(home.y() + 5, boss.getPosition().y(), 0.0001);
            assertFalse(boss.canBeAttackedBy(member.player));
            assertFalse(boss.damage(Damage.fromPlayer(member.player, 100f)));
            assertEquals(0d, boss.absorbShield(20, 1).shield(), 0.0001);
            assertTrue(member.wire.stream().anyMatch(ParticlePacket.class::isInstance));
            assertFalse(outside.wire.stream().anyMatch(ParticlePacket.class::isInstance));
            assertFalse(spectator.wire.stream().anyMatch(ParticlePacket.class::isInstance));
            assertTrue(fight.tick(100));
            assertTrue(beyondRing.player.getHealth() < beyondHealth);
            assertEquals(insideHealth, member.player.getHealth(), 0f);
            assertEquals(2, fight.motion(100, true));
            assertEquals(home.y(), boss.getPosition().y(), 0.0001);
            assertTrue(boss.isInvulnerable());
            active.set(false);
            assertFalse(fight.tick(105));
            assertEquals(0, fight.motion(105, false));
            assertEquals(1, fight.motion(105, true));
            assertFalse(fight.immune());
            assertFalse(boss.isInvulnerable());
            assertTrue(boss.canBeAttackedBy(member.player));
            assertEquals(20d, boss.absorbShield(20, 1).shield(), 0.0001);
            fight.close();
            boss.remove();
            member.player.remove();
            outside.player.remove();
            spectator.player.remove();
            beyondRing.player.remove();
        } finally {
            process.stop();
        }
    }

    private static final class Observer extends PlayerConnection {
        final Player player;
        final List<SendablePacket> wire = new ArrayList<>();
        Observer(String name) {
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
        }
        @Override public void sendPacket(SendablePacket packet) { wire.add(packet); }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("localhost", 0); }
    }
}
