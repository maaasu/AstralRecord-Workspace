package dev.astralrecord.dev2.shared.item;

import com.google.gson.JsonParser;
import java.util.List;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import org.junit.Test;
import static org.junit.Assert.*;

public class ItemTooltipSigilTest {
    @Test public void showsSignedPercentAndFallbackForPassiveSigilsOnBothClients() {
        MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"category":"sigil","name":"試験","sigil":{"modifiers":[
                  {"status":"COOLDOWN_REDUCTION","value":5},
                  {"status":"COOLDOWN_REDUCTION","value":-2.125},
                  {"status":"COOLDOWN_REDUCTION","value":0}]}}
                """).getAsJsonObject();
        for (boolean bedrock : List.of(false, true)) {
            var stack = ItemAppearance.displayStack(master, "70a00001", "試験", 1, false, !bedrock, bedrock);
            var lines = stack.get(DataComponents.LORE).stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
            assertTrue(lines.contains("❖ シジル効果"));
            assertTrue(lines.contains(" ▸ クールダウン短縮 : +5%"));
            assertTrue(lines.contains(" ▸ クールダウン短縮 : -2.12%"));
            assertTrue(lines.contains(" ▸ クールダウン短縮 : 0%"));
            assertTrue(lines.contains("スキルマネージャーで合成"));
        }
        master.getAsJsonObject("sigil").remove("modifiers");
        var stack = ItemAppearance.displayStack(master, "70a00001", "試験", 1, false, false, false);
        assertTrue(stack.get(DataComponents.LORE).stream().map(PlainTextComponentSerializer.plainText()::serialize)
                .anyMatch(" ▸ 固有効果は説明欄を確認"::equals));
    }
}
