package dev.astralrecord.server.feature.skill.gui;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** スキルカードには、発動処理と同じ定義からプレイヤー能力補正前の値を表示する。 */
final class SkillPerformanceLore {
    private SkillPerformanceLore() {}

    static List<Component> rows(SkillDefinition definition, CharacterState.Skill learned,
                                Function<String, JsonObject> items) {
        var input = learned == null ? new CharacterState.Skill(definition.id(), 0, null, 0, List.of()) : learned;
        SkillDefinition.Resolved resolved;
        try {
            resolved = definition.resolve(input, items);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            // 発動値の形式が不正でも、他のスキルカードやメニュー操作は維持する。
            return List.of();
        }
        var lines = new ArrayList<Component>();
        if (!definition.passive()) {
            long cast = resolved.castTicks();
            lines.add(value("発動", cast > 0 ? "詠唱 " + seconds(cast) + "秒" : "即時"));
            if (resolved.cooldownTicks() > 0)
                lines.add(value("基準CT", seconds(resolved.cooldownTicks()) + "秒"));
        }
        for (var resource : SkillDefinition.Resource.values()) {
            double cost = resolved.costs().getOrDefault(resource, 0d);
            if (!Double.isFinite(cost) || cost <= 0) continue;
            String label = switch (resource) {
                case MANA -> "MP消費";
                case ENERGY -> "ENG消費";
                case GUARD -> "ガード消費";
            };
            lines.add(value(label, BigDecimal.valueOf(cost).setScale(2, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString()));
        }
        if (!lines.isEmpty()) lines.addFirst(Component.text("発動性能（能力補正前）", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        return List.copyOf(lines);
    }

    private static Component value(String label, String number) {
        return Component.text(label + "  ", NamedTextColor.GRAY).append(Component.text(number, NamedTextColor.YELLOW))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static String seconds(long ticks) {
        return BigDecimal.valueOf(ticks).divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString();
    }
}
