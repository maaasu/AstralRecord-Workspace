package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.*;

public final class PetCooldownClockTest {
    @Test public void acceptsOnlyRealPaperMillisecondTimestampsWithoutOverflow() {
        var saved = PetCooldownClock.parse(JsonParser.parseString("""
                {"__basic_attack":1700000000500,"fang":1700000003000,"bad":0.5,
                 "overflow":9223372036854775808,"string":"1700000004000","expired":-1}
                """));
        assertEquals(Map.of("__basic_attack", 1700000000500L, "fang", 1700000003000L), saved);
        assertEquals(600, PetCooldownClock.due(saved.get("__basic_attack"), 1700000000000L, 100));
        assertEquals(100, PetCooldownClock.due(saved.get("__basic_attack"), 1700000001000L, 100));
        assertEquals(3_600_100, PetCooldownClock.due(Long.MAX_VALUE, 1700000000000L, 100));
        assertEquals(Long.MAX_VALUE, PetCooldownClock.due(1700000000001L, 1700000000000L, Long.MAX_VALUE));
    }

    @Test public void learnedStrikeAndHealingRespectRestoredCooldownAndNeverShortenIt() {
        var attacks = PetStrikeTriggers.parseSkills(JsonParser.parseString("""
                [{"id":"fang","trigger":"OWNER_HIT","effect":"FOLLOW_UP","value":0.5}]
                """));
        var strikes = new PetStrikeTriggers.State();
        strikes.restore("fang", 1000);
        strikes.restore("fang", 999);
        strikes.attack(PetStrikeTriggers.Trigger.OWNER_HIT, attacks, List.of("fang"), 999, () -> 0,
                s -> { fail("still cooling"); return false; });
        var fired = new java.util.concurrent.atomic.AtomicInteger();
        strikes.attack(PetStrikeTriggers.Trigger.OWNER_HIT, attacks, List.of("fang"), 1000, () -> 0,
                s -> { fired.incrementAndGet(); return true; });
        var healing = PetPeriodicHealing.parse(JsonParser.parseString("""
                [{"id":"heal","trigger":"PERIODIC","effect":"HEAL_HP","value":0.05}]
                """));
        var pulse = new PetPeriodicHealing.State();
        pulse.restore("heal", 1000);
        pulse.restore("heal", 999);
        pulse.tick(0, 999, healing, List.of("heal"), 0, () -> true, () -> 0, s -> fail("still cooling"));
        pulse.tick(20, 1000, healing, List.of("heal"), 0, () -> true, () -> 0, s -> fired.incrementAndGet());
        assertEquals(2, fired.get());
    }
}
