package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import org.junit.Test;

public class SpreadExplosionProgramTest {
    private static final String DECLARATION = """
            {"version":1,"operation":"rangedSpreadExplosion",
             "projectile":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","count":"pelletCount",
                "angle":"spreadAngle","trajectory":"straight","muzzleAdvance":0.8},
             "impact":{"trigger":"firstEntityOrBlockPerProjectile","onMiss":"none","recordDirectTarget":"excludeFromItsOwnSplash",
                "separateProjectilesCanHitSameTarget":true,"directDamage":"damageRatio","explosionDamage":"explosionDamageRatio",
                "visibleRadius":"explosionRadius","maxSplashTargets":"maxExplosionTargets","attack":"RANGED","element":"NONE","anyConditionMultiplier":2},
             "inherited":{"grant":"commonGrantOnceOnAcceptedCast","normalProjectileCount":5,"normalSpreadAngle":20,
                "durationCost":"firstImpactIncludingBlockOrEvade","onMiss":"keepDuration","additionalResourceCost":false,"inheritsExplosion":false},
             "presentation":"verdantBurst"}
            """;

    public static SpreadExplosionProgram program() throws IOException { return SpreadExplosionProgram.parse(DECLARATION); }

    public static JsonObject params() {
        return JsonParser.parseString("""
                {"range":24,"projectileSpeed":1.6,"projectileHitRadius":0.6,"pelletCount":1,"spreadAngle":20,
                 "damageRatio":2,"explosionDamageRatio":1,"explosionRadius":3,"maxExplosionTargets":6,
                 "inheritanceDurationTicks":2980}
                """).getAsJsonObject();
    }

    @Test public void readsMasterPelletsAndKeepsThePinnedInheritedSpreadSeparate() throws IOException {
        var values = params();
        var p = program();
        assertEquals(1, p.resolve(values).projectileCount());
        assertEquals(5, p.resolve(values).inherited().shots());
        assertEquals(20d, p.resolve(values).inherited().angle(), 0);
        assertEquals(.8d, p.resolve(values).muzzleAdvance(), 0);
        for (int count : new int[]{1, 3, 5}) {
            values.addProperty("pelletCount", count);
            assertEquals(count, p.resolve(values).projectileCount());
        }
        for (int count : new int[]{0, 2, 6, 48}) {
            values.addProperty("pelletCount", count);
            assertNull(p.resolve(values));
        }
        values.addProperty("pelletCount", 3);
        values.addProperty("spreadAngle", 61);
        assertNull(p.resolve(values));
    }

    @Test public void rejectsInvalidSharedPolicyWithoutExecutingItsEffect() {
        for (String bad : new String[]{
                DECLARATION.replace("\"normalProjectileCount\":5", "\"normalProjectileCount\":4"),
                DECLARATION.replace("\"normalSpreadAngle\":20", "\"normalSpreadAngle\":90"),
                DECLARATION.replace("\"inheritsExplosion\":false", "\"inheritsExplosion\":true"),
                DECLARATION.replace("\"anyConditionMultiplier\":2", "\"anyConditionMultiplier\":2,\"anyConditionMultiplier\":2"),
                DECLARATION.replace("excludeFromItsOwnSplash", "includeTwice")}) {
            assertThrows(IOException.class, () -> SpreadExplosionProgram.parse(bad));
        }
    }
}
