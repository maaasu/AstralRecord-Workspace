package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.IOException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public final class ChallengeCatalogTest {
    private static final String REVISION = "75eb3fd4-4717-4301-bd2b-47b02ccb54db";
    private static final String BOSS = """
            {"schemaVersion":1,"id":"warden","type":"MOB","category":"BOSS","entityType":"ZOMBIE","name":"番人",
             "challenge":{"fieldWorldId":"arena","entryLocation":{"worldId":"hub","x":1,"y":65,"z":2},
                          "playerSpawnLocation":{"x":0,"y":64,"z":0},"bossSpawnLocation":{"x":5,"y":64,"z":0}},
             "drops":{"items":[{"itemId":"10a00001","rate":100,"amount":"2"}]}}
            """;

    @Test
    public void loadsVersionedDefinitionsAndProducesImmutableIndividualRewards() throws Exception {
        ChallengeCatalog catalog = ChallengeCatalog.load(ChallengeCatalogTest::fixture, REVISION);
        var dungeon = catalog.find(ChallengeType.DUNGEON, "ruins").orElseThrow();
        assertEquals("hub", dungeon.entrance().world());
        assertEquals(0, dungeon.timeLimitSeconds());
        var rewards = catalog.rewardsFor(dungeon, new Random(4));
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("40a00001", 3, 100d)), rewards);
        assertThrows(UnsupportedOperationException.class, rewards::clear);

        var boss = catalog.find(ChallengeType.BOSS, "warden").orElseThrow();
        assertEquals("arena", boss.fieldWorld());
        assertEquals(6, boss.maximumPlayers());
        boss.raw().getAsJsonObject("drops").getAsJsonArray("items").remove(0);
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("10a00001", 2, 100d)),
                catalog.rewardsFor(boss, new Random(4)));
        assertEquals(1, catalog.defenseMobs().size());
        catalog.defenseMobs().getFirst().remove("id");
        assertEquals("raider", catalog.defenseMobs().getFirst().get("id").getAsString());
    }

    @Test
    public void dungeonClearUsesFreshRecipientRatesForDirectAndTableEntries() throws Exception {
        var catalog = ChallengeCatalog.load(ChallengeCatalogTest::fixture, REVISION);
        var raw = JsonParser.parseString("""
                {"clearRewards":{"items":[{"itemId":"10a00001","rate":100,"amount":"2"}],
                                 "lootTable":"loot_table:clear"}}
                """).getAsJsonObject();
        var dungeon = new ChallengeCatalog.Definition(ChallengeType.DUNGEON, "test", "試験",
                null, null, null, null, 1, 4, 900, 0, 5, 1, raw);
        var calls = new AtomicInteger();
        var onlyTable = catalog.rewardsFor(dungeon, 0, () -> calls.getAndIncrement() == 0 ? 0 : 200,
                new Random(4));
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("40a00001", 3, 100d)), onlyTable);
        assertEquals(3, calls.get());
        calls.set(0);
        var onlyDirect = catalog.rewardsFor(dungeon, 0, () -> calls.getAndIncrement() == 0 ? 200 : 0,
                new Random(4));
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("10a00001", 2, 100d)), onlyDirect);
        assertEquals(3, calls.get());
    }

    @Test
    public void dungeonMobDropsResolveRecipientRateSeparatelyForEachCandidate() throws Exception {
        var catalog = ChallengeCatalog.load(ChallengeCatalogTest::fixture, REVISION);
        var drops = JsonParser.parseString("""
                {"items":[{"itemId":"10a00001","rate":100,"amount":"2"}],
                 "lootTable":"loot_table:clear"}
                """).getAsJsonObject();
        var calls = new AtomicInteger();
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("40a00001", 3, 100d)),
                catalog.roll(drops, 0, () -> calls.getAndIncrement() == 0 ? 0 : 200, new Random(4)));
        assertEquals(3, calls.get());
        calls.set(0);
        assertEquals(java.util.List.of(new ChallengeLoot.Reward("10a00001", 2, 100d)),
                catalog.roll(drops, 0, () -> calls.getAndIncrement() == 0 ? 200 : 0, new Random(4)));
        assertEquals(3, calls.get());
    }

    @Test
    public void rejectsChangedRevisionAndMistypedDefinition() {
        assertThrows(IOException.class, () -> ChallengeCatalog.load(ChallengeCatalogTest::fixture,
                "733345f5-2136-4daf-b90e-af6f2d19720c"));
        assertThrows(IOException.class, () -> ChallengeCatalog.load(path ->
                "Mob/warden".equals(path) ? JsonParser.parseString(BOSS.replace("\"fieldWorldId\":\"arena\"", "\"fieldWorldId\":true")) : fixture(path), REVISION));
    }

    private static JsonElement fixture(String path) throws IOException {
        return switch (path) {
            case "master-data/health" -> JsonParser.parseString("""
                    {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z","lastSeedRunId":"%s"}
                    """.formatted(REVISION));
            case "master-data/runtime-filebase" -> {
                JsonObject filebase = JsonParser.parseString("""
                        {"schemaVersion":1,"files":[{"path":"65.features.dungeon/v1.ruins.yml"}]}
                        """).getAsJsonObject();
                filebase.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("content", """
                        schemaVersion: 1
                        id: ruins
                        displayName: 遺跡
                        recommendedLevel: 4
                        entry: {worldRef: 'world:hub', x: 0, y: 65, z: 0}
                        encounter: {bossMobId: 'mob:warden'}
                        challenge: {timeLimitSeconds: null}
                        clearRewards: {lootTable: 'loot_table:clear'}
                        """);
                yield filebase;
            }
            case "Mob?category=BOSS" -> JsonParser.parseString("[{\"id\":\"warden\"}]");
            case "Mob/warden" -> JsonParser.parseString(BOSS);
            case "Mob?category=ENEMY" -> JsonParser.parseString("[{\"id\":\"raider\",\"defenseEligible\":true}]");
            case "Mob/raider" -> JsonParser.parseString("""
                    {"schemaVersion":1,"id":"raider","type":"MOB","category":"ENEMY","entityType":"ZOMBIE",
                     "defenseEligible":true}
                    """);
            case "Loot/pool" -> JsonParser.parseString("""
                    [{"schemaVersion":1,"id":"orbs","type":"LOOT_POOL","pick":"1","contents":[
                       {"itemId":"item:40a00001","rate":100,"amount":"3"},
                       {"itemId":"item:never","rate":0,"amount":"1"}]}]
                    """);
            case "Loot/table" -> JsonParser.parseString("""
                    [{"schemaVersion":1,"id":"clear","type":"LOOT_TABLE","rolls":"1","pools":["loot_pool:orbs"]}]
                    """);
            default -> throw new IOException("テストに未定義の要求: " + path);
        };
    }
}
