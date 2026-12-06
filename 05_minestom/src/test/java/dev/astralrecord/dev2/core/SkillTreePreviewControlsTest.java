package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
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

    private static ClientPlayerActionPacket action(ClientPlayerActionPacket.Status status, int sequence) {
        return new ClientPlayerActionPacket(status, Vec.ZERO, BlockFace.TOP, sequence);
    }
}
