package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonParser;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MobProjectileSkillTest {
    @Test public void matchesWallArchersMasterAndDoesNotInterpretOtherSkillsAsArrows() {
        var config = JsonParser.parseString("""
                {"preferredRange":10,"skills":[{"id":"unrelated"},
                  {"id":"mob_skeleton_bow_shot","activationRange":14,"cooldownTicks":48,"castTimeTicks":16,
                   "params":{"damageRatio":1,"projectileSpeed":1.25,"projectileHitRadius":0.20}}]}
                """).getAsJsonObject();
        assertEquals(new MobProjectileSkill(14,48,16,1,1.25,.20), MobProjectileSkill.from(config));
        assertNull(MobProjectileSkill.from(JsonParser.parseString("""
                {"skills":[{"id":"mob_skeleton_bow_shot","params":{"projectileSpeed":0}}]}
                """).getAsJsonObject()));
    }

    @Test public void forestSpiderDefaultsDoNotEnableOtherWebOrUnknownSkills() {
        var web = MobProjectileSkill.from(JsonParser.parseString("""
                {"skills":[{"id":"mob_forest_spider_web_shot"}]}""").getAsJsonObject());
        assertEquals(new MobProjectileSkill(9, 40, 10, .75, .90, .25,
                MobProjectileSkill.Kind.WEB, 25, 100), web);
        assertNull(MobProjectileSkill.from(JsonParser.parseString("""
                {"skills":[{"id":"mob_vine_spider_fan_web"}]}""").getAsJsonObject()));
        assertNull(MobProjectileSkill.from(JsonParser.parseString("""
                {"skills":[{"id":"mob_forest_spider_web_shot","params":{"weaknessChance":101}}]}""").getAsJsonObject()));
    }

    @Test public void sweptArrowCrossesAnEntireHitboxEvenWhenTheEndPositionDoesNotTouch() {
        var min = new Vec(2, 0, -1);
        var max = new Vec(3, 2, 1);
        assertEquals(.4, MobProjectileSkill.entry(new Vec(0, 1, 0), new Vec(5, 0, 0), min, max), 1e-9);
        assertEquals(.4, MobProjectileSkill.entry(new Vec(5, 1, 0), new Vec(-5, 0, 0), min, max), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, MobProjectileSkill.entry(new Vec(0, 3, 0), new Vec(5, 0, 0), min, max), 0);
    }
}
