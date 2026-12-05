package dev.astralrecord.dev2.feature.item;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public final class AdminItemCatalogTest {
    @Test
    public void publishedCanonicalDefinitionTakesPrecedenceForEveryId() throws IOException {
        var published = JsonParser.parseString("""
                {"schemaVersion":1,"id":"99a00001","category":"currency","name":"公開済みの金片",
                 "icon":"GOLD_INGOT","maxStack":16}
                """).getAsJsonObject();
        var catalog = catalog(published);
        var gold = catalog.byId("99a00001");
        assertEquals(8, catalog.entries().size());
        assertEquals("公開済みの金片", gold.name());
        assertEquals(published, gold.model());
        assertSame(gold, catalog.byId("ast_gold"));
        assertSame(gold, catalog.find("gold"));
        assertNull(catalog.find("ルーンの金片"));
    }

    private static AdminItemCatalog catalog(JsonObject... items) throws IOException {
        String revision = UUID.randomUUID().toString();
        var source = new MasterData(path -> {
            if (path.startsWith("Item/details?")) return page(items);
            if (path.startsWith("Class/details?") || path.startsWith("Skill/details?")) return page();
            return switch (path) {
                case "master-data/health" -> JsonParser.parseString("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSeedRunId":"%s","lastSucceededAt":"2026-12-05T00:00:00Z"}
                        """.formatted(revision));
                case "master-data/runtime-filebase" -> JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
                default -> throw new AssertionError(path);
            };
        });
        return new AdminItemCatalog(source.refresh());
    }

    private static JsonObject page(JsonObject... items) {
        var rows = new JsonArray();
        for (var item : items) {
            var row = new JsonObject();
            row.add("master", item);
            rows.add(row);
        }
        var page = new JsonObject();
        page.addProperty("generation", "fixture");
        page.addProperty("total", items.length);
        page.add("items", rows);
        return page;
    }
}
