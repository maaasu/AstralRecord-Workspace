package io.github.maaasu.astralrecordgeyser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.lang.reflect.Proxy;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.geysermc.geyser.api.predicate.context.item.ItemPredicateContext;

class ItemModelTest {
    private static final String CATALOG = """
        {"format_version":1,"items":[
          {"id":"nox_sword","base_item":"minecraft:wooden_sword","custom_model_data":21001}
        ]}
        """;
    private static final String ATLAS_PATH = "textures/item_texture.json";
    private static final Map<String, String> COMPLETE_PACK = Map.of(
        "manifest.json", "{}",
        "astralrecord_item_models.json", CATALOG,
        ATLAS_PATH, """
            {"texture_data":{"astralrecord.nox_sword":{"textures":"textures/items/nox_sword"}}}
            """,
        "attachables/nox_sword.json", "{}",
        "models/entity/items/nox_sword.geo.json", "{}",
        "animations/nox_sword.animation.json", "{}",
        "textures/entity/items/nox_sword.png", "texture",
        "textures/items/nox_sword.png", "icon"
    );

    @Test
    void readsCatalogAndRejectsAmbiguousOrInexactSelectors() throws IOException {
        String catalog = """
            {
              "format_version": 1,
              "items": [
                {"id":"nox_sword","base_item":"minecraft:wooden_sword","custom_model_data":21001},
                {"id":"nox_staff","base_item":"minecraft:wooden_shovel","custom_model_data":21003}
              ]
            }
            """;
        assertEquals(Set.of(
            new ItemModel("nox_sword", "minecraft:wooden_sword", 21001),
            new ItemModel("nox_staff", "minecraft:wooden_shovel", 21003)
        ), ItemModel.parse(catalog).models());
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("nox_staff", "nox_sword")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("21003", "21001")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("21003", "21003.5")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("21003", "16777216")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("21003", "0")));
    }

    @Test
    void keepsHeldWeaponEligibilitySeparateFromItemMappings() throws IOException {
        var legacy = ItemModel.parse(CATALOG);
        var enabled = ItemModel.parse(CATALOG.replace("21001", "21001,\"held_weapon\":true"));
        var disabled = ItemModel.parse(CATALOG.replace("21001", "21001,\"held_weapon\":false"));

        assertEquals(legacy.models(), enabled.models());
        assertEquals(legacy, disabled);
        assertEquals(Set.of(), legacy.heldWeaponModels());
        assertEquals(Set.of(21001), enabled.heldWeaponModels());
        assertThrows(IOException.class,
            () -> ItemModel.parse(CATALOG.replace("21001", "21001,\"held_weapon\":\"true\"")));
    }

    @Test
    void heldWeaponRequiresBothMatchingRenderAssets(@TempDir Path directory) throws IOException {
        String attachable = """
            {"minecraft:attachable":{"description":{
              "identifier":"minecraft:trident",
              "geometry":{"weapon_nox_sword":"geometry.astralrecord.nox_sword"},
              "textures":{"weapon_nox_sword":"textures/entity/items/nox_sword"},
              "render_controllers":[{"controller.render.astralrecord.held_nox_sword":"v.model == 21001"}]
            }}}
            """;
        String controllers = """
            {"render_controllers":{"controller.render.astralrecord.held_nox_sword":{"geometry":"geometry.weapon_nox_sword"}}}
            """;
        String attachablePath = "attachables/trident.entity.json";
        String controllersPath = "render_controllers/held_weapon.render_controllers.json";
        var catalog = ItemModel.parse(CATALOG.replace("21001", "21001,\"held_weapon\":true"));
        Path pack = directory.resolve("held-weapon.mcpack");

        writePack(pack, Map.of(attachablePath, attachable, controllersPath, controllers));
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(Set.of(21001), ItemModel.verifiedHeldWeaponModels(zip, catalog));
            assertEquals(Set.of(), ItemModel.verifiedHeldWeaponModels(zip, ItemModel.parse(CATALOG)));
        }
        writePack(pack, Map.of(attachablePath, attachable));
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(Set.of(), ItemModel.verifiedHeldWeaponModels(zip, catalog));
        }
        writePack(pack, Map.of(attachablePath, attachable, controllersPath, controllers.replace("nox_sword", "nox_staff")));
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(Set.of(), ItemModel.verifiedHeldWeaponModels(zip, catalog));
        }
    }

    @Test
    void rejectsMalformedJsonAndDuplicateFields() {
        assertThrows(IOException.class, () -> ItemModel.parse("/* comment */" + CATALOG));
        assertThrows(IOException.class, () -> ItemModel.parse(CATALOG + "{}"));
        assertThrows(IOException.class, () -> ItemModel.parse(CATALOG.replace(
            "\"format_version\":1", "\"format_version\":null,\"format_version\":1")));
        assertThrows(IOException.class, () -> ItemModel.parse(CATALOG.replace(
            "\"id\":\"nox_sword\"", "\"id\":\"other\",\"id\":\"nox_sword\"")));
    }

    @Test
    void acceptsCompletePacksAndRejectsMissingAssets(@TempDir Path directory) throws IOException {
        Path pack = directory.resolve("test.mcpack");
        writePack(pack, COMPLETE_PACK);
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(Set.of(new ItemModel("nox_sword", "minecraft:wooden_sword", 21001)), ItemModel.read(zip).models());
        }
        for (String path : COMPLETE_PACK.keySet()) {
            if (path.equals("manifest.json") || path.equals("astralrecord_item_models.json")) continue;
            var incomplete = new HashMap<>(COMPLETE_PACK);
            incomplete.remove(path);
            writePack(pack, incomplete);
            try (var zip = new ZipFile(pack.toFile())) {
                assertThrows(IOException.class, () -> ItemModel.read(zip), path);
            }
        }
        var wrongAtlas = new HashMap<>(COMPLETE_PACK);
        wrongAtlas.put(ATLAS_PATH, COMPLETE_PACK.get(ATLAS_PATH).replace("textures/items/nox_sword", "textures/items/other"));
        writePack(pack, wrongAtlas);
        try (var zip = new ZipFile(pack.toFile())) {
            assertThrows(IOException.class, () -> ItemModel.read(zip));
        }
    }

    @Test
    void acceptsPreviouslyRejectedAtlasAndEnforcesExpandedByteLimit(@TempDir Path directory) throws IOException {
        Path pack = directory.resolve("atlas-limit.mcpack");
        var entries = new HashMap<>(COMPLETE_PACK);
        String atlas = entries.get(ATLAS_PATH);
        int originalSize = atlas.getBytes(StandardCharsets.UTF_8).length;
        int maxBytes = 131_072;

        // 65,842バイトは旧上限で配布に失敗した実パックの展開後サイズです。
        for (int size : List.of(65_842, maxBytes)) {
            entries.put(ATLAS_PATH, atlas + " ".repeat(size - originalSize));
            writePack(pack, entries);
            try (var zip = new ZipFile(pack.toFile())) {
                assertEquals(Set.of(new ItemModel("nox_sword", "minecraft:wooden_sword", 21001)),
                    ItemModel.read(zip).models());
            }
        }

        entries.put(ATLAS_PATH, atlas + " ".repeat(maxBytes + 1 - originalSize));
        writePack(pack, entries);
        try (var zip = new ZipFile(pack.toFile())) {
            var failure = assertThrows(IOException.class, () -> ItemModel.read(zip));
            assertEquals("Bedrock pack JSON is too large: " + ATLAS_PATH, failure.getMessage());
        }
    }

    @Test
    void readsOneUtf8AtlasLimitWithOptionalBom() throws IOException {
        String assignment = "itemTextureAtlasMaxBytes = 131072\t";
        for (String prefix : List.of("", "\uFEFF")) {
            byte[] input = (prefix + "# 展開後のサイズ上限\r\n\r\n  " + assignment + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
            assertEquals(131_072, ItemModel.readAtlasLimit(new ByteArrayInputStream(input)));
        }
        for (String invalid : List.of(
            "# 上限が未定義",
            assignment + "\n" + assignment,
            "itemTextureAtlasMaxBytes: 131072",
            "itemTextureAtlasMaxBytes=0",
            "itemTextureAtlasMaxBytes=2147483647"
        )) {
            var input = new ByteArrayInputStream(invalid.getBytes(StandardCharsets.UTF_8));
            assertThrows(IOException.class, () -> ItemModel.readAtlasLimit(input));
        }
    }

    @Test
    void supportsOldPacksWithoutItemCatalog(@TempDir Path directory) throws IOException {
        Path pack = directory.resolve("old.mcpack");
        writePack(pack, Map.of("manifest.json", "{}"));
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(new ItemModel.Catalog(Set.of(), Set.of()), ItemModel.read(zip));
        }
    }

    @Test
    void generatedItemsRequireIconsWithoutRequiringAttachables(@TempDir Path directory) throws IOException {
        String catalog = CATALOG.replace("\"custom_model_data\":21001", "\"custom_model_data\":21001,\"render_mode\":\"generated\"");
        var entries = new HashMap<>(Map.of(
            "astralrecord_item_models.json", catalog,
            "textures/item_texture.json", "{\"texture_data\":{\"astralrecord.nox_sword\":{\"textures\":\"textures/items/nox_sword\"}}}",
            "textures/items/nox_sword.png", "icon"
        ));
        Path pack = directory.resolve("generated.mcpack");
        writePack(pack, entries);
        try (var zip = new ZipFile(pack.toFile())) {
            assertEquals(Set.of(new ItemModel("nox_sword", "minecraft:wooden_sword", 21001, true)), ItemModel.read(zip).models());
        }
        entries.remove("textures/items/nox_sword.png");
        writePack(pack, entries);
        try (var zip = new ZipFile(pack.toFile())) {
            assertThrows(IOException.class, () -> ItemModel.read(zip));
        }
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("\"generated\"", "\"unknown\"")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("\"generated\"", "null")));
        assertEquals(ItemModel.parse(CATALOG), ItemModel.parse(catalog.replace("\"generated\"", "\"3d\"")));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.replace("\"generated\"", "\"generated\",\"held_weapon\":true")));
        // Distribution uses containsAll to keep packs incompatible with a changed render mode unpublished.
        assertFalse(ItemModel.parse(catalog).models().containsAll(ItemModel.parse(CATALOG).models()));
        assertFalse(ItemModel.parse(CATALOG).models().containsAll(ItemModel.parse(catalog).models()));
    }

    @Test
    void generatedStackLimitsAreValidatedAndPotionAliasesCannotCollide() throws IOException {
        String potion = CATALOG.replace("minecraft:wooden_sword", "minecraft:potion")
            .replace("\"custom_model_data\":21001",
                "\"custom_model_data\":21001,\"render_mode\":\"generated\",\"max_stack_size\":64");
        assertEquals(Set.of(new ItemModel("nox_sword", "minecraft:potion", 21001, true, false, 64)),
            ItemModel.parse(potion).models());
        for (String invalid : List.of("0", "65", "16.5", "\"64\"")) {
            assertThrows(IOException.class, () -> ItemModel.parse(potion.replace("max_stack_size\":64",
                "max_stack_size\":" + invalid)));
        }
        assertThrows(IOException.class, () -> ItemModel.parse(potion.replace("\"generated\"", "\"3d\"")));
        var catalog = com.google.gson.JsonParser.parseString(potion).getAsJsonObject();
        catalog.getAsJsonArray("items").add(com.google.gson.JsonParser.parseString("""
            {"id":"paper_potion_nox_sword","base_item":"minecraft:paper","custom_model_data":24001}
            """));
        assertThrows(IOException.class, () -> ItemModel.parse(catalog.toString()));
    }

    @Test
    void armorVisibilityDefinitionsAreMutuallyExclusiveAndDoNotAffectOtherModels() {
        ItemModel armor = new ItemModel("fixture", "minecraft:leather_helmet", 24000, false, true);
        assertTrue(armor.matches(context(24000, false), true));
        assertFalse(armor.matches(context(24000, false), false));
        assertFalse(armor.matches(context(24000, true), true));
        assertTrue(armor.matches(context(24000, true), false));
        assertFalse(armor.matches(context(24001, true), false));
        ItemModel weapon = new ItemModel("weapon", "minecraft:iron_horse_armor", 24001);
        assertTrue(weapon.matches(context(24001, false), true));
        assertTrue(weapon.matches(context(24001, true), true));
    }

    @Test
    void onlyExplicitNativeArmorCanRegisterHiddenVariantsAndNamesCannotCollide() throws IOException {
        String armor = CATALOG.replace("minecraft:wooden_sword", "minecraft:leather_helmet")
            .replace("\"custom_model_data\":21001", "\"custom_model_data\":21001,\"armor\":true");
        assertEquals(Set.of(new ItemModel("nox_sword", "minecraft:leather_helmet", 21001, false, true)), ItemModel.parse(armor).models());
        assertThrows(IOException.class, () -> ItemModel.parse(armor.replace("true", "\"true\"")));
        assertThrows(IOException.class, () -> ItemModel.parse(armor.replace("leather_helmet", "iron_horse_armor")));
        assertThrows(IOException.class, () -> ItemModel.parse(armor.replace("leather_helmet", "paper")));
        assertThrows(IOException.class, () -> ItemModel.parse(armor.replace("\"armor\":true", "\"armor\":true,\"render_mode\":\"generated\"")));
        assertThrows(IOException.class, () -> ItemModel.parse(armor.replace("\"armor\":true", "\"armor\":true,\"held_weapon\":true")));
        var parsed = com.google.gson.JsonParser.parseString(armor).getAsJsonObject();
        parsed.getAsJsonArray("items").add(com.google.gson.JsonParser.parseString("""
            {"id":"hidden_armor_nox_sword","base_item":"minecraft:paper","custom_model_data":24001}
            """));
        assertThrows(IOException.class, () -> ItemModel.parse(parsed.toString()));
    }

    private static ItemPredicateContext context(float modelData, boolean hidden) {
        return (ItemPredicateContext) Proxy.newProxyInstance(ItemModelTest.class.getClassLoader(),
            new Class<?>[] { ItemPredicateContext.class }, (proxy, method, args) -> switch (method.getName()) {
                case "customModelDataFloat" -> modelData;
                case "customModelDataFlag" -> hidden;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static void writePack(Path pack, Map<String, String> entries) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(pack))) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }
}
