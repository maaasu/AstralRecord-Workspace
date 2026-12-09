package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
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

    private record Buff(Instance world, long ends, List<Modifier> modifiers, boolean negative, Key speedKey) {}
    private static final Tag<Map<String, Buff>> STATE = Tag.Transient("astralrecord.skill.buffs");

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
        String path = id.replaceAll("[^a-z0-9_/-]", "_");
        var buff = new Buff(world, now + Math.min(duration, Long.MAX_VALUE - now), List.copyOf(modifiers), negative,
                Key.key("astralrecord", "buff/" + path));
        Buff previous = state.put(id, buff);
        if (previous != null) removeSpeed(target, previous);
        double speedScalar = modifiers.stream().filter(m -> "MOVEMENT_SPEED".equals(m.status()))
                .mapToDouble(m -> m.operation() == Operation.FLAT ? m.value() / 100d : m.value()).sum();
        if (speedScalar != 0d)
            target.getAttribute(Attribute.MOVEMENT_SPEED).addModifier(new AttributeModifier(buff.speedKey(),
                    Math.max(-1d, speedScalar), AttributeOperation.ADD_MULTIPLIED_TOTAL));
        var saved = state;
        target.scheduler().scheduleTask(() -> {
            if (saved.remove(id, buff)) removeSpeed(target, buff);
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
        // Paper は通常の INT 補正で MP 派生値を作った後、各ステータスの最終倍率を掛ける。
        // 既に派生を含む値には INT の差分だけを足し、部分的な能力値の照会には新しい項目を追加しない。
        double intDelta = 0d;
        if (base.containsKey("INTELLIGENCE") && modifiers.containsKey("INTELLIGENCE")) {
            double raw = base.get("INTELLIGENCE");
            double delta = ordinaryValue(raw, modifiers.get("INTELLIGENCE")) - raw;
            if (Double.isFinite(delta)) intDelta = delta;
        }
        if (intDelta != 0d) {
            if (base.containsKey("MAX_MANA")) stats.merge("MAX_MANA", intDelta, Double::sum);
            if (base.containsKey("MP_REGEN")) stats.merge("MP_REGEN", intDelta * .1d, Double::sum);
        }
        final double manaDelta = intDelta;
        modifiers.forEach((status, changes) -> {
            double value = ordinaryValue(base.getOrDefault(status, 0d), changes);
            if (base.containsKey(status)) {
                if ("MAX_MANA".equals(status)) value += manaDelta;
                else if ("MP_REGEN".equals(status)) value += manaDelta * .1d;
            }
            double finalScale = 1d;
            for (var change : changes)
                if (change.operation() == Operation.FINAL_SCALAR)
                    finalScale *= Math.max(0d, 1d + change.value());
            stats.put(status, value * finalScale);
        });
        return stats;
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

    private static boolean active(LivingEntity target, Buff buff) {
        return target.getInstance() == buff.world() && target.getAliveTicks() < buff.ends() && !target.isDead();
    }

    public static int clearNegative(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return 0;
        int count = 0;
        for (var entry : state.entrySet()) {
            var buff = entry.getValue();
            if (buff.negative() && state.remove(entry.getKey(), buff)) {
                removeSpeed(target, buff);
                if (active(target, buff)) count++;
            }
        }
        return count;
    }

    public static boolean remove(LivingEntity target, String id) {
        var state = target.getTag(STATE);
        var buff = state == null ? null : state.remove(id);
        if (buff == null) return false;
        removeSpeed(target, buff);
        return true;
    }

    public static void clear(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return;
        target.removeTag(STATE);
        for (var buff : state.values()) removeSpeed(target, buff);
        state.clear();
    }

    private static void removeSpeed(LivingEntity target, Buff buff) {
        target.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(buff.speedKey());
    }
}
