package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.mob.FieldMobFixture;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.effect.FieldMobMagicDamage;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class IncomingMobMagicOnceTest {
    @Test(timeout = 30000) public void fieldSpellAppliesBulwarkOnceWithOrWithoutRpgDamageListener() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var instance = manager.createInstanceContainer();
        var spawn = new Pos(6.5, 70, 8.5);
        instance.loadChunk(spawn).join();
        var mob = FieldMobFixture.witchForMitigationTest(spawn);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "Bulwark"));
        wire.setPlayer(player);
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        try {
            mob.setInstance(instance, spawn).join();
            player.setInstance(instance, spawn.add(3, 0, 0)).join();
            player.setGameMode(GameMode.ADVENTURE);
            player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(200d);
            var effect = new JsonObject();
            effect.addProperty("incomingMultiplier", .5);
            assertTrue(new SkillEffects().execute(player, "paladin_guardian_bulwark", effect, Map.of(), Set.of(),
                    ignored -> {}, () -> true));

            player.setHealth(200f);
            assertTrue(FieldMobMagicDamage.fire(mob, player, Map.of("FIRE_RESISTANCE", 20d), 1d));
            assertEquals(160, player.getHealth(), 1e-3);
            var postFactor = new AtomicReference<Double>();
            var shield = new SkillCasting();
            shield.refillAfterFieldDeath(Map.of("MAX_SHIELD", 10d), true);
            player.eventNode().addListener(EntityDamageEvent.class, event -> {
                double multiplier = SkillActions.incomingDamageMultiplier(player, event.getDamage());
                postFactor.set(multiplier);
                event.getDamage().setAmount((float) shield.shieldDamage(event.getDamage().getAmount() * multiplier));
            });
            assertTrue(SkillBuffs.apply(player, "another-reduction", 100,
                    List.of(new SkillBuffs.Modifier("INCOMING_DAMAGE_MULTIPLIER", SkillBuffs.Operation.SCALAR, -.25)), false));
            player.setHealth(200f);
            assertTrue(FieldMobMagicDamage.fire(mob, player, Map.of("FIRE_RESISTANCE", 20d), 1d));
            assertEquals(.75, postFactor.get(), 1e-6);
            assertEquals(180, player.getHealth(), 1e-3); // (100 × .8 × .5 × .75) - 10
            assertEquals(0, shield.currentShield(), 1e-6);
            // Unmarked damage still receives Bulwark at the ordinary downstream boundary.
            assertEquals(.375, SkillActions.incomingDamageMultiplier(player, Damage.fromEntity(mob, 40)), 1e-6);
        } finally {
            player.remove();
            mob.remove();
            manager.unregisterInstance(instance);
        }
    }
}
