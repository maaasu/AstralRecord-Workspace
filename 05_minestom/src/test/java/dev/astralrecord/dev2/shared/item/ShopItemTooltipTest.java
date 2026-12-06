package dev.astralrecord.dev2.shared.item;

import com.google.gson.JsonParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShopItemTooltipTest {
    @Test public void shopSeparatesRolledMultipliersGenuinePercentagesAndFlatStats() {
        MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"id":"test_bow","name":"試験弓","icon":"BOW","category":"equipment",
                 "equipment":{"slot":"WEAPON","stats":[
                   {"status":"ATTACK","type":"FLAT","value":{"min":"7","max":"7"}},
                   {"status":"CRITICAL_RATE","type":"FLAT","value":{"min":"15","max":"15"}},
                   {"status":"DEFENSE","type":"FLAT","value":{"min":"0","max":"8"},
                    "random":{"offsetMin":0,"offsetMax":8,"step":1,"zeroChance":0.20}},
                   {"status":"MAX_HEALTH","type":"SCALAR","value":{"min":"1","max":"1"},
                    "random":{"offsetMin":-0.12,"offsetMax":0.24,"step":0.01,"zeroChance":0}},
                   {"status":"DEXTERITY","type":"FLAT","value":{"min":"3~5","max":"5~8"}}]}}
                """).getAsJsonObject();
        var stack = ItemAppearance.shopDisplayStack(master,"test_bow","試験弓",1,true,false,false,null,null);
        var lore = lines(stack);
        assertTrue(lore, lore.contains("攻撃力: +7"));
        assertFalse(lore.contains("+7%"));
        assertTrue(lore.contains("+15%"));
        assertFalse(lore.contains("防御力:"));
        assertTrue(lore, lore.contains("ランダム（×88%～×124%）"));
        assertTrue(lore, lore.contains("ランダム（下限 +3～+5 / 上限 +5～+8）"));
    }

    @Test public void sharedDisplayUsesTheSameDurabilityRatioWithoutChangingModelData() {
        MinecraftServer.init();
        var bow = JsonParser.parseString("""
                {"id":"test_bow","name":"試験弓","icon":"BOW","category":"equipment","customModelData":23100,
                 "equipment":{"slot":"WEAPON"}}
                """).getAsJsonObject();
        var broken = JsonParser.parseString("{\"durabilityMax\":1000,\"durabilityValue\":0}").getAsJsonObject();
        var half = JsonParser.parseString("{\"durabilityMax\":1000,\"durabilityValue\":500}").getAsJsonObject();
        var display = ItemAppearance.displayStack(bow, "test_bow", "試験弓", 1, true, true, false, broken);
        var partial = ItemAppearance.displayStack(bow, "test_bow", "試験弓", 1, true, false, true, half);
        int vanillaMax = display.get(DataComponents.MAX_DAMAGE);
        assertEquals(vanillaMax - 1, display.get(DataComponents.DAMAGE).intValue());
        assertEquals((int) Math.round(vanillaMax * .5), partial.get(DataComponents.DAMAGE).intValue());
        assertEquals(display.get(DataComponents.CUSTOM_MODEL_DATA), partial.get(DataComponents.CUSTOM_MODEL_DATA));
    }

    private static String lines(ItemStack item) {
        return String.join("\n", item.get(DataComponents.LORE).stream().map(PlainTextComponentSerializer.plainText()::serialize).toList());
    }
}
