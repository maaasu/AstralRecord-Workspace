package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class NativeFishingCombatTest {
    private static final Pos HOME = new Pos(2, 64, 2);
    private InstanceContainer world;
    private final List<Entity> entities = new ArrayList<>();

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
    }

    @After public void cleanup() {
        entities.forEach(Entity::remove);
        if (world != null) MinecraftServer.getInstanceManager().unregisterInstance(world);
    }

    private Player player(String name) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        spawn(player);
        return player;
    }

    private void spawn(Entity entity) throws Exception {
        entity.setInstance(world, HOME).get(5, TimeUnit.SECONDS);
        entities.add(entity);
    }

    @Test public void guardedCombatAcceptsOnlyOwnerAndTrustedPetDuringReleasedWindow() throws Exception {
        var owner = player("FishOwner");
        var stranger = player("FishGuest");
        var pet = new Entity(EntityType.WOLF);
        var otherPet = new Entity(EntityType.WOLF);
        spawn(pet);
        spawn(otherPet);
        var combat = new NativeFishingCombat(actor -> actor == pet ? owner : stranger);
        var fish = (CombatMob) combat.create(owner, FishingFixtures.FISH, HOME);
        spawn(fish);
        assertTrue(fish.isFishingMob());
        assertFalse(fish.canBeAttackedBy(owner));
        assertFalse(fish.damage(Damage.fromPlayer(owner, 500)));
        var allowed = new AtomicBoolean();
        var defeated = new AtomicInteger();
        var health = new ArrayList<Double>();
        try (var handle = combat.register(owner, fish, FishingFixtures.FISH, allowed::get, health::add,
                defeated::incrementAndGet)) {
            assertEquals(FishingFixtures.FISH.maxHealth(), handle.maxHealth(), 0);
            assertEquals(List.of(handle.maxHealth()), health);
            assertFalse(fish.damage(Damage.fromPlayer(owner, 500)));
            allowed.set(true);
            assertTrue(fish.canBeAttackedBy(owner));
            assertFalse(fish.canBeAttackedBy(stranger));
            assertFalse(fish.damage(Damage.fromPlayer(stranger, 500)));
            assertFalse(fish.damage(Damage.fromEntity(otherPet, 500)));
            assertFalse(fish.damage(new Damage(DamageType.GENERIC,null,null,null,500)));
            assertTrue(fish.damage(Damage.fromEntity(pet, 500)));
            assertTrue(fish.isDead());
            assertEquals(1, defeated.get());
            assertFalse(fish.damage(Damage.fromPlayer(owner, 500)));
            assertEquals(1, defeated.get());
        }
    }

    @Test public void closingRegistrationOrDirectRemovalCannotAwardACatch() throws Exception {
        var owner = player("FishOwner");
        var combat = new NativeFishingCombat(actor -> null);
        var fish = (CombatMob) combat.create(owner, FishingFixtures.FISH, HOME);
        spawn(fish);
        var defeated = new AtomicInteger();
        var handle = combat.register(owner, fish, FishingFixtures.FISH, () -> true, hp -> {}, defeated::incrementAndGet);
        handle.close();
        assertFalse(fish.damage(Damage.fromPlayer(owner, 500)));
        fish.kill();
        assertEquals(0, defeated.get());
    }
}
