package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import java.util.Objects;

/** Tick-confined phase and rotation state. The controller owns terrain, cast lifetimes and hit delivery. */
public final class SeleneaCadence {
    public enum Move {
        INTRO(60), FORK(50), ECHO(40), MARKS(50), BLINK(40), INNER(100), OUTER(75),
        PASSAGE(100), TURN_PAGE(100), SEALS(220), EXPOSURE(100), ECLIPSE(120),
        ULTIMATE(160), RECOVERY(15), RETURN(120), REPRINT(50), INTERLUDE(60);

        private final int warning;
        Move(int warning) { this.warning = warning; }

        public int warningTicks(boolean field) {
            if (!field) return warning;
            return switch (this) {
                case OUTER -> 180;
                case PASSAGE, TURN_PAGE, ECLIPSE, ULTIMATE -> 220;
                case SEALS -> 280;
                default -> warning;
            };
        }
    }

    private static final List<List<Move>> ROTATIONS = List.of(
            List.of(Move.FORK, Move.MARKS, Move.BLINK, Move.INNER, Move.SEALS),
            List.of(Move.FORK, Move.PASSAGE, Move.MARKS, Move.BLINK, Move.INNER, Move.SEALS),
            List.of(Move.FORK, Move.MARKS, Move.BLINK, Move.PASSAGE, Move.INNER, Move.SEALS));

    private int requested = 1;
    private int phase = 1;
    private int slot;
    private boolean nextMoonReversed;
    private boolean currentMoonReversed;
    private boolean introduced;
    private Wave wave;

    public void observeHealth(double current, double maximum) {
        if (current > 0 && maximum > 0) {
            requested = Math.max(requested, current < maximum * .20 ? 3 : current < maximum * .60 ? 2 : 1);
        }
    }

    public int phase() { return phase; }
    public boolean hasUnfinishedThreshold() { return requested > phase; }
    public boolean ultimatePending() { return introduced && hasUnfinishedThreshold(); }

    public Move next() {
        if (!introduced) return Move.INTRO;
        if (ultimatePending()) return Move.ULTIMATE;
        Move planned = ROTATIONS.get(phase - 1).get(slot);
        return planned == Move.INNER && phase > 1 && nextMoonReversed ? Move.OUTER : planned;
    }

    /** Commit a rotation entry only after a successful start (or an unavailable blink destination). */
    public void rotationResult(Move move, boolean began) {
        if (!introduced || ultimatePending() || move != next()) throw new IllegalStateException("Unexpected rotation move");
        if (!began && move != Move.BLINK) return;
        if (move == Move.INNER || move == Move.OUTER) {
            currentMoonReversed = move == Move.OUTER;
            if (phase > 1) nextMoonReversed = !nextMoonReversed;
        }
        slot = (slot + 1) % ROTATIONS.get(phase - 1).size();
    }

    public boolean introduced() { return introduced; }

    public void finishIntro() { introduced = true; }

    public Wave startOrRetryUltimate() {
        if (!ultimatePending()) throw new IllegalStateException("No pending HP threshold");
        if (wave == null) wave = new Wave(phase + 1, 0);
        return wave;
    }

    /** Identity-bound tickets reject old completion callbacks even after a restart. */
    public boolean finishWave(Wave finished) {
        if (wave == null || wave != finished) return false;
        int index = wave.index() + 1;
        int targetPhase = wave.targetPhase();
        if (index < (targetPhase == 3 ? 6 : 4)) {
            wave = new Wave(targetPhase, index);
            return false;
        }
        phase = targetPhase;
        wave = null;
        slot = 0;
        nextMoonReversed = false;
        currentMoonReversed = false;
        return true;
    }

    public void abortUltimate() { wave = null; }

    public record Wave(int targetPhase, int index) {}

    public static SeleneaAttackArea.Shape waveShape(int wave) {
        if (wave < 0) throw new IllegalArgumentException("Negative wave index");
        return switch (wave % 3) {
            case 1 -> SeleneaAttackArea.Shape.INNER;
            case 2 -> SeleneaAttackArea.Shape.OUTER;
            default -> SeleneaAttackArea.Shape.ULTIMATE_PASSAGE;
        };
    }

    /** Boundary return and seal results are selected by their own controller rules. */
    public FollowUp followUp(Move previous) {
        return switch (Objects.requireNonNull(previous)) {
            case INNER -> new FollowUp(currentMoonReversed ? Move.RECOVERY : Move.OUTER, 0);
            case OUTER -> new FollowUp(currentMoonReversed ? Move.INNER : Move.RECOVERY, 0);
            case FORK -> phase == 3 ? new FollowUp(Move.ECHO, 90) : new FollowUp(Move.RECOVERY, 0);
            case MARKS -> new FollowUp(phase == 3 ? Move.REPRINT : Move.RECOVERY, 0);
            case PASSAGE -> phase == 3 ? new FollowUp(Move.TURN_PAGE, 90) : new FollowUp(Move.RECOVERY, 0);
            case ULTIMATE -> new FollowUp(Move.INTERLUDE, 0);
            case RECOVERY, INTERLUDE, SEALS -> null;
            default -> new FollowUp(Move.RECOVERY, 0);
        };
    }

    public record FollowUp(Move move, int rotationDegrees) {}
}
