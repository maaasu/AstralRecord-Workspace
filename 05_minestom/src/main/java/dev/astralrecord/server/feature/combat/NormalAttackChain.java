package dev.astralrecord.server.feature.combat;

import java.time.Duration;

/** Paperの全武器共通クールダウンと通常攻撃劣化を接続中のキャラクターごとに持つ。 */
public final class NormalAttackChain {
    private static final long RESET_NANOS = Duration.ofSeconds(10).toNanos();
    private static final int FIRST_DEGRADED_ATTACK = 5;
    private static final int MAX_STAGE = 11;
    private static final double[] DAMAGE = {1d, .9d, .85d, .85d, .7d, .6d, .5d, .4d, .3d, .2d, .1d, 0d};

    private long nextTick;
    private long cooldownDuration;
    private long lastAttackNanos;
    private long count;
    private int stage;

    public Strike begin(long tick, long now, int baseTicks, double attackSpeed, double cooldownReduction,
                        double degradationDelay, boolean degrades) {
        if (tick < nextTick) return null;
        if (!degrades || now - lastAttackNanos >= RESET_NANOS) count = 0;
        long delay = Double.isFinite(degradationDelay) ? (int) Math.max(0d, degradationDelay) : 0;
        if (degrades) count = Math.min(count + 1, delay + FIRST_DEGRADED_ATTACK + MAX_STAGE - 1);
        stage = (int) Math.clamp(count - delay - FIRST_DEGRADED_ATTACK + 1, 0, MAX_STAGE);
        lastAttackNanos = now;

        double cooldown = Double.isFinite(cooldownReduction) ? Math.clamp(cooldownReduction, 0d, 50d) : 0d;
        double speed = Double.isFinite(attackSpeed) && attackSpeed > 0d ? attackSpeed : 100d;
        speed *= 1d - Math.clamp((stage - 3) * .1d, 0d, .5d);
        double shortened = Math.ceil(baseTicks * (1d - cooldown / 100d));
        long duration = Math.max(1L, (long) Math.ceil(shortened * 100d / speed));
        cooldownDuration = Math.min(duration, Long.MAX_VALUE - tick);
        nextTick = tick + cooldownDuration;
        return new Strike(DAMAGE[stage]);
    }

    public Degradation degradation(long now) {
        long elapsed = now - lastAttackNanos;
        if (stage == 0 || elapsed >= RESET_NANOS) return null;
        return new Degradation(stage, (float) (1d - (double) elapsed / RESET_NANOS));
    }

    public long remaining(long tick) { return Math.max(0, nextTick - tick); }

    public long cooldownDuration(long tick) { return remaining(tick) == 0 ? 0 : cooldownDuration; }

    /** スキル発動成功時に通常攻撃劣化のみを解除する。通常攻撃のクールダウンは維持する。 */
    public void clearDegradation() {
        count = 0;
        stage = 0;
    }

    public void clear() {
        nextTick = 0;
        cooldownDuration = 0;
        count = 0;
        stage = 0;
    }

    public record Strike(double damageMultiplier) {}
    public record Degradation(int stage, float progress) {}
}
