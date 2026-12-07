package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class FishingPacketGateTest {
    private static final class Casts implements FishingPacketGate.Casts {
        boolean reserved, inFlight, rightHandled = true, failing;
        int right, left, cancelled;
        @Override public boolean reserves(Player player) { return reserved; }
        @Override public boolean ownsRightClick(Player player) { return reserved || inFlight; }
        @Override public boolean right(Player player) {
            right++;
            if (failing) throw new IllegalStateException("test");
            return rightHandled;
        }
        @Override public boolean left(Player player) { left++; return reserved; }
        @Override public void cancel(Player player) { cancelled++; reserved = false; }
    }
    private final Casts casts = new Casts();
    private boolean hasTarget;
    private final FishingPacketGate gate = new FishingPacketGate(casts, player -> hasTarget);
    private Player player;

    @Before public void prepare() {
        MinecraftServer.init();
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        }, new GameProfile(UUID.randomUUID(),"FishPacket"));
    }
    @After public void cleanup() { if (player != null) player.remove(); }
    private static ClientUseItemPacket use(PlayerHand hand, int id) { return new ClientUseItemPacket(hand,id,0,0); }

    @Test public void normalNpcAndOffhandInputStayOutsideFishing() {
        hasTarget = true;
        assertFalse(gate.claim(player,use(PlayerHand.MAIN,1),10));
        assertFalse(gate.claim(player,new ClientInteractEntityPacket(1,PlayerHand.MAIN,Vec.ZERO,false),10));
        hasTarget = false;
        assertFalse(gate.claim(player,use(PlayerHand.OFF,2),10));
        assertEquals(0,casts.right);
    }

    @Test public void aFlyingCastCanBeReeledEvenWhenLookingAtAnNpcButDoesNotClaimLeftOrEntityInteraction() {
        hasTarget = true;
        casts.inFlight = true;
        assertFalse(gate.claim(player, new ClientPunchPacket(), 20));
        assertFalse(gate.claim(player, new ClientInteractEntityPacket(1, PlayerHand.MAIN, Vec.ZERO, false), 20));
        assertTrue(gate.claim(player, use(PlayerHand.MAIN, 1), 20));
        assertTrue(gate.claim(player, use(PlayerHand.MAIN, 1), 21));
        assertEquals(1, casts.right);
        assertEquals(0, casts.left);
        casts.inFlight = false;
        assertFalse(gate.claim(player, use(PlayerHand.MAIN, 2), 22));
    }

    @Test public void blockUseAndMatchingMainHandAreConsumedOnlyOnce() {
        assertTrue(gate.claim(player,use(PlayerHand.MAIN,1),8));
        assertTrue(gate.claim(player,new ClientPlayerBlockPlacementPacket(PlayerHand.MAIN,Vec.ZERO,BlockFace.TOP,
                0,0,0,false,false,2),8));
        assertTrue(gate.claim(player,use(PlayerHand.MAIN,2),9));
        assertEquals(1,casts.right);
        assertTrue(gate.claim(player,use(PlayerHand.MAIN,3),10));
        assertEquals(2,casts.right);
    }

    @Test public void attackSwingAndDigSettleOnceWhileLockedAndAfterReleaseNormalAttackIsLeftAlone() {
        casts.reserved = true;
        assertTrue(gate.claim(player,new ClientPunchPacket(),20));
        assertTrue(gate.claim(player,new ClientAttackPacket(13),20));
        assertTrue(gate.claim(player,new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.STARTED_DIGGING,
                Vec.ZERO,BlockFace.TOP,6),20));
        casts.reserved = false;
        assertFalse(gate.claim(player,new ClientAttackPacket(13),21));
        assertEquals(1,casts.left);
    }

    @Test public void ambiguousRuntimeFailureSuppressesOnlyTheSameInputAndResetClearsIt() {
        casts.failing = true;
        assertThrows(IllegalStateException.class, () -> gate.claim(player,use(PlayerHand.MAIN,9),20));
        assertTrue(gate.claim(player,use(PlayerHand.MAIN,9),20));
        assertEquals(1,casts.right);
        gate.reset(player);
        casts.failing = false;
        assertTrue(gate.claim(player,use(PlayerHand.MAIN,9),21));
        assertEquals(2,casts.right);
        assertEquals(1,casts.cancelled);
    }

    @Test public void unresolvedCatchConsumesOnlyRodUseAndThrottlesTheRecoveryNotice() {
        var pending = new java.util.concurrent.atomic.AtomicBoolean(true);
        var notices = new java.util.concurrent.atomic.AtomicInteger();
        casts.rightHandled = false;
        var recovery = new FishingPacketGate(casts, ignored -> hasTarget,
                new FishingPacketGate.RecoveryNotice(p -> p == player && pending.get(), p -> notices.incrementAndGet()));
        hasTarget = true;
        assertFalse(recovery.claim(player, use(PlayerHand.MAIN, 1), 10));
        assertFalse(recovery.claim(player, new ClientInteractEntityPacket(1, PlayerHand.MAIN, Vec.ZERO, false), 10));
        hasTarget = false;
        assertFalse(recovery.claim(player, use(PlayerHand.OFF, 2), 10));
        assertFalse(recovery.claim(player, new ClientPunchPacket(), 10));
        assertTrue(recovery.claim(player, use(PlayerHand.MAIN, 3), 10));
        assertTrue(recovery.claim(player, use(PlayerHand.MAIN, 3), 11));
        assertTrue(recovery.claim(player, use(PlayerHand.MAIN, 4), 30));
        assertEquals(1, notices.get());
        assertTrue(recovery.claim(player, use(PlayerHand.MAIN, 5), 70));
        assertEquals(2, notices.get());
        pending.set(false);
        assertFalse(recovery.claim(player, use(PlayerHand.MAIN, 6), 71));
        casts.rightHandled = true;
        assertTrue(recovery.claim(player, use(PlayerHand.MAIN, 7), 72));
        assertEquals(2, notices.get());
    }

    @Test public void aPacketAlreadyClaimedBySkillTreeDoesNotReachFishing() {
        var packet = use(PlayerHand.MAIN,12);
        assertTrue(SkillTreePreviewControls.relockRequest(packet));
        var event = new net.minestom.server.event.player.PlayerPacketEvent(player,packet);
        event.setCancelled(true);
        assertTrue(gate.intercept(event));
        assertEquals(0,casts.right);
        assertTrue(event.isCancelled());
    }
}
