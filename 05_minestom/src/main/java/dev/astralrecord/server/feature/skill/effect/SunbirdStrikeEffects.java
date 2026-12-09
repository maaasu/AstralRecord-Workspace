package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdCastQueue;
import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdImpact;
import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;

/** 旧版同様、サンバードの予兆を火属性の魔法スキル攻撃として共通戦闘計算に通す。 */
public final class SunbirdStrikeEffects {
    public static final String MASTER_ID = "midgard_savanna_sunbird";

    private SunbirdStrikeEffects() {}

    /** 呼び出し元が同じ挑戦への参加資格を確認した、現在のインスタンスのプレイヤーだけを対象にする。 */
    public static boolean strike(SunbirdCastQueue.Scope scope, CombatMob boss, Player player,
                                 SunbirdCastQueue.Window window, Map<String, Double> defense, boolean eligible) {
        if (!eligible(scope, boss, player, eligible) || window == null || !window.hits(player.getPosition())) return false;
        return apply(boss, player, window.anchor(), window.meteor() ? SunbirdImpact.METEOR
                : SunbirdImpact.ordinary(window.attack()), SkillDamage.Attack.MAGIC, defense);
    }

    public static boolean arenaBurn(SunbirdCastQueue.Scope scope, CombatMob boss, Player player,
                                    Point center, Map<String, Double> defense, boolean eligible) {
        return eligible(scope, boss, player, eligible) && SunbirdImpact.outsideArena(center, player.getPosition())
                && apply(boss, player, center, SunbirdImpact.ARENA_BURN, SkillDamage.Attack.MAGIC, defense);
    }

    public static boolean returnTackle(SunbirdCastQueue.Scope scope, CombatMob boss, Player player,
             SunbirdCastQueue.Tackle tackle, Map<String, Double> defense, boolean eligible) {
        if (!eligible(scope, boss, player, eligible)) return false;
        var hit = tackle.shape();
        return hit.hits(tackle.origin(), tackle.facing(), player.getPosition())
                && apply(boss, player, tackle.origin(), hit, SkillDamage.Attack.MELEE, defense);
    }

    private static boolean eligible(SunbirdCastQueue.Scope scope, CombatMob boss, Player player, boolean eligible) {
        return eligible && scope != null && boss.inChallenge() && MASTER_ID.equals(boss.mobId())
                && scope.entity() == boss.getEntityId() && !boss.isRemoved() && !boss.isDead()
                && boss.getInstance() != null && scope.instance().equals(boss.getInstance().getUuid())
                && player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                && player.getInstance() == boss.getInstance();
    }

    private static boolean apply(CombatMob boss, Player player, Point anchor, SunbirdImpact.Strike strike,
                                 SkillDamage.Attack kind, Map<String, Double> defense) {
        var calculation = calculate(boss.skillStats(), SkillBuffs.values(player, defense), strike, kind,
                () -> ThreadLocalRandom.current().nextDouble(100));
        boolean resolved = false;
        if (calculation.evaded()) calculation.log().miss(player, false);
        else {
            double amount = calculation.amount() * SkillConditions.damageMultiplier(boss)
                    * DefensiveMigrationEffects.incomingMultiplier(player);
            if (amount > 0 && Double.isFinite(amount)) {
                var damage = Damage.fromEntity(boss, (float) Math.min(amount, Float.MAX_VALUE));
                DefensiveMigrationEffects.markIncomingMultiplierApplied(damage);
                damage.setTag(CombatLog.ATTACK, calculation.log());
                double before = player.getHealth();
                boolean hit = player.damage(damage);
                double applied = Math.max(0, before - player.getHealth());
                double absorbed = damage.getTag(CombatLog.ABSORBED);
                resolved = hit || absorbed > 0;
                if (hit && applied > 0) PlayerActivityEvents.mobHit(player, boss.mobId(), boss.historyName(),
                        applied, player.isDead() || player.getHealth() <= 0);
                if (resolved) calculation.log().hit(player, false, applied, absorbed, calculation.critical(),
                        before, player.getHealth(), CombatLog.maximum(player));
            }
        }
        // Paperの押し出しは命中したかどうかとは独立。移動/死亡した対象は押さない。
        if (strike.knockback() > 0 && player.isOnline() && !player.isDead()
                && player.getInstance() == boss.getInstance() && player.getGameMode() != GameMode.SPECTATOR)
            player.setVelocity(player.getVelocity().add(push(anchor, player.getPosition(), strike.knockback())));
        return resolved;
    }

    public static SkillDamage.Calculation calculate(Map<String, Double> caster, Map<String, Double> defender,
                                              SunbirdImpact.Strike strike, DoubleSupplier roll) {
        return calculate(caster, defender, strike, SkillDamage.Attack.MAGIC, roll);
    }

    public static SkillDamage.Calculation calculate(Map<String, Double> caster, Map<String, Double> defender,
                                      SunbirdImpact.Strike strike, SkillDamage.Attack kind, DoubleSupplier roll) {
        var stats = new HashMap<>(caster);
        stats.put("ACCURACY", Math.max(0, stats.getOrDefault("ACCURACY", 95d)) + strike.accuracyBonus());
        return SkillDamage.calculate(stats, defender, kind, SkillDamage.Element.FIRE,
                strike.multiplier(), 1, roll);
    }

    public static Vec push(Point origin, Point target, double strength) {
        var direction = new Vec(target.x() - origin.x(), 0, target.z() - origin.z());
        if (direction.lengthSquared() <= .001d) direction = new Vec(1, 0, 0);
        var horizontal = direction.normalize().mul(strength);
        // Paperの1tickあたりのベクトルをMinestomの秒速度に換算する。
        return horizontal.withY(Math.min(.55d, .2d + strength * .25d)).mul(20);
    }
}
