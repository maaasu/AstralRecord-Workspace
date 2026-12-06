package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.*;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.Test;

public class FishingGenerationTest {
    @Test public void matchingSeedAndItemGenerationKeepsAStableCatalog() throws Exception {
        String revision=UUID.randomUUID().toString();
        var captured=FishingGeneration.read(fixture(n->revision),items(revision));
        assertEquals(revision,captured.revision());
        assertEquals("fixture_catch",captured.catalog().find("fixture_world",1).draw(20).caughtItemId());
        var edited=captured.catalog().rewardItem("fixture_catch");
        edited.addProperty("maxStack",1);
        assertEquals(64,captured.catalog().rewardItem("fixture_catch").get("maxStack").getAsInt());
    }

    @Test public void mismatchedItemsOrASeedChangeNeverPublishesMixedRules() {
        String a=UUID.randomUUID().toString(), b=UUID.randomUUID().toString();
        assertThrows(IOException.class,()->FishingGeneration.read(fixture(n->a),items(b)));
        assertThrows(IOException.class,()->FishingGeneration.read(fixture(n->n==1?a:b),items(a)));
    }

    private static FishingGeneration.RewardItems items(String revision) {
        return new FishingGeneration.RewardItems(revision,id->FishingFixtures.rewardItem(id));
    }

    private static MasterData.Source fixture(IntFunction<String> revision) {
        var calls=new AtomicInteger();
        var json=new Gson();
        return path->switch(path) {
            case "master-data/health" -> {
                var body=new JsonObject();
                body.addProperty("lastSeedRunStatus","SUCCEEDED");
                body.addProperty("lastSucceededAt","fixture");
                body.addProperty("lastSeedRunId",revision.apply(calls.incrementAndGet()));
                yield body;
            }
            case "fishing/rules" -> json.toJsonTree(List.of(FishingFixtures.rules()));
            case "fishing/areas" -> json.toJsonTree(List.of(new Area(1,"fixture_area","試験の水辺","fixture_world","fixture_rules",true,
                    List.of(new LevelRange(1,2,List.of(new FishChance("fixture_fish",100)))))));
            case "fishing/fish" -> new Gson().fromJson("""
                    [{"schemaVersion":1,"id":"fixture_fish","name":"試験の魚","entityType":"COD","maxHealth":20,
                      "swimSpeed":0.13,"fleeSpeed":0.26,"pullPerTick":0.008,"biteChancePercent":45,
                      "landFleeSpeed":0.16,"hopSpeed":0.32,"caughtItemId":"fixture_catch","caughtAmount":1}]
                    """,JsonArray.class);
            default -> throw new IOException("Unexpected test path");
        };
    }

    @Test public void olderConcurrentReadCannotReplaceTheNewlyPublishedCatalog() throws Exception {
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var oldSource = fixture(n -> first);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var publication = new FishingCatalogPublication(executor);
            var old = publication.refresh(path -> {
                if ("fishing/fish".equals(path)) {
                    started.countDown();
                    try {
                        if (!release.await(3, java.util.concurrent.TimeUnit.SECONDS))
                            throw new IOException("fixture timed out");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    }
                }
                return oldSource.get(path);
            }, items(first));
            try {
                assertTrue(started.await(3, java.util.concurrent.TimeUnit.SECONDS));
                assertTrue(publication.refresh(fixture(n -> second), items(second))
                        .get(3, java.util.concurrent.TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertFalse(old.get(3,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(second,publication.current().revision());
        }
    }

    @Test public void invalidRefreshKeepsTheLastCoherentSnapshot() throws Exception {
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        var publication = new FishingCatalogPublication(Runnable::run);
        assertTrue(publication.refresh(fixture(n -> first),items(first)).get());
        assertThrows(java.util.concurrent.ExecutionException.class,
                () -> publication.refresh(fixture(n -> second),items(first)).get());
        assertEquals(first,publication.current().revision());
    }
}
