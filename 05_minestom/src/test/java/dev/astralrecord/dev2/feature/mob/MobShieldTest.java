package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.util.Map;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;

public class MobShieldTest {
    @Test public void configuredShieldStartsRechargeOnlyAfterBreakAndUsesMasterAmountAndReduction() {
        var shield = MobShield.from(JsonParser.parseString("""
                {"enabled":true,"max":70,"rechargeTimeSeconds":30,"rechargeAmount":50}
                """), Map.of("SHIELD_RECHARGE_REDUCTION", 50d));
        assertEquals(70d, shield.current(), 0);
        assertEquals(30d, shield.absorb(15, 2, 10), 0);
        shield.update(1000, true);
        assertEquals(40d, shield.current(), 0);
        assertEquals(40d, shield.absorb(45, 1, 1010), 0);
        shield.update(1309, true);
        shield.update(1310, false);
        assertEquals(0d, shield.current(), 0);
        shield.update(1311, true);
        assertEquals(50d, shield.current(), 0);
        assertEquals(50d, shield.displayCapacity(), 0);
    }

    @Test public void disabledAndNonrechargingShieldsNeverRebuildButExistingStatFallbackDoes() {
        var none = MobShield.from(JsonParser.parseString("{\"enabled\":false,\"max\":70}"), Map.of("MAX_SHIELD", 20d));
        assertEquals(0d, none.current(), 0);
        var fixed = MobShield.from(JsonParser.parseString("{\"enabled\":true,\"max\":70}"), Map.of());
        assertEquals(70d, fixed.absorb(100, 1, 0), 0);
        fixed.update(10000, true);
        assertEquals(0d, fixed.current(), 0);
        var fallback = MobShield.from(null, Map.of("MAX_SHIELD", 20d));
        assertEquals(10d, fallback.absorb(10, 1, 0), 0);
        fallback.update(99, true);
        assertEquals(10d, fallback.current(), 0);
        fallback.update(100, true);
        assertEquals(20d, fallback.current(), 0);
    }

    @Test public void challengeWithOmittedAttackIntervalRetainsMasterStatsAndExplicitShield() {
        MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"id":"midgard_savanna_sunbird","category":"BOSS","name":"Sunbird","entityType":"PARROT",
                 "shield":{"enabled":true,"max":70,"rechargeTimeSeconds":30},
                 "baseStats":[{"status":"MAX_HEALTH","value":1000},{"status":"ATTACK","value":95},
                              {"status":"ACCURACY","value":90},{"status":"KNOCKBACK_RESISTANCE","value":100}],
                 "ai":{"combat":{"style":"MAGIC","preferredRange":10}}}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(master, 10, Pos.ZERO, player -> true, player -> CombatDefense.NONE,
                null, 1, 1, 0, 0);
        try {
            assertEquals(95d, mob.skillStats().get("ATTACK"), 0);
            assertEquals(90d, mob.skillStats().get("ACCURACY"), 0);
            assertEquals(100d, mob.skillStats().get("KNOCKBACK_RESISTANCE"), 0);
            assertEquals(30d, mob.absorbShield(15, 2).shield(), 0);
            assertEquals(40d, mob.absorbShield(42, 1).shield(), 0);
        } finally {
            mob.remove();
        }
    }
}
