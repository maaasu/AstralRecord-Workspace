package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack;
import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Execution;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** 固定地点から維持する聖域と、移動できる聖柱。 */
final class PaladinFields {
    private static final Tag<Field> FIELD = Tag.Transient("astralrecord.skill.holy_field");
    private static final Tag<Map<UUID, Exposure>> EXPOSURES = Tag.Transient("astralrecord.skill.holy_control_exposure");
    private static final Map<UUID, Pillar> PILLARS = new ConcurrentHashMap<>();
    private static final int CONTROL_PULSE = 20;
    private static final double EPSILON = 1.0e-8;

    private record Area(Vec center, long ends) {}

    private record Field(Cast source, int duration, double radius, double ownShieldBreak, double partyShieldBreak,
                         java.util.concurrent.atomic.AtomicReference<Area> area) {
        boolean active(Area current) {
            return source.present() && source.player().getAliveTicks() < current.ends();
        }

        boolean contains(Player player, Area current) {
            return player.getInstance() == source.instance() && player.isOnline() && !player.isDead()
                    && player.getPosition().asVec().sub(current.center()).withY(0).lengthSquared() <= radius * radius;
        }
    }

    private record Control(Cast source, double radius, double bonus, double exposure, double hp, double manaRatio) {}

    private record Exposure(Pillar pillar, Control control, long expires) {}

    private static final class Pillar {
        final UUID id = UUID.randomUUID();
        final Cast source;
        final int duration, interval, maxTargets;
        final double radius, height, ratio, slashRadius;
        final boolean weakness;
        volatile Vec center;
        volatile Control control;

        Pillar(Cast source, Vec center, int duration, int interval, int maxTargets, double radius,
               double height, double ratio, double slashRadius, boolean weakness) {
            this.source = source;
            this.center = center;
            this.duration = duration;
            this.interval = interval;
            this.maxTargets = maxTargets;
            this.radius = radius;
            this.height = height;
            this.ratio = ratio;
            this.slashRadius = slashRadius;
            this.weakness = weakness;
        }

        boolean active() { return PILLARS.get(id) == this && source.present(); }
    }

    private PaladinFields() {}

