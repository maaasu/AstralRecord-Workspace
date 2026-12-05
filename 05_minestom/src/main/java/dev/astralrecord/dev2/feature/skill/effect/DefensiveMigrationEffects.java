package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack;
import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Execution;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** パラディンの攻撃、支援と一時的なダメージ保護。 */
public final class DefensiveMigrationEffects {
    public record DamageShare(Player protector, double targetDamage, double protectorDamage) {}
    public record ShieldRecharge(double bonusShield, long delayTicks, double percentPerSecond) {}

    private static final Set<String> ACTIVE = Set.of(
            "paladin_blessed_lance", "paladin_holy_smash", "paladin_shield_bash", "paladin_fortress",
            "paladin_guardian_chain", "paladin_guardian_bulwark", "paladin_guardian_renewal",
            "paladin_holy_reprieve", "paladin_guardian_protect", "paladin_holy_field", "paladin_holy_smite",
            "paladin_holy_control", "paladin_shield");
    private static final Tag<GuardLink> PROTECTION = Tag.Transient("astralrecord.skill.guardian_protect");
    private static final Tag<Bulwark> BULWARK = Tag.Transient("astralrecord.skill.guardian_bulwark");
    private static final double EPSILON = 1.0e-8;
    private record GuardLink(Cast source, Instance world, long expires, double redirectRatio) {}
    private record Bulwark(Cast source, long expires, double incoming, double outgoing) {}
    private record Aimed(Player player, double distance) {}

    private DefensiveMigrationEffects() {}

    static boolean supports(String id) {
        return id != null && ACTIVE.contains(id);
    }

    static Execution execute(String id, Cast cast) {
        if (!cast.present()) return Execution.FAILED;
        return switch (id) {
            case "paladin_blessed_lance" -> Execution.of(blessedLance(cast));
            case "paladin_holy_smash" -> holySmash(cast);
            case "paladin_shield_bash" -> Execution.of(shieldBash(cast));
            case "paladin_fortress" -> Execution.of(fortress(cast));
            case "paladin_guardian_chain" -> Execution.of(guardianChain(cast));
            case "paladin_guardian_bulwark" -> Execution.of(guardianBulwark(cast));
            case "paladin_guardian_renewal" -> Execution.of(guardianRenewal(cast));
            case "paladin_holy_reprieve" -> Execution.of(holyReprieve(cast));
            case "paladin_guardian_protect" -> Execution.of(guardianProtect(cast));
            case "paladin_holy_field" -> Execution.of(PaladinFields.holyField(cast));
            case "paladin_holy_smite" -> Execution.of(PaladinFields.holySmite(cast));
            case "paladin_holy_control" -> PaladinFields.holyControl(cast);
            case "paladin_shield" -> Execution.of(paladinShield(cast));
            default -> Execution.FAILED;
        };
    }

    /** シールドなどの防御を処理した後のHPダメージを、一度だけ分配する。 */
    public static DamageShare redirect(Player target, double healthDamage) {
        if (!(healthDamage > 0) || !Double.isFinite(healthDamage)) return null;
        var link = target.getTag(PROTECTION);
        if (!validLink(target, link)) return null;
        double redirected = healthDamage * link.redirectRatio();
        return new DamageShare(link.source().player(), healthDamage - redirected, redirected);
    }

    public static double incomingMultiplier(LivingEntity target) {
        var state = target instanceof Player player ? activeBulwark(player) : null;
        return (state == null ? 1 : state.incoming()) * PaladinFields.damageTakenMultiplier(target);
    }

    public static double outgoingMultiplier(Player player) {
        var state = activeBulwark(player);
        return state == null ? 1 : state.outgoing();
    }

    public static void clear(Player player) {
        player.removeTag(BULWARK);
        player.removeTag(PROTECTION);
        PaladinFields.clear(player);
    }

    public static void onHammerAttack(Player player) {
        PaladinFields.onHammerAttack(player);
    }

