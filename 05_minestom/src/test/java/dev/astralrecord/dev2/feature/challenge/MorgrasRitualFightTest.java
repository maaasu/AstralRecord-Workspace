package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Metadata;
import net.minestom.server.item.ItemStack;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasRitualFightTest {
    @Test public void nativeRitualKeepsThirtyPercentFloorAndExemptsLateRefugeResends() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try (var receipts = new MorgrasChunkReceipts()) {
            var world = process.instance().createInstanceContainer();
            var home = new Pos(8.5,64,8.5);
            world.loadChunk(home).join();
            for(int x = 0; x < 16; x++) for(int z = 0; z < 16; z++) world.setBlock(x,63,z,Block.STONE);
            var wire = new Fixture();
            var player = wire.player;
            player.setInstance(world,home.add(-4,0,0)).join();
            player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
            player.setHealth(1000);
            var json = JsonParser.parseString("""
                    {"id":"morgras","category":"BOSS","entityType":"ZOMBIE","name":"Moss",
                     "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":12},
                                  {"status":"SPELL_POWER","value":15},{"status":"ACCURACY","value":1000},
                                  {"status":"CRITICAL_RATE","value":0}]}
                    """).getAsJsonObject();
            var boss = CombatMob.challenge(json,5,home,ignored -> true,ignored -> CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(world,home).join();
            receipts.start();
            var ritual = new MorgrasRitualFight(boss,world,home,UUID.randomUUID(),receipts,
                    () -> true,() -> List.of(player),p -> true,p -> true,p -> Map.of());
            ritual.enableJavaModels(p -> true);
            boss.attachMorgrasRitual(ritual);
            assertTrue(boss.damage(Damage.fromPlayer(player,900)));
            assertEquals(.30,boss.healthRatio(),1e-5);
            assertTrue(ritual.tick(0));
            assertTrue(ritual.protectedNow());
            assertFalse(boss.damage(Damage.fromPlayer(player,30)));
            float before = player.getHealth();
            EventDispatcher.call(new PlayerChunkLoadEvent(player,0,0));
            assertTrue(ritual.tick(60)); // First warning receives its floor only at impact: exempt.
            assertEquals(before,player.getHealth(),0);
            assertTrue(wire.blocks.stream().anyMatch(p -> p.blockStateId() == Block.SEA_LANTERN.stateId()));
            assertEquals(Block.STONE,world.getBlock(4,63,8));
            assertTrue(wire.modelIds("astralrecord:morgras_refuge_tile").size() >= 4);
            assertFalse(wire.modelIds("astralrecord:morgras_refuge_lantern").isEmpty());

            player.teleport(new Pos(14.5,64,14.5)).join(); // Outside the selected islands but still in this room.
            assertTrue(ritual.tick(120));
            assertTrue(player.getHealth() < before);
            assertEquals(0,player.getVelocity().lengthSquared(),0);
            float after = player.getHealth();
            var wards = wire.modelIds("astralrecord:morgras_refuge_ward");
            assertFalse(wards.isEmpty());
            assertFalse(wards.stream().allMatch(wire::removed));
            assertTrue(ritual.tick(125));
            assertTrue(wards.stream().allMatch(wire::removed));
            player.teleport(new Pos(2.5,64,2.5)).join();
            EventDispatcher.call(new PlayerChunkLoadEvent(player,0,0));
            assertTrue(ritual.tick(165)); // This wave lost prior exposure.
            assertTrue(ritual.tick(180));
            assertEquals(after,player.getHealth(),0);
            assertFalse(ritual.protectedNow());
            assertTrue(boss.damage(Damage.fromPlayer(player,50)));
            assertTrue(boss.healthRatio() < .30);
            assertTrue(wire.blocks.stream().anyMatch(p -> p.blockStateId() == Block.STONE.stateId()));
            boss.remove();
            player.remove();
        } finally { process.stop(); }
    }

    private static final class Fixture extends PlayerConnection {
        final Player player;
        final List<BlockChangePacket> blocks = new ArrayList<>();
        final List<SendablePacket> delivered = new ArrayList<>();
        Fixture() {
            player = new Player(this,new GameProfile(UUID.randomUUID(),"RefugeRitualTest")) {
                @Override public void sendPackets(Collection<? extends SendablePacket> packets) { packets.forEach(this::sendPacket); }
            };
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        List<Integer> modelIds(String model) {
            return delivered.stream().filter(EntityMetaDataPacket.class::isInstance)
                    .map(EntityMetaDataPacket.class::cast).filter(packet -> packet.entries().values().stream()
                            .map(Metadata.Entry::value).anyMatch(value -> value instanceof ItemStack item
                                    && model.equals(item.get(DataComponents.ITEM_MODEL))))
                    .map(EntityMetaDataPacket::entityId).distinct().toList();
        }
        boolean removed(int id) {
            return delivered.stream().anyMatch(p -> p instanceof DestroyEntitiesPacket d && d.entityIds().contains(id));
        }
        @Override public void sendPacket(SendablePacket packet) {
            delivered.add(packet);
            if (packet instanceof BlockChangePacket block) blocks.add(block);
        }
    }
}
