package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Objects;
import java.util.function.Predicate;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;

/** Paper と同様に、主人が攻撃した相手を優先し、自律索敵では視界内の近い管理Mobに限る。 */
final class PetCombatTargeting {
    private static final int OWNER_RANGE = 24;

    private PetCombatTargeting() {}

    static CombatMob choose(Player owner, LivingEntity follower, CombatMob preferred, double configuredRange,
                            Predicate<CombatMob> permitted, Predicate<CombatMob> visible) {
        Objects.requireNonNull(permitted);
        Objects.requireNonNull(visible);
        var world = follower.getInstance();
        if (!available(owner, follower)) return null;
        if (valid(owner, follower, preferred, permitted)) return preferred;

        double range = Double.isFinite(configuredRange) ? Math.clamp(configuredRange, 1d, 32d) : 8d;
        var search = new Nearest(range * range);
        world.getEntityTracker().nearbyEntities(follower.getPosition(), range + 1d, EntityTracker.Target.ENTITIES, entity -> {
            if (!(entity instanceof CombatMob mob) || !valid(owner, follower, mob, permitted)) return;
            double distance = follower.getDistanceSquared(mob);
            if (distance <= search.distance && visible.test(mob)) {
                search.distance = distance;
                search.mob = mob;
            }
        });
        return search.mob;
    }

    static boolean available(Player owner, LivingEntity follower) {
        var world = follower.getInstance();
        return world != null && world == owner.getInstance() && owner.isOnline() && owner.isActive()
                && !owner.isDead() && follower.isActive() && !follower.isDead() && !follower.isRemoved()
                && follower.getDistanceSquared(owner) <= OWNER_RANGE * OWNER_RANGE;
    }

    static boolean valid(Player owner, LivingEntity follower, CombatMob target,
                                 Predicate<CombatMob> permitted) {
        return target != null && target != follower && target.isActive() && !target.isDead() && !target.isRemoved()
                && !target.isInvulnerable() && target.getInstance() == follower.getInstance()
                && owner.getDistanceSquared(target) <= OWNER_RANGE * OWNER_RANGE
                && target.canBeAttackedBy(owner) && permitted.test(target);
    }

    private static final class Nearest {
        double distance;
        CombatMob mob;
        Nearest(double distance) { this.distance = distance; }
    }
}
