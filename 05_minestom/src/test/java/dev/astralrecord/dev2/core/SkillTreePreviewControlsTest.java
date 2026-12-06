package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import org.junit.Test;

public class SkillTreePreviewControlsTest {
    @Test public void distinguishesNodeSelectionFromSecondaryUseAndPreservesSequence() {
        assertEquals(new SkillTreePreviewControls.NodeInput(17, true, -1),
                SkillTreePreviewControls.nodeInput(new ClientAttackPacket(17)));
        assertEquals(new SkillTreePreviewControls.NodeInput(-1, false, 7),
                SkillTreePreviewControls.nodeInput(new ClientUseItemPacket(PlayerHand.MAIN, 7, 0, 0)));
        assertEquals(new SkillTreePreviewControls.NodeInput(-1, true, 9),
                SkillTreePreviewControls.nodeInput(action(ClientPlayerActionPacket.Status.STARTED_DIGGING, 9)));
        assertEquals(new SkillTreePreviewControls.NodeInput(-1, false, 10),
                SkillTreePreviewControls.nodeInput(action(ClientPlayerActionPacket.Status.FINISHED_DIGGING, 10)));
        assertNull(SkillTreePreviewControls.nodeInput(action(ClientPlayerActionPacket.Status.DROP_ITEM, 11)));
    }

    @Test public void offhandUseIsNotAPlayerNodeGestureButMainHandTargetIs() {
        assertNull(SkillTreePreviewControls.nodeInput(new ClientUseItemPacket(PlayerHand.OFF,7,0,0)));
        assertNull(SkillTreePreviewControls.nodeInput(new ClientInteractEntityPacket(17,PlayerHand.OFF,Vec.ZERO,false)));
        assertEquals(new SkillTreePreviewControls.NodeInput(17,false,-1),
                SkillTreePreviewControls.nodeInput(new ClientInteractEntityPacket(17,PlayerHand.MAIN,Vec.ZERO,false)));
    }

    @Test public void rightClickPreviewDoesNotUseDigAcknowledgementsOrClaimToHaveSaved() {
        assertFalse(SkillTreePreviewControls.relockRequest(action(ClientPlayerActionPacket.Status.FINISHED_DIGGING,7)));
        assertFalse(SkillTreePreviewControls.relockRequest(new ClientUseItemPacket(PlayerHand.OFF,9,0,0)));
        assertTrue(SkillTreePreviewControls.relockRequest(new ClientUseItemPacket(PlayerHand.MAIN,9,0,0)));
        var allowed = SkillTreePreviewControls.relockReply(
                dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.RelockCheck.ALLOWED);
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(allowed).contains("解除の保存はまだできません"));
    }

    private static ClientPlayerActionPacket action(ClientPlayerActionPacket.Status status, int sequence) {
        return new ClientPlayerActionPacket(status, Vec.ZERO, BlockFace.TOP, sequence);
    }
}
