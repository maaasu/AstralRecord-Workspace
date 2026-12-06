package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonParser;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MobBowSkillTest {
    @Test public void matchesWallArchersMasterAndDoesNotInterpretOtherSkillsAsArrows() {
        var config = JsonParser.parseString("""
                {"preferredRange":10,"skills":[{"id":"unrelated"},
                  {"id":"mob_skeleton_bow_shot","activationRange":14,"cooldownTicks":48,"castTimeTicks":16,
                   "params":{"damageRatio":1,"projectileSpeed":1.25,"projectileHitRadius":0.20}}]}
                """).getAsJsonObject();
        assertEquals(new MobBowSkill(14,48,16,1,1.25,.20), MobBowSkill.from(config));
        assertNull(MobBowSkill.from(JsonParser.parseString("""
                {"skills":[{"id":"mob_skeleton_bow_shot","params":{"projectileSpeed":0}}]}
                """).getAsJsonObject()));
    }

    @Test public void readsEachWitchMastersCastTimingWithoutMakingItAnArrow() {
        for (long cooldown : new long[] {48, 68}) {
            var combat = JsonParser.parseString("""
                    {"skills":[{"id":"mob_witch_forest_hex_bolt","activationRange":14,
                      "cooldownTicks":%d,"castTimeTicks":20}]}
                    """.formatted(cooldown)).getAsJsonObject();
            assertEquals(new MobHexSkill(14, cooldown, 20), MobHexSkill.from(combat));
            assertNull(MobBowSkill.from(combat));
        }
        var invalid = JsonParser.parseString("""
                {"skills":[{"id":"mob_witch_forest_hex_bolt","params":{"speed":2}}]}
                """).getAsJsonObject();
        assertNull(MobHexSkill.from(invalid));
    }

    @Test public void sweptArrowCrossesAnEntireHitboxEvenWhenTheEndPositionDoesNotTouch() {
        var min = new Vec(2, 0, -1);
        var max = new Vec(3, 2, 1);
        assertEquals(.4, MobBowSkill.entry(new Vec(0, 1, 0), new Vec(5, 0, 0), min, max), 1e-9);
        assertEquals(.4, MobBowSkill.entry(new Vec(5, 1, 0), new Vec(-5, 0, 0), min, max), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, MobBowSkill.entry(new Vec(0, 3, 0), new Vec(5, 0, 0), min, max), 0);
    }
}
