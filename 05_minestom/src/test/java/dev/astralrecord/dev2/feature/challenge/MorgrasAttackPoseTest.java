package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import org.junit.Test;

public class MorgrasAttackPoseTest {
    @Test public void accelerationAndRecoveryMatchTheExistingJavaAndBedrockAssetStates() {
        assertEquals(1, MorgrasAttackPose.warning(0, 30).index());
        assertEquals(0, MorgrasAttackPose.warning(6, 24).index());
        assertEquals(7, MorgrasAttackPose.warning(27, 3).index());
        assertEquals(2, MorgrasAttackPose.warning(29, 1).bedrockMotion());
        assertEquals("slam", MorgrasAttackPose.warning(30, 0).asset());
        assertEquals(2, MorgrasAttackPose.impact(10).bedrockMotion());
        assertEquals(5, MorgrasAttackPose.impact(1).index());
        assertEquals(MorgrasAttackPose.IDLE, MorgrasAttackPose.impact(0));
    }

    @Test public void javaUsesExistingModelCasesAndCachesHurtFrame() {
        MinecraftServer.init();
        var frame = MorgrasAttackPose.warning(29,1);
        var item = MorgrasJavaFrames.frame(-3,true,frame);
        assertSame(item, MorgrasJavaFrames.frame(3,true,frame));
        var data = item.get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of("raise"),data.strings());
        assertEquals(List.of(9f),data.floats());
        assertEquals(List.of(true),data.flags());
        var normal = MorgrasJavaFrames.frame(-3,false,MorgrasAttackPose.IDLE);
        assertSame(MorgrasJavaFrames.frame(-3,false),normal);
    }
}
