package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasSlamFight;
import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;

/** An ordinary, neutral skill using AstralRecord's damage, absorption, and knockback rules. */
public final class MorgrasSlamDamage {
    private MorgrasSlamDamage() {}

    public static boolean clearLine(Instance world, Point center, Player target) {
        var from = center.asVec().add(0, .5, 0);
        var to = target.getPosition().asVec().add(0, Math.min(1, target.getBoundingBox().height() * .5), 0);
        var displacement = to.sub(from);
        int steps = Math.max(1, (int) Math.ceil(displacement.length() * 4));
        if (steps > 256) return false;
        for (int i = 0; i <= steps; i++)
            if (!world.isChunkLoaded(from.add(displacement.mul(i / (double) steps)))) return false;
        return SkillTargeting.visible(world, from, to);
    }

    public static double laneClearDistance(Instance world, Point origin, Vec direction, double maximum) {
        var start = origin.asVec().add(0, .5, 0);
        if (!Double.isFinite(maximum) || maximum <= 0 || maximum > 16 || !world.isChunkLoaded(start)) return 0;
        double loaded = maximum;
        int steps = (int)Math.ceil(maximum * 4);
        for (int i = 1; i <= steps; i++) {
            if (world.isChunkLoaded(start.add(direction.mul(maximum * i / steps)))) continue;
            loaded = maximum * (i - 1) / steps;
            break;
        }
        if (loaded <= 0) return 0;
        var collision = SkillTargeting.blockHit(world, start, direction.mul(loaded));
        return collision == null ? loaded : Math.clamp(collision.clearDistance(), 0, loaded);
    }

    public static Vec groundBelow(Instance world, Point target) {
        var origin = target.asVec().add(0, .1, 0);
        if (!world.isChunkLoaded(origin)) return null;
        var hit = SkillTargeting.blockHit(world, origin, new Vec(0, -3.1, 0));
        if (hit == null) return null;
        return new Vec(target.x(), hit.position().y(), target.z());
    }

    public static boolean apply(CombatMob boss, Player target, Instance world, Point center, Vec facing, Map<String, Double> defense,
                                double ratio, double knockback, boolean magic) {
        if (!boss.inChallenge() || !MorgrasSlamFight.BOSS_ID.equals(boss.mobId()) || boss.isDead() || boss.isRemoved()
                || boss.getInstance() != world || !target.isOnline() || target.isDead() || target.getInstance() != world
                || target.getGameMode() == GameMode.SPECTATOR || target.getGameMode() == GameMode.CREATIVE) return false;
        var result = SkillDamage.calculate(boss.skillStats(), SkillBuffs.values(target, defense),
                magic ? SkillDamage.Attack.MAGIC : SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio, 1, () -> ThreadLocalRandom.current().nextDouble(100));
        if (result.evaded()) {
            result.log().miss(target, false);
            return false;
        }
        double incoming = result.amount() * SkillConditions.damageMultiplier(boss)
                * DefensiveMigrationEffects.incomingMultiplier(target);
        if (!(incoming > 0) || !Double.isFinite(incoming)) return false;
        var damage = Damage.fromEntity(boss, (float) Math.min(incoming, Float.MAX_VALUE));
        DefensiveMigrationEffects.markIncomingMultiplierApplied(damage);
        damage.setTag(CombatLog.ATTACK, result.log());
        double before = target.getHealth();
        boolean accepted = target.damage(damage);
        double applied = Math.max(0, before - target.getHealth());
        double absorbed = damage.getTag(CombatLog.ABSORBED);
        boolean resolved = accepted || absorbed > 0;
        if (applied > 0) PlayerActivityEvents.mobHit(target, boss.mobId(), boss.historyName(), applied, target.isDead());
        if (resolved) result.log().hit(target, false, applied, absorbed, result.critical(),
                before, target.getHealth(), CombatLog.maximum(target));
        if (knockback > 0 && (applied > 0 || absorbed > 0) && !target.isDead() && target.isOnline() && target.getInstance() == world) {
            var away = target.getPosition().asVec().sub(center).withY(0);
            if (away.lengthSquared() < .01) away = facing;
            if (away.lengthSquared() > .0001) target.setVelocity(away.normalize().mul(knockback).withY(.25).mul(20));
        }
        return resolved;
    }
}
