package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 苔むしたゾンビの技が要求する攻撃姿勢を、外観表示へ受け渡します。
 *
 * <p>Bukkit メインスレッドだけで読み書きします。姿勢は期限付きで、期限切れ・未設定の個体は
 * {@link Pose#NONE} として通常の待機・歩行表示に戻ります。当たり判定や AI には影響しません。</p>
 */
public final class MossZombieMotion {

    /** 外観表示が使う攻撃姿勢です。番号は統合版の {@code astralrecord:motion} と共有します。 */
    public enum Pose {
        /** 技を使っていない状態。待機・歩行の通常表示を使います。 */
        NONE(0, null, 0),
        /** 両腕を頭上へ振り上げる叩きつけの予兆です。 */
        RAISE(1, "raise", 9),
        /** 両腕を前方の地面へ振り下ろした発動姿勢です。 */
        SLAM(2, "slam", 5),
        /** 両腕を左右へ広げ、胞子を吐く咆哮の姿勢です。 */
        ROAR(3, "roar", 3);

        private final int bedrock;
        private final @Nullable String javaCase;
        private final int frames;

        Pose(int bedrock, @Nullable String javaCase, int frames) {
            this.bedrock = bedrock;
            this.javaCase = javaCase;
            this.frames = frames;
        }

        /** @return Javaパックに収録する中間姿勢の数 */
        public int intermediateFrames() {
            return frames;
        }

        /** @return 統合版へ送る姿勢番号（0～3） */
        public int bedrock() {
            return bedrock;
        }

        /** @return Java 版アイテム定義の {@code custom_model_data} 文字列。通常姿勢は null */
        public @Nullable String javaCase() {
            return javaCase;
        }
    }

    /**
     * 専用パックの演出形状です。番号とモデル名は両版のパックと Geyser 拡張の {@code astralrecord:style} で共有します。
     * すべて長さ方向に対称なので、扇形などの向きは複数の形状を並べて表します。
     */
    public enum EffectStyle {
        /** 苔の予告輪（地鳴り）。 */
        RING(0, "warning_ring"),
        /** 胞子の予告輪（胞子だまり）。 */
        SPORE_RING(1, "warning_spore"),
        /** 這う苔の帯（叩きつけの扇形の縁）。 */
        VINE(2, "warning_vine"),
        /** 地面から伸びる苔の棘（叩きつけ・地鳴りの着弾）。 */
        SPIKES(3, "impact_spikes"),
        /** 胞子の破裂（胞子だまりの着弾）。 */
        SPORE_BURST(4, "impact_spores");

        private final int id;
        private final String model;

        EffectStyle(int id, String suffix) {
            this.id = id;
            this.model = "midgard_moss_zombie_" + suffix;
        }

        /** @return 統合版へ送る形状番号 */
        public int id() {
            return id;
        }

        /** @return Java 版アイテム定義の名前 */
        public @NotNull String model() {
            return model;
        }

        /** @return 着弾演出なら true。フレームを一度だけ進めて保持します */
        public boolean impact() {
            return this == SPIKES || this == SPORE_BURST;
        }
    }

    /**
     * 表示専用の演出1つ。当たり判定には使いません。
     *
     * @param style 形状
     * @param origin 床上の中心。yaw は長さ方向
     * @param width 幅（ブロック）
     * @param height 高さ倍率
     * @param length 長さ（ブロック）
     */
    public record Effect(@NotNull EffectStyle style, @NotNull Location origin, float width, float height, float length) {
        /** 呼び出し元による変更を防ぐため、位置を複製して保持します。 */
        public Effect {
            origin = origin.clone();
        }

        /**
         * @param style 形状 @param center 床上の中心 @param radius 半径 @param height 高さ倍率
         * @return 円形の演出
         */
        public static @NotNull Effect circle(@NotNull EffectStyle style, @NotNull Location center, double radius,
                                             double height) {
            Location location = center.clone().add(0.0D, 0.08D, 0.0D);
            location.setYaw(0.0F);
            location.setPitch(0.0F);
            float diameter = (float) (radius * 2.0D);
            return new Effect(style, location, diameter, (float) height, diameter);
        }

        /**
         * @param style 形状 @param first 始点 @param last 終点 @param width 幅 @param height 高さ倍率
         * @return 二点を結ぶ帯状の演出
         */
        public static @NotNull Effect segment(@NotNull EffectStyle style, @NotNull Location first,
                                              @NotNull Location last, double width, double height) {
            Vector direction = last.toVector().subtract(first.toVector()).setY(0.0D);
            Location center = first.clone().add(direction.clone().multiply(0.5D)).add(0.0D, 0.08D, 0.0D);
            if (direction.lengthSquared() > 0.0001D) {
                center.setDirection(direction);
            }
            center.setPitch(0.0F);
            return new Effect(style, center, (float) width, (float) height, (float) direction.length());
        }
    }

    /** 外観表示側が実装する演出の受け口です。 */
    @FunctionalInterface
    public interface EffectSink {
        /**
         * @param mobInstanceId 所有 Mob
         * @param effects 表示する演出
         * @param durationTicks 表示期間
         * @return この呼び出しで作った演出だけを解除する処理
         */
        @NotNull Runnable show(@NotNull UUID mobInstanceId, @NotNull List<Effect> effects, long durationTicks);
    }

    /** 儀式の判定側から実際の安全なタイルと、現在の参加者だけを表示側へ渡します。 */
    public interface RefugeSink {
        Runnable show(UUID bossId, List<Location> safeTiles, long warningTicks, Supplier<List<Player>> participants);
        void impact(UUID bossId);
        boolean canSee(UUID bossId, Player player);
    }

    private @Nullable RefugeSink refugeSink;

    public void setRefugeSink(@Nullable RefugeSink sink) {
        this.refugeSink = sink;
    }

    /** 予兆を開始できない場合はnull。判定側は見えない波でダメージを与えません。 */
    public @Nullable Runnable showRefuge(UUID bossId, List<Location> safeTiles, long warningTicks,
                                        Supplier<List<Player>> participants) {
        if (refugeSink == null || safeTiles.isEmpty() || warningTicks <= 0) return null;
        return guarded(() -> refugeSink.show(bossId, safeTiles, warningTicks, participants));
    }

    /** この波の全候補床が40tick以上続けて表示できた参加者だけを判定します。 */
    public boolean canSeeRefuge(UUID bossId, Player player) {
        if (refugeSink == null) return false;
        try {
            return refugeSink.canSee(bossId, player);
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
            return false;
        }
    }

    /** 波の判定時にだけ安全島の閃光を起動します。中断時は起動しません。 */
    public void impactRefuge(UUID bossId) {
        if (refugeSink == null) return;
        try {
            refugeSink.impact(bossId);
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
        }
    }

    private static final Runnable NO_EFFECT = () -> { };
    private final Map<UUID, Entry> poses = new HashMap<>();
    private @Nullable EffectSink effectSink;

    /** @param sink 外観表示。null ならパック演出を出しません（予告粒子と判定は変わりません） */
    public void setEffectSink(@Nullable EffectSink sink) {
        this.effectSink = sink;
    }

    /**
     * 専用パックの演出を表示します。パック非対応の閲覧者には何も出ません。
     *
     * @param mobInstanceId 所有 Mob
     * @param effects 表示する演出
     * @param durationTicks 表示期間
     * @return この呼び出しの演出だけを解除する処理。表示先がなければ何もしない処理
     */
    public @NotNull Runnable showEffects(@NotNull UUID mobInstanceId, @NotNull List<Effect> effects,
                                         long durationTicks) {
        EffectSink sink = effectSink;
        if (sink == null || effects.isEmpty() || durationTicks <= 0L) {
            return NO_EFFECT;
        }
        Runnable remove = guarded(() -> sink.show(mobInstanceId, effects, durationTicks));
        return remove != null ? remove : NO_EFFECT;
    }

    private static @Nullable Runnable guarded(Supplier<Runnable> start) {
        // 演出の失敗で技の進行（通常AIの復帰・ダメージ）を止めないよう、表示側の例外はここで止める。
        Runnable remove;
        try {
            remove = start.get();
            if (remove == null) return null;
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
            return null;
        }
        return () -> {
            try {
                remove.run();
            } catch (RuntimeException exception) {
                Logger.log(LogId.E_6515, exception);
            }
        };
    }

    /**
     * 指定期間だけ攻撃姿勢を表示させます。
     *
     * @param mobInstanceId 対象 Mob
     * @param pose 表示する姿勢。{@link Pose#NONE} は解除と同じです
     * @param durationTicks 表示期間（1以上）
     */
    public void set(@NotNull UUID mobInstanceId, @NotNull Pose pose, long durationTicks) {
        if (pose == Pose.NONE || durationTicks <= 0L) {
            poses.remove(mobInstanceId);
            return;
        }
        long start = Bukkit.getCurrentTick();
        poses.put(mobInstanceId, new Entry(pose, start, start + durationTicks));
    }

    /** @param mobInstanceId 技の中断・終了・破棄で姿勢を戻す Mob */
    public void clear(@NotNull UUID mobInstanceId) {
        poses.remove(mobInstanceId);
    }

    /** 通常モデルは0番。途中姿勢の番号は両版の姿勢生成スクリプトと対応します。 */
    public record Frame(Pose pose, int model, Pose bedrockPose) {
        public static final Frame IDLE = new Frame(Pose.NONE, 0, Pose.NONE);

        static Frame sample(Pose pose, long age, long remaining) {
            if (pose == Pose.RAISE) {
                // 振り下ろしの最後で当たるよう、予告の残り3tickで加速する。
                if (remaining <= 3) return new Frame(pose, 10 - (int) remaining, Pose.SLAM);
                int rise = (int) Math.min(6, age) + 1;
                return new Frame(pose, rise <= 6 ? rise : 0, pose);
            }
            if (pose == Pose.SLAM) {
                int recovery = remaining > 7 ? 0 : (int) ((8 - remaining) * 5 / 7);
                return new Frame(pose, recovery, recovery == 0 ? pose : Pose.NONE);
            }
            if (pose == Pose.ROAR) {
                int edge = (int) Math.min(3, Math.min(age, remaining - 1));
                return new Frame(pose, edge < 3 ? edge + 1 : 0, pose);
            }
            return IDLE;
        }
    }

    /** @return 技の経過時間と残り時間に対応する姿勢。期限切れは破棄します。 */
    public @NotNull Frame frame(@NotNull UUID mobInstanceId) {
        Entry entry = poses.get(mobInstanceId);
        if (entry == null) return Frame.IDLE;
        long now = Bukkit.getCurrentTick();
        // 同tickの着弾タスクより先に描画が走っても、腕が一瞬待機姿勢へ戻らないようにする。
        if (now == entry.untilTick() && entry.pose() == Pose.RAISE) {
            return new Frame(Pose.SLAM, 0, Pose.SLAM);
        }
        if (now >= entry.untilTick()) {
            poses.remove(mobInstanceId);
            return Frame.IDLE;
        }
        return Frame.sample(entry.pose(), now - entry.startTick(), entry.untilTick() - now);
    }

    /** @return 現在の技が要求した姿勢 */
    public @NotNull Pose current(@NotNull UUID mobInstanceId) {
        return frame(mobInstanceId).pose();
    }

    /** Plugin 停止時にすべての姿勢を破棄します。 */
    public void clearAll() {
        poses.clear();
    }

    private record Entry(@NotNull Pose pose, long startTick, long untilTick) { }
}
