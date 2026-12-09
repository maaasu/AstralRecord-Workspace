package dev.astralrecord.server.feature.challenge.boss.sunbird;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** 陽冠のサンバードの旧版の発動順だけを判定する。表示・当たり判定・保存には触れない。 */
public final class SunbirdCadence {
    public static final long PULSE_TICKS = 5;
    public static final long METEOR_CHARGE_TICKS = 100;
    public static final long METEOR_WARNING_TICKS = 80;
    private static final long FIRST_DELAY = 40, NO_TARGET_RETRY = 20;
    private static final long POST_METEOR_RECOVERY = 20;
    private static final double METEOR_HP = .30d;

    public enum Attack {
        SOLAR_NOVA(60, false),
        SOLAR_FLARE(20, false),
        SUNSTRIKE(25, true),
        SOLAR_BEAM(30, false);

        private final long warningTicks;
        private final boolean anchorToTarget;

        Attack(long warningTicks, boolean anchorToTarget) {
            this.warningTicks = warningTicks;
            this.anchorToTarget = anchorToTarget;
        }

        public long warningTicks() { return warningTicks; }
        public boolean anchorToTarget() { return anchorToTarget; }
    }

    public sealed interface Intent {
        record Ordinary(Attack attack) implements Intent {}
        record MeteorCharge() implements Intent {}
    }

    private static final List<Attack> PHASE_ONE = List.of(Attack.SOLAR_NOVA, Attack.SOLAR_FLARE, Attack.SUNSTRIKE,
            Attack.SOLAR_BEAM, Attack.SOLAR_FLARE, Attack.SUNSTRIKE);
    private static final List<Attack> PHASE_TWO = List.of(Attack.SOLAR_NOVA, Attack.SOLAR_BEAM, Attack.SUNSTRIKE,
            Attack.SOLAR_FLARE, Attack.SOLAR_BEAM, Attack.SUNSTRIKE);

    private final long firstPulse, phaseClock;
    private long nextAction;
    private long lastPulse = Long.MIN_VALUE;
    private int actionIndex;
    private boolean meteorTriggered;

    /** 旧版と同じく、このボスを最初に処理した5tick刻みの時点から数える。 */
    public SunbirdCadence(long firstPulse) {
        if (firstPulse < 0) throw new IllegalArgumentException("負のtick");
        this.firstPulse = firstPulse;
        phaseClock = firstPulse % PULSE_TICKS;
        nextAction = firstPulse + FIRST_DELAY;
    }

    public boolean meteorDue(double hp, double maximum) {
        return !meteorTriggered && hp > 0 && maximum > 0 && hp / maximum <= METEOR_HP;
    }

    public void deferOrdinary(long notBefore) { nextAction = Math.max(nextAction, notBefore); }

    /**
     * 通常技の対象と会場を確認でき、実際に予兆を予約できたときだけ true を返す。
     * 対象なしは同じ技を20tick後に再試行。30%のメテオは通常AIの停止中も一度だけ開始する。
     * 戻り値は今回の指示だけ。呼び出し元が退場・死亡・会場終了時に予約と演出を回収する。
     */
    public Intent pulse(long now, double hp, double maxHp, boolean canRunAi, boolean scripted,
                        Predicate<Attack> reserve) {
        Objects.requireNonNull(reserve);
        if (now <= lastPulse || now < firstPulse || now % PULSE_TICKS != phaseClock
                || !Double.isFinite(hp) || !Double.isFinite(maxHp) || hp <= 0 || maxHp <= 0) return null;
        lastPulse = now;
        if (meteorDue(hp, maxHp)) {
            meteorTriggered = true;
            nextAction = now + METEOR_CHARGE_TICKS + METEOR_WARNING_TICKS + POST_METEOR_RECOVERY;
            return new Intent.MeteorCharge();
        }
        if (!canRunAi || scripted || now < nextAction) return null;
        var attacks = meteorTriggered ? PHASE_TWO : PHASE_ONE;
        var next = attacks.get(actionIndex);
        if (!reserve.test(next)) {
            nextAction = now + NO_TARGET_RETRY;
            return null;
        }
        actionIndex = (actionIndex + 1) % attacks.size();
        nextAction = now + (meteorTriggered ? 46 : 60);
        return new Intent.Ordinary(next);
    }
}
