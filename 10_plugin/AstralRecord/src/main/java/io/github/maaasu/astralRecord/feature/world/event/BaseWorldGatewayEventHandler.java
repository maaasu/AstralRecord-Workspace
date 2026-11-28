package io.github.maaasu.astralRecord.feature.world.event;

import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.event.PlayerRuntimeDiscardEvent;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 拠点のネザーポータルを初期スポーンへの転送と移動先選択の入口にします。
 */
public final class BaseWorldGatewayEventHandler extends AbstractEventHandler {
    private static final long RETRY_DELAY_TICKS = 20L;
    private static final long GUI_OPEN_DELAY_TICKS = 10L;

    private final Plugin plugin;
    private final WorldService worldService;
    private final OverworldTeleportGuiEventHandler guiEventHandler;
    private final PlayerDeathService playerDeathService;
    private final Map<UUID, UUID> pendingEvacuations = new HashMap<>();

    /**
     * ゲート接触時の退避と移動先選択の処理を初期化します。
     *
     * @param plugin メインスレッド上の退避タスクを登録するプラグイン
     * @param worldService 拠点判定とマスタースポーンへの転送サービス
     * @param guiEventHandler オーバーワールド転送 GUI を開くハンドラー
     * @param playerDeathService プラグイン独自の死亡状態を判定するサービス
     */
    public BaseWorldGatewayEventHandler(
            @NotNull Plugin plugin,
            @NotNull WorldService worldService,
            @NotNull OverworldTeleportGuiEventHandler guiEventHandler,
            @NotNull PlayerDeathService playerDeathService
    ) {
        this.plugin = plugin;
        this.worldService = worldService;
        this.guiEventHandler = guiEventHandler;
        this.playerDeathService = playerDeathService;
    }

    /**
     * ポータルの待機処理が始まる前に接触効果を取り消し、次 tick の退避を予約します。
     * 移動イベントやプレイヤー全体の定期走査は使用しません。
     *
     * @param event ブロック接触イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityInsideBlock(@NotNull EntityInsideBlockEvent event) {
        if (event.getBlock().getType() != Material.NETHER_PORTAL
                || !(event.getEntity() instanceof Player player)) {
            return;
        }
        runSafely(() -> {
            if (!isBaseWorld(player.getWorld())) {
                return;
            }
            event.setCancelled(true);
            requestEvacuation(player);
        }, LogId.E_5754, player.getName(), "portal-contact");
    }

    /**
     * 既にポータル転送段階へ進んだ場合も、拠点からのバニラ転送を取り消します。
     *
     * @param event プレイヤーポータルイベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerPortal(@NotNull PlayerPortalEvent event) {
        runSafely(() -> {
            if (event.getCause() != PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                    || !isBaseWorld(event.getFrom().getWorld())) {
                return;
            }
            event.setCancelled(true);
            requestEvacuation(event.getPlayer());
        }, LogId.E_5754, event.getPlayer().getName(), "portal");
    }

    /**
     * 切断したプレイヤーの退避要求を無効化します。
     *
     * @param event プレイヤー切断イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        runSafely(() -> {
            clearPlayerRuntime(event.getPlayer());
        }, LogId.E_5754, event.getPlayer().getName(), "quit");
    }

    /**
     * ランタイム破棄前の退避要求が後から実行されることを防ぎます。
     *
     * @param event プレイヤーランタイム破棄イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRuntimeDiscard(@NotNull PlayerRuntimeDiscardEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    /**
     * 別ワールドへ移動した時点で、元のワールドのゲート要求を無効化します。
     *
     * @param event ワールド移動イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(@NotNull PlayerChangedWorldEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    /**
     * 死亡後にリスポーンしても、死亡前のゲート要求を再開しません。
     *
     * @param event プレイヤー死亡イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(@NotNull PlayerDeathEvent event) {
        clearPlayerRuntime(event.getEntity());
    }

    /**
     * 対象プレイヤーの予約済み退避要求を無効化します。
     *
     * @param player 破棄対象プレイヤー
     */
    private void clearPlayerRuntime(@NotNull Player player) {
        pendingEvacuations.remove(player.getUniqueId());
    }

