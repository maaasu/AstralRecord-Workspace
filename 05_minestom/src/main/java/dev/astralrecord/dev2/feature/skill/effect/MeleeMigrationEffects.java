package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type.BURNING;
import static dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type.CHILLED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type.SHOCKED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.FIRE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.ICE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.LIGHTNING;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

final class MeleeMigrationEffects {
    private static final String SEIJAKU = "swordmaster_seijaku_issen";
    private static final Set<String> ACTIVE = Set.of(
            "swordmaster_crimson_drive", "swordmaster_flame_lotus", "swordmaster_frost_bloom",
            "swordmaster_thunder_line", "swordmaster_trinity_edge", "swordmaster_overdrive",
            "swordmaster_serene_mend", "swordmaster_riposte", "swordmaster_revenge_accel");
    private static final Tag<Reserve> RIPOSTE = Tag.Transient("astralrecord.skill.riposte");
    private static final Tag<Counter> COUNTER = Tag.Transient("astralrecord.skill.seijaku_counter");
    private static final Tag<Crests> CRESTS = Tag.Transient("astralrecord.skill.melee_crests");
    private record Reserve(Instance world, int charges) {}
    private record Counter(SkillEffects.Cast cast, dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved skill, long until) {}
    private record Crests(Instance world, int hits, long expiry, long next, long cooldown, boolean pending) {}

    private MeleeMigrationEffects() {}

    static boolean supports(String id) { return ACTIVE.contains(id); }

    static boolean armCounter(SkillEffects.Cast cast) {
        var player = cast.player();
        var passive = cast.passive(SEIJAKU);
        if (passive == null || !player.isSneaking() || !"SWORD".equals(cast.weaponTag()) || !cast.weaponStillHeld()) return false;
        var old = player.getTag(COUNTER);
        if (old != null && player.getAliveTicks() < old.until()) return true;
        int ticks = (int) Math.max(1, value(passive.params(), "counterTicks", 1));
        var counter = new Counter(cast, passive, player.getAliveTicks() + ticks);
        player.setTag(COUNTER, counter);
        SkillVisuals.ring(cast.instance(), cast.feet().add(0, 0.7, 0), 0.8, 24, Particle.ENCHANT);
        cast.sound(cast.feet(), "block.iron_trapdoor.close", 1f, 0.5f);
        cast.later(ticks, () -> { if (player.getTag(COUNTER) == counter) player.removeTag(COUNTER); });
        return true;
    }

