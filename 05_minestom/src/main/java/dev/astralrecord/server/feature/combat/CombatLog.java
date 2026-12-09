package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import net.kyori.adventure.text.format.NamedTextColor;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.tag.Tag;

/** 判定時に使った値を、同じ命中・回避・HP表示に渡す。取得できない内訳はダッシュで示す。 */
public record CombatLog(String kind, String elements, double power, double defense, double effectiveDefense,
                        double chance, double accuracy, double evasion, String resistances, boolean superCritical) {
    public interface Messages { void send(String key, Component... args); }
    public static final Tag<Messages> MESSAGES = Tag.Transient("astralrecord.combat_messages");
    public static final Tag<CombatLog> ATTACK = Tag.Transient("astralrecord.damage_breakdown");
    public static final Tag<Double> ABSORBED = Tag.Double("astralrecord.absorbed_damage").defaultValue(0d);
    public record Resistance(String element, double raw, double effective) {
        String values() { return format(raw) + ">" + format(effective); }
    }

    public static final CombatLog UNKNOWN = new CombatLog("—", "—", Double.NaN, Double.NaN, Double.NaN,
            Double.NaN, Double.NaN, Double.NaN, "", false);

    public static CombatLog attack(Enum<?> kind, Collection<?> elements, double power, double defense,
                                   double effective, double accuracy, double evasion) {
        return attack(kind, elements, power, defense, effective, accuracy, evasion, List.of(), false);
    }

    public static CombatLog attack(Enum<?> kind, Collection<?> elements, double power, double defense,
                                   double effective, double accuracy, double evasion, List<Resistance> resistance, boolean superCritical) {
        String type = switch (kind.name()) {
            case "MELEE" -> "MEL";
            case "RANGED" -> "RNG";
            default -> "MAG";
        };
        String codes = elements.stream().map(Object::toString).sorted().map(name -> switch (name) {
            case "LIGHTNING" -> "LTN";
            default -> name.substring(0, Math.min(3, name.length()));
        }).collect(Collectors.joining("+"));
        String summary = switch (resistance.size()) {
            case 0 -> "";
            case 1 -> " RES" + resistance.getFirst().values();
            default -> resistance.stream().map(entry -> entry.element().substring(0, 1) + entry.values())
                    .collect(Collectors.joining("/", " RES[", "]"));
        };
        return new CombatLog(type, codes.isEmpty() ? "NON" : codes, power, defense, effective,
                Math.clamp(accuracy - evasion, 1, 100), accuracy, evasion, summary, superCritical);
    }

    public void miss(Player viewer, boolean outgoing) {
        var sink = viewer.getTag(MESSAGES);
        if (sink != null && PlayerSettings.enabled(viewer, PlayerSettingKey.DAMAGE_LOG_MESSAGE))
            sink.send(outgoing ? "P_5351" : "P_5353", number(chance), number(accuracy), number(evasion));
    }

    public void hit(Player viewer, boolean outgoing, double damage, boolean critical, double before, double after, double maximum) {
        hit(viewer, outgoing, damage, 0, critical, before, after, maximum);
    }

    public void hit(Player viewer, boolean outgoing, double damage, double shield, boolean critical, double before, double after, double maximum) {
        var sink = viewer.getTag(MESSAGES);
        if (sink == null || !PlayerSettings.enabled(viewer, PlayerSettingKey.DAMAGE_LOG_MESSAGE)) return;
        sink.send(outgoing ? "P_5350" : "P_5352", number(shield > 0 ? shield : damage).color(shield > 0 ? NamedTextColor.AQUA : NamedTextColor.RED), Component.text(kind), Component.text(elements),
                number(power), number(defense), number(effectiveDefense), Component.text(resistances), number(chance),
                number(accuracy), number(evasion), Component.text(superCritical ? (critical ? " CRIT+S-CRIT" : " S-CRIT") : critical ? " CRIT" : ""),
                Component.text("(" + format(before) + "/" + format(maximum) + "->" + format(after) + ")"));
    }

    public static double health(LivingEntity target) {
        return target instanceof CombatMob mob ? mob.currentHealth() : target.getHealth();
    }

    public static double maximum(LivingEntity target) {
        return target instanceof CombatMob mob ? mob.maximumHealth() : target.getAttributeValue(Attribute.MAX_HEALTH);
    }

    private static Component number(double value) { return Component.text(format(value)); }

    private static String format(double value) {
        return Double.isFinite(value) ? BigDecimal.valueOf(value).setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString() : "—";
    }
}
