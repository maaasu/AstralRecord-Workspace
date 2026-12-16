package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** 有期スキル効果を接続や Mob の生存期間に結び付け、元の能力値と合成する。 */
public final class SkillBuffs {
    public enum Operation { FLAT, SCALAR, FINAL_SCALAR }

    public record Modifier(String status, Operation operation, double value) {}

    public record Active(String id, long remainingTicks, boolean negative, List<Modifier> modifiers) {}

    private record Buff(Instance world, long ends, List<Modifier> modifiers, boolean negative) {}
    private static final Tag<Map<String, Buff>> STATE = Tag.Transient("astralrecord.skill.buffs");
    private static final Tag<Map<String, Double>> ATTRIBUTE_BASE = Tag.Transient("astralrecord.skill.attribute_base");

    private static final Key ATTRIBUTE_BONUS = Key.key("astralrecord", "temporary_status_buff");
    private static final String RELATIVE = "_RELATIVE_INCREASE";

    private SkillBuffs() {}

    public static boolean apply(LivingEntity target, String id, long duration, List<Modifier> modifiers, boolean negative) {
        Instance world = target.getInstance();
        if (world == null || target.isDead() || duration <= 0 || modifiers.isEmpty()) return false;
        Map<String, Buff> state = target.getTag(STATE);
        if (state == null) {
            state = new java.util.concurrent.ConcurrentHashMap<>();
            target.setTag(STATE, state);
        }
        long now = target.getAliveTicks();
        var buff = new Buff(world, now + Math.min(duration, Long.MAX_VALUE - now), List.copyOf(modifiers), negative);
        state.put(id, buff);
        refreshAttributes(target);
        var saved = state;
        target.scheduler().scheduleTask(() -> {
            if (saved.remove(id, buff)) refreshAttributes(target);
        }, TaskSchedule.tick((int) Math.min(Integer.MAX_VALUE, duration)), TaskSchedule.stop());
        return true;
    }

    public static Map<String, Double> values(LivingEntity target, Map<String, Double> base) {
        var buffs = target.getTag(STATE);
        if (buffs == null || buffs.isEmpty()) return base;
        var modifiers = new HashMap<String, List<Modifier>>();
        for (var buff : buffs.values()) {
            if (!active(target, buff)) continue;
            for (var modifier : buff.modifiers())
                modifiers.computeIfAbsent(modifier.status(), ignored -> new ArrayList<>()).add(modifier);
        }
        if (modifiers.isEmpty()) return base;
        var stats = new HashMap<>(base);
        modifiers.forEach((status, changes) ->
                stats.put(status, ordinaryValue(base.getOrDefault(status, 0d), changes)));
        // 基本能力値の通常補正から派生値を求めた後、最終倍率・割合ステータスの相対増加を順に適用する。
        double intelligence = delta(stats, base, "INTELLIGENCE");
        derive(stats, "MAX_MANA", intelligence);
        derive(stats, "MP_REGEN", intelligence * .1d);
        double vitality = delta(stats, base, "VITALITY");
        derive(stats, "MAX_HEALTH", vitality * 2d);
        derive(stats, "DEFENSE", vitality);
        derive(stats, "MAGIC_DEFENSE", vitality);
        derive(stats, "HP_REGEN", vitality * .1d);
        double agility = delta(stats, base, "AGILITY");
        derive(stats, "ATTACK_SPEED", agility);
        derive(stats, "MOVEMENT_SPEED", agility * .1d);
        derive(stats, "EVASION", agility * .1d);
        derive(stats, "CRITICAL_RATE", delta(stats, base, "LUCK") * .1d);
        modifiers.forEach((status, changes) -> {
            for (var change : changes)
                if (change.operation() == Operation.FINAL_SCALAR)
                    stats.computeIfPresent(status, (key, value) -> value * Math.max(0d, 1d + change.value()));
        });
        for (String status : modifiers.keySet()) {
            if (!status.endsWith(RELATIVE)) continue;
            String affected = status.substring(0, status.length() - RELATIVE.length());
            // 攻撃元別の会心率は、通常攻撃・スキルの各判定で合成する。
            if (!stats.containsKey(affected)) continue;
            double increase = delta(stats, base, status);
            stats.computeIfPresent(affected, (key, value) -> value * Math.max(0d, 1d + increase / 100d));
        }
        return stats;
    }

    public static int slots(LivingEntity target, String status, int base, int maximum) {
        var buffs = target.getTag(STATE);
        if (buffs == null || buffs.isEmpty()) return base;
        return (int) Math.clamp(values(target, Map.of(status, (double) base)).get(status), 0d, (double) maximum);
    }

    private static double delta(Map<String, Double> values, Map<String, Double> base, String status) {
        return values.getOrDefault(status, 0d) - base.getOrDefault(status, 0d);
    }

