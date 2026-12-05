package dev.astralrecord.dev2.feature.item;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Test;

public final class AdminItemCatalogTest {
    @Test
    public void resolvesBuiltInCurrenciesAndLegacyIdsWithoutPublishedMasters() throws IOException {
        var catalog = catalog();
        assertEquals(List.of("99a00001", "99a00002", "99a00003", "99a00004", "99a00005", "99a00006", "99a00007",
                "99a00008"), catalog.entries().stream().map(AdminItemCatalog.Entry::id).toList());

        var gold = catalog.byId(" AST_GOLD ");
        assertEquals("99a00001", gold.id());
        assertEquals("99a00001", gold.model().get("id").getAsString());
        assertEquals("currency", gold.category());
        assertEquals("GOLD_NUGGET", gold.model().get("icon").getAsString());
        assertSame(gold, catalog.find("[通貨] ルーンの金片"));
        assertEquals("99a00002", catalog.find("gold_coin").id());
        assertEquals("99a00007", catalog.find("yggdrasil_star_core").id());

        var astrald = catalog.byId("astrald");
        assertEquals("99a00008", astrald.id());
        assertEquals("アストラルド", astrald.name());
        assertEquals("AMETHYST_SHARD", astrald.model().get("icon").getAsString());
        assertEquals(233008, astrald.model().get("customModelData").getAsInt());
        assertTrue(AdminItemCatalog.isBuiltInCurrency("ASTRALD"));
        assertTrue(AdminItemCatalog.isBuiltInCurrency("99a00008"));
        assertFalse(AdminItemCatalog.isBuiltInCurrency("99a00021"));
        assertNull(catalog.byId("99a00021"));
    }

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
