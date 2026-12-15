package io.github.maaasu.astralrecordlobby;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.text.Component;
import org.bukkit.GameRule;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

final class LobbyListener implements Listener {
    private static final long NPC_COOLDOWN_NANOS = 500_000_000L;

    private final AstralRecordLobbyPlugin plugin;
    private final ServerSelector selector;
    private final WebLoginDesk webLoginDesk;
    private final LongSupplier nanoTime;
    private final Set<UUID> voidReturning = new HashSet<>();
    private final Map<UUID, Long> lastNpcInteraction = new HashMap<>();

    LobbyListener(AstralRecordLobbyPlugin plugin, ServerSelector selector, WebLoginDesk webLoginDesk) {
        this(plugin, selector, webLoginDesk, System::nanoTime);
    }

    LobbyListener(AstralRecordLobbyPlugin plugin, ServerSelector selector, WebLoginDesk webLoginDesk,
                  LongSupplier nanoTime) {
        this.plugin = plugin;
        this.selector = selector;
        this.webLoginDesk = webLoginDesk;
        this.nanoTime = nanoTime;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        UUID playerId = event.getUniqueId();
        plugin.beginLogin(event);
        try {
            LobbyApiClient.Admission admission = plugin.api().getAdmission(playerId, plugin.serverId());
            if (plugin.isEditing(playerId) || "player_editing".equalsIgnoreCase(admission.denyReason())) {
                plugin.finishLogin(event);
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    AstralRecordLobbyPlugin.editingDisconnectReason());
                return;
            }
            if (!admission.admitted()) {
                plugin.finishLogin(event);
                if ("banned".equalsIgnoreCase(admission.denyReason())) {
                    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, "このサーバーへの参加は禁止されています。");
                } else if ("vip_required".equalsIgnoreCase(admission.denyReason())) {
                    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_WHITELIST, "このサーバーに参加するには有効なVIP特典が必要です。");
                } else {
                    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_WHITELIST, "現在の役職ではこのサーバーに参加できません。");
                }
                return;
            }
            plugin.cacheAdmission(playerId, admission);
        } catch (RuntimeException exception) {
            plugin.finishLogin(event);
            plugin.getLogger().warning("Admission check failed for " + event.getName() + ": " + exception.getMessage());
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                plugin.isEditing(playerId) ? AstralRecordLobbyPlugin.editingDisconnectReason() :
                    "認証サーバーに接続できません。しばらくしてから再度お試しください。");
        }
    }

    /** A later listener may deny the same pre-login attempt after admission succeeds. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLoginComplete(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            plugin.finishLogin(event);
            plugin.clearPermission(event.getUniqueId());
        }
    }

    /** Paper emits this for admitted attempts even when they never reach PlayerJoinEvent. */
    @EventHandler
    public void onConnectionClose(PlayerConnectionCloseEvent event) {
        plugin.finishConnection(event.getPlayerUniqueId());
    }

    /**
     * ロビー参加時に権限と空腹関連状態を初期化します。
     *
     * @param event プレイヤー参加イベント
     */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (plugin.isEditing(player.getUniqueId()) && plugin.canDisconnectForEdit(player.getUniqueId())) {
            player.kick(Component.text(AstralRecordLobbyPlugin.editingDisconnectReason()));
            return;
        }
        plugin.applyLobbyPermission(player);
        keepFoodFull(player);
        webLoginDesk.onJoin(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        voidReturning.remove(playerId);
        lastNpcInteraction.remove(playerId);
        plugin.clearPermission(playerId);
        webLoginDesk.onQuit(playerId);
    }

    /**
     * 一般プレイヤーが奈落へ落ちた場合、現在ワールドのスポーン地点へ戻す。
     *
     * @param event プレイヤー移動イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Location destination = event.getTo();
        if (plugin.isAdmin(player) || destination == null
            || !isBelowWorld(player.getWorld().getMinHeight(), destination.getY())) {
            return;
        }

        event.setCancelled(true);
        returnFromVoid(player);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onChat(AsyncChatEvent event) {
        event.setCancelled(true);
        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        if (message.isEmpty()) return;
        plugin.getServer().getScheduler().runTask(plugin,
            () -> BackendProtocol.sendChat(plugin, event.getPlayer(), plugin.channelName(), message));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInventoryClick(InventoryClickEvent event) {
        if (selector.handleClick(event)) return;
        if (event.getWhoClicked() instanceof Player player && !plugin.isAdmin(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && !plugin.isAdmin(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (!plugin.isAdmin(event.getPlayer())) event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) interactLookingAt(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.HAND) {
            if (selector.isSelector(event.getRightClicked())) {
                dispatchNpcInteraction(event.getPlayer(), true);
            } else if (webLoginDesk.isNpc(event.getRightClicked())) {
                dispatchNpcInteraction(event.getPlayer(), false);
            }
        }
        if (!plugin.isAdmin(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onAnimation(PlayerAnimationEvent event) {
        if (event.getAnimationType() == PlayerAnimationType.ARM_SWING) interactLookingAt(event.getPlayer());
    }

    /** 2種類のNPCを同じレイで検出し、手前の1体にだけ操作を渡します。 */
    private void interactLookingAt(Player player) {
        Location eye = player.getEyeLocation();
        var hit = player.getWorld().rayTrace(eye, eye.getDirection(),
            Math.max(selector.raycastDistance(), webLoginDesk.raycastDistance()),
            FluidCollisionMode.NEVER, true, 0.3,
            entity -> selector.isSelector(entity) || webLoginDesk.isNpc(entity));
        if (hit == null || hit.getHitEntity() == null) return;
        boolean serverSelector = selector.isSelector(hit.getHitEntity());
        double limit = serverSelector ? selector.raycastDistance() : webLoginDesk.raycastDistance();
        if (hit.getHitPosition().distanceSquared(eye.toVector()) > limit * limit) return;
        dispatchNpcInteraction(player, serverSelector);
    }

    /**
     * 認識したNPCの操作をプレイヤーごとに受け付け、直後の重複イベントを抑止します。
     *
     * @param player NPCを操作したプレイヤー
     * @param serverSelector 接続先選択NPCならtrue、Webログイン受付ならfalse
     */
    private void dispatchNpcInteraction(Player player, boolean serverSelector) {
        UUID playerId = player.getUniqueId();
        long now = nanoTime.getAsLong();
        Long previous = lastNpcInteraction.get(playerId);
        if (previous != null && now - previous < NPC_COOLDOWN_NANOS) return;

        lastNpcInteraction.put(playerId, now);
        if (serverSelector) selector.open(player); else webLoginDesk.requestLoginCode(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBreak(BlockBreakEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlace(BlockPlaceEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBucketFill(PlayerBucketFillEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDrop(PlayerDropItemEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPickup(PlayerPickupItemEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSwap(PlayerSwapHandItemsEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) { cancelUnlessAdmin(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onIgnite(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        if (player == null || !plugin.isAdmin(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Player attacker = event.getDamager() instanceof Player player ? player
            : event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player
                ? player : null;
        if (attacker != null) {
            if (!plugin.isAdmin(attacker)) event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Player player && !plugin.isAdmin(player)) event.setCancelled(true);
    }

    /**
     * 一般プレイヤーへのダメージを無効化し、奈落ダメージ時はスポーン地点へ戻す。
     *
     * @param event エンティティダメージイベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || plugin.isAdmin(player)) return;

        event.setCancelled(true);
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) returnFromVoid(player);
    }

    /**
     * ロビー内の全プレイヤーの空腹値変更をキャンセルして満腹状態を維持します。
     *
     * @param event 空腹値変更イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onFood(FoodLevelChangeEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        event.setCancelled(true);
        keepFoodFull(player);
    }

    /**
     * ロビー内の全プレイヤーの消耗度変更をキャンセルして満腹度の減少を防ぎます。
     *
     * @param event エンティティ消耗度イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onExhaustion(EntityExhaustionEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        event.setCancelled(true);
        keepFoodFull(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onExplosion(EntityExplodeEvent event) {
        Player source = event.getEntity() instanceof TNTPrimed tnt && tnt.getSource() instanceof Player player
            ? player : null;
        if (source == null || !plugin.isAdmin(source)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.setCancelled(true);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        event.getWorld().setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
    }

    private void cancelUnlessAdmin(Player player, org.bukkit.event.Cancellable event) {
        if (!plugin.isAdmin(player)) event.setCancelled(true);
    }

    /**
     * ロビー内プレイヤーの空腹関連状態を満タンへ戻します。
     *
     * @param player 対象プレイヤー
     */
    private static void keepFoodFull(Player player) {
        player.setFoodLevel(20);
        player.setSaturation(20.0F);
        player.setExhaustion(0.0F);
    }

    /**
     * プレイヤーの向きを維持して現在ワールドのスポーン地点へ戻し、落下状態を解除する。
     *
     * @param player 対象プレイヤー
     */
    private void returnFromVoid(Player player) {
        UUID playerId = player.getUniqueId();
        if (!voidReturning.add(playerId)) return;

        Location spawn = spawnWithRotation(player.getWorld().getSpawnLocation(), player.getYaw(), player.getPitch());
        resetFallingState(player);
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                if (!player.isOnline()) return;
                resetFallingState(player);
                player.teleport(spawn, PlayerTeleportEvent.TeleportCause.PLUGIN);
            } finally {
                voidReturning.remove(playerId);
            }
        });
    }

    /**
     * 奈落復帰前の落下距離と移動速度を解除する。
     *
     * @param player 対象プレイヤー
     */
    private static void resetFallingState(Player player) {
        player.setFallDistance(0.0F);
        player.setVelocity(new Vector());
    }

    /**
     * 指定座標がワールドの最低高度を下回っているか判定する。
     *
     * @param minHeight ワールドの最低高度
     * @param y 判定するY座標
     * @return 最低高度を下回っている場合はtrue
     */
    static boolean isBelowWorld(int minHeight, double y) {
        return y < minHeight;
    }

    /**
     * スポーン地点の複製へプレイヤーの向きを設定する。
     *
     * @param spawn スポーン地点
     * @param yaw プレイヤーの水平角度
     * @param pitch プレイヤーの垂直角度
     * @return プレイヤーの向きを反映したスポーン地点
     */
    static Location spawnWithRotation(Location spawn, float yaw, float pitch) {
        Location destination = spawn.clone();
        destination.setYaw(yaw);
        destination.setPitch(pitch);
        return destination;
    }
}
