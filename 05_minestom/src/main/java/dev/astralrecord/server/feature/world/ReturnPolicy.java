package dev.astralrecord.server.feature.world;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/**
 * 拠点帰還の可否とコスト区分を「許可制（ホワイトリスト方式 / Fail-Closed）」で判定する。
 *
 * <p>明示的に許可されたワールド種別・特殊インスタンス以外（ダンジョン、ボス戦、未登録の
 * 動的インスタンス、将来追加される新コンテンツの空間等）はすべて {@link Mode#DENIED} となる。
 */
public final class ReturnPolicy {
    public enum Mode {
        /** 帰還不可（デフォルト）。 */
        DENIED,
        /** コスト不要で即座に拠点へ帰還可能。 */
        FREE,
        /** ゴールドを支払い、静止カウントダウン後に拠点へ帰還可能。 */
        PAID
    }

    private final List<Predicate<Instance>> freeInstances = new CopyOnWriteArrayList<>();
    private final List<Predicate<Player>> blockedPlayers = new CopyOnWriteArrayList<>();

    /**
     * 拠点へ無料で帰還できる特殊インスタンスの判定条件を明示登録する。
     * 例: ステラシード、スキルツリー、サーバーレコード。
     */
    public ReturnPolicy allowFreeInstance(Predicate<Instance> predicate) {
        freeInstances.add(Objects.requireNonNull(predicate, "predicate"));
        return this;
    }

    /**
     * 帰還を禁止するプレイヤー状態の判定条件を登録する。
     * 例: ダンジョン・ボス挑戦セッション中。
     */
    public ReturnPolicy denyWhen(Predicate<Player> predicate) {
        blockedPlayers.add(Objects.requireNonNull(predicate, "predicate"));
        return this;
    }

    /** 固定ワールド種別（worldType）から帰還区分を許可制で判定する。 */
    public static Mode resolveWorldType(String worldType) {
        if (worldType == null || worldType.isBlank()) return Mode.DENIED;
        return switch (worldType.trim().toUpperCase(Locale.ROOT)) {
            case "BASE", "HUB" -> Mode.FREE;
            case "OVERWORLD" -> Mode.PAID;
            default -> Mode.DENIED;
        };
    }

    /**
     * プレイヤーの現在状態・所属ワールドから帰還区分を判定する。
     *
     * @param player 対象プレイヤー
     * @param instance プレイヤーが現在いるインスタンス
     * @param worldId {@link Worlds#id(Instance)} の結果（未登録インスタンスの場合は {@code null}）
     * @param worldType {@link Worlds#worldType(String)} の結果（未登録の場合は {@code null}）
     */
    public Mode evaluate(Player player, Instance instance, String worldId, String worldType) {
        if (player == null || instance == null) return Mode.DENIED;
        for (Predicate<Player> blocked : blockedPlayers) {
            if (blocked.test(player)) return Mode.DENIED;
        }
        for (Predicate<Instance> free : freeInstances) {
            if (free.test(instance)) return Mode.FREE;
        }
        if (worldId != null) {
            return resolveWorldType(worldType);
        }
        return Mode.DENIED;
    }
}
