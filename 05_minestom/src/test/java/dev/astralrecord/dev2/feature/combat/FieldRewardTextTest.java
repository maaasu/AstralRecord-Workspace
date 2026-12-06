package dev.astralrecord.dev2.feature.combat;

import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;
import static org.junit.Assert.*;

public class FieldRewardTextTest {
    @Test public void keepsTheOldRewardSectionsAndDoesNotInventUnknownDropRates() throws Exception {
        var catalog = MessageCatalog.load(Path.of("."), "");
        var reward = FieldRewardText.render(catalog, "ja", Component.text("苔むした敵"), 1500, 24,
                List.of(new Reward("fixture", 3, .5), new Reward("ore", 1, null)),
                id -> Component.text(id.equals("fixture") ? "回復薬" : "鉱石"));
        var plain = PlainTextComponentSerializer.plainText().serialize(reward);
        assertTrue(plain.contains("討伐報酬"));
        assertTrue(plain.contains("苔むした敵"));
        assertTrue(plain.contains("+1,500"));
        assertTrue(plain.contains("+24"));
        assertTrue(plain.contains("回復薬 ×3 (0.5%)"));
        assertTrue(plain.endsWith("鉱石 ×1"));
        assertFalse(plain.contains("null"));
    }
}
