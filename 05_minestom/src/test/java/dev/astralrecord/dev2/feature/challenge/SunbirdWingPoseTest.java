package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import org.junit.Test;

public class SunbirdWingPoseTest {
    @Test public void transitionsAreContinuousAndStrikeCompletesItsFourTickSweep() {
        var pose = new SunbirdWingPose();
        pose.sample(0, 1, 0);
        var rested = pose.sample(0, 10, 0).transform(SunbirdWingPose.Part.LEFT_TIP);
        var castBegin = pose.sample(2, 10, 0).transform(SunbirdWingPose.Part.LEFT_TIP);
        assertEquals(rested.translation(), castBegin.translation());
        assertArrayEquals(rested.rotation(), castBegin.rotation(), 0.00001f);
        var cast = pose.sample(2, 26, 0);
        var strikeStart = pose.sample(3, 26, 0);
        assertEquals(cast.transform(SunbirdWingPose.Part.BODY).translation(),
                strikeStart.transform(SunbirdWingPose.Part.BODY).translation());
        var swept = pose.sample(3, 30, 0);
        assertEquals(.42, swept.transform(SunbirdWingPose.Part.BODY).translation().y(), .00001);
        assertNotEquals(cast.transform(SunbirdWingPose.Part.LEFT_TIP).translation(),
                swept.transform(SunbirdWingPose.Part.LEFT_TIP).translation());
    }

    @Test public void knowsBothWingSegmentsAndProducesUnitRotationsInAllModes() {
        for (int mode = 0; mode < 4; mode++) {
            var pose = new SunbirdWingPose();
            var frame = pose.sample(mode, 100, 2);
            for (var bodyPart : SunbirdWingPose.Part.values()) {
                var rot = frame.transform(bodyPart).rotation();
                double norm = 0;
                for (var component : rot) norm += component * component;
                assertEquals(1d, norm, .00001);
            }
            var left = frame.transform(SunbirdWingPose.Part.LEFT_WING).translation();
            var leftTip = frame.transform(SunbirdWingPose.Part.LEFT_TIP).translation();
            var right = frame.transform(SunbirdWingPose.Part.RIGHT_WING).translation();
            var rightTip = frame.transform(SunbirdWingPose.Part.RIGHT_TIP).translation();
            assertEquals(left.x(), -right.x(), .00001);
            assertEquals(left.distance(leftTip), right.distance(rightTip), .00001);
            assertTrue(left.distance(leftTip) > 1);
        }
    }
}
