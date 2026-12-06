package dev.astralrecord.dev2.shared.item;

import com.google.gson.JsonParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import org.junit.Test;
import static org.junit.Assert.*;

public class ItemTooltipClassTest {
    @Test public void inventoryRenderingUsesClassMasterWithoutAlteringTheEquipmentRequirement() {
        MinecraftServer.init();
        var equipment = JsonParser.parseString("""
                {"name":"試験装備","category":"equipment","icon":"IRON_SWORD","rarity":"common",
                 "equipment":{"slot":"WEAPON","requiredClasses":[{"classId":"swordsman","level":5},{"classId":"unknown","level":1}]}}
                """).getAsJsonObject();
        var original = equipment.deepCopy();
        var clazz = JsonParser.parseString("{\"id\":\"swordsman\",\"name\":\"&bソードマン\"}").getAsJsonObject();
        var item = ItemAppearance.displayStack(equipment, "test-sword", "試験装備", 1, true,
                false, false, null, ignored -> null, id -> "swordsman".equals(id) ? clazz : null);
        var line = item.get(DataComponents.LORE).stream()
                .map(PlainTextComponentSerializer.plainText()::serialize)
                .filter(s -> s.contains("必要クラス")).findFirst().orElseThrow();
        assertTrue(line.contains("ソードマン Lv.5, 未登録のクラス Lv.1"));
        assertFalse(line.contains("swordsman"));
        assertEquals(original, equipment);
    }
}