    private static void derive(Map<String, Double> values, String status, double increase) {
        if (increase != 0d) values.computeIfPresent(status, (key, value) -> value + increase);
    }

    private static double ordinaryValue(double baseline, List<Modifier> changes) {
        double flat = 0d;
        double scale = 1d;
        for (var change : changes) {
            switch (change.operation()) {
                case FLAT -> flat += change.value();
                case SCALAR -> scale += change.value();
                case FINAL_SCALAR -> { }
            }
        }
        return baseline * Math.max(0d, scale) + flat;
    }

    public static boolean has(LivingEntity target, String id) {
        var state = target.getTag(STATE);
        Buff buff = state == null ? null : state.get(id);
        return buff != null && active(target, buff);
    }

    public static List<String> activeIds(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null || state.isEmpty()) return List.of();
        var ids = new ArrayList<String>();
        for (var entry : state.entrySet()) {
            if (active(target, entry.getValue())) ids.add(entry.getKey());
        }
        return ids;
    }

    /** 有効な一時バフ・デバフをデバフ優先・残り時間順で返す。 */
    public static List<Active> active(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null || state.isEmpty()) return List.of();
        long now = target.getAliveTicks();
        var result = new ArrayList<Active>(state.size());
        for (var entry : state.entrySet()) {
            Buff buff = entry.getValue();
            if (!active(target, buff)) continue;
            result.add(new Active(entry.getKey(), Math.max(1L, buff.ends() - now), buff.negative(), buff.modifiers()));
        }
        result.sort(Comparator.comparing(Active::negative).reversed()
                .thenComparingLong(Active::remainingTicks)
                .thenComparing(Active::id));
        return List.copyOf(result);
    }

    private static boolean active(LivingEntity target, Buff buff) {
        return target.getInstance() == buff.world() && target.getAliveTicks() < buff.ends() && !target.isDead();
    }

    public static int clearNegative(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return 0;
        int count = 0;
        boolean changed = false;
        for (var entry : state.entrySet()) {
            var buff = entry.getValue();
            if (buff.negative() && state.remove(entry.getKey(), buff)) {
                changed = true;
                if (active(target, buff)) count++;
            }
        }
        if (changed) refreshAttributes(target);
        return count;
    }

    public static boolean remove(LivingEntity target, String id) {
        var state = target.getTag(STATE);
        var buff = state == null ? null : state.remove(id);
        if (buff == null) return false;
        refreshAttributes(target);
        return true;
    }

    public static void clear(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return;
        target.removeTag(STATE);
        state.clear();
        refreshAttributes(target);
    }

    /** 装備・職業・手持ちを反映済みの不変スナップショットをバフの基準にする。 */
    public static void setAttributeBase(LivingEntity target, Map<String, Double> base) {
        if (target.getTag(ATTRIBUTE_BASE) == base) return;
        if (base == null) target.removeTag(ATTRIBUTE_BASE);
        else target.setTag(ATTRIBUTE_BASE, base);
        refreshAttributes(target);
    }

    /** 実HPと移動は Minecraft 属性を使うため、同じ補正結果を適用・上書き・解除時に反映する。 */
    public static void refreshAttributes(LivingEntity target) {
        double health = target.getAttribute(Attribute.MAX_HEALTH).getBaseValue();
        var base = target.getTag(ATTRIBUTE_BASE);
        if (base == null) base = Map.of();
        var stats = values(target, Map.of("MAX_HEALTH", health, "VITALITY", base.getOrDefault("VITALITY", 0d),
                "MOVEMENT_SPEED", base.getOrDefault("MOVEMENT_SPEED", 100d), "AGILITY", base.getOrDefault("AGILITY", 0d),
                "MOVEMENT_SPEED_CAP", base.getOrDefault("MOVEMENT_SPEED_CAP", 0d)));
        double speed = stats.get("MOVEMENT_SPEED");
        double cap = stats.getOrDefault("MOVEMENT_SPEED_CAP", 0d);
        if (cap > 0d) speed = Math.min(speed, cap);
        attribute(target, Attribute.MOVEMENT_SPEED, Math.max(0d, speed) / 100d - 1d, AttributeOperation.ADD_MULTIPLIED_TOTAL);
        attribute(target, Attribute.MAX_HEALTH, stats.get("MAX_HEALTH") - health, AttributeOperation.ADD_VALUE);
        double maximum = target.getAttributeValue(Attribute.MAX_HEALTH);
        if (target.getHealth() > maximum) target.setHealth((float) maximum);
    }

    private static void attribute(LivingEntity target, Attribute type, double amount, AttributeOperation operation) {
        var attribute = target.getAttribute(type);
        attribute.removeModifier(ATTRIBUTE_BONUS);
        if (Double.isFinite(amount) && amount != 0d)
            attribute.addModifier(new AttributeModifier(ATTRIBUTE_BONUS, amount, operation));
    }
}