    public static ShieldRecharge shieldRecharge(Resolved passive) {
        if (passive == null) return null;
        var params = passive.params();
        double shield = number(params, "maxShield", 0);
        double delay = number(params, "rechargeDelaySeconds", 0);
        double recovery = number(params, "rechargePercentPerSecond", 0);
        return shield > 0 && delay > 0 && recovery > 0
                ? new ShieldRecharge(shield, Math.max(1, (long) Math.ceil(delay * 20)), recovery) : null;
    }

    /**
     * シールドを破壊する直接被弾の直前に呼び出す。成功時だけ呼出側で元のダメージを止め、
     * 解決済みのバスティオンストライクへクールダウンを設定する。
     */
    public static boolean tryBastionStrike(Player player, Resolved passive, int learnedLevel, double currentMana,
            Map<String, Double> stats, SkillEffects.Resources resources, Predicate<LivingEntity> hostile) {
        Instance world = player.getInstance();
        double maxMana = SkillDamage.value(stats, "MAX_MANA", 0);
        if (passive == null || world == null || !player.isOnline() || player.isDead() || maxMana <= 0
                || !Double.isFinite(currentMana)) return false;
        var params = passive.params();
        double threshold = learnedLevel < 5 ? 1 : Math.clamp(number(params, "levelFiveRequiredManaRatio", 0.80), 0, 1);
        if (currentMana + 1.0e-6 < maxMana * threshold) return false;
        double range = number(params, "range", 6);
        double ratio = number(params, "damageRatio", 1.875);
        Vec eye = player.getPosition().asVec().add(0, player.getEyeHeight(), 0);
        Vec direction = player.getPosition().direction().normalize();
        var targeting = new SkillTargeting(hostile);
        var victim = targeting.firstHit(world, eye, direction, range, 0, false);
        if (victim == null) return false;
        var target = victim.entity();
        var consume = params.get("consumeAllCurrentMana");
        double spent = currentMana > 0 && consume instanceof com.google.gson.JsonPrimitive flag && flag.isBoolean()
                && flag.getAsBoolean() ? currentMana : 0;
        if (spent > 0 && !resources.consume(player, Map.of(Resource.MANA, spent))) return false;
        var hit = SkillDamage.hit(targeting, player, target, stats, Attack.MELEE,
                Map.of(Element.NONE, ratio), resources.targetStats(target));
        if (!hit.damaged()) {
            if (spent > 0) resources.recover(player, Resource.MANA, spent);
            return false;
        }
        resources.recoverShield(player, Math.max(0, SkillDamage.value(stats, "MAX_SHIELD", 0)
                - resources.currentShield(player)));
        resources.hit(player, target, hit.applied(), hit.finalDamage(), hit.critical(), hit.killed());
        SkillVisuals.line(world, eye, SkillTargeting.center(target), 0.20, Particle.SOUL_FIRE_FLAME);
        SkillVisuals.sound(world, eye, "item.shield.block", 0.9f, 0.85f);
        return true;
    }

