package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;

/** 明示された隔離環境だけで有効にする、ペットの基本攻撃。 */
final class PetBasicCombatPreview {
    private final Function<Player, ToDoubleFunction<String>> stats;
    private final Predicate<CombatMob> permitted;
    private final PetFeature.BasicCombatHit report;
    private final Function<LivingEntity, Player> ownerOf;
    private final PetFeature.PreviewRecovery healing;
    private final long startedAt = System.nanoTime();

    PetBasicCombatPreview(Function<Player, ToDoubleFunction<String>> stats, Predicate<CombatMob> permitted,
                          PetFeature.BasicCombatHit report, Function<LivingEntity, Player> ownerOf) {
        this(stats, permitted, report, ownerOf, (player, hp, mp, energy, name) -> {});
    }

    PetBasicCombatPreview(Function<Player, ToDoubleFunction<String>> stats, Predicate<CombatMob> permitted,
                          PetFeature.BasicCombatHit report, Function<LivingEntity, Player> ownerOf,
                          PetFeature.PreviewRecovery healing) {
        this.stats = Objects.requireNonNull(stats);
        this.permitted = Objects.requireNonNull(permitted);
        this.report = Objects.requireNonNull(report);
        this.ownerOf = Objects.requireNonNull(ownerOf);
        this.healing = Objects.requireNonNull(healing);
    }

    boolean run(Player owner, LivingEntity companion, PetData.Master master, PetData.Species species,
                PetData.Pet pet, PetBasicAttackState state, boolean mayRepath) {
        var ownerStats = stats.apply(owner);
        if (!(companion instanceof EntityCreature active)) return false;
        if (ownerStats == null || species.basicAttack() == null
                || !PetCombatTargeting.available(owner, companion) || ownerOf.apply(companion) != owner) {
            stopPursuit(active);
            return false;
        }
        long now = nowMillis();
        var basic = species.basicAttack();
        var decision = state.decide(owner, companion, basic, master.autonomousAttackRange(), owner.getAliveTicks(), now,
                permitted, active::hasLineOfSight);
        switch (decision.action()) {
            case FOLLOW -> {
                stopPursuit(active);
                return false;
            }
            case PURSUE -> {
                var position = decision.target().getPosition();
                if (mayRepath && active.getInstance().isChunkLoaded(position)) {
                    active.setHasPhysics(true);
                    active.setNoGravity(false);
                    active.getNavigator().setPathTo(position, Math.max(.5, basic.range() * .75), 26, 4, null);
                }
            }
            case WAIT, STRIKE -> {
                active.getNavigator().reset();
                active.lookAt(decision.target());
                if (decision.action() == PetBasicAttackState.Action.STRIKE) {
                    state.emitted(basic, now);
                    var hit = PetBasicAttackHit.strike(owner, active, decision.target(), basic, species.power(),
                            pet.currentPower(), ownerStats, ownerOf, permitted, active::hasLineOfSight,
                            ThreadLocalRandom.current()::nextDouble);
                    if (hit.applied() > 0d)
                        report.accept(owner, decision.target(), hit.applied(), hit.healthDamage(), hit.critical(), hit.defeated());
                }
            }
        }
        return true;
    }

    void strikes(Player owner, LivingEntity companion, PetData.Species species, PetData.Pet pet,
                 CombatMob target, PetStrikeTriggers.State state, PetStrikeTriggers.Trigger trigger) {
        if (pet.egg() || pet.dead() || ownerOf.apply(companion) != owner
                || !PetCombatTargeting.available(owner, companion)
                || !PetCombatTargeting.valid(owner, companion, target, permitted)
                || companion.getDistanceSquared(target) > 24d * 24d) return;
        var ownerStats = stats.apply(owner);
        if (ownerStats == null) return;
        var random = ThreadLocalRandom.current();
        state.attack(trigger, species.strikes(), pet.learnedSkills(), nowMillis(), random::nextDouble, skill -> {
            var attack = new PetData.BasicAttack(skill.ratio(), skill.cooldownMillis(), 24d);
            boolean attempted = false;
            for (int i = 0; i < skill.hitCount() && !target.isDead(); i++) {
                attempted = true;
                var hit = PetBasicAttackHit.strike(owner, companion, target, attack, species.power(),
                        pet.currentPower(), ownerStats, ownerOf, permitted, mob -> true, random::nextDouble);
                if (hit.applied() > 0d) {
                    report.accept(owner, target, hit.applied(), hit.healthDamage(), hit.critical(), hit.defeated());
                }
            }
            // Paper starts cooldown once a valid strike is attempted, even if the enemy evades it.
            return attempted;
        });
    }

    void heal(Player owner, LivingEntity companion, PetData.Species species, PetData.Pet pet,
              PetPeriodicHealing.State state, long tick) {
        if (species.healing().isEmpty() || pet.learnedSkills().isEmpty()) return;
        state.tick(tick, nowMillis(), species.healing(), pet.learnedSkills(),
                species.support().coefficient(pet.currentSupport()),
                () -> ownerOf.apply(companion) == owner && !pet.egg() && !pet.dead() && stats.apply(owner) != null,
                ThreadLocalRandom.current()::nextDouble,
                recovery -> {
                    double ratio = recovery.ratio();
                    switch (recovery.pool()) {
                        case HP -> healing.accept(owner, ratio, 0, 0, recovery.name());
                        case MP -> healing.accept(owner, 0, ratio, 0, recovery.name());
                        case ENERGY -> healing.accept(owner, 0, 0, ratio, recovery.name());
                        case ALL -> healing.accept(owner, ratio, ratio, ratio, recovery.name());
                    }
                });
    }

    void restore(PetData.Pet pet, PetData.Species species, PetBasicAttackState basic,
                 PetStrikeTriggers.State strikes, PetPeriodicHealing.State healing) {
        long monotonic = nowMillis();
        long wall = System.currentTimeMillis();
        for (var row : pet.savedCooldowns().entrySet()) {
            String id = row.getKey();
            long due = PetCooldownClock.due(row.getValue(), wall, monotonic);
            if (due <= monotonic) continue;
            if (PetCooldownClock.BASIC_ATTACK.equals(id) && species.basicAttack() != null) {
                basic.restore(due);
            } else if (pet.learnedSkills().contains(id)) {
                if (species.strikes().containsKey(id)) strikes.restore(id, due);
                if (species.healing().containsKey(id)) healing.restore(id, due);
            }
        }
    }

    ToDoubleFunction<String> ownerCombatStats(Player owner) { return stats.apply(owner); }

    private long nowMillis() {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private static void stopPursuit(EntityCreature companion) {
        if (!companion.getNavigator().isComplete()) companion.getNavigator().reset();
        companion.setHasPhysics(false);
        companion.setNoGravity(true);
    }

}
