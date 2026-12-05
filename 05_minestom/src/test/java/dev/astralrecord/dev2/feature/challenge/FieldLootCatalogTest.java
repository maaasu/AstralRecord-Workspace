package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public final class FieldLootCatalogTest {
    @Test
    public void rollsInlineItemsAndTablesUnusedByChallenges() throws Exception {
        var catalog = ChallengeCatalog.load(path -> JsonParser.parseString(switch (path) {
            case "master-data/health" -> """
                    {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z",
                     "lastSeedRunId":"75eb3fd4-4717-4301-bd2b-47b02ccb54db"}
                    """;
            case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
            case "Mob?category=BOSS", "Mob?category=ENEMY" -> "[]";
            case "Loot/pool" -> """
                    [{"schemaVersion":1,"id":"field_pool","type":"LOOT_POOL","pick":"1",
                      "contents":[{"itemId":"item:field_gem","rate":50,"amount":"2"}]}]
                    """;
            case "Loot/table" -> """
                    [{"schemaVersion":1,"id":"field_table","type":"LOOT_TABLE","rolls":"1",
                      "pools":["loot_pool:field_pool"]}]
                    """;
            default -> throw new AssertionError(path);
        }), null);
        var drops = JsonParser.parseString("""
                {"items":[{"itemId":"item:hide","rate":50}],"lootTable":"loot_table:field_table"}
                """).getAsJsonObject();
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 50d),
                new ChallengeLoot.Reward("field_gem", 2, 50d)), catalog.roll(drops, 0, 200, new Random(4)));
        var highRoll = new Random(4) {
            @Override public double nextDouble(double bound) { return bound * .75; }
        };
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 50d)), catalog.roll(drops, 100, 100, highRoll));
        drops.addProperty("lootTable", "loot_table:missing");
        assertThrows(IllegalArgumentException.class, () -> catalog.roll(drops, 0, 200, new Random(4)));
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 50d)), catalog.rollDirect(drops, 100, 100, new Random(4)));
    }
}