    /** 停止時に予約済み要求をすべて無効化します。 */
    @Override
    public void cleanup() {
        pendingEvacuations.clear();
        super.cleanup();
    }

    /**
     * ロード済みマスターから拠点ワールドか判定します。
     *
     * @param world 判定対象ワールド。null の場合は false
     * @return BASE 定義に対応する場合は true
     */
    private boolean isBaseWorld(World world) {
        if (world == null) {
            return false;
        }
        WorldMasterData data = worldService.findByBukkitWorld(world);
        return data != null && data.worldType() == WorldType.BASE;
    }

    /**
     * 衝突処理から抜けた次 tick に退避します。退避から GUI を開くまでと、失敗時の再試行待ち中は連続接触を抑止します。
     *
     * @param player メインスレッド上の退避対象
     */
    private void requestEvacuation(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        UUID requestId = UUID.randomUUID();
        if (pendingEvacuations.putIfAbsent(playerId, requestId) != null) {
            return;
        }

        World sourceWorld = player.getWorld();
        Bukkit.getScheduler().runTaskLater(plugin,
                () -> pendingEvacuations.remove(playerId, requestId), RETRY_DELAY_TICKS);
        Bukkit.getScheduler().runTask(plugin, () -> runSafely(
                () -> evacuate(player, sourceWorld, requestId),
                LogId.E_5754, player.getName(), "portal-evacuate"));
    }

    /**
     * 有効な同一セッションの要求だけを初期スポーンへ転送し、成功時に移動先選択を予約します。
     * 転送失敗後は、再試行抑止期間が経過してから次の接触で再試行できます。
     *
     * @param player 接触したプレイヤー
     * @param sourceWorld 接触時のワールド
     * @param requestId 切断・ランタイム破棄前の要求と区別する識別子
     */
    private void evacuate(@NotNull Player player, @NotNull World sourceWorld, @NotNull UUID requestId) {
        if (!requestId.equals(pendingEvacuations.get(player.getUniqueId()))
                || !player.isOnline() || player.isDead() || !player.getWorld().equals(sourceWorld)) {
            return;
        }
        WorldMasterData data = worldService.findByBukkitWorld(sourceWorld);
        if (data == null || data.worldType() != WorldType.BASE) {
            return;
        }
        if (!worldService.teleportToSpawnInWorld(player, data, sourceWorld)) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5779);
            return;
        }
        if (!AccountModeGuard.isGameplayPlayer(player)) {
            pendingEvacuations.remove(player.getUniqueId(), requestId);
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> runSafely(
                () -> openDestinationGui(player, sourceWorld, requestId),
                LogId.E_5755, player.getName(), "portal-destination-gui"), GUI_OPEN_DELAY_TICKS);
        PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5778);
    }

    /**
     * 到着後も有効なゲート要求を消化し、移動先選択を開きます。
     *
     * @param player ゲートから転送されたプレイヤー
     * @param sourceWorld ゲートと初期スポーンのあるワールド
     * @param requestId 対象のゲート要求を識別する値
     */
    private void openDestinationGui(@NotNull Player player, @NotNull World sourceWorld, @NotNull UUID requestId) {
        UUID playerId = player.getUniqueId();
        if (pendingEvacuations.remove(playerId, requestId)
                && player.isOnline() && !player.isDead() && !playerDeathService.isDead(playerId)
                && player.getWorld().equals(sourceWorld) && isBaseWorld(sourceWorld)
                && AccountModeGuard.isGameplayPlayer(player) && !guiEventHandler.isOpen(player)) {
            guiEventHandler.open(player);
        }
    }
}
