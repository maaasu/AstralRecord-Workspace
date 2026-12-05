package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class FieldLootCatalogTest {
    private static final MasterData.Source SOURCE = path -> JsonParser.parseString(switch (path) {
        case "master-data/health" -> """
                {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z",
                 "lastSeedRunId":"75eb3fd4-4717-4301-bd2b-47b02ccb54db"}
                """;
        case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
        case "Mob?category=BOSS", "Mob?category=ENEMY" -> "[]";
        case "Loot/pool" -> """
                [{"schemaVersion":1,"id":"field_pool","type":"LOOT_POOL","pick":"2",
                  "contents":[{"itemId":"item:field_gem","rate":50,"amount":"2"},{"itemId":"item:ore","rate":50}]}]
                """;
        case "Loot/table" -> """
                [{"schemaVersion":1,"id":"field_table","type":"LOOT_TABLE","rolls":"1",
                  "pools":["loot_pool:field_pool"]}]
                """;
        default -> throw new AssertionError(path);
    });

    @Test
    public void challengeRollStillUsesFixedRatesAndRequiresDefinedTables() throws Exception {
        var catalog = ChallengeCatalog.load(SOURCE, null);
        var drops = JsonParser.parseString("""
                {"items":[{"itemId":"item:hide","rate":50}],"lootTable":"loot_table:field_table"}
                """).getAsJsonObject();
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 50d),
                new ChallengeLoot.Reward("field_gem", 2, 50d), new ChallengeLoot.Reward("ore", 1, 50d)),
                catalog.roll(drops, 0, 200, new Random(4)));
        var highRoll = new Random(4) {
            @Override public double nextDouble(double bound) { return bound * .75; }
        };
        assertEquals(List.of(new ChallengeLoot.Reward("hide", 1, 50d)), catalog.roll(drops, 100, 100, highRoll));
        drops.addProperty("lootTable", "loot_table:missing");
        assertThrows(IllegalArgumentException.class, () -> catalog.roll(drops, 0, 200, new Random(4)));
    }

    @Test
    public void challengeCatalogRejectsAMobWithAnUndefinedTable() {
        var failure = assertThrows(IOException.class, () -> ChallengeCatalog.load(path -> switch (path) {
            case "Mob?category=BOSS" -> JsonParser.parseString("[{\"id\":\"boss\"}]");
            case "Mob/boss" -> JsonParser.parseString("""
                    {"schemaVersion":1,"id":"boss","type":"MOB","category":"BOSS","entityType":"ZOMBIE",
                     "levels":[{"level":1,"drops":{"lootTable":"loot_table:missing"}}]}
                    """);
            default -> SOURCE.get(path);
        }, null));
        assertEquals("未定義のルートテーブル: missing", failure.getCause().getMessage());
    }

    @Test
    public void fieldRollGetsANewDropRateForEveryDirectItemAndTableCandidate() throws Exception {
        var loot = ChallengeLoot.load(SOURCE);
        var drops = JsonParser.parseString("""
                {"items":[{"itemId":"item:hide","rate":50},{"itemId":"item:meat","rate":50}],
                 "lootTable":"loot_table:field_table"}
                """).getAsJsonObject();
        var calls = new AtomicInteger();
        assertEquals(List.of(new ChallengeLoot.Reward("meat", 1, 50d),
                        new ChallengeLoot.Reward("ore", 1, 50d)),
                loot.rollField(drops, 0, () -> calls.getAndIncrement() % 2 == 0 ? 0 : 200, new Random(4)));
        assertEquals(4, calls.get());
    }
}
