package dev.astralrecord.dev2.shared.item;

import com.google.gson.JsonParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import org.junit.Test;
import static org.junit.Assert.*;

public class ItemTooltipRuneTest {
    @Test public void showsMasterRestrictionsAndFlatAndScalarStats() {
        MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"category":"rune","name":"試験","rune":{
                  "targetSlots":["WEAPON","ANY"], "targetTags":["SWORD","SWORD","unknown"],
                  "requiredEnhanceLevel":3,"stats":[
                    {"status":"ATTACK","type":"FLAT","value":5},
                    {"status":"ATTACK","type":"SCALAR","value":{"min":0.1,"max":0.15}}]}}
                """).getAsJsonObject();
        var stack = ItemAppearance.displayStack(master, "rune", "試験", 1, false, true, false);
        var lore = stack.get(DataComponents.LORE).stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertTrue(lore.contains(" ▸ 対象スロット: 全スロット"));
        assertTrue(lore.contains(" ▸ 対象種別: 剣 / 不明な装備種別"));
        assertTrue(lore.contains(" ▸ 必要強化: +3"));
        assertTrue(lore.stream().anyMatch(line -> line.contains("攻撃力") && line.contains("+5")));
        assertTrue(lore.stream().anyMatch(line -> line.contains("×10%～×15%")));
    }
}
