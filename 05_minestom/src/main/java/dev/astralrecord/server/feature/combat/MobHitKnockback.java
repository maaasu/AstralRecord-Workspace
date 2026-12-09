package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.feature.mob.CombatMob;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;

/** 共通の被弾・指定スキルの押し出し。速度はブロック/tickからMinestomの単位へ変換する。 */
public final class MobHitKnockback {
    private static final long COOLDOWN_TICKS = 4;
    private static final double BASE_STRENGTH = .4;
    private static final Tag<Window> RECENT = Tag.Transient("astralrecord.combat.knockback_window");

    private MobHitKnockback() {}

    private record Window(Instance instance, long nextTick) {}

    /** 通常のフィールドMobへの命中のみ。挑戦・防衛の演出は変更しない。 */
    public static boolean normal(Player attacker, CombatMob target, NormalAttack.Kind kind) {
        if (target.inChallenge() || !attacker.isOnline() || attacker.isDead()) return false;
        Instance instance = attacker.getInstance();
        var direction = target.getPosition().sub(attacker.getPosition()).withY(0).asVec();
        double strength = BASE_STRENGTH * (kind == NormalAttack.Kind.MAGIC ? .4 : .55);
        var velocity = direction.lengthSquared() < 1e-12 ? new Vec(0, strength, 0)
                : direction.normalize().mul(strength).withY(strength);
        return apply(instance, target, velocity, target.skillStats().getOrDefault("KNOCKBACK_RESISTANCE", 0d));
    }

    /** 対象のtickで呼ぶ。別ワールド・死亡済みの実体には速度を加えない。 */
    public static boolean apply(Instance instance, LivingEntity target, Vec velocity, double resistance) {
        if (instance == null || target.getInstance() != instance || !target.isActive() || target.isDead()
                || target.isRemoved() || !Double.isFinite(velocity.lengthSquared())
                || velocity.lengthSquared() <= 1e-12 || !Double.isFinite(resistance)) return false;
        double multiplier = 1 - Math.clamp(resistance, 0, 100) / 100;
        if (multiplier <= 0) return false;
        long tick = target.getAliveTicks();
        var recent = target.getTag(RECENT);
        if (recent != null && recent.instance() == instance && tick < recent.nextTick()) return false;

        target.setTag(RECENT, new Window(instance, tick + COOLDOWN_TICKS));
        target.setVelocity(target.getVelocity().add(velocity.mul(20 * multiplier)));
        return true;
    }
}
