package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import net.kyori.adventure.text.Component;

/** 旧版の討伐報酬プレートに載せる、確定済み報酬の本文。 */
public final class FieldRewardText {
    private static final int MAX_VISIBLE_ITEMS = 5;

    private FieldRewardText() {}

    public static Component render(MessageCatalog catalog, String language, Component source, long experience, long gold,
                                   List<Reward> drops, Function<String, Component> itemName) {
        return render(catalog, language, source, experience, gold, drops, false, itemName);
    }

    public static Component render(MessageCatalog catalog, String language, Component source, long experience, long gold,
                                   List<Reward> drops, boolean plaque, Function<String, Component> itemName) {
        var result = Component.text().append(catalog.component(language, "P_5740"));
        line(result, catalog.component(language, "P_5741", source));
        if (experience > 0) line(result, catalog.component(language, "P_5742", amount(experience)));
        if (gold > 0) {
            var goldLine = catalog.component(language, "P_5743", amount(gold));
            if (plaque && experience > 0 && drops.size() > MAX_VISIBLE_ITEMS)
                result.append(Component.space()).append(goldLine);
            else line(result, goldLine);
        }
        line(result, catalog.component(language, "P_5744"));
        if (drops.isEmpty()) {
            line(result, catalog.component(language, "P_5745"));
        }
        for (int index = 0; index < Math.min(drops.size(), MAX_VISIBLE_ITEMS); index++) {
            var drop = drops.get(index);
            var name = itemName.apply(drop.itemId());
            if (name == null) name = catalog.component(language, "P_5748");
            if (drop.rate() == null)
                line(result, catalog.component(language, "field_reward_item_without_rate", name, amount(drop.amount())));
            else line(result, catalog.component(language, "P_5746", name, amount(drop.amount()),
                    Component.text(BigDecimal.valueOf(drop.rate()).stripTrailingZeros().toPlainString())));
        }
        if (drops.size() > MAX_VISIBLE_ITEMS)
            line(result, catalog.component(language, "P_5747", amount(drops.size() - MAX_VISIBLE_ITEMS)));
        return result.build();
    }

    private static void line(net.kyori.adventure.text.TextComponent.Builder result, Component line) {
        result.append(Component.newline()).append(line);
    }

    private static Component amount(long value) {
        return Component.text(String.format(Locale.ROOT, "%,d", value));
    }
}
