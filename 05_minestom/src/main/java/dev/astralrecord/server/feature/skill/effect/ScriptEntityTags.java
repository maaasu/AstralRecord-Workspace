package dev.astralrecord.server.feature.skill.effect;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;

/**
 * TypeScript スキル・モブ・ボス間で共有できるエンティティ単位の汎用タグ／スタック状態。
 * 呪印マーク・蓄積スタック・構えフラグなどをエンティティの生存期間とインスタンスに紐づけて保持する。
 */
public final class ScriptEntityTags {
    private record Entry(Instance world, double value, long expiresAtTick) {}

    private static final Tag<Map<String, Entry>> STATE = Tag.Transient("astralrecord.script.entity_tags");

    private ScriptEntityTags() {}

    public static void set(LivingEntity target, String key, double value, long durationTicks) {
        if (target == null || key == null || key.isBlank() || !Double.isFinite(value)) return;
        Instance world = target.getInstance();
        if (world == null || target.isDead()) return;
        Map<String, Entry> map = mapFor(target);
        long expiresAt = durationTicks > 0
                ? safeAdd(target.getAliveTicks(), durationTicks)
                : Long.MAX_VALUE;
        map.put(key, new Entry(world, value, expiresAt));
    }

    public static double add(LivingEntity target, String key, double delta, double max, long durationTicks) {
        if (target == null || key == null || key.isBlank() || !Double.isFinite(delta)) return 0d;
        Instance world = target.getInstance();
        if (world == null || target.isDead()) return 0d;
        Map<String, Entry> map = mapFor(target);
        long now = target.getAliveTicks();
        double current = activeValue(target, map, key, now);
        double next = current + delta;
        if (Double.isFinite(max) && max > 0d) {
            next = Math.min(next, max);
        }
        if (next <= 0d) {
            map.remove(key);
            return 0d;
        }
        long expiresAt = durationTicks > 0
                ? safeAdd(now, durationTicks)
                : Long.MAX_VALUE;
        map.put(key, new Entry(world, next, expiresAt));
        return next;
    }

    public static double consume(LivingEntity target, String key, double amount) {
        if (target == null || key == null || key.isBlank()) return 0d;
        Map<String, Entry> map = target.getTag(STATE);
        if (map == null) return 0d;
        long now = target.getAliveTicks();
        Entry entry = map.get(key);
        if (entry == null || !isActive(target, entry, now)) {
            map.remove(key);
            return 0d;
        }
        if (!Double.isFinite(amount) || amount <= 0d || amount >= entry.value()) {
            map.remove(key, entry);
            return entry.value();
        }
        double remaining = entry.value() - amount;
        map.put(key, new Entry(entry.world(), remaining, entry.expiresAtTick()));
        return amount;
    }

    public static void clear(LivingEntity target, String key) {
        if (target == null || key == null || key.isBlank()) return;
        Map<String, Entry> map = target.getTag(STATE);
        if (map != null) map.remove(key);
    }

    public static void clearAll(LivingEntity target) {
        if (target == null) return;
        Map<String, Entry> map = target.getTag(STATE);
        if (map != null) map.clear();
        target.removeTag(STATE);
    }

    public static Map<String, Double> snapshot(LivingEntity target) {
        if (target == null) return Map.of();
        Map<String, Entry> map = target.getTag(STATE);
        if (map == null || map.isEmpty()) return Map.of();
        long now = target.getAliveTicks();
        Map<String, Double> result = new LinkedHashMap<>();
        for (var e : map.entrySet()) {
            if (isActive(target, e.getValue(), now)) {
                result.put(e.getKey(), e.getValue().value());
            } else {
                map.remove(e.getKey(), e.getValue());
            }
        }
        return result;
    }

    private static Map<String, Entry> mapFor(LivingEntity target) {
        Map<String, Entry> map = target.getTag(STATE);
        if (map == null) {
            map = new ConcurrentHashMap<>();
            target.setTag(STATE, map);
        }
        return map;
    }

    private static double activeValue(LivingEntity target, Map<String, Entry> map, String key, long now) {
        Entry entry = map.get(key);
        if (entry == null || !isActive(target, entry, now)) {
            map.remove(key);
            return 0d;
        }
        return entry.value();
    }

    private static boolean isActive(LivingEntity target, Entry entry, long now) {
        return entry != null && target.getInstance() == entry.world() && !target.isDead() && now < entry.expiresAtTick();
    }

    private static long safeAdd(long base, long delta) {
        return base + Math.min(Math.max(0L, delta), Long.MAX_VALUE - base);
    }
}
