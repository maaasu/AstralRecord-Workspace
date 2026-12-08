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

    @Test public void rightClickPreviewDoesNotUseDigAcknowledgementsOrClaimToHaveSaved() throws Exception {
        assertFalse(SkillTreePreviewControls.relockRequest(action(ClientPlayerActionPacket.Status.FINISHED_DIGGING,7)));
        assertFalse(SkillTreePreviewControls.relockRequest(new ClientUseItemPacket(PlayerHand.OFF,9,0,0)));
        assertTrue(SkillTreePreviewControls.relockRequest(new ClientUseItemPacket(PlayerHand.MAIN,9,0,0)));
        var catalog = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of("."), "");
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        var localized = java.util.EnumSet.allOf(
                dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.RelockCheck.class).stream()
                .map(SkillTreePreviewControls::relockReplyKey)
                .map(key -> plain.serialize(catalog.system("ja", key))).toList();
        assertTrue(localized.stream().allMatch(line -> line.startsWith("[AstralRecord] ")));
        assertEquals(4, new java.util.HashSet<>(localized).size());
        assertTrue(localized.stream().anyMatch(line -> line.contains("解除の保存はまだできません")));
        assertTrue(localized.stream().anyMatch(line -> line.contains("接続が切れます")));
    }

    @Test public void offerFailureIsShownOnlyWhileTheSamePageAndCharacterAreActive() throws Exception {
        var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of("."), "");
        var shown = new java.util.ArrayList<net.kyori.adventure.text.Component>();
        Runnable feedback = () -> shown.add(messages.component("ja", "skilltree_offer_unavailable"));
        SkillTreePreviewControls.showIfCurrent(() -> false, () -> true, feedback);
        SkillTreePreviewControls.showIfCurrent(() -> true, () -> false, feedback);
        assertTrue(shown.isEmpty());
        SkillTreePreviewControls.showIfCurrent(() -> true, () -> true, feedback);
        assertEquals(1, shown.size());
        assertEquals("習得条件を確認できませんでした。もう一度お試しください。",
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(shown.getFirst()));
    }

    @Test public void skillTreeSaveNoticesUseTheSharedPrefixAndDistinctMessages() throws Exception {
        var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of("."), "");
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        var keys = java.util.List.of("skilltree_preview_read_only", "skilltree_save_pending",
                "skilltree_save_rejected", "skilltree_save_unavailable", "request_pending");
        var text = keys.stream().map(key -> plain.serialize(messages.system("ja", key))).toList();
        assertTrue(text.stream().allMatch(line -> line.startsWith("[AstralRecord] ")));
        assertEquals(keys.size(), new java.util.HashSet<>(text).size());
    }

    @Test public void activeConfirmedUnlockStillFinishesWhenReadingModifiersFails() throws Exception {
        var seen = new java.util.ArrayList<java.util.Optional<java.util.Map<String,
                dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.Modifier>>>();
        var stderr = new java.io.ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new java.io.PrintStream(stderr, false, java.nio.charset.StandardCharsets.UTF_8)) {
            System.setErr(capture);
            SkillTreePreviewControls.afterConfirmedUnlock(() -> {
                throw new java.io.IOException("APIがHTTP 503を返しました");
            }, seen::add);
        } finally {
            System.setErr(original);
        }
        assertEquals(java.util.List.of(java.util.Optional.empty()), seen);
        var log = stderr.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(log.contains("習得後の能力補正"));
        assertTrue(log.contains("HTTP 503"));
        var values = java.util.Map.of("STRENGTH",
                new dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.Modifier(2, 0));
        SkillTreePreviewControls.afterConfirmedUnlock(() -> java.util.Optional.of(values), seen::add);
        assertEquals(java.util.List.of(java.util.Optional.empty(), java.util.Optional.of(values)), seen);
    }

    private static ClientPlayerActionPacket action(ClientPlayerActionPacket.Status status, int sequence) {
        return new ClientPlayerActionPacket(status, Vec.ZERO, BlockFace.TOP, sequence);
    }
}
