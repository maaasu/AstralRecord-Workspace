package dev.astralrecord.server.feature.mob;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;

/** 釣り魚はリリース後の一時登録中だけ、元の参加者かそのペットから攻撃を受ける。 */
final class FishingCombatBinding {
    record Hook(BooleanSupplier hittable, DoubleConsumer health, Runnable defeated) {
        Hook { Objects.requireNonNull(hittable); Objects.requireNonNull(health); Objects.requireNonNull(defeated); }
    }

    private final Player owner;
    private final Function<Entity, Player> petOwner;
    private Hook hook;
    private boolean resolved;

    FishingCombatBinding(Player owner, Function<Entity, Player> petOwner) {
        this.owner = Objects.requireNonNull(owner);
        this.petOwner = Objects.requireNonNull(petOwner);
    }

    synchronized Hook register(Player player, BooleanSupplier hittable, DoubleConsumer health, Runnable defeated) {
        if (owner != player || hook != null || resolved)
            throw new IllegalStateException("魚の戦闘を登録できません");
        return hook = new Hook(hittable, health, defeated);
    }

    synchronized boolean canAttack(Entity attacker, Entity fish) {
        return hook != null && !resolved && attacker != null && fish.getInstance() != null
                && attacker.getInstance() == fish.getInstance() && owner.getInstance() == fish.getInstance()
                && (attacker == owner || !(attacker instanceof Player) && petOwner.apply(attacker) == owner)
                && hook.hittable().getAsBoolean();
    }

    synchronized void close(Hook token) {
        if (hook == token) { hook = null; resolved = true; }
    }

    void hit(double hp, boolean dead) {
        Hook target;
        synchronized (this) {
            target = hook;
            if (target == null || resolved) return;
            if (dead) { resolved = true; hook = null; }
        }
        try {
            target.health().accept(hp);
        } finally {
            if (dead) target.defeated().run();
        }
    }
}
