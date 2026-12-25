package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.effect.ScriptEntityTags;
import java.util.Collection;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;

/** スキル・モブ・ボスのスクリプトで共有する移動ベクトル・タグ操作コマンド処理。 */
public final class ScriptCommandPrimitives {
    private static final double VELOCITY_LIMIT = 4.0;
    private static final double TICKS_PER_SECOND = 20.0;
    private static final int MAX_TAG_DURATION_TICKS = 20 * 3600;

    private ScriptCommandPrimitives() {}

    /**
     * `velocity` コマンドから Minestom の `Entity#setVelocity` 向けベクトル（blocks/sec）を算出する。
     * `x` / `y` / `z` 指定時は絶対ベクトル、それ以外は `forward` / `up` を水平向きから展開する。
     */
    public static Vec computeVelocityBlocksPerSecond(Pos entityPos, JsonObject cmd) {
        Vec velocity;
        if (cmd.has("x") || cmd.has("y") || cmd.has("z")) {
            velocity = new Vec(
                    Math.clamp(ScriptCommandCodec.number(cmd, "x", 0.0), -VELOCITY_LIMIT, VELOCITY_LIMIT),
                    Math.clamp(ScriptCommandCodec.number(cmd, "y", 0.0), -VELOCITY_LIMIT, VELOCITY_LIMIT),
                    Math.clamp(ScriptCommandCodec.number(cmd, "z", 0.0), -VELOCITY_LIMIT, VELOCITY_LIMIT));
        } else {
            double forward = Math.clamp(ScriptCommandCodec.number(cmd, "forward", 0.0), -VELOCITY_LIMIT, VELOCITY_LIMIT);
            double up = Math.clamp(ScriptCommandCodec.number(cmd, "up", 0.0), -VELOCITY_LIMIT, VELOCITY_LIMIT);
            velocity = entityPos.withPitch(0).direction().mul(forward).withY(up);
        }
        return velocity.mul(TICKS_PER_SECOND);
    }

    /** 対象エンティティの背後テレポート先座標を算出する。 */
    public static Vec behindDestination(Pos targetPos, Vec fallbackForward, double behindDistance) {
        Vec targetVec = targetPos.asVec();
        Vec targetDir = ScriptCommandCodec.normalizeOrDefault(targetPos.direction().withY(0), fallbackForward);
        return targetVec.sub(targetDir.mul(behindDistance));
    }

    /**
     * エンティティタグ操作コマンド（`setTag` / `addStack` / `consumeStack` / `clearTag`）を読み取り、
     * 対象エンティティ群へ適用する。キーが空のときはターゲット解決を実行しない。
     */
    public static void applyTagCommand(
            String commandType,
            JsonObject cmd,
            Supplier<? extends Collection<? extends LivingEntity>> targetsSupplier) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        Collection<? extends LivingEntity> targets = targetsSupplier.get();
        if (targets == null || targets.isEmpty()) return;
        switch (commandType) {
            case "setTag" -> {
                double value = ScriptCommandCodec.number(cmd, "value", 1.0);
                long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, MAX_TAG_DURATION_TICKS);
                for (LivingEntity target : targets) {
                    ScriptEntityTags.set(target, key, value, duration);
                }
            }
            case "addStack" -> {
                double delta = ScriptCommandCodec.number(cmd, "delta", 1.0);
                double max = ScriptCommandCodec.number(cmd, "max", 0.0);
                long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, MAX_TAG_DURATION_TICKS);
                for (LivingEntity target : targets) {
                    ScriptEntityTags.add(target, key, delta, max, duration);
                }
            }
            case "consumeStack" -> {
                double amount = ScriptCommandCodec.number(cmd, "amount", 0.0);
                for (LivingEntity target : targets) {
                    ScriptEntityTags.consume(target, key, amount);
                }
            }
            case "clearTag" -> {
                for (LivingEntity target : targets) {
                    ScriptEntityTags.clear(target, key);
                }
            }
            default -> { }
        }
    }
}
