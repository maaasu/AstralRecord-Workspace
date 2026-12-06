package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.component.DataComponents;
import org.junit.Test;

public class MorgrasModelFramesTest {
    @Test public void usesPublishedJavaAssetsAndCachesThePose() {
        net.minestom.server.MinecraftServer.init();
        var idle = MorgrasJavaFrames.frame(0, false);
        assertEquals("astralrecord:midgard_moss_zombie", idle.get(DataComponents.ITEM_MODEL));
        assertTrue(idle.get(DataComponents.CUSTOM_MODEL_DATA).strings().isEmpty());
        var left = MorgrasJavaFrames.frame(8, true).get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of("walk_a"), left.strings());
        assertEquals(List.of(8f), left.floats());
        assertEquals(List.of(true), left.flags());
        var right = MorgrasJavaFrames.frame(-3, false).get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of("walk_b"), right.strings());
        assertEquals(List.of(3f), right.floats());
        assertTrue(right.flags().isEmpty());
        assertSame(idle, MorgrasJavaFrames.frame(0, false));
    }

    @Test public void slowWalkingUsesBothFeetAndStopsWithoutSkippingPoses() {
        var gait = new MorgrasGait();
        boolean left = false, right = false;
        for (int tick = 0; tick < 120; tick++) {
            int before = gait.frame();
            gait.advance(.055, false);
            assertTrue(Math.abs(gait.frame() - before) <= 2);
            left |= gait.frame() > 0;
            right |= gait.frame() < 0;
        }
        assertTrue(left && right);
        for (int tick = 0; tick < 22; tick++) gait.advance(0, false);
        assertEquals(0, gait.frame());
        gait.advance(12, true);
        assertEquals(0, gait.frame());
    }
}
