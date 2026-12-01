package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import org.junit.jupiter.api.Test;

import static io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion.Frame;
import static io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion.Pose;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MossZombieMotionFrameTest {
    @Test
    void raiseHoldsOverheadUntilThreeTicksBeforeImpact() {
        int warningTicks = 25;
        for (int age = 0; age < warningTicks; age++) {
            Frame frame = Frame.sample(Pose.RAISE, age, warningTicks - age);
            if (age < 6) {
                assertEquals(age + 1, frame.model());
            } else if (age < warningTicks - 3) {
                assertEquals(0, frame.model());
            } else {
                assertEquals(7 + age - (warningTicks - 3), frame.model());
                assertEquals(Pose.SLAM, frame.bedrockPose());
            }
        }
    }

    @Test
    void slamHoldsAtContactThenRecoversWithinTheAvailableModels() {
        int previous = 0;
        for (int age = 0; age < 10; age++) {
            Frame frame = Frame.sample(Pose.SLAM, age, 10 - age);
            if (age < 3) assertEquals(0, frame.model());
            assertTrue(frame.model() >= previous);
            assertEquals(frame.model() == 0 ? Pose.SLAM : Pose.NONE, frame.bedrockPose());
            previous = frame.model();
        }
        assertEquals(Pose.SLAM.intermediateFrames(), previous);
    }
}
