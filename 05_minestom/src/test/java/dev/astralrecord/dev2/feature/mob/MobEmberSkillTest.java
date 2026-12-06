package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class MobEmberSkillTest {
    @Test public void readsSavannaWitchMasterWithoutTreatingTheSpellAsAnArrowOrHex() {
        var master = JsonParser.parseString("""
                {"style":"MAGIC","preferredRange":12,"skills":[{"id":"mob_savanna_witch_ember_bolt",
                "activationRange":16,"cooldownTicks":48,"castTimeTicks":12,"params":{"damageRatio":0.75,
                "projectileSpeed":0.85,"projectileHitRadius":0.25,"homingStrength":0.12,
                "frozenDurationTicks":20,"frozenChance":18,"burningDurationTicks":60,"burningChance":24}}]}
                """).getAsJsonObject();
        assertEquals(new MobEmberSkill(16, 48, 12, .75, .85, .25, .12, 20, 18, 60, 24),
                MobEmberSkill.from(master));
        assertNull(MobBowSkill.from(master));
        assertNull(MobHexSkill.from(master));
    }

    @Test public void sharedVariantsKeepTheirOwnPaceAndDoNotGainExtraConditions() {
        var shieldWitch = JsonParser.parseString("""
                {"preferredRange":7,"skills":[{"id":"mob_savanna_witch_ember_bolt",
                "activationRange":16,"cooldownTicks":90,"castTimeTicks":20,"params":{"damageRatio":0.45,
                "projectileSpeed":0.75,"projectileHitRadius":0.25,"homingStrength":0.06,
                "frozenChance":0,"burningChance":0}}]}
                """).getAsJsonObject();
        assertEquals(new MobEmberSkill(16, 90, 20, .45, .75, .25, .06, 20, 0, 60, 0),
                MobEmberSkill.from(shieldWitch));

        var greenflame = JsonParser.parseString("""
                {"preferredRange":10,"skills":[{"id":"mob_savanna_witch_ember_bolt",
                "activationRange":16,"cooldownTicks":60,"castTimeTicks":16,"params":{"damageRatio":0.60,
                "projectileSpeed":0.85,"projectileHitRadius":0.22,"homingStrength":0.10,
                "frozenDurationTicks":15,"frozenChance":12,"burningDurationTicks":40,"burningChance":18}},
                {"id":"mob_eriva_starhorn_grove_circle","activationRange":12,"cooldownTicks":140}]}
                """).getAsJsonObject();
        assertEquals(new MobEmberSkill(16, 60, 16, .60, .85, .22, .10, 15, 12, 40, 18),
                MobEmberSkill.from(greenflame));
    }

    @Test public void rejectsMalformedMasterWithoutSilentlyChangingCombat() {
        for (String params : new String[]{"[]", "{\"homingStrength\":1.1}", "{\"burningChance\":-1}",
                "{\"projectileSpeed\":0}", "{\"frozenChance\":\"18\"}", "{\"unknown\":1}"}) {
            var master = JsonParser.parseString("""
                    {"skills":[{"id":"mob_savanna_witch_ember_bolt","params":%s}]}
                    """.formatted(params)).getAsJsonObject();
            assertNull(params, MobEmberSkill.from(master));
        }
    }
}
