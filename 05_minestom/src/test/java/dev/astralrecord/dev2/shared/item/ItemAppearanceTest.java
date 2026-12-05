package dev.astralrecord.dev2.shared.item;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.BeforeClass;
import org.junit.Test;

public class ItemAppearanceTest {
    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void equipmentUsesNativeWearableAndMasterTintAndGlint() {
        var armor=ItemAppearance.from(JsonParser.parseString("""
                {"icon":"LEATHER_HELMET","maxStack":1,"iconGlint":true,"customModelData":220009,
                 "appearance":{"color":"#243B5A","equipmentAsset":"astralrecord:nox_traveler"}}
                """).getAsJsonObject()).stack(1,true);
        assertEquals(new Color(0x243b5a), armor.get(DataComponents.DYED_COLOR));
        assertEquals("astralrecord:nox_traveler",armor.get(DataComponents.EQUIPPABLE).assetId());
        assertEquals(Boolean.TRUE, armor.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
        assertEquals(List.of(220009f),armor.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        var brokenIcon=ItemAppearance.from(JsonParser.parseString("{\"icon\":\"THIS IS NOT A MATERIAL\"}").getAsJsonObject()).stack(3,false);
        assertEquals(Material.PAPER,brokenIcon.material());
        var stackableTool=ItemAppearance.from(JsonParser.parseString("{\"icon\":\"WOODEN_PICKAXE\",\"maxStack\":64}").getAsJsonObject());
        assertFalse(stackableTool.stack(2,false).has(DataComponents.MAX_DAMAGE));
        assertTrue(stackableTool.stack(1,true).has(DataComponents.MAX_DAMAGE));
    }

    @Test public void paperTooltipAndLevelIconRetainTheMossLeggingsPresentation() {
        var master = JsonParser.parseString("""
                {"id":"20a00464","name":"&aモス・メイル レギンス","category":"equipment","rarity":"UNCOMMON",
                 "icon":"LEATHER_LEGGINGS","customModelData":220464,"maxStack":1,"iconGlint":true,"saleValue":35,
                 "lore":["&7膝とすねに骨板を重ね、苔の繊維で留めた脚防具。"],
                 "appearance":{"equipmentAsset":"astralrecord:moss_mail"},
                 "equipment":{"slot":"LEGS","requiredLevel":5,
                    "stats":[{"status":"DEFENSE","type":"FLAT","value":{"min":"9","max":"9"}}]}}
                """).getAsJsonObject();
        var instance = JsonParser.parseString("""
                {"durabilityMax":105,"durabilityValue":64,"statRolls":[{"status":"DEFENSE","sortOrder":0,"min":"10","max":"10"}]}
                """).getAsJsonObject();
        var stack = ItemAppearance.displayStack(master, "20a00464", master.get("name").getAsString(),
                1, true, true, false, instance);
        assertEquals("astralrecord:shared_item", stack.get(DataComponents.TOOLTIP_STYLE));
        var title = stack.get(DataComponents.CUSTOM_NAME);
        assertEquals(Key.key("astralrecord:tooltip_icons"), title.children().getFirst().font());
        var hidden = stack.get(DataComponents.TOOLTIP_DISPLAY);
        assertFalse(hidden.hideTooltip());
        assertTrue(hidden.hiddenComponents().contains(DataComponents.ATTRIBUTE_MODIFIERS));
        assertTrue(hidden.hiddenComponents().contains(DataComponents.POTION_CONTENTS));
        assertFalse(hidden.hiddenComponents().contains(DataComponents.LORE));
        assertEquals("astralrecord:moss_mail", stack.get(DataComponents.EQUIPPABLE).assetId());
        var plain = PlainTextComponentSerializer.plainText();
        var lore = stack.get(DataComponents.LORE).stream().map(plain::serialize).toList();
        assertTrue(lore.contains("★★☆☆☆  アンコモン │ 装備 | 20a00464"));
        assertTrue(lore.contains("膝とすねに骨板を重ね、苔の繊維で留めた脚防具。"));
        assertTrue(lore.contains(" ▸ 防御力: +10"));
        assertTrue(lore.contains(" ▸ 必要Lv: 5"));
        assertTrue(lore.stream().anyMatch(line -> line.endsWith("64/105")));

        var icon = ItemAppearance.unavailable(stack, master, Component.text("必要レベルが不足しています"), false);
        assertEquals(Material.BARRIER, icon.material());
        assertEquals(List.of(910235f), icon.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertEquals(Boolean.FALSE, icon.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
        assertEquals(title, icon.get(DataComponents.CUSTOM_NAME));
        assertEquals("必要レベルが不足しています", plain.serialize(icon.get(DataComponents.LORE).getFirst()));
    }

    @Test public void bothEditionsDisplayCommittedEnchantmentsAndRuneSlots() {
        var master = JsonParser.parseString("""
                {"id":"fixture","category":"equipment","icon":"IRON_SWORD",
                 "equipment":{"slot":"WEAPON","enchant":{"maxSlots":2},
                    "transcendence":[{"rank":1,"overrides":{"enchant":{"maxSlots":3}}}]}}
                """).getAsJsonObject();
        var instance = JsonParser.parseString("""
                {"transcendenceRank":1,"runeMaxSlots":2,"enchants":[
                    {"slotIndex":1,"effectId":"critical_rate","status":"CRITICAL_RATE","type":"FLAT","value":5.25,"isLocked":false},
                    {"slotIndex":0,"effectId":"attack","status":"ATTACK","type":"SCALAR","value":1.15,"isLocked":true}],
                 "runes":[{"slotIndex":1,"itemId":"60a00001"}]}
                """).getAsJsonObject();
        var plain = PlainTextComponentSerializer.plainText();
        var rune = new JsonObject();
        rune.addProperty("name", "&a攻撃のルーン");
        Function<String, JsonObject> definitions = id -> "60a00001".equals(id) ? rune : null;
        List<String> javaLore = ItemAppearance.displayStack(master, "fixture", "試験装備", 1, true, true, false,
                        instance, definitions).get(DataComponents.LORE).stream().map(plain::serialize).toList();
        List<String> bedrockLore = ItemAppearance.displayStack(master, "fixture", "試験装備", 1, true, false, true,
                        instance, definitions).get(DataComponents.LORE).stream().map(plain::serialize).toList();
        assertEquals(javaLore, bedrockLore);
        assertTrue(javaLore.contains("✦ エンチャント  2/3"));
        assertTrue(javaLore.contains(" [1] 最終攻撃力乗数 : ×115% [固定]"));
        assertTrue(javaLore.contains(" [2] 会心率 : +5.25%"));
        assertTrue(javaLore.contains("◆ ルーンスロット  1/2"));
        assertTrue(javaLore.contains(" [2] ● 攻撃のルーン"));
        assertTrue(javaLore.contains(" ○ 空きスロット"));

        var missingDefinition = ItemAppearance.displayStack(master, "fixture", "試験装備", 1, true, true, false, instance);
        assertTrue(missingDefinition.get(DataComponents.LORE).stream().map(plain::serialize)
                .anyMatch(line -> line.equals(" [2] ● 60a00001")));
    }

    @Test public void clientsWithoutJavaTooltipPackUseOnlySupportedTitleStyling() {
        var master = JsonParser.parseString("{\"category\":\"material\",\"rarity\":\"common\"}").getAsJsonObject();
        var regular = ItemAppearance.displayStack(master, "ore", "鉱石", 1, false, false, false);
        var bedrock = ItemAppearance.displayStack(master, "ore", "鉱石", 1, false, false, true);
        var plain = PlainTextComponentSerializer.plainText();
        assertFalse(regular.has(DataComponents.TOOLTIP_STYLE));
        assertEquals("◆ 鉱石", plain.serialize(regular.get(DataComponents.CUSTOM_NAME)));
        assertFalse(bedrock.has(DataComponents.TOOLTIP_STYLE));
        assertNull(bedrock.get(DataComponents.CUSTOM_NAME).children().getFirst().font());
        assertEquals("\uE60D 鉱石", plain.serialize(bedrock.get(DataComponents.CUSTOM_NAME)));
    }

}
