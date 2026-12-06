package dev.astralrecord.dev2.feature.gathering;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public final class GatheringRewardPlanTest {
    @Test public void createsStableIndividualAwardWithMasterExperienceAndLoot() {
        var a = contributor();
        var b = contributor();
        var harvest = new Gatherings.HarvestCompletion(UUID.randomUUID(), "glimmercap", "herbs", 4, 123, List.of(a, b));
        var rules = GatheringRewardPlan.Drops.parse(JsonParser.parseString("""
                {"exp":7,"money":{"min":5,"max":2},"items":[
                   {"itemId":"item:10a00004","rate":100,"amount":"1~3","luckAffected":true},
                   {"itemId":"item:10a00005","rate":0,"amount":"1"}]}
                """).getAsJsonObject(), harvest.gatheringId());
        var reward = GatheringRewardPlan.freeze(harvest, a, rules, null, 150d, 0, 100);
        assertEquals(reward, GatheringRewardPlan.freeze(harvest, a, rules, null, 150d, 0, 100));
        assertEquals(11, reward.experience());
        assertTrue(reward.money() >= 2 && reward.money() <= 5);
        assertEquals("10a00004", reward.items().getFirst().itemId());
        assertEquals(1, reward.items().size());
        assertEquals(a.equipment(), reward.tool());
        assertEquals(a.connection(), reward.connection());
        assertNotEquals(reward.operation(), GatheringRewardPlan.freeze(harvest, b, rules, null, 150d, 0, 100).operation());
        assertThrows(IllegalArgumentException.class,
                () -> GatheringRewardPlan.freeze(harvest, contributor(), rules, null, 100, 0, 100));
    }

    private static Gatherings.CapturedContributor contributor() {
        return new Gatherings.CapturedContributor(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 3, UUID.randomUUID());
    }
}
