package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public class MobWebSkillTest {
    @Test public void retainsApprovedWebDefaultsAndKeepsArrowAndWebBindingsIndependent() {
        var combat = JsonParser.parseString(
                "{\"skills\":[{\"id\":\"mob_skeleton_bow_shot\"},{\"id\":\"mob_forest_spider_web_shot\"}]}").getAsJsonObject();
        var web = MobWebSkill.from(combat);
        assertNotNull(MobBowSkill.from(combat));
        assertNotNull(web);
        assertEquals(9, web.activationRange(), 0);
        assertEquals(40, web.cooldownTicks());
        assertEquals(10, web.castTicks());
        assertEquals(.75, web.damageRatio(), 0);
        assertEquals(.90, web.projectileSpeed(), 0);
        assertEquals(.25, web.hitRadius(), 0);
        assertEquals(25, web.weaknessChance(), 0);
        assertEquals(100, web.weaknessTicks());
    }

    @Test public void rejectsUnsafeOrUnknownWebValues() {
        var combat = JsonParser.parseString(
                "{\"skills\":[{\"id\":\"mob_forest_spider_web_shot\",\"params\":{\"weaknessChance\":101}}]}").getAsJsonObject();
        assertNull(MobWebSkill.from(combat));
    }
}
