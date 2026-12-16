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
        SkillDefinition.Resolved resolved = resolve(definition, learned, items);
        if (resolved == null) return List.of();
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
            lines.add(value(resourceLabel(resource), formatDecimal(cost)));
        }
        if (!lines.isEmpty()) {
            String heading = learned == null ? "発動性能（Lv.1 基準・能力補正前）" : "発動性能（能力補正前）";
            lines.addFirst(Component.text(heading, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        }
        return List.copyOf(lines);
    }

    /** レベルアップ時の変化量（Lv.X → Lv.X+1）を表示する。 */
    static List<Component> levelUpDiff(SkillDefinition definition, CharacterState.Skill learned,
                                       Function<String, JsonObject> items) {
        if (learned == null || learned.level() >= definition.maxLevel()) return List.of();
        int currentLv = learned.level();
        int nextLv = currentLv + 1;
        SkillDefinition.Resolved now = resolve(definition, learned, items);
        var upgraded = new CharacterState.Skill(learned.id(), nextLv, learned.learnedId(), learned.version(), learned.sigils());
        SkillDefinition.Resolved next = resolve(definition, upgraded, items);
        if (now == null || next == null) return List.of();

        var lines = new ArrayList<Component>();
        lines.add(Component.text("Lv." + currentLv + " → Lv." + nextLv, NamedTextColor.AQUA, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        if (!definition.passive()) {
            if (now.castTicks() != next.castTicks()) {
                lines.add(diff("詠唱時間", seconds(now.castTicks()) + "秒", seconds(next.castTicks()) + "秒"));
            }
            if (now.cooldownTicks() != next.cooldownTicks()) {
                lines.add(diff("基準CT", seconds(now.cooldownTicks()) + "秒", seconds(next.cooldownTicks()) + "秒"));
            }
        }
        for (var resource : SkillDefinition.Resource.values()) {
            double c0 = now.costs().getOrDefault(resource, 0d);
            double c1 = next.costs().getOrDefault(resource, 0d);
            if (Double.compare(c0, c1) != 0) {
                lines.add(diff(resourceLabel(resource), formatDecimal(c0), formatDecimal(c1)));
            }
        }
        int slotsNow = definition.sigilSlots(currentLv);
        int slotsNext = definition.sigilSlots(nextLv);
        if (slotsNext > slotsNow) {
            lines.add(diff("シジル枠", slotsNow + "枠", slotsNext + "枠"));
        }
        return List.copyOf(lines);
    }

    static SkillDefinition.Resolved resolve(SkillDefinition definition, CharacterState.Skill learned,
                                            Function<String, JsonObject> items) {
        try {
            return learned == null ? definition.resolveForLevel(1, items) : definition.resolve(learned, items);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            // スキル定義やレベルが解決できない場合は性能欄を省略する。
            return null;
        }
    }

    private static String resourceLabel(SkillDefinition.Resource resource) {
        return switch (resource) {
            case MANA -> "MP消費";
            case ENERGY -> "ENG消費";
            case GUARD -> "ガード消費";
        };
    }

    private static String formatDecimal(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static Component value(String label, String number) {
        return Component.text(label + "  ", NamedTextColor.GRAY).append(Component.text(number, NamedTextColor.YELLOW))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static Component diff(String label, String before, String after) {
        return Component.text(label + "  ", NamedTextColor.GRAY)
                .append(Component.text(before, NamedTextColor.WHITE))
                .append(Component.text(" → ", NamedTextColor.DARK_GRAY))
                .append(Component.text(after, NamedTextColor.GREEN))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static String seconds(long ticks) {
        return BigDecimal.valueOf(ticks).divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString();
    }
}
