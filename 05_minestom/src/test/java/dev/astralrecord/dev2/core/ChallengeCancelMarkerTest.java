package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class ChallengeCancelMarkerTest {
    @Test public void placesMarkerAndResultPromptWithoutChangingArenaBlocks() {
        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var center = new Pos(1.5, 64, 1.5);
        instance.loadChunk(center).join();
        instance.setBlock(center.sub(0, 1, 0), Block.STONE);
        try (var marker = ChallengeCancelMarker.show(instance, center, Component.text("中止"))) {
            assertNotNull(marker);
            assertEquals(4, instance.getEntities().size());
            var target = instance.getEntities().stream().filter(e -> e.getEntityType() == EntityType.INTERACTION)
                    .findFirst().orElseThrow();
            assertTrue(marker.matches(target));
            assertEquals(center.add(0, .35, 0), target.getPosition());
            var label = instance.getEntities().stream().filter(e -> e.getEntityType() == EntityType.TEXT_DISPLAY)
                    .findFirst().orElseThrow();
            assertFalse(marker.matches(label));
            var meta = (TextDisplayMeta) label.getEntityMeta();
            assertFalse(meta.isSeeThrough());
            assertEquals(Component.text("中止"), meta.getText());
            marker.showResult(Component.text("終了"));
            assertEquals(Component.text("終了"), meta.getText());
            assertEquals(Block.STONE, instance.getBlock(center.sub(0, 1, 0)));
            assertEquals(Block.AIR, instance.getBlock(center));
        } finally {
            assertTrue(instance.getEntities().isEmpty());
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
    @Test public void lateChunkCompletionCannotAttachAfterRunClosesOrChangesWorld() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var original = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        try {
            var running = dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State.RUNNING;
            var result = dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State.RESULT;
            var closing = dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State.CLOSING;
            assertTrue(ChallengeCancelMarker.canAttach(original, original, running));
            assertTrue(ChallengeCancelMarker.canAttach(original, original, result));
            assertFalse(ChallengeCancelMarker.canAttach(original, original, closing));
            assertFalse(ChallengeCancelMarker.canAttach(original, other, running));
            assertFalse(ChallengeCancelMarker.canAttach(original, null, result));
            ChallengeCancelMarker.bestEffort(() -> { throw new IllegalStateException("fixture"); });
        } finally {
            manager.unregisterInstance(original);
            manager.unregisterInstance(other);
        }
    }
    @Test public void dungeonHintLeavesReturnBlockAndClickTargetAvailable() {
        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var center = new Pos(1.5, 64, 1.5);
        instance.loadChunk(center).join();
        instance.setBlock(center, Block.LODESTONE);
        try (var marker = ChallengeCancelMarker.showHint(instance, center, Component.text("中止"))) {
            assertNotNull(marker);
            assertEquals(1, instance.getEntities().size());
            var label = instance.getEntities().iterator().next();
            assertEquals(EntityType.TEXT_DISPLAY, label.getEntityType());
            assertFalse(marker.matches(label));
            assertEquals(Block.LODESTONE, instance.getBlock(center));
            marker.showResult(Component.text("終了"));
            assertEquals(Component.text("終了"), ((TextDisplayMeta) label.getEntityMeta()).getText());
        } finally {
            assertTrue(instance.getEntities().isEmpty());
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
}