    static boolean holyField(Cast cast) {
        var player = cast.player();
        int duration = cast.positiveInt("durationTicks", 20);
        double radius = cast.positive("radius", 2);
        var field = new Field(cast, duration, radius, value(cast.params(), "casterShieldBreak", 1),
                value(cast.params(), "partyShieldBreak", -10),
                new java.util.concurrent.atomic.AtomicReference<>(new Area(cast.feet(), player.getAliveTicks() + duration)));
        player.setTag(FIELD, field);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            int frame;

            @Override public TaskSchedule get() {
                if (player.getTag(FIELD) != field) return TaskSchedule.stop();
                Area area = field.area().get();
                if (!field.active(area)) {
                    player.removeTag(FIELD);
                    return TaskSchedule.stop();
                }
                var defense = cast.resources();
                for (var ally : cast.instance().getPlayers()) {
                    if (!field.contains(ally, area) || ally != player && !defense.sameParty(player, ally)) continue;
                    double bonus = ally == player ? field.ownShieldBreak() : field.partyShieldBreak();
                    // 圏外に出たプレイヤーには次tick以降の補正を残さない。
                    cast.buff(ally, "paladin_holy_field:" + player.getUuid(), 2,
                            List.of(new SkillBuffs.Modifier("SHIELD_BREAK", SkillBuffs.Operation.FLAT, bonus)), false);
                }
                if (frame++ % 5 == 0) SkillVisuals.ring(cast.instance(), area.center().add(0, 0.08, 0),
                        field.radius(), 40, Particle.WAX_ON);
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
        return true;
    }

    static void clear(Player player) {
        player.removeTag(FIELD);
        for (var pillar : PILLARS.values()) {
            if (pillar.source.player() == player) PILLARS.remove(pillar.id, pillar);
            else {
                var control = pillar.control;
                if (control != null && control.source().player() == player) pillar.control = null;
            }
        }
    }

    static boolean withinOwnField(Player player) {
        var field = player.getTag(FIELD);
        if (field == null) return false;
        Area current = field.area().get();
        return field.active(current) && field.contains(player, current);
    }

    static void onHammerAttack(Player player) {
        var field = player.getTag(FIELD);
        if (field == null) return;
        var area = field.area().get();
        if (field.active(area) && field.contains(player, area))
            field.area().compareAndSet(area, new Area(player.getPosition().asVec(), player.getAliveTicks() + field.duration()));
    }

    static boolean holySmite(Cast cast) {
        startPillar(new Pillar(cast, ground(cast), cast.positiveInt("durationTicks", 20),
                cast.positiveInt("impactIntervalTicks", 20), cast.positiveInt("maxTargets", 1),
                cast.positive("radius", 1.5), cast.positive("pillarHeight", 5),
                cast.positive("damageRatio", 0.5), cast.positive("slashRingRadius", 1), true));
        return true;
    }

    static void shieldPillar(Cast cast, int duration) {
        startPillar(new Pillar(cast, ground(cast), duration, cast.positiveInt("pillarImpactIntervalTicks", 20),
                cast.positiveInt("pillarMaxTargets", 1), cast.positive("pillarRadius", 15),
                cast.positive("pillarHeight", 5), cast.positive("pillarDamageRatio", 0.5),
                cast.positive("pillarSlashRingRadius", 1), false));
    }

    private static void startPillar(Pillar pillar) {
        PILLARS.put(pillar.id, pillar);
        pillar.source.repeat(pillar.duration, 1, frame -> {
            if (!pillar.active()) return;
            Vec center = pillar.center;
            if (frame % 4 == 0) {
                SkillVisuals.line(pillar.source.instance(), center, center.add(0, pillar.height, 0), 0.45, Particle.END_ROD);
                SkillVisuals.ring(pillar.source.instance(), center.add(0, 0.08, 0), 1.15, 24, Particle.WAX_ON);
            }
            if (frame % pillar.interval == 0) impact(pillar, center);
        }, () -> PILLARS.remove(pillar.id, pillar));
    }

    private static void impact(Pillar pillar, Vec center) {
        var cast = pillar.source;
        var candidates = new ArrayList<>(cast.targeting().sphere(cast.instance(), center, pillar.radius, Integer.MAX_VALUE, true));
        Collections.shuffle(candidates);
        for (var target : candidates.subList(0, Math.min(candidates.size(), pillar.maxTargets))) {
            Vec position = target.getPosition().asVec();
            SkillVisuals.line(cast.instance(), position.add(0, pillar.height, 0), position, 0.30, Particle.END_ROD);
            SkillVisuals.ring(cast.instance(), position.add(0, pillar.height, 0), pillar.slashRadius, 20, Particle.WAX_ON);
            var hit = cast.strike(target, Attack.MELEE, Element.NONE, pillar.ratio);
            if (hit.evaded() || !pillar.weakness) continue;
            cast.condition(target, SkillConditions.Type.WEAKNESS, cast.nonnegative("weaknessChance", 5),
                    cast.positiveInt("weaknessDurationTicks", 100), cast.positive("weaknessStrength", 1), Attack.MELEE);
            if (hit.damaged()) DefensiveMigrationEffects.chaseHolyHit(cast, target);
        }
    }

    static Execution holyControl(Cast cast) {
        Player player = cast.player();
        double hpCost = cast.positive("hpCost", 200);
        if (player.getHealth() <= hpCost) return Execution.FAILED;
        double search = cast.positive("pillarSearchRadius", 20);
        var selected = PILLARS.values().stream()
                .filter(Pillar::active)
                .filter(pillar -> pillar.source.instance() == cast.instance()
                        && pillar.center.distanceSquared(cast.feet()) <= search * search)
                .min(Comparator.comparingDouble((Pillar pillar) -> pillar.center.distanceSquared(cast.feet()))
                        .thenComparing(pillar -> pillar.id)).orElse(null);
        player.setHealth((float) Math.max(Float.MIN_NORMAL, player.getHealth() - hpCost));
        if (selected == null) {
            // 聖柱が無い場合も、Paper と同じくHP・MP・クールダウンを消費する。
            player.sendMessage(Component.text("範囲内に聖柱がありません。", NamedTextColor.RED));
            return Execution.ACCEPTED;
        }

        selected.center = ground(cast);
        var control = new Control(cast, cast.positive("effectRadius", 12), cast.positive("partyDamageIncrease", 5),
                cast.positive("mobDamageTakenIncrease", 5), cast.positive("hpRecovery", 87),
                cast.positive("mpRecoveryMaxManaRatio", 0.10));
        selected.control = control;
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            int elapsed;

            @Override public TaskSchedule get() {
                if (!selected.active() || selected.control != control || !cast.present()) {
                    if (selected.control == control) selected.control = null;
                    return TaskSchedule.stop();
                }
                Vec center = selected.center;
                if (elapsed % 5 == 0)
                    SkillVisuals.ring(cast.instance(), center.add(0, 0.08, 0), control.radius(), 48, Particle.END_ROD);
                if (elapsed % CONTROL_PULSE == 0) pulse(selected, control, center);
                elapsed++;
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
        return Execution.ACCEPTED;
    }

    private static void pulse(Pillar pillar, Control control, Vec center) {
        var cast = control.source();
        var liveStats = cast.supportTargetStats().apply(cast.player());
        double mp = SkillDamage.value(liveStats == null ? cast.stats() : liveStats, "MAX_MANA", 0) * control.manaRatio();
        for (var ally : DefensiveMigrationEffects.partyInRange(cast, center, control.radius(), control.radius())) {
            var stats = ally == cast.player() ? cast.stats() : cast.supportTargetStats().apply(ally);
            if (stats == null) continue;
            cast.buff(ally, "paladin_holy_control:" + pillar.id, CONTROL_PULSE,
                    List.of(new SkillBuffs.Modifier("SKILL_DAMAGE_INCREASE", SkillBuffs.Operation.FLAT, control.bonus())), false);
            MagicSkillEffects.heal(cast, ally, control.hp(), stats);
            cast.recoverMana(ally, mp);
        }
        for (var enemy : cast.targeting().radius(cast.instance(), center, control.radius(), control.radius(), Integer.MAX_VALUE, true)) {
            var effects = enemy.getTag(EXPOSURES);
            if (effects == null) {
                effects = new ConcurrentHashMap<>();
                enemy.setTag(EXPOSURES, effects);
            }
            effects.put(pillar.id, new Exposure(pillar, control, enemy.getAliveTicks() + CONTROL_PULSE));
        }
    }

    static double damageTakenMultiplier(LivingEntity target) {
        var effects = target.getTag(EXPOSURES);
        if (effects == null) return 1;
        double result = 1;
        for (var entry : effects.entrySet()) {
            var effect = entry.getValue();
            if (!effect.pillar().active() || effect.pillar().control != effect.control()
                    || !effect.control().source().present() || target.getInstance() != effect.pillar().source.instance()
                    || target.getAliveTicks() >= effect.expires()) {
                effects.remove(entry.getKey(), effect);
                continue;
            }
            result *= 1 + effect.control().exposure() / 100;
        }
        return result;
    }

    static void divineChaser(Cast cast, LivingEntity target, Resolved passive) {
        if (!cast.present() || !cast.targeting().canHit(cast.instance(), target)) return;
        var stats = cast.supportTargetStats().apply(cast.player());
        if (stats == null) stats = cast.stats();
        double cost = passive.costs().getOrDefault(Resource.MANA, 2d)
                * (1 - Math.clamp(SkillDamage.value(stats, "MANA_COST_REDUCTION", 0), 0, 100) / 100);
        if (cost > 0 && !cast.resources().consume(cast.player(), Map.of(Resource.MANA, cost))) return;
        double strength = SkillDamage.value(stats, "STRENGTH", 0);
        double power = (SkillDamage.value(stats, "MELEE_DEFENSE", 0) + SkillDamage.value(stats, "MAGIC_DEFENSE", 0))
                * (strength / 100) + SkillDamage.value(stats, "DEFENSE", 0) / 2;
        var attackStats = new HashMap<>(stats);
        attackStats.put("MELEE_ATTACK", 0d);
        attackStats.put("ATTACK", Math.max(0, power) / Math.max(0.01, 1 + strength / 100));
        var params = passive.params();
        double speed = Math.max(0.05, value(params, "projectileSpeed", 1.25));
        double padding = Math.max(0, value(params, "projectileHitRadius", 0.35));
        double ratio = Math.max(0, value(params, "damageRatio", 0.20));
        Vec source = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight() + 2, 0);
        SkillVisuals.ring(cast.instance(), source, value(params, "sphereRadius", 0.8),
                Math.clamp((int) value(params, "spherePoints", 32), 1, 256), Particle.WAX_ON);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private Vec position = source;
            private double remaining = Math.max(0.1, SkillTargeting.center(target).distance(source));

            @Override public TaskSchedule get() {
                if (!cast.present() || !cast.targeting().canHit(cast.instance(), target) || remaining <= EPSILON)
                    return TaskSchedule.stop();
                Vec offset = SkillTargeting.center(target).sub(position);
                if (offset.lengthSquared() <= EPSILON) {
                    SkillDamage.hit(cast.targeting(), cast.player(), target, attackStats, Attack.MELEE,
                            Map.of(Element.NONE, ratio), cast.resources().targetStats(target));
                    return TaskSchedule.stop();
                }
                Vec direction = offset.normalize();
                double step = Math.min(speed, remaining);
                var wall = SkillTargeting.blockHit(cast.instance(), position, direction.mul(step));
                double distance = wall == null ? step : Math.min(step, position.distance(wall.position()));
                Vec end = position.add(direction.mul(distance));
                SkillVisuals.line(cast.instance(), position, end, 0.30, Particle.END_ROD);
                if (cast.targeting().line(cast.instance(), position, direction, distance, padding, wall != null)
                        .anyMatch(hit -> hit.entity() == target)) {
                    SkillDamage.hit(cast.targeting(), cast.player(), target, attackStats, Attack.MELEE,
                            Map.of(Element.NONE, ratio), cast.resources().targetStats(target));
                    return TaskSchedule.stop();
                }
                if (wall != null) return TaskSchedule.stop();
                position = end;
                remaining -= step;
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
    }

    private static Vec ground(Cast cast) {
        Vec feet = cast.player().getPosition().asVec();
        Vec top = feet.add(0, 3, 0);
        var hit = SkillTargeting.blockHit(cast.instance(), top, new Vec(0, -19, 0));
        return hit == null ? feet : hit.position().add(0, 0.05, 0);
    }

    private static double value(JsonObject params, String key, double fallback) {
        var raw = params.get(key);
        if (!(raw instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return fallback;
        double result = number.getAsDouble();
        return Double.isFinite(result) ? result : fallback;
    }
}
