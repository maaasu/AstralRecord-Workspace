package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/** Timers and committed positions, owned by one boss in a single challenge. */
public final class MorgrasSlamTrack {
    public static final int WARNING_INTERVAL = 5;
    public static final int COOLDOWN = 140;
    public static final int RETRY = 10;
    public static final int STRIKE_POSE = 10;

    public record Scope(UUID run, UUID instance, int bossId) {}
    public enum Move { SLAM, ROOT_LANE, SPORE_POOL, BRIAR_RING, MOSS_QUAKE }
    public enum Event { NONE, DRAW, STRIKE, CANCELLED }
    public record Step(Event kind, MorgrasAttackArea geometry) {}
    private record Cast(MorgrasAttackArea geometry, long impactAt, long drawAt) {}

    private static final Step NONE = new Step(Event.NONE, null);
    private final Scope scope;
    private final long cooldown;
    private final long[] nextTry = new long[Move.values().length];
    private Cast active;
    private long observed = -1, strikeUntil;
    private boolean closed;

    public MorgrasSlamTrack(Scope scope, long cooldown) {
        this.scope = Objects.requireNonNull(scope);
        if (cooldown < 0 || cooldown > Integer.MAX_VALUE) throw new IllegalArgumentException("cooldown");
        this.cooldown = cooldown;
    }

    public boolean begin(Scope owner, long tick, MorgrasAttackArea geometry, Predicate<MorgrasAttackArea> retreat) {
        return begin(owner, tick, Move.SLAM, cooldown, geometry, retreat);
    }

    public boolean begin(Scope owner, long tick, Move move, long delay, MorgrasAttackArea geometry,
                  Predicate<MorgrasAttackArea> retreat) {
        if (geometry == null || !wantsCandidate(owner, tick, move) || tick < 0
                || delay < 0 || delay > Integer.MAX_VALUE || tick > Long.MAX_VALUE - Integer.MAX_VALUE) return false;
        if (!switch (move) {
            case SLAM -> geometry instanceof MorgrasSlamGeometry;
            case ROOT_LANE -> geometry instanceof MorgrasRootLaneGeometry;
            case SPORE_POOL -> geometry instanceof MorgrasSporeGeometry;
            case BRIAR_RING -> briar(geometry);
            case MOSS_QUAKE -> geometry instanceof MorgrasRingGeometry ring && ring.kind() == MorgrasRingGeometry.Kind.QUAKE;
        }) return false;
        observed = tick;
        if (!retreat.test(geometry)) {
            nextTry[move.ordinal()] = tick + RETRY;
            return false;
        }
        nextTry[move.ordinal()] = tick + delay;
        active = new Cast(geometry, tick + geometry.warningTicks(), tick + WARNING_INTERVAL);
        return true;
    }

    public Step advance(Scope owner, long tick, boolean canContinue) {
        if (closed || !scope.equals(owner) || tick < observed || tick < 0
                || tick > Long.MAX_VALUE - STRIKE_POSE) return NONE;
        observed = tick;
        if (active == null) return NONE;
        var cast = active;
        if (!canContinue) {
            active = null;
            return new Step(Event.CANCELLED, cast.geometry());
        }
        if (tick >= cast.impactAt()) {
            active = null;
            strikeUntil = roarMove(cast.geometry()) ? tick : tick + STRIKE_POSE;
            return new Step(Event.STRIKE, cast.geometry());
        }
        if (tick >= cast.drawAt()) {
            active = new Cast(cast.geometry(), cast.impactAt(), tick + WARNING_INTERVAL);
            return new Step(Event.DRAW, cast.geometry());
        }
        return NONE;
    }

    public boolean wantsCandidate(Scope owner, long tick) {
        return wantsCandidate(owner, tick, Move.SLAM);
    }

    public boolean wantsCandidate(Scope owner, long tick, Move move) {
        return !closed && scope.equals(owner) && active == null && tick >= observed && tick >= nextTry[move.ordinal()];
    }

    public void deferUnsafe(Scope owner, long tick, Move move) {
        if (wantsCandidate(owner, tick, move) && tick >= 0 && tick <= Long.MAX_VALUE - RETRY) {
            observed = tick;
            nextTry[move.ordinal()] = tick + RETRY;
        }
    }

    private static boolean briar(MorgrasAttackArea area) {
        return area instanceof MorgrasRingGeometry ring && ring.kind() == MorgrasRingGeometry.Kind.BRIAR;
    }

    private static boolean roarMove(MorgrasAttackArea area) { return area instanceof MorgrasSporeGeometry || briar(area); }

    public boolean warning() { return active != null; }
    public MorgrasAttackPose.Frame pose(long tick) {
        if (closed) return MorgrasAttackPose.IDLE;
        var cast = active;
        if (cast == null) return MorgrasAttackPose.impact(strikeUntil - tick);
        long remaining = cast.impactAt() - tick, age = cast.geometry().warningTicks() - remaining;
        return roarMove(cast.geometry()) ? MorgrasAttackPose.roar(age, remaining) : MorgrasAttackPose.warning(age, remaining);
    }

    public int motion(long tick) { return pose(tick).bedrockMotion(); }
    public void interrupt() { active = null; strikeUntil = 0; }
    public void close() { closed = true; interrupt(); }
}