    static boolean counter(Player player, LivingEntity attacker) {
        var state = player.getTag(COUNTER);
        if (state == null || player.getAliveTicks() >= state.until() || !state.cast().weaponStillHeld()) return false;
        var cast = state.cast();
        if (!cast.targeting().canHit(cast.instance(), attacker)) return false;
        player.removeTag(COUNTER);
        var params = state.skill().params();
        int charges = Math.min((int) value(params, "maxRiposteStacks", 5), reserve(cast) + 1);
        player.setTag(RIPOSTE, new Reserve(cast.instance(), charges));
        double ratio = value(params, "counterDamageRatio", 3.9)
                * (1d + charges * value(params, "counterDamageBonusPerStack", 0.1));
        if (cast.hit(attacker, MELEE, NONE, ratio)) {
            cast.recoverEnergy(player, cast.stats().getOrDefault("MAX_ENERGY", 0d) * value(params, "energyRecoveryRatio", 0.1));
        }
        double range = value(params, "counterSweepRange", 5.5);
        Vec direction = attacker.getPosition().asVec().sub(cast.feet()).withY(0);
        if (direction.lengthSquared() < 1.0e-8) direction = cast.forward();
        Vec aim = direction.normalize();
        cast.later(1, () -> {
            slash(cast, cast.eye(), aim, range, Particle.END_ROD, true);
            var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), aim, range, 110,
                    (int) value(params, "counterSweepMaxTargets", 5));
            for (var target : targets) if (target != attacker) cast.hit(target, MELEE, NONE, ratio);
        });
        return true;
    }

    static void directMeleeHit(SkillEffects.Cast cast, LivingEntity target) {
        var passive = cast.passive("melee_dual_crest");
        if (passive == null || !cast.present() || !cast.targeting().canHit(cast.instance(), target)) return;
        var params = passive.params();
        var player = cast.player();
        long now = player.getAliveTicks();
        var existing = player.getTag(CRESTS);
        if (existing != null && existing.world() != cast.instance()) existing = null;
        if (existing != null && (existing.pending() || now < existing.cooldown() || now < existing.next())) return;
        double range = value(params, "targetRange", 7);
        if (player.getPosition().distanceSquared(target.getPosition()) > range * range) return;
        int hits = existing == null || now >= existing.expiry() ? 1 : existing.hits() + 1;
        long expires = now + (long) value(params, "crestDurationTicks", 120);
        long next = now + (long) value(params, "hitIntervalTicks", 10);
        boolean complete = hits >= (int) value(params, "hitThreshold", 3);
        var state = new Crests(cast.instance(), hits, expires, next, 0, complete);
        player.setTag(CRESTS, state);
        if (!complete) {
            SkillVisuals.ring(cast.instance(), player.getPosition().asVec().add(0, 0.35, 0), 0.65, 12, Particle.END_ROD);
            return;
        }
        cast.later(1, () -> {
            if (player.getTag(CRESTS) != state) return;
            var active = cast.passive("melee_dual_crest");
            if (active == null || !cast.targeting().canHit(cast.instance(), target)
                    || player.getPosition().distanceSquared(target.getPosition()) > range * range || !cast.consume(active)) {
                player.setTag(CRESTS, new Crests(cast.instance(), Math.max(0, hits - 1), expires, next, 0, false));
                return;
            }
            player.setTag(CRESTS, new Crests(cast.instance(), 0, 0, next,
                    player.getAliveTicks() + active.cooldownTicks(), false));
            SkillVisuals.line(cast.instance(), cast.eye(), SkillTargeting.center(target), 0.3, Particle.END_ROD);
            cast.hit(target, MELEE, NONE, value(params, "damageRatio", 0.35));
        });
    }

    static void clear(Player player) {
        player.removeTag(COUNTER);
        player.removeTag(RIPOSTE);
        player.removeTag(CRESTS);
    }

    private static double value(com.google.gson.JsonObject params, String key, double fallback) {
        var entry = params.get(key);
        return entry != null && entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isNumber() ? entry.getAsDouble() : fallback;
    }

    static SkillEffects.Execution execute(String id, SkillEffects.Cast cast) {
        return switch (id) {
            case "swordmaster_crimson_drive" -> crimsonDrive(cast);
            case "swordmaster_flame_lotus" -> flameLotus(cast);
            case "swordmaster_frost_bloom" -> frostBloom(cast);
            case "swordmaster_thunder_line" -> thunderLine(cast);
            case "swordmaster_trinity_edge" -> trinityEdge(cast);
            case "swordmaster_overdrive" -> overdrive(cast);
            case "swordmaster_serene_mend" -> sereneMend(cast);
            case "swordmaster_riposte" -> riposte(cast, false);
            case "swordmaster_revenge_accel" -> riposte(cast, true);
            default -> SkillEffects.Execution.FAILED;
        };
    }

    private static SkillEffects.Execution crimsonDrive(SkillEffects.Cast cast) {
        Vec from = cast.feet().add(0, 0.9, 0);
        Vec landing = SkillMovement.dash(cast, cast.positive("range", 6));
        if (landing == null) return SkillEffects.Execution.FAILED;
        Vec to = landing.add(0, 0.9, 0);
        Vec line = to.sub(from);
        Vec direction = line.normalize();
        boolean killed = false;
        for (var contact : cast.targeting().line(cast.instance(), from, direction, line.length(),
                cast.positive("hitRadius", 1.4), true).limit(cast.positiveInt("maxTargets", 6)).toList()) {
            var target = contact.entity();
            killed |= hit(cast, target, FIRE, cast.positive("damageRatio", 4), BURNING, 50, 80).killed();
        }
        SkillVisuals.line(cast.instance(), from, to, 0.25, Particle.FLAME);
        slash(cast, to, direction, 2.2, Particle.FLAME, false);
        if (!killed) return SkillEffects.Execution.ACCEPTED;
        cast.sound(to, "block.amethyst_block.chime", 0.9f, 1.8f);
        SkillVisuals.ring(cast.instance(), to, 1.1, 20, Particle.END_ROD);
        return new SkillEffects.Execution(true, 1);
    }

    private static SkillEffects.Execution flameLotus(SkillEffects.Cast cast) {
        Vec center = cast.feet().add(0, 0.2, 0);
        double radius = cast.positive("radius", 4);
        SkillVisuals.ring(cast.instance(), center, radius, 40, Particle.FLAME);
        int count = cast.positiveInt("hitCount", 3);
        int spacing = cast.positiveInt("intervalTicks", 6);
        for (int frame = 0; frame < count; frame++) {
            int pulse = frame;
            cast.later(frame * spacing, () -> {
                SkillVisuals.ring(cast.instance(), center.add(0, 0.3 + pulse * 0.25, 0), radius, 28, Particle.FLAME);
                cast.sound(center, "item.firecharge.use", 0.65f, 0.85f + pulse * 0.2f);
                for (var target : cast.targeting().sphere(cast.instance(), center, radius, cast.positiveInt("maxTargets", 6))) {
                    hit(cast, target, FIRE, cast.positive("damageRatio", 1.6), BURNING, 50, 80);
                }
            });
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution frostBloom(SkillEffects.Cast cast) {
        Vec center = cast.feet().add(0, 0.6, 0);
        double radius = cast.positive("radius", 4.5);
        SkillVisuals.ring(cast.instance(), center, radius, 36, Particle.SNOWFLAKE);
        cast.sound(center, "block.glass.break", 0.9f, 0.7f);
        for (var target : cast.targeting().sphere(cast.instance(), center, radius, cast.positiveInt("maxTargets", 6))) {
            boolean shocked = cast.hasCondition(target, SHOCKED);
            var first = hit(cast, target, ICE, cast.positive("damageRatio", 3.2), CHILLED, 100, 60);
            if (shocked && first.damaged()) {
                SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 0.8, 16, Particle.ELECTRIC_SPARK);
                cast.hit(target, MELEE, ICE, cast.positive("shockBonusRatio", 1.6));
            }
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution thunderLine(SkillEffects.Cast cast) {
        double range = cast.positive("range", 8);
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        Vec end = block == null ? cast.eye().add(cast.forward().mul(range)) : block.position();
        SkillVisuals.line(cast.instance(), cast.eye(), end, 0.22, Particle.ELECTRIC_SPARK);
        cast.sound(end, "entity.lightning_bolt.impact", 0.55f, 1.6f);
        for (var contact : cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), cast.eye().distance(end),
                cast.positive("hitRadius", 1), block != null).limit(cast.positiveInt("maxTargets", 5)).toList()) {
            hit(cast, contact.entity(), LIGHTNING, cast.positive("damageRatio", 4), SHOCKED, 70, 100);
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution trinityEdge(SkillEffects.Cast cast) {
        double range = cast.positive("range", 5.5);
        slash(cast, cast.eye().add(0, -0.35, 0), cast.forward(), range, Particle.FLAME, true);
        slash(cast, cast.eye(), cast.forward(), range * 0.85, Particle.SNOWFLAKE, false);
        slash(cast, cast.eye().add(0, 0.35, 0), cast.forward(), range * 0.7, Particle.ELECTRIC_SPARK, true);
        for (var target : cone(cast, 5.5, 80, 6)) {
            int count = 0;
            for (var type : List.of(BURNING, CHILLED, SHOCKED)) if (cast.hasCondition(target, type)) count++;
            double ratio = cast.positive("damageRatio", 1.6) * (1 + count * cast.positive("conditionBonusRatio", 0.2));
            cast.strike(target, MELEE, Map.of(FIRE, ratio, ICE, ratio, LIGHTNING, ratio));
            if (count > 0) SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 1.2, 20, Particle.END_ROD);
        }
        cast.sound(cast.eye(), "block.respawn_anchor.deplete", 0.8f, 1.5f);
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution overdrive(SkillEffects.Cast cast) {
        int duration = cast.positiveInt("durationTicks", 80);
        boolean applied = cast.buff(cast.player(), "swordmaster_overdrive", duration, List.of(
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        cast.positive("outgoingMultiplier", 1.2) - 1),
                new SkillBuffs.Modifier("INCOMING_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        cast.positive("incomingMultiplier", 1.15) - 1)), false);
        if (!applied) return SkillEffects.Execution.FAILED;
        cast.sound(cast.feet().add(0, 0.7, 0), "entity.blaze.shoot", 0.6f, 1.3f);
        for (int offset = 0; offset < duration; offset += 10) {
            int frame = offset / 10;
            cast.later(offset, () -> {
                Vec point = cast.player().getPosition().asVec().add(0, 0.35, 0);
                SkillVisuals.ring(cast.instance(), point, 0.75, 24, Particle.FLAME);
                slash(cast, point.add(0, 0.5, 0), cast.forward().rotateAroundY(frame * Math.PI / 2),
                        1, Particle.END_ROD, true);
            });
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution sereneMend(SkillEffects.Cast cast) {
        var player = cast.player();
        boolean empowered = reserve(cast) > 0;
        double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
        double ratio = cast.positive("healHpRatio", 0.12) + (empowered ? cast.positive("riposteHealHpRatio", 0.1) : 0);
        if (!SkillConditions.healingBlocked(player)) MagicSkillEffects.applyHealing(cast, player, Math.min(maximum,
                player.getHealth() + maximum * ratio * cast.hpRecoveryMultiplier()));
        if (empowered) cast.recoverEnergy(player, cast.positive("energyRecovery", 15));
        boolean gained = !empowered && cast.passive(SEIJAKU) != null && cast.positive("riposteGain", 1) > 0;
        if (gained) player.setTag(RIPOSTE, new Reserve(cast.instance(), 1));
        Vec center = cast.feet().add(0, 0.3, 0);
        for (int i = 0; i < 4; i++) {
            int frame = i;
            cast.later(i * 3, () -> SkillVisuals.ring(cast.instance(), center.add(0, frame * 0.35, 0),
                    1.2 - frame * 0.18, 28, gained && frame == 3 ? Particle.END_ROD : Particle.HAPPY_VILLAGER));
        }
        cast.sound(center, "block.amethyst_block.resonate", 1, gained ? 1.5f : 0.9f);
        return SkillEffects.Execution.ACCEPTED;
    }

    private static SkillEffects.Execution riposte(SkillEffects.Cast cast, boolean revenge) {
        int charges = reserve(cast);
        boolean empowered = charges > 0;
        if (charges == 1) cast.player().removeTag(RIPOSTE);
        if (charges > 1) cast.player().setTag(RIPOSTE, new Reserve(cast.instance(), charges - 1));
        double range = cast.positive("range", revenge ? 4.5 : 5.5);
        var color = empowered ? Particle.END_ROD : Particle.SWEEP_ATTACK;
        slash(cast, cast.eye(), cast.forward(), range, color, empowered);
        cast.sound(cast.eye(), "entity.player.attack.sweep", 0.8f, empowered ? 1.6f : 1.1f);
        double ratio = cast.positive("damageRatio", revenge ? 2.8 : 4)
                * (empowered ? cast.positive("riposteMultiplier", revenge ? 1.5 : 2) : 1d);
        boolean landed = false;
        for (var target : cone(cast, range, revenge ? 65 : 80, revenge ? 5 : 6)) {
            if (cast.hit(target, MELEE, NONE, ratio) && empowered) {
                landed = true;
                var point = SkillTargeting.center(target);
                SkillVisuals.ring(cast.instance(), point, 0.8, 16, Particle.END_ROD);
            }
        }
        if (revenge && landed) {
            cast.clearCooldown("swordmaster_gale_reaper");
            cast.clearCooldown("swordmaster_crimson_drive");
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static int reserve(SkillEffects.Cast cast) {
        var value = cast.player().getTag(RIPOSTE);
        var passive = cast.passive(SEIJAKU);
        if (value == null || value.world() != cast.instance() || passive == null) {
            cast.player().removeTag(RIPOSTE);
            return 0;
        }
        var cap = passive.params().get("maxRiposteStacks");
        return Math.min(value.charges(), cap == null ? 5 : cap.getAsInt());
    }

    private static List<LivingEntity> cone(SkillEffects.Cast cast, double range, double angle, int limit) {
        return cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                cast.positive("range", range), cast.positive("angle", angle), cast.positiveInt("maxTargets", limit));
    }

    private static SkillDamage.Hit hit(SkillEffects.Cast cast, LivingEntity target, SkillDamage.Element element,
                                       double ratio, SkillConditions.Type condition, double chance, long duration) {
        var hit = cast.strike(target, MELEE, element, ratio);
        if (hit.damaged()) cast.condition(target, condition, cast.positive("conditionChance", chance),
                cast.positiveInt("conditionTicks", (int) duration), 1d, MELEE);
        return hit;
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius, Particle particle, boolean rising) {
        Vec horizontal = direction.withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i = 0; i <= 24; i++) {
            double step = i / 24d;
            Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(radius);
            double y = (step - 0.5) * (rising ? 0.9 : -0.9);
            SkillVisuals.point(cast.instance(), center.add(arm).add(0, y, 0), particle);
        }
    }
}
