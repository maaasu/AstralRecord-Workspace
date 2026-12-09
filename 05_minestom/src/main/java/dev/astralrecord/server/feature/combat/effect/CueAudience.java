package dev.astralrecord.server.feature.combat.effect;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.utils.PacketSendingUtils;

/**
 * 粒子と効果音を、実際に表示・再生される範囲の閲覧者へまとめて送る。
 *
 * <p>Java 版クライアントは、強制表示でない粒子をカメラから32ブロック、効果音を「16×音量（最低16）」ブロックより
 * 遠くでは表示・再生しない。三人称視点のカメラ位置と目の高さ、粒子の散らばりと漂いを見込んだ余裕を足し、
 * その外の Java 版の閲覧者には送らない。粒子は、距離判定に従うと確かめた種類だけを絞り、
 * 種類やパケットの指定で距離に関係なく表示されるものは呼び出し側の範囲のまま送る。
 * 統合版は Geyser 経由の表示距離を確かめていないため、呼び出し側の範囲をそのまま使う。</p>
 *
 * <p>送信は {@link PacketSendingUtils#sendGroupedPacket} を使い、同じパケットのエンコードを閲覧者の間で共有する。
 * 各プレイヤーの {@code sendPacket} を通るため、粒子密度などの個別の変換はこれまでどおり適用される。</p>
 */
public final class CueAudience {
    /** 目の高さ（約1.6）と三人称視点でカメラが下がる距離（最大4）を合わせた余裕。 */
    private static final double CAMERA_MARGIN = 6;
    /** 粒子が発生後に速度で漂う距離の余裕。 */
    private static final double DRIFT_MARGIN = 2;
    private static final double JAVA_PARTICLE_RANGE = 32 + CAMERA_MARGIN + DRIFT_MARGIN;
    /**
     * Java 版クライアントで32ブロックの距離判定に従う粒子の種類。1.21.11 の ParticleTypes で、種類としての強制表示
     * （overrideLimiter）が無いことを確かめたものだけを置く。poof、damage_indicator、explosion、sweep_attack などは
     * 距離に関係なく表示されるため含めない。種類を足すときは同じ確認をする。
     */
    private static final Set<Key> RANGE_LIMITED = Set.of(Particle.CLOUD.key(), Particle.CRIT.key(),
            Particle.DUST.key(), Particle.ENCHANT.key(), Particle.ENCHANTED_HIT.key(), Particle.END_ROD.key(),
            Particle.FLAME.key(), Particle.WITCH.key());

    private CueAudience() {}

    /**
     * 粒子が Java 版で表示されうる距離。各パケットの散らばり（offset を標準偏差とする分布）は3倍まで見込む。
     * 距離判定に従うと確かめていない種類や、パケットで強制表示を指定したものを含むときは無限大を返し、
     * 呼び出し側の範囲をそのまま使わせる。
     *
     * @param spread 基準点から各パケットの発生点までの最大距離（円形の演出なら半径）
     * @param packets 送る粒子。null は無視する
     */
    public static double javaParticleRange(double spread, ParticlePacket... packets) {
        return javaParticleRange(spread, Arrays.asList(packets));
    }

    /** {@link #javaParticleRange(double, ParticlePacket...)} の一覧版。 */
    public static double javaParticleRange(double spread, Collection<? extends ParticlePacket> packets) {
        double scatter = 0;
        for (var packet : packets) {
            if (packet == null) continue;
            if (packet.overrideLimiter() || packet.longDistance() || !RANGE_LIMITED.contains(packet.particle().key()))
                return Double.POSITIVE_INFINITY;
            scatter = Math.max(scatter, Math.max(Math.abs(packet.offsetX()),
                    Math.max(Math.abs(packet.offsetY()), Math.abs(packet.offsetZ()))));
        }
        return JAVA_PARTICLE_RANGE + Math.max(0, spread) + 3 * scatter;
    }

    /** 効果音が Java 版で聞こえうる距離。 */
    public static double javaSoundRange(float volume) {
        return 16 * Math.max(1f, volume) + CAMERA_MARGIN;
    }

    /** {@link #viewers(Instance, Point, double, double, Predicate)} の絞り込みなし版。 */
    public static List<Player> viewers(Instance instance, Point origin, double range, double javaRange) {
        return viewers(instance, origin, range, javaRange, player -> true);
    }

    /**
     * 同じインスタンスで origin から range 以内にいる閲覧者を返す。Java 版の閲覧者は javaRange 以内に限る。
     *
     * @param filter 呼び出し側の追加条件（リソースパックの有無など）
     */
    public static List<Player> viewers(Instance instance, Point origin, double range, double javaRange,
                                       Predicate<Player> filter) {
        var viewers = new ArrayList<Player>();
        double javaSquared = Math.min(range, javaRange) * Math.min(range, javaRange);
        instance.getEntityTracker().nearbyEntities(origin, range, EntityTracker.Target.PLAYERS, player -> {
            if (!player.isOnline() || player.getInstance() != instance || !filter.test(player)) return;
            if (!BedrockInventoryBridge.isBedrock(player) && player.getPosition().distanceSquared(origin) > javaSquared)
                return;
            viewers.add(player);
        });
        return viewers;
    }

    /** 閲覧者へ同じパケットをまとめて送る。 */
    public static void send(List<Player> viewers, ServerPacket packet) {
        if (viewers.isEmpty()) return;
        PacketSendingUtils.sendGroupedPacket(viewers, packet);
    }

    /** 閲覧者へ複数のパケットを順にまとめて送る。 */
    public static void send(List<Player> viewers, List<? extends ServerPacket> packets) {
        if (viewers.isEmpty()) return;
        for (var packet : packets) PacketSendingUtils.sendGroupedPacket(viewers, packet);
    }
}
