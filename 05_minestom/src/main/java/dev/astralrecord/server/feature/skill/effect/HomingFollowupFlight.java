package dev.astralrecord.server.feature.skill.effect;

import java.util.Objects;
import net.minestom.server.coordinate.Vec;

/** 発射時の経路設定を固定し、各フレームの命中可否を所有者スレッドで確認する。 */
public final class HomingFollowupFlight {
    public interface Hooks {
        // 元の対象について、同一インスタンス・生存・現在の目との距離等を確認してから中心を返す。
        Vec authorizedTarget(double maxRange);
        boolean visible(Vec from, Vec to);
        void trail(Vec from, Vec to);
        void impact(double multiplier, Vec point);
    }

    private final Vec origin;
    private final double range;
    private final double multiplier;
    private final int frames;
    private Vec previous;
    private int frame;
    private boolean closed;

    public HomingFollowupFlight(Vec origin, double range, double multiplier, int frames) {
        this.origin = this.previous = Objects.requireNonNull(origin);
        if (!Double.isFinite(range) || range <= 0 || !Double.isFinite(multiplier) || multiplier < 0 || frames < 1)
            throw new IllegalArgumentException("Invalid follow-up flight");
        this.range = range;
        this.multiplier = multiplier;
        this.frames = frames;
    }

    /** 継続する場合だけ真。中断や着弾後に再実行されても二重命中しない。 */
    public boolean step(Hooks hooks) {
        if (closed) return false;
        try {
            Vec target = hooks.authorizedTarget(range);
            if (target == null) {
                closed = true;
                return false;
            }
            int nextFrame = frame + 1;
            Vec next = origin.lerp(target, nextFrame / (double) frames);
            if (!hooks.visible(previous, next)) {
                closed = true;
                return false;
            }
            Vec from = previous;
            previous = next;
            frame = nextFrame;
            closed = frame == frames;
            hooks.trail(from, next);
            if (closed) hooks.impact(multiplier, next);
            return !closed;
        } catch (RuntimeException | Error failure) {
            closed = true;
            throw failure;
        }
    }
}
