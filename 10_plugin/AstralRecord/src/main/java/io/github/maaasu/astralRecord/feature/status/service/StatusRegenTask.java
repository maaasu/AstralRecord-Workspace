package io.github.maaasu.astralRecord.feature.status.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.NumberConversions;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/**
 * オンラインプレイヤーの HP / MP / エネルギー自然回復とシールドリチャージ完了を処理する定常タスク。
 * <p>
 * 各ステータスの基準回復量は {@link StatusType#HP_REGEN} / {@link StatusType#MP_REGEN} /
 * {@link StatusType#ENERGY_REGEN}（5秒あたりの値として定義）を使用し、1秒ごとに 1/5 ずつ回復要求へ変換します。
 * 実回復時は共通の回復処理が対象本人の {@link StatusType#SUPPORT_POWER} をHP / MP / エネルギーへ適用し、
 * HPには {@link StatusType#HEALING_INCREASE} も適用します。
 * 点火中の焚き火から6ブロック以内では、HPとエネルギーの自然回復量を5倍にします。
 */
public class StatusRegenTask {

    /** 1秒 = 20Tick */
    private static final long PERIOD_TICKS = 20L;

    /** {@link StatusType#HP_REGEN} などが「5秒あたり」の値として定義されているための分母 */
    private static final double REGEN_PERIOD_SECONDS = 5.0D;

    private static final double CAMPFIRE_RADIUS = 6.0D;
    private static final double CAMPFIRE_RADIUS_SQUARED = CAMPFIRE_RADIUS * CAMPFIRE_RADIUS;
    private static final double CAMPFIRE_REGEN_MULTIPLIER = 5.0D;

    private final StatusService statusService;
    private final Consumer<Player> campfireEffects;
    private BukkitTask task;

    /**
     * 自然回復を処理するタスクを構成します。
     *
     * @param statusService ステータス処理サービス
     * @param campfireEffects 焚き火の範囲内でHPまたはエネルギーが増加した周期に一度だけ呼ぶ演出処理
     */
    public StatusRegenTask(@NotNull StatusService statusService, @NotNull Consumer<Player> campfireEffects) {
        this.statusService = statusService;
        this.campfireEffects = campfireEffects;
    }

    /**
     * 定期回復タスクを開始します。多重起動は無視されます。
     *
     * @param plugin プラグイン本体
     */
    public void start(@NotNull AstralRecord plugin) {
        if (task != null) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, PERIOD_TICKS, PERIOD_TICKS);
    }

    /**
     * 定期回復タスクを停止します。
     */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick() {
        for (AstPlayer astPlayer : AstPlayerCache.getAll()) {
            Player player = astPlayer.getBukkit();
            if (!player.isOnline() || player.isDead()) {
                statusService.clearShieldRuntimeState(astPlayer);
                continue;
            }
            applyRegen(astPlayer);
        }
    }

    /**
     * Bukkitのメインスレッドでプレイヤー1人分の自然回復と焚き火演出を処理します。
     *
     * @param astPlayer 対象プレイヤー
     */
    void applyRegen(@NotNull AstPlayer astPlayer) {
        StatusSnapshot snapshot = statusService.getStatus(astPlayer);

        double hpRegenPerSecond = snapshot.rollValue(StatusType.HP_REGEN) / REGEN_PERIOD_SECONDS;
        double mpRegenPerSecond = snapshot.rollValue(StatusType.MP_REGEN)
            / REGEN_PERIOD_SECONDS
            * statusService.getNaturalRegenMultiplier(astPlayer, StatusType.MP_REGEN);
        double energyRegenPerSecond = snapshot.rollValue(StatusType.ENERGY_REGEN)
            / REGEN_PERIOD_SECONDS
            * statusService.getNaturalRegenMultiplier(astPlayer, StatusType.ENERGY_REGEN);

        boolean canRecoverHp = hpRegenPerSecond > 0.0D
            && snapshot.getCurrentHp() < snapshot.getMaxValue(StatusType.MAX_HEALTH);
        boolean canRecoverEnergy = energyRegenPerSecond > 0.0D
            && snapshot.getCurrentEnergy() < snapshot.getMaxValue(StatusType.MAX_ENERGY);
        boolean campfireActive = (canRecoverHp || canRecoverEnergy) && !statusService.isHealingBlocked(astPlayer)
            && hasLitCampfireNearby(astPlayer.getBukkit().getLocation());
        double campfireMultiplier = campfireActive ? CAMPFIRE_REGEN_MULTIPLIER : 1.0D;

        boolean hpRecovered = false;
        boolean energyRecovered = false;
        if (canRecoverHp) {
            // HP 自然回復は常時回復のため、回復数値・チャット通知を発生させない。
            StatusSnapshot recovered = statusService.recoverHp(astPlayer, hpRegenPerSecond, null, campfireMultiplier);
            hpRecovered = recovered.getCurrentHp() > snapshot.getCurrentHp();
        }
        if (mpRegenPerSecond > 0.0D && snapshot.getCurrentMp() < snapshot.getMaxValue(StatusType.MAX_MANA)) {
            statusService.recoverMp(astPlayer, mpRegenPerSecond);
        }
        if (canRecoverEnergy) {
            StatusSnapshot recovered = statusService.recoverEnergy(astPlayer, energyRegenPerSecond * campfireMultiplier);
            energyRecovered = recovered.getCurrentEnergy() > snapshot.getCurrentEnergy();
        }
        statusService.completeShieldRechargeIfReady(astPlayer, System.currentTimeMillis());
        if (campfireActive && (hpRecovered || energyRecovered)) {
            campfireEffects.accept(astPlayer.getBukkit());
        }
    }

    /**
     * 範囲に重なるロード済みチャンクのブロックエンティティを探索します。
     *
     * @param feet メインスレッドで取得したプレイヤーの足元座標
     * @return 点火中の通常または魂の焚き火が範囲内にあれば {@code true}
     */
    private boolean hasLitCampfireNearby(@NotNull Location feet) {
        World world = feet.getWorld();
        int minChunkX = NumberConversions.floor(feet.getX() - CAMPFIRE_RADIUS) >> 4;
        int maxChunkX = NumberConversions.floor(feet.getX() + CAMPFIRE_RADIUS) >> 4;
        int minChunkZ = NumberConversions.floor(feet.getZ() - CAMPFIRE_RADIUS) >> 4;
        int maxChunkZ = NumberConversions.floor(feet.getZ() + CAMPFIRE_RADIUS) >> 4;

        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    continue;
                }
                // Paper は通常・魂の焚き火をブロックエンティティとして列挙する。
                // 判定を先に行い、範囲内の点火中の焚き火だけから BlockState を取得する。
                if (!world.getChunkAt(chunkX, chunkZ, false).getTileEntities(block -> {
                    double dx = block.getX() + 0.5D - feet.getX();
                    double dy = block.getY() + 0.5D - feet.getY();
                    double dz = block.getZ() + 0.5D - feet.getZ();
                    return dx * dx + dy * dy + dz * dz <= CAMPFIRE_RADIUS_SQUARED
                        && block.getBlockData() instanceof Campfire campfire && campfire.isLit();
                }, false).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }
}
