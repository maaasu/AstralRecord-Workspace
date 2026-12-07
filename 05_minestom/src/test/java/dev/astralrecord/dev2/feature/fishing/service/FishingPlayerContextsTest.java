package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterCombat;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class FishingPlayerContextsTest {
    private final UUID playerId=UUID.randomUUID(), account=UUID.randomUUID(), rod=UUID.randomUUID(),
            connectionId=UUID.randomUUID(), lease=UUID.randomUUID();
    private final AtomicInteger rolls = new AtomicInteger();
    private final FishingGeneration generation = new FishingGeneration("old", FishingFixtures.catalog());
    private InstanceContainer instance;
    private Player player;
    private CharacterState character;
    private FishingPlayerContexts.PlayerView active;
    private FishingService service;
    private FishingPlayerContexts contexts;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        instance=MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        var conn=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        conn.setClientState(ConnectionState.PLAY);
        conn.setServerState(ConnectionState.PLAY);
        player=new Player(conn,new GameProfile(playerId,"RodFixture"));
        player.setInstance(instance,new Pos(2,64,2)).get(5,TimeUnit.SECONDS);
        var itemDef=JsonParser.parseString("""
                {"equipment":{"tag":"FISHING_ROD","slot":"TOOL"}}
                """).getAsJsonObject();
        var itemRoll=JsonParser.parseString("""
                {"equipmentInstanceId":"%s","itemId":"rod","statRolls":[
                    {"status":"FISHING_LEVEL","min":"1","max":"1"},
                    {"status":"CAST_DISTANCE","min":"4","max":"6"},
                    {"status":"ATTACK","min":"8","max":"12"}
                ]}
                """.formatted(rod)).getAsJsonObject();
        var combat=CharacterCombat.calculate(0,1,"adventurer",1,Map.of(),List.of(),Map.of(1,itemRoll),
                id -> itemDef);
        var held=new CharacterState.Item("rod","釣り竿",1,null,rod);
        character=new CharacterState(playerId, account,"RodFixture",0,0,1,0,
                "adventurer","冒険者",1,0,0,0,0,0,false,Map.of(),List.of(),Map.of(1,held),
                List.of(),List.of(),new CharacterHealth(20,Map.of()),combat);
        active=view(lease,"old",generation,true);
        equip(rod);
        contexts=new FishingPlayerContexts(p -> active, () -> { rolls.incrementAndGet(); return .5; });
        service=new FishingService(contexts,(p,c) -> { throw new AssertionError("not starting a scene"); },
                (p,c) -> { throw new AssertionError("not granting a catch"); });
    }

    private FishingPlayerContexts.PlayerView view(UUID lease, String revision, FishingGeneration masters, boolean ready) {
        return new FishingPlayerContexts.PlayerView(character,connectionId,lease,"fixture_world",revision,masters,ready);
    }

    private void equip(UUID value) {
        player.getInventory().setItemStack(0,ItemStack.of(Material.FISHING_ROD)
                .withTag(Tag.String("astralrecord.projected_item"),"rod")
                .withTag(Tag.String("astralrecord.instance"),value.toString()));
    }

    @After public void cleanup() {
        if(service != null) service.close();
        if(player != null) player.remove();
        if(instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test public void preparingASecondCastRequiresMatchingMasterButFlightUsesThePinnedRolls() {
        var first=service.capture(player);
        assertNotNull(first);
        assertNotNull(first.context().definition());
        assertEquals(2,rolls.get());
        assertEquals(5,first.context().castDistance(),0);
        active=view(lease,"new",generation,true);
        assertNull(service.capture(player));
        assertTrue(service.matches(player,first));
        assertEquals(2,rolls.get());
    }

    @Test public void recoveryOnlyBlocksTheMatchingReadyCharacterWithTheirUsableRod() {
        var pending = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID());
        var gated = new FishingPlayerContexts(p -> active, () -> { rolls.incrementAndGet(); return .5; },
                id -> id.equals(pending.get()));
        assertNotNull(gated.current(player));
        assertFalse(gated.blockedByRecovery(player));

        pending.set(account);
        assertNull(gated.current(player));
        assertTrue(gated.blockedByRecovery(player));
        assertEquals(2, rolls.get());
        equip(UUID.randomUUID());
        assertFalse(gated.blockedByRecovery(player));
        equip(rod);
        active = view(lease, "old", generation, false);
        assertFalse(gated.blockedByRecovery(player));
        active = view(lease, "old", generation, true);
        pending.set(null);
        assertFalse(gated.blockedByRecovery(player));
        assertNotNull(gated.current(player));
    }

    @Test public void wrongHeldItemLeaseOrReadinessCannotTransferTheOriginalCast() {
        var first=service.capture(player);
        var otherRod=UUID.randomUUID();
        equip(otherRod);
        assertNull(service.capture(player));
        assertFalse(service.matches(player,first));
        equip(rod);
        var anotherLease=UUID.randomUUID();
        active=view(anotherLease,"old",generation,true);
        assertEquals(anotherLease,contexts.live(player,first).identity().lease());
        assertFalse(service.matches(player,first));
        active=view(lease,"old",generation,false);
        assertNull(contexts.live(player,first));
        assertFalse(service.matches(player,first));
    }
}