    private static boolean blessedLance(Cast cast) {
        double range = cast.positive("range", 7);
        double radius = cast.positive("hitRadius", 0.7);
        int maxTargets = cast.positiveInt("maxTargets", 4);
        double ratio = cast.positive("damageRatio", 1.8)
                * (PaladinFields.withinOwnField(cast.player()) ? cast.positive("fieldMultiplier", 1.35) : 1);
        // 本体分の消費が確定してから、追撃が残りMPを消費できる。
        cast.later(1, () -> {
            var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
            double visible = wall == null ? range : Math.min(range, cast.eye().distance(wall.position()));
            Vec tip = cast.eye().add(cast.forward().mul(visible));
            SkillVisuals.line(cast.instance(), cast.eye(), tip, 0.25, Particle.END_ROD);
            SkillVisuals.ring(cast.instance(), tip, 0.65, 20, Particle.WAX_ON);
            cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), visible, radius, wall != null)
                    .limit(maxTargets).forEach(target -> strike(cast, target.entity(), ratio, "paladin_blessed_lance"));
        });
        return true;
    }

    private static Execution holySmash(Cast cast) {
        double range = cast.positive("range", 6);
        double angle = cast.positive("targetAngle", 60);
        double ratio = cast.positive("damageRatio", 0.025);
        boolean field = PaladinFields.withinOwnField(cast.player());
        boolean rewarded = false;
        SkillVisuals.arc(cast.instance(), cast.eye().add(0, -0.25, 0), cast.forward(), cast.right(),
                range * 0.9, -angle * 0.42, angle * 0.42, 22, Particle.END_ROD);
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range,
                angle, cast.positiveInt("maxTargets", 5))) {
            var hit = strike(cast, target, ratio, "paladin_holy_smash");
            if (!field || hit.evaded()) continue;
            SkillDamage.shieldImpactDefenseDown(target, cast.positive("defenseReductionRatio", 30),
                    cast.positiveInt("defenseDebuffDurationTicks", 20));
            SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 0.7, 16, Particle.SMOKE);
            if (!rewarded) {
                cast.recoverEnergy(cast.player(), cast.positive("energyRecoveryAmount", 35));
                rewarded = true;
            }
        }
        if (!rewarded) return Execution.ACCEPTED;
        long reduced = cast.positiveInt("reducedCooldownTicks", 60);
        double reduction = Math.clamp(SkillDamage.value(cast.stats(), "COOLDOWN_REDUCTION", 0), 0, 50);
        return new Execution(true, (long) Math.ceil(reduced * (1 - reduction / 100)));
    }

    private static boolean shieldBash(Cast cast) {
        double range = cast.positive("range", 5);
        double width = cast.positive("width", 1);
        double height = cast.positive("height", 2);
        int travel = cast.positiveInt("travelTicks", 15);
        int hitCooldown = cast.positiveInt("hitCooldownTicks", 3);
        double ratio = cast.positive("damageRatio", 0.10);
        double slow = Math.min(1, cast.positive("movementSpeedReductionRatio", 0.90));
        int duration = cast.positiveInt("slowDurationTicks", 60);
        double knockback = cast.positive("knockbackStrength", 1);
        Vec start = cast.feet().add(0, height / 2, 0);
        var horizontal = cast.forward().withY(0);
        Vec right = horizontal.lengthSquared() > EPSILON ? horizontal.normalize().cross(new Vec(0, 1, 0)) : new Vec(-1, 0, 0);
        var lastHitFrame = new HashMap<UUID, Integer>();
        cast.sound(start, "item.shield.block", 0.95f, 1.35f);
        cast.repeat(travel, frame -> {
            Vec center = start.add(cast.forward().mul(range * (frame + 1d) / travel));
            drawShield(cast.instance(), center, right, width, height);
            for (var target : cast.targeting().radius(cast.instance(), center, Math.max(0.5, width * 0.60),
                    height * 0.55, Integer.MAX_VALUE, false)) {
                int previous = lastHitFrame.getOrDefault(target.getUuid(), -hitCooldown);
                if (frame - previous < hitCooldown) continue;
                lastHitFrame.put(target.getUuid(), frame);
                cast.hit(target, Attack.MELEE, Element.NONE, ratio);
                var stats = target.getTag(SkillEffects.TARGET_STATS);
                double speed = stats == null ? 100 : SkillDamage.value(stats, "MOVEMENT_SPEED", 100);
                cast.slow(target, (speed > 0 ? speed : 100) * slow, duration);
                Vec away = target.getPosition().asVec().sub(center.sub(cast.forward())).withY(0);
                if (away.lengthSquared() > EPSILON) away = away.normalize().mul(knockback);
                SkillMovement.applyMobVelocity(cast, target, away.withY(0.12));
            }
        });
        return true;
    }

    private static void drawShield(Instance world, Vec center, Vec right, double width, double height) {
        for (int column = -2; column <= 2; column++) {
            for (int row = -4; row <= 4; row++) {
                if (Math.abs(column) == 2 || Math.abs(row) == 4 || column == 0 && row % 2 == 0) {
                    Vec point = center.add(right.mul(column * width / 4)).add(0, row * height / 8, 0);
                    SkillVisuals.point(world, point, Particle.WAX_ON);
                }
            }
        }
    }

    private static boolean guardianChain(Cast cast) {
        double radius = cast.positive("radius", 15);
        int pulseCount = cast.positiveInt("pullCount", 3);
        int interval = cast.positiveInt("pullIntervalTicks", 20);
        double minimum = cast.positive("minimumPullStrength", 0.35);
        double maximum = cast.positive("maximumPullStrength", 1.35);
        double vertical = cast.nonnegative("verticalStrength", 0.35);
        double curveHeight = cast.positive("curveHeight", 2.5);
        int points = Math.min(256, cast.positiveInt("curvePoints", 20));
        // 最初の引き寄せも詠唱完了から指定間隔だけ待つ。
        cast.instance().scheduler().scheduleTask(new java.util.function.Supplier<>() {
            int pulses;

            @Override public TaskSchedule get() {
                if (!cast.present()) return TaskSchedule.stop();
                Vec feet = cast.player().getPosition().asVec();
                Vec center = feet.add(0, 1, 0);
                Vec end = feet.add(0, 0.25, 0);
                for (var target : cast.targeting().radius(cast.instance(), center, radius, radius, Integer.MAX_VALUE, false)) {
                    Vec body = target.getPosition().asVec().add(0, 1, 0);
                    drawChain(cast.instance(), body, end, curveHeight, points);
                    Vec pull = center.sub(body).withY(0);
                    double distance = pull.length();
                    if (distance <= EPSILON) continue;
                    double strength = minimum + (maximum - minimum) * Math.min(1, distance / radius);
                    SkillMovement.applyMobVelocity(cast, target, pull.normalize().mul(strength).withY(vertical));
                }
                return ++pulses < pulseCount ? TaskSchedule.tick(interval) : TaskSchedule.stop();
            }
        }, TaskSchedule.tick(interval));
        return true;
    }

    private static void drawChain(Instance instance, Vec from, Vec to, double curveHeight, int points) {
        var delta = to.sub(from);
        for (int point = 0; point <= points * 2; point++) {
            double t = point / (points * 2d);
            Vec position = from.add(delta.mul(t)).add(0, 4 * curveHeight * t * (1 - t), 0);
            SkillVisuals.point(instance, position, Particle.END_ROD);
        }
    }

    private static boolean guardianRenewal(Cast cast) {
        double amount = cast.player().getAttributeValue(Attribute.MAX_HEALTH) * cast.positive("healHpRatio", 0.08);
        MagicSkillEffects.heal(cast, cast.player(), amount, cast.stats());
        SkillVisuals.ring(cast.instance(), cast.feet().add(0, 0.25, 0), 1.2, 28, Particle.WAX_ON);
        SkillVisuals.ring(cast.instance(), cast.feet().add(0, 1, 0), 0.7, 20, Particle.END_ROD);
        return true;
    }

    private static boolean holyReprieve(Cast cast) {
        double radius = cast.positive("radius", 8);
        double height = cast.positive("height", 4);
        double amount = cast.positive("healAmount", 32)
                + Math.max(0, SkillDamage.value(cast.stats(), "MAX_SHIELD", 0)) * cast.nonnegative("shieldHealRatio", 0.15);
        if (PaladinFields.withinOwnField(cast.player())) amount *= cast.positive("fieldMultiplier", 1.5);
        for (var ally : partyInRange(cast, cast.feet(), radius, height)) {
            Vec eye = ally.getPosition().asVec().add(0, ally.getEyeHeight(), 0);
            if (ally != cast.player() && !SkillTargeting.visible(cast.instance(), cast.eye(), eye)) continue;
            var stats = ally == cast.player() ? cast.stats() : cast.supportTargetStats().apply(ally);
            if (stats == null) continue;
            MagicSkillEffects.heal(cast, ally, amount, stats);
            SkillVisuals.ring(cast.instance(), ally.getPosition().asVec().add(0, 0.4, 0), 0.7, 20, Particle.WAX_ON);
        }
        SkillVisuals.ring(cast.instance(), cast.feet(), radius, 40, Particle.END_ROD);
        return true;
    }

    private static boolean guardianBulwark(Cast cast) {
        Player player = cast.player();
        int duration = cast.positiveInt("durationTicks", 60);
        var state = new Bulwark(cast, player.getAliveTicks() + duration,
                cast.nonnegative("incomingMultiplier", 0.75), cast.nonnegative("outgoingMultiplier", 0.8));
        player.setTag(BULWARK, state);
        player.scheduler().scheduleTask(() -> {
            if (player.getTag(BULWARK) == state) player.removeTag(BULWARK);
        }, TaskSchedule.tick(duration), TaskSchedule.stop());
        for (int height = 0; height < 3; height++) {
            SkillVisuals.ring(cast.instance(), cast.feet().add(0, 0.3 + height * 0.5, 0), 1.1, 24, Particle.WAX_ON);
        }
        return true;
    }

    private static Bulwark activeBulwark(Player player) {
        var status = player.getTag(BULWARK);
        return status != null && status.source().present() && player.getAliveTicks() < status.expires() ? status : null;
    }

    private static boolean guardianProtect(Cast cast) {
        double maxRange = cast.positive("targetRange", 30);
        double aimRadius = cast.positive("aimRadius", 2);
        var selected = cast.instance().getPlayers().stream()
                .filter(target -> target != cast.player() && target.isOnline() && !target.isDead()
                        && target.getInstance() == cast.instance() && cast.resources().sameParty(cast.player(), target))
                .map(target -> aimed(cast, target, maxRange, aimRadius))
                .filter(target -> target != null)
                .min(Comparator.comparingDouble(Aimed::distance)
                        .thenComparing(target -> target.player().getUuid())).orElse(null);
        if (selected == null) return false;
        var target = selected.player();
        int duration = cast.positiveInt("durationTicks", 200);
        var link = new GuardLink(cast, cast.instance(), target.getAliveTicks() + duration,
                Math.clamp(cast.nonnegative("damageRedirectRatio", 0.90), 0, 1));
        target.setTag(PROTECTION, link);
        int interval = cast.positiveInt("visualIntervalTicks", 10);
        cast.instance().scheduler().scheduleTask(() -> {
            if (target.getTag(PROTECTION) != link) return TaskSchedule.stop();
            if (!validLink(target, link)) {
                target.removeTag(PROTECTION);
                return TaskSchedule.stop();
            }
            SkillVisuals.line(cast.instance(), cast.player().getPosition().asVec().add(0, 0.25, 0),
                    target.getPosition().asVec().add(0, 0.25, 0), 0.35, Particle.END_ROD);
            return TaskSchedule.tick(interval);
        }, TaskSchedule.nextTick());
        return true;
    }

    private static boolean validLink(Player target, GuardLink link) {
        return link != null && target.isOnline() && !target.isDead() && target.getInstance() == link.world()
                && link.source().present() && target.getAliveTicks() < link.expires();
    }

    private static Aimed aimed(Cast cast, Player target, double maxRange, double aimRadius) {
        Vec eye = target.getPosition().asVec().add(0, target.getEyeHeight(), 0);
        Vec offset = eye.sub(cast.eye());
        double projection = offset.dot(cast.forward());
        if (projection < 0 || projection > maxRange) return null;
        double miss = offset.sub(cast.forward().mul(projection)).lengthSquared();
        return miss <= aimRadius * aimRadius ? new Aimed(target, projection) : null;
    }

    private static boolean fortress(Cast cast) {
        var defense = cast.resources();
        int duration = cast.positiveInt("durationTicks", 220);
        int interval = cast.positiveInt("pulseIntervalTicks", 20);
        int visual = cast.positiveInt("visualIntervalTicks", 5);
        double radius = cast.positive("radius", 12);
        double height = cast.positive("height", 8);
        int maximum = cast.positiveInt("maxTargets", 24);
        int hold = cast.positiveInt("tauntHoldTicks", 21);
        cast.repeat((duration - 1) / visual + 1, visual, frame -> {
            int elapsed = frame * visual;
            Vec feet = cast.player().getPosition().asVec();
            if (elapsed % interval != 0) return;
            SkillVisuals.ring(cast.instance(), feet.add(0, 0.10, 0), radius, 48, Particle.WAX_ON);
            for (var target : cast.targeting().radius(cast.instance(), feet.add(0, 1, 0), radius, height, maximum, false))
                defense.taunt(cast.player(), target, Math.min(hold, duration - elapsed));
        });
        return true;
    }

    private static boolean paladinShield(Cast cast) {
        var defense = cast.resources();
        double shield = defense.currentShield(cast.player());
        if (shield < cast.positive("minimumCurrentShield", 2)) return false;
        double taken = shield * Math.clamp(cast.positive("transferRatio", 0.5), 0, 1);
        if (!defense.consumeShield(cast.player(), taken)) return false;
        int duration = cast.positiveInt("temporaryShieldDurationTicks", 400);
        double range = cast.positive("targetRange", 30);
        var allies = partyInRange(cast, cast.feet(), range, range).stream()
                .filter(player -> player != cast.player() && player.getPosition().distanceSquared(cast.feet()) <= range * range)
                .toList();
        if (allies.isEmpty()) PaladinFields.shieldPillar(cast, duration);
        else for (var ally : allies) {
            defense.grantTemporaryShield(ally, taken, duration);
            Vec eye = ally.getPosition().asVec().add(0, ally.getEyeHeight(), 0);
            SkillVisuals.line(cast.instance(), cast.eye(), eye, 0.35, Particle.END_ROD);
        }
        return true;
    }

    static List<Player> partyInRange(Cast cast, Vec center, double radius, double height) {
        var defense = cast.resources();
        return cast.instance().getPlayers().stream()
                .filter(target -> target.isOnline() && !target.isDead() && target.getInstance() == cast.instance())
                .filter(target -> target == cast.player() || defense.sameParty(cast.player(), target))
                .filter(target -> {
                    Vec delta = target.getPosition().asVec().sub(center);
                    return delta.withY(0).lengthSquared() <= radius * radius && Math.abs(delta.y()) <= height;
                })
                .sorted(Comparator.comparing(Player::getUuid)).toList();
    }

    private static SkillDamage.Hit strike(Cast cast, LivingEntity target, double ratio, String source) {
        var hit = cast.strike(target, Attack.MELEE, Element.NONE, ratio);
        if (hit.damaged() && ("paladin_blessed_lance".equals(source) || "paladin_holy_smash".equals(source)))
            chaseHolyHit(cast, target);
        return hit;
    }

    static void chaseHolyHit(Cast cast, LivingEntity target) {
        var skill = cast.passive("paladin_divine_chaser");
        if (skill != null) cast.later(1, () -> PaladinFields.divineChaser(cast, target, skill));
    }

    private static double number(com.google.gson.JsonObject source, String key, double fallback) {
        var value = source.get(key);
        if (!(value instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return fallback;
        double result = number.getAsDouble();
        return Double.isFinite(result) ? result : fallback;
    }
}
