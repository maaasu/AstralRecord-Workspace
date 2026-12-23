package io.github.maaasu.astralrecordproxy;

import com.google.inject.Inject;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.proxy.player.TabListEntry;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Plugin(id = "astralrecordproxy", name = "AstralRecordProxy", version = "1.11.0",
    dependencies = @Dependency(id = "geyser", optional = true))
public final class AstralRecordProxyPlugin {
    static final long SERVER_METRICS_TTL_NANOS = TimeUnit.SECONDS.toNanos(15L);
    static final int RECOMMENDED_PROTOCOL_VERSION = 777;
    private static final Title.Times VERSION_WARNING_TIMES =
        Title.Times.times(Duration.ofMillis(250L), Duration.ofSeconds(5L), Duration.ofMillis(500L));
    private static final TextColor ASTRALDER_GOLD = TextColor.color(0xB88A43);
    private static final TextColor ASTRALDER_GLOW = TextColor.color(0xFFFAE8);
    private static final String LIFECYCLE_ACTION_JOIN = "join";
    private static final String LIFECYCLE_ACTION_CHANNEL_CONNECT = "channel_connect";
    private static final String LIFECYCLE_ACTION_LEAVE = "leave";
    private static final String RESOURCE_PACK_DENIAL_KEY = "astralrecord.resource_pack.required";
    private static final ZoneId JAPAN_ZONE = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter BAN_EXPIRY_FORMAT =
        DateTimeFormatter.ofPattern("yyyy年M月d日 H:mm").withZone(JAPAN_ZONE);
    private static final MinecraftChannelIdentifier CHANNEL =
        MinecraftChannelIdentifier.from(BackendProtocol.CHANNEL);
    private static final LegacyComponentSerializer LEGACY_SERIALIZER = LegacyComponentSerializer.legacySection();

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private static final long QUEST_HUD_CLEAR_PENDING = Long.MIN_VALUE;
    private static final long QUEST_HUD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);
    private final Map<UUID, Long> questHudUpdates = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerMetadata> metadata = new ConcurrentHashMap<>();
    private final Map<UUID, String> pendingChannelNotifications = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastGameConnectMillis = new ConcurrentHashMap<>();
    private final Set<UUID> pendingGameConnections = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingLogins = ConcurrentHashMap.newKeySet();
    private final Set<UUID> enforcingAccessPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingAccessRecheckPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, NetworkApiClient.BanState> activeBans = new ConcurrentHashMap<>();
    private final AtomicBoolean activeBanRefreshRunning = new AtomicBoolean();
    private final AtomicLong activeBanGeneration = new AtomicLong();
    private final AtomicReference<Set<UUID>> editingPlayers = new AtomicReference<>(Set.of());
    private final Map<UUID, UUID> editAckIds = new ConcurrentHashMap<>();
    private final UUID runtimeSessionId = UUID.randomUUID();
    private final AtomicBoolean editDrainPollRunning = new AtomicBoolean();
    private final AtomicBoolean editDrainFailureLogged = new AtomicBoolean();
    private volatile boolean runtimeRegistered;
    private final Map<String, AtomicInteger> serverReservations = new ConcurrentHashMap<>();
    private final Map<String, ServerMetric> serverMspt = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, PlayerMetadata>> tabDisplayCache = new ConcurrentHashMap<>();
    private final Set<UUID> javaResourcePackLoaded = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean discordPollRunning = new AtomicBoolean();
    private final AtomicLong discordSequence = new AtomicLong();
    private final AtomicReference<String> discordGenerationId = new AtomicReference<>();
    private final AtomicReference<ManagedNetworkSettings> managedSettings = new AtomicReference<>();
    private final AtomicBoolean settingsRefreshRunning = new AtomicBoolean();
    private final AtomicBoolean settingsFailureLogged = new AtomicBoolean();
    private final AtomicBoolean gameRouteFailureLogged = new AtomicBoolean();
    private final AtomicBoolean boostPollRunning = new AtomicBoolean();
    private volatile JsonObject boostSnapshot;
    private volatile long boostEventCursor;
    private volatile boolean boostInitialized;
    private ProxyConfig config;
    private NetworkApiClient api;
    private ScheduledTask tabRefreshTask;
    private ScheduledTask presenceHeartbeatTask;
    private int tabAnimationFrame;

    @Inject
    public AstralRecordProxyPlugin(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        try {
            config = ProxyConfig.load(dataDirectory);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load AstralRecordProxy config", exception);
        }
        if (config.allowInsecureTls()) {
            logger.warn("Network API TLS certificate and host name verification are disabled. Use only in development.");
        }
        api = new NetworkApiClient(config);
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getCommandManager().register(
            proxy.getCommandManager().metaBuilder("server").plugin(this).build(),
            new ServerMenuCommand());
        proxy.getCommandManager().register(
            proxy.getCommandManager().metaBuilder("server-info").plugin(this).build(),
            new ServerInfoCommand());
        ModerationCommands moderationCommands = new ModerationCommands(
            proxy, logger, this::settings, () -> api, () -> activeBans, this::updateActiveBanCache, java.time.Clock.systemUTC());
        proxy.getCommandManager().register(
            proxy.getCommandManager().metaBuilder("kick").plugin(this).build(),
            moderationCommands.kickCommand());
        proxy.getCommandManager().register(
            proxy.getCommandManager().metaBuilder("ban").plugin(this).build(),
            moderationCommands.banCommand());
        proxy.getCommandManager().register(
            proxy.getCommandManager().metaBuilder("unban").plugin(this).build(),
            moderationCommands.unbanCommand());
        proxy.getScheduler().buildTask(this, this::pollChannelBoosts)
            .repeat(Duration.ofSeconds(5)).schedule();
        proxy.getScheduler().buildTask(this, this::pollDiscordChat)
            .repeat(Duration.ofMillis(config.discordPollMillis())).schedule();
        proxy.getScheduler().buildTask(this, this::refreshManagedSettings)
            .repeat(Duration.ofSeconds(config.settingsRefreshSeconds())).schedule();
        proxy.getScheduler().buildTask(this, this::expireQuestHud)
            .repeat(Duration.ofSeconds(1)).schedule();
        proxy.getScheduler().buildTask(this, this::pollEditDrains)
            .repeat(Duration.ofSeconds(1)).schedule();
        proxy.getScheduler().buildTask(this, this::advanceTabAnimation)
            .repeat(Duration.ofMillis(100L)).schedule();
        refreshManagedSettings();
        logger.info("AstralRecordProxy enabled. Waiting for Management DB network settings.");
    }

    /** Web で保存したネットワーク設定のみ使用する。未初期化中は新規参加を受け付けない。 */
    private void refreshManagedSettings() {
        if (!settingsRefreshRunning.compareAndSet(false, true)) return;
        api.getManagedSettings().whenComplete((settings, failure) -> {
            settingsRefreshRunning.set(false);
            if (failure != null) {
                if (NetworkApiClient.isNotFound(failure)) managedSettings.set(null);
                if (settingsFailureLogged.compareAndSet(false, true)) {
                    logger.warn("ネットワーク設定を取得できません。未初期化の場合は Web 管理画面で設定を保存してください。", failure);
                }
                return;
            }
            settingsFailureLogged.set(false);
            ManagedNetworkSettings previous = managedSettings.getAndSet(settings);
            String game = gameServer(settings);
            if (game.isEmpty() || proxy.getServer(game).isEmpty()) {
                if (gameRouteFailureLogged.compareAndSet(false, true)) {
                    logger.warn("Game entry is disabled until routing.gameServer, the Velocity backend and the management settings agree.");
                }
            } else {
                gameRouteFailureLogged.set(false);
            }
            if (previous == null || previous.tabRefreshSeconds() != settings.tabRefreshSeconds()
                || previous.presenceHeartbeatSeconds() != settings.presenceHeartbeatSeconds()) {
                rescheduleManagedTasks(settings);
            }
            boolean settingsChanged = previous == null
                || previous.revision() != settings.revision()
                || !previous.equals(settings);
            refreshActiveBans();
            enforceCurrentServerAccess(settings, settingsChanged);
        });
    }

    /** Management DB設定の周期変更を次回実行から反映する。 */
    private void rescheduleManagedTasks(NetworkSettings settings) {
        if (tabRefreshTask != null) tabRefreshTask.cancel();
        if (presenceHeartbeatTask != null) presenceHeartbeatTask.cancel();
        tabRefreshTask = proxy.getScheduler().buildTask(this, this::refreshTabEntries)
            .repeat(Duration.ofSeconds(settings.tabRefreshSeconds())).schedule();
        presenceHeartbeatTask = proxy.getScheduler().buildTask(this, this::refreshPresence)
            .repeat(Duration.ofSeconds(settings.presenceHeartbeatSeconds())).schedule();
    }

    /** Management DBの有効BAN一覧に含まれる接続済みプレイヤーを切断する。 */
    private void refreshActiveBans() {
        if (!activeBanRefreshRunning.compareAndSet(false, true)) return;
        long generation = activeBanGeneration.get();
        try {
            api.getActiveBans().whenComplete((bans, failure) -> {
                activeBanRefreshRunning.set(false);
                if (failure != null) {
                    if (logger != null) logger.warn("Failed to refresh active network bans", failure);
                    return;
                }
                Map<UUID, NetworkApiClient.BanState> active = new HashMap<>();
                bans.stream().filter(NetworkApiClient.BanState::active)
                    .forEach(ban -> active.put(ban.playerId(), ban));
                synchronized (activeBans) {
                    if (activeBanGeneration.get() != generation) {
                        return;
                    }
                    activeBans.keySet().retainAll(active.keySet());
                    activeBans.putAll(active);
                }
                proxy.getAllPlayers().forEach(player -> {
                    NetworkApiClient.BanState ban = active.get(player.getUniqueId());
                    if (ban != null && !editingPlayers.get().contains(player.getUniqueId())) player.disconnect(banDisconnectReason(
                        ban.indefinite(), ban.expiresAtUtc(), ban.reason(), OffsetDateTime.now()));
                });
            });
        } catch (RuntimeException exception) {
            activeBanRefreshRunning.set(false);
            if (logger != null) logger.warn("Failed to start active network ban refresh", exception);
        }
    }

    private void updateActiveBanCache(NetworkApiClient.BanState state) {
        if (state == null) return;
        synchronized (activeBans) {
            activeBanGeneration.incrementAndGet();
            if (state.active()) activeBans.put(state.playerId(), state);
            else activeBans.remove(state.playerId());
        }
    }

    /** ネットワーク設定の変更や役職制限に応じて、現在接続中のプレイヤーの参加権限を再検証する。 */
    void enforceCurrentServerAccess(ManagedNetworkSettings settings, boolean settingsChanged) {
        if (settings == null || proxy == null || api == null) return;
        for (Player player : proxy.getAllPlayers()) {
            UUID playerId = player.getUniqueId();
            if (editingPlayers.get().contains(playerId)) continue;
            ServerConnection currentConnection = player.getCurrentServer().orElse(null);
            if (currentConnection == null) {
                if (settingsChanged) pendingAccessRecheckPlayers.add(playerId);
                continue;
            }
            String currentServerId = currentConnection.getServerInfo().getName();
            boolean pendingRecheck = pendingAccessRecheckPlayers.contains(playerId);
            if (!shouldCheckOngoingAccess(settings, settingsChanged || pendingRecheck, currentServerId, playerId)) continue;
            if (!enforcingAccessPlayers.add(playerId)) {
                if (settingsChanged) pendingAccessRecheckPlayers.add(playerId);
                continue;
            }
            pendingAccessRecheckPlayers.remove(playerId);
            try {
                verifyOngoingServerAccess(player, currentConnection, currentServerId, settings);
            } catch (RuntimeException exception) {
                enforcingAccessPlayers.remove(playerId);
                pendingAccessRecheckPlayers.add(playerId);
                if (logger != null) {
                    logger.warn("Failed to start ongoing server access verification for {} on {}",
                        player.getUsername(), currentServerId, exception);
                }
            }
        }
    }

    static boolean shouldCheckOngoingAccess(
        NetworkSettings settings,
        boolean forceCheck,
        String currentServerId,
        UUID playerId
    ) {
        if (settings == null || currentServerId == null || currentServerId.isBlank()) return false;
        if (forceCheck) return true;
        return !settings.isDefinitelyAllowedByStaticRoles(currentServerId, playerId);
    }

    private void verifyOngoingServerAccess(
        Player player,
        ServerConnection currentConnection,
        String currentServerId,
        ManagedNetworkSettings settings
    ) {
        UUID playerId = player.getUniqueId();
        api.getAdmission(playerId, currentServerId).whenComplete((admission, failure) -> {
            if (failure != null) {
                enforcingAccessPlayers.remove(playerId);
                pendingAccessRecheckPlayers.add(playerId);
                if (logger != null) {
                    logger.warn("Failed to verify ongoing server access for {} on {}",
                        player.getUsername(), currentServerId, failure);
                }
                return;
            }
            if (!player.isActive() || player.getCurrentServer().orElse(null) != currentConnection) {
                enforcingAccessPlayers.remove(playerId);
                return;
            }
            if (editingPlayers.get().contains(playerId) || "player_editing".equalsIgnoreCase(admission.denyReason())) {
                enforcingAccessPlayers.remove(playerId);
                return;
            }
            if (admission.admitted()) {
                enforcingAccessPlayers.remove(playerId);
                return;
            }
            if (isBanDeny(admission)) {
                enforcingAccessPlayers.remove(playerId);
                player.disconnect(banDisconnectReason(
                    admission.banIndefinite(), admission.banExpiresAtUtc(), admission.banReason(), OffsetDateTime.now()));
                return;
            }
            try {
                evacuateOrDisconnectForPermission(player, currentConnection, currentServerId, settings, admission);
            } catch (RuntimeException exception) {
                enforcingAccessPlayers.remove(playerId);
                pendingAccessRecheckPlayers.add(playerId);
                if (logger != null) {
                    logger.warn("Failed to handle permission evacuation for {} on {}",
                        player.getUsername(), currentServerId, exception);
                }
            }
        });
    }

    private void evacuateOrDisconnectForPermission(
        Player player,
        ServerConnection currentConnection,
        String currentServerId,
        ManagedNetworkSettings settings,
        NetworkApiClient.Admission admission
    ) {
        UUID playerId = player.getUniqueId();
        if (currentServerId.equalsIgnoreCase(settings.lobbyServer())) {
            enforcingAccessPlayers.remove(playerId);
            player.disconnect(permissionDisconnectReason(admission));
            if (logger != null) {
                logger.info("[Access] Disconnected {} ({}) from {} due to {}",
                    player.getUsername(), playerId, currentServerId, admission.denyReason());
            }
            return;
        }
        RegisteredServer lobby = proxy.getServer(settings.lobbyServer()).orElse(null);
        if (lobby == null) {
            enforcingAccessPlayers.remove(playerId);
            player.disconnect(permissionDisconnectReason(admission));
            if (logger != null) {
                logger.info("[Access] Disconnected {} ({}) from {} (lobby unavailable) due to {}",
                    player.getUsername(), playerId, currentServerId, admission.denyReason());
            }
            return;
        }
        api.getAdmission(playerId, settings.lobbyServer()).whenComplete((lobbyAdmission, lobbyFailure) -> {
            if (!player.isActive() || player.getCurrentServer().orElse(null) != currentConnection
                || editingPlayers.get().contains(playerId)) {
                enforcingAccessPlayers.remove(playerId);
                return;
            }
            if (lobbyFailure != null) {
                enforcingAccessPlayers.remove(playerId);
                if (logger != null) {
                    logger.warn("Failed to verify lobby fallback admission for {}; disconnecting from {}",
                        player.getUsername(), currentServerId, lobbyFailure);
                }
                player.disconnect(permissionDisconnectReason(admission));
                return;
            }
            if ("player_editing".equalsIgnoreCase(lobbyAdmission.denyReason())) {
                enforcingAccessPlayers.remove(playerId);
                return;
            }
            if (isBanDeny(lobbyAdmission)) {
                enforcingAccessPlayers.remove(playerId);
                player.disconnect(banDisconnectReason(
                    lobbyAdmission.banIndefinite(), lobbyAdmission.banExpiresAtUtc(),
                    lobbyAdmission.banReason(), OffsetDateTime.now()));
                return;
            }
            if (!lobbyAdmission.admitted()) {
                enforcingAccessPlayers.remove(playerId);
                player.disconnect(permissionDisconnectReason(admission));
                if (logger != null) {
                    logger.info("[Access] Disconnected {} ({}) from {} (lobby denied: {}) due to {}",
                        player.getUsername(), playerId, currentServerId, lobbyAdmission.denyReason(), admission.denyReason());
                }
                return;
            }
            try {
                player.createConnectionRequest(lobby).connect().whenComplete((result, connectFailure) -> {
                    enforcingAccessPlayers.remove(playerId);
                    if (connectFailure == null && result != null && result.isSuccessful()) {
                        player.sendMessage(permissionEvacuationNotice(settings.channelName(currentServerId), admission));
                        if (logger != null) {
                            logger.info("[Access] Evacuated {} ({}) from {} to {} due to {}",
                                player.getUsername(), playerId, currentServerId, settings.lobbyServer(), admission.denyReason());
                        }
                        return;
                    }
                    if (player.isActive()
                        && player.getCurrentServer().orElse(null) == currentConnection
                        && !editingPlayers.get().contains(playerId)) {
                        player.disconnect(permissionDisconnectReason(admission));
                        if (logger != null) {
                            logger.warn("[Access] Failed to evacuate {} ({}) from {} to {}; disconnected instead.",
                                player.getUsername(), playerId, currentServerId, settings.lobbyServer(), connectFailure);
                        }
                    }
                });
            } catch (RuntimeException exception) {
                enforcingAccessPlayers.remove(playerId);
                if (logger != null) {
                    logger.warn("[Access] Failed to request lobby evacuation for {} ({}) from {}",
                        player.getUsername(), playerId, currentServerId, exception);
                }
                if (player.isActive()
                    && player.getCurrentServer().orElse(null) == currentConnection
                    && !editingPlayers.get().contains(playerId)) {
                    player.disconnect(permissionDisconnectReason(admission));
                }
            }
        });
    }

    @Subscribe
    public void onChooseInitialServer(PlayerChooseInitialServerEvent event) {
        NetworkSettings settings = settings();
        if (settings != null) proxy.getServer(settings.lobbyServer()).ifPresent(event::setInitialServer);
    }

    /** Proxyログイン時にManagement DBのBAN・ロビー入場可否を確認する。 */
    @Subscribe
    public EventTask onLogin(LoginEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        pendingLogins.add(playerId);
        NetworkSettings settings = settings();
        if (settings == null) {
            pendingLogins.remove(playerId);
            event.setResult(ResultedEvent.ComponentResult.denied(
                Component.text("認証サーバーに接続できません。しばらくしてから再度お試しください。", NamedTextColor.RED)));
            return EventTask.async(() -> { });
        }
        return EventTask.withContinuation(continuation -> api.getAdmission(
            playerId, settings.lobbyServer()).whenComplete((admission, failure) -> {
                if (failure != null) {
                    pendingLogins.remove(playerId);
                    event.setResult(ResultedEvent.ComponentResult.denied(editingPlayers.get().contains(playerId)
                        ? editingDisconnectReason()
                        : Component.text("認証サーバーに接続できません。しばらくしてから再度お試しください。",
                            NamedTextColor.RED)));
                } else if (editingPlayers.get().contains(playerId) || !admission.admitted()) {
                    if ("player_editing".equalsIgnoreCase(admission.denyReason())) markEditing(playerId);
                    pendingLogins.remove(playerId);
                    event.setResult(ResultedEvent.ComponentResult.denied(
                        editingPlayers.get().contains(playerId) ? editingDisconnectReason() : admissionDenyComponent(admission)));
                }
                continuation.resume();
            }));
    }

    @Subscribe
    public EventTask onServerPreConnect(ServerPreConnectEvent event) {
        if (editingPlayers.get().contains(event.getPlayer().getUniqueId())) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return EventTask.async(() -> { });
        }
        NetworkSettings settings = settings();
        if (settings == null) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return EventTask.async(() -> { });
        }
        String target = event.getOriginalServer().getServerInfo().getName();
        ServerConnection source = event.getPlayer().getCurrentServer().orElse(null);
        UUID playerId = event.getPlayer().getUniqueId();
        if (!allowsPreConnect(settings, source, target, playerId)) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return EventTask.async(() -> { });
        }
        return EventTask.withContinuation(continuation -> api.getAdmission(playerId, target)
            .whenComplete((admission, failure) -> {
                boolean editing = failure == null && "player_editing".equalsIgnoreCase(admission.denyReason());
                if (editing) markEditing(playerId);
                if (event.getPlayer().getCurrentServer().orElse(null) != source
                    || !allowsPreConnect(settings(), source, target, playerId)) {
                    event.setResult(ServerPreConnectEvent.ServerResult.denied());
                } else if (failure != null || !admission.admitted() || editingPlayers.get().contains(playerId)) {
                    event.setResult(ServerPreConnectEvent.ServerResult.denied());
                    if (event.getPlayer().getCurrentServer().isPresent()) {
                        event.getPlayer().sendMessage(editingPlayers.get().contains(playerId)
                            ? editingDisconnectReason()
                            : failure == null ? admissionDenyComponent(admission)
                                : Component.text("認証サーバーに接続できません。", NamedTextColor.RED));
                    }
                }
                continuation.resume();
            }));
    }

    /** 権限確認を通った実際のRPG接続先について、統合版のパック適用を確認します。 */
    @Subscribe(priority = Short.MIN_VALUE)
    public void onRequiredBedrockPack(ServerPreConnectEvent event) {
        NetworkSettings settings = settings();
        RegisteredServer target = event.getResult().getServer().orElse(null);
        if (settings == null || target == null) return;
        String actualTarget = target.getServerInfo().getName();
        var source = event.getPlayer().getCurrentServer().orElse(null);
        // 別イベントで選択先が変更されても、認証済みの許可先以外へは進めない。
        if (!actualTarget.equalsIgnoreCase(event.getOriginalServer().getServerInfo().getName())
            || !allowsPreConnect(settings, source, actualTarget, event.getPlayer().getUniqueId())) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            return;
        }
        if (!SingleGameRoute.isGameTarget(actualTarget, gameServer(settings)) || !proxy.getPluginManager().isLoaded("geyser")) return;
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        if (GeyserPackCapabilities.isBedrockConnection(playerId)
            && !GeyserPackCapabilities.hasRequiredResourcePack(playerId)) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            player.disconnect(Component.text(
                "サーバーが配布する統合版のリソースパックを確認できませんでした。"
                    + "\nしばらくしてから再接続し、パックのダウンロードを許可してください。"
                    + "\n同じ画面が表示される場合は、サーバー管理者にお問い合わせください。",
                NamedTextColor.RED));
        }
    }

    @Subscribe
    public void onKickedFromServer(KickedFromServerEvent event) {
        Component packDenial = event.getServerKickReason().filter(AstralRecordProxyPlugin::isResourcePackDenial)
            .orElse(null);
        if (packDenial != null) {
            event.setResult(KickedFromServerEvent.DisconnectPlayer.create(packDenial));
            return;
        }
        NetworkSettings settings = settings();
        if (settings == null) {
            event.setResult(KickedFromServerEvent.DisconnectPlayer.create(
                Component.text("認証サーバーに接続できません。", NamedTextColor.RED)));
            return;
        }
        String kickedServer = event.getServer().getServerInfo().getName();
        if (kickedServer.equalsIgnoreCase(settings.lobbyServer())) {
            Component reason = event.getServerKickReason().orElse(
                Component.text("ロビーサーバーへ接続できません。", NamedTextColor.RED));
            event.setResult(KickedFromServerEvent.DisconnectPlayer.create(reason));
            return;
        }
        proxy.getServer(settings.lobbyServer()).ifPresentOrElse(
            lobby -> event.setResult(KickedFromServerEvent.RedirectPlayer.create(
                lobby, Component.text("ロビーへ移動しました。", NamedTextColor.YELLOW))),
            () -> event.setResult(KickedFromServerEvent.DisconnectPlayer.create(
                Component.text("ロビーサーバーへ接続できません。", NamedTextColor.RED))));
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        if (event.getPreviousServer().isPresent() && proxy.getPluginManager().isLoaded("geyser")) {
            GeyserHeldWeaponReset.reset(event.getPlayer().getUniqueId());
            clearQuestHud(event.getPlayer().getUniqueId());
        }
        pendingLogins.remove(event.getPlayer().getUniqueId());
        NetworkSettings settings = settings();
        if (settings == null) return;
        Player player = event.getPlayer();
        String serverId = event.getServer().getServerInfo().getName();
        pendingChannelNotifications.remove(player.getUniqueId());
        metadata.compute(player.getUniqueId(), (ignored, current) -> {
            if (current == null) {
                return lobbyMetadata(player, serverId);
            }
            return current.withServer(serverId, settings.channelName(serverId));
        });
        if (settings.isGameServer(serverId)) {
            lastGameConnectMillis.put(player.getUniqueId(), System.currentTimeMillis());
        }
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        NetworkSettings settings = settings();
        if (settings == null) return;
        UUID playerId = event.getPlayer().getUniqueId();
        String playerName = event.getPlayer().getUsername();
        String currentServer = event.getPlayer().getCurrentServer()
            .map(connection -> connection.getServerInfo().getName()).orElse(settings.lobbyServer());
        String previousServer = event.getPreviousServer() == null
            ? null : event.getPreviousServer().getServerInfo().getName();
        LifecycleNotification notification = lifecycleNotification(playerName, previousServer, currentServer, settings);
        if (notification != null && settings.isGameServer(currentServer)
            && !settings.isDiscordSourceServerExcluded(currentServer)) {
            pendingChannelNotifications.put(playerId, currentServer);
        }
        if (notification != null) {
            api.publishLifecycleMessage(
                currentServer, playerId, playerName, notification.action(), notification.message())
                .exceptionally(failure -> {
                    logger.warn("Failed to publish player lifecycle message", failure);
                    return null;
                });
        }
        if (event.getPreviousServer() != null
            && settings.isGameServer(event.getPreviousServer().getServerInfo().getName())) {
            lastGameConnectMillis.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
        }
        refreshTabEntries();
        proxy.getScheduler().buildTask(this, this::refreshTabEntries)
            .delay(Duration.ofSeconds(1L))
            .schedule();
        if (event.getPreviousServer() == null) {
            warnIfBelowRecommendedVersion(event.getPlayer());
        }
    }

    private void warnIfBelowRecommendedVersion(Player player) {
        if (!isBelowRecommendedVersion(player.getProtocolVersion(), isBedrockPlayer(player.getUniqueId()))) return;
        proxy.getScheduler().buildTask(this, () -> {
            if (player.isActive()) player.showTitle(versionWarningTitle());
        }).delay(Duration.ofSeconds(1L)).schedule();
    }

    static boolean isBelowRecommendedVersion(ProtocolVersion protocolVersion, boolean bedrockConnection) {
        return protocolVersion != null
            && !protocolVersion.isUnknown()
            && isBelowRecommendedProtocol(protocolVersion.getProtocol(), bedrockConnection);
    }

    static boolean isBelowRecommendedProtocol(int protocol, boolean bedrockConnection) {
        return !bedrockConnection && protocol < RECOMMENDED_PROTOCOL_VERSION;
    }

    static Title versionWarningTitle() {
        return Title.title(
            Component.text("MCバージョンが不足しています", NamedTextColor.RED, TextDecoration.BOLD),
            Component.text("バージョン 26.3 が推奨されています", NamedTextColor.YELLOW),
            VERSION_WARNING_TIMES);
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        questHudUpdates.remove(event.getPlayer().getUniqueId());
        pendingLogins.remove(event.getPlayer().getUniqueId());
        enforcingAccessPlayers.remove(event.getPlayer().getUniqueId());
        pendingAccessRecheckPlayers.remove(event.getPlayer().getUniqueId());
        javaResourcePackLoaded.remove(event.getPlayer().getUniqueId());
        NetworkSettings settings = settings();
        if (settings == null) return;
        UUID playerId = event.getPlayer().getUniqueId();
        pendingChannelNotifications.remove(playerId);
        String currentServer = event.getPlayer().getCurrentServer()
            .map(connection -> connection.getServerInfo().getName())
            .orElseGet(() -> {
                PlayerMetadata current = metadata.get(playerId);
                return current == null ? null : current.serverId();
            });
        LifecycleNotification notification = disconnectNotification(
            event.getPlayer().getUsername(), currentServer, settings);
        if (notification != null) {
            api.publishLifecycleMessage(
                currentServer, playerId, event.getPlayer().getUsername(), notification.action(), notification.message())
                .exceptionally(failure -> {
                    logger.warn("Failed to publish player disconnect message", failure);
                    return null;
                });
        }
        boolean disconnectedFromGame = event.getPlayer().getCurrentServer()
            .map(connection -> settings.isGameServer(connection.getServerInfo().getName()))
            .orElseGet(() -> {
                PlayerMetadata current = metadata.get(playerId);
                return current != null && settings.isGameServer(current.serverId());
            });
        if (disconnectedFromGame) {
            lastGameConnectMillis.put(playerId, System.currentTimeMillis());
        }
        metadata.remove(playerId);
        removeDisconnectedTabEntry(playerId);
        api.removePlayer(playerId).exceptionally(failure -> {
            logger.warn("Failed to remove player presence for {}", playerId, failure);
            return null;
        });
    }

    /**
     * 切断者のTabキャッシュとentryを、全体同期と同じ排他境界で削除します。
     *
     * @param playerId 切断したプレイヤーUUID
     */
    private synchronized void removeDisconnectedTabEntry(UUID playerId) {
        tabDisplayCache.remove(playerId);
        tabDisplayCache.values().forEach(cache -> cache.remove(playerId));
        removeTabEntryFromAllViewers(proxy.getAllPlayers(), playerId);
    }

    /** Velocityへ届いたプレイヤー起点コマンドをbackendへの転送前に監視表示する。 */
    @Subscribe
    public void onCommandExecute(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player player)
            || event.getInvocationInfo().source() != CommandExecuteEvent.Source.PLAYER
            || event.getCommand().isBlank()) {
            return;
        }
        String sourceServerId = player.getCurrentServer()
            .map(server -> server.getServerInfo().getName())
            .orElse("proxy");
        broadcastCommandMonitor(sourceServerId, player, "/" + event.getCommand());
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) {
            return;
        }
        try {
            BackendProtocol.Incoming incoming = BackendProtocol.decode(event.getData());
            if (incoming instanceof BackendProtocol.BedrockQuestHud hud) {
                if (proxy.getPluginManager().isLoaded("geyser")) forwardQuestHud(connection, hud.text());
                return;
            }
            if (incoming instanceof BackendProtocol.BedrockSkillMenu menu) {
                openBedrockSkillMenu(connection, menu);
                return;
            }
            NetworkSettings settings = settings();
            if (settings == null) return;
            if (incoming instanceof BackendProtocol.Connect connect) {
                requestConnectionWithAdmission(connection.getPlayer(), connection, connect.targetServer());
            } else if (incoming instanceof BackendProtocol.Metadata update) {
                if (!connection.getPlayer().getUniqueId().equals(update.playerId())) {
                    return;
                }
                String sourceServer = connection.getServerInfo().getName();
                String currentServer = connection.getPlayer().getCurrentServer()
                    .map(current -> current.getServerInfo().getName())
                    .orElse(null);
                if (!isCurrentBackend(currentServer, sourceServer)) {
                    return;
                }
                metadata.put(update.playerId(), new PlayerMetadata(
                    update.playerId(), update.mcid(), sourceServer, update.channel(), update.displayName(),
                    update.level(), update.className(), update.afk(), update.permission(),
                    update.classLevelMax(), update.accountNameOnly(), update.vipTier(), update.playerLevel()));
                if (proxy.getPluginManager().isLoaded("geyser")) {
                    if (GeyserPackCapabilities.hasChallengeCountdown(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.challengeCountdownReady());
                    }
                    if (GeyserPackCapabilities.hasDungeonClearSound(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.dungeonClearSoundReady());
                    }
                    if (GeyserPackCapabilities.hasMobOverhead(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.mobOverheadReady());
                    }
                    if (GeyserPackCapabilities.hasStellaMapTableV3(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.stellaMapTableV3Ready());
                    } else if (GeyserPackCapabilities.hasStellaMapTableV2(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.stellaMapTableReady());
                    }
                    if (GeyserPackCapabilities.hasLevelUpSounds(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.levelUpSoundsReady());
                    }
                    if (GeyserPackCapabilities.hasGameplaySounds(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.gameplaySoundsReady());
                    }
                    if (GeyserPackCapabilities.hasSkillTooltips(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.skillTooltipsReady());
                    }
                    if (GeyserPackCapabilities.hasVerifiedItemTooltips(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.verifiedItemTooltipsReady());
                        // 旧RPGにも検証済みの接続を通知します。
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.itemTooltipsReady());
                    }
                    if (GeyserPackCapabilities.hasSkillEffectsV2(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.skillEffectsV2Ready());
                    }
                    if (GeyserPackCapabilities.hasWeaponAttackProjectiles(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.weaponAttackProjectilesReady());
                    }
                    if (GeyserPackCapabilities.hasFishingVisuals(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.fishingReady());
                    }
                    if (GeyserPackCapabilities.hasSelenea(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.seleneaReady());
                    }
                    if (GeyserPackCapabilities.hasArchmagePhoenix(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.archmagePhoenixReady());
                    }
                    if (GeyserPackCapabilities.hasNyxeron(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.nyxeronReady());
                    }
                    if (GeyserPackCapabilities.hasCombatRewardPlaque(update.playerId())) {
                        if (GeyserPackCapabilities.hasCombatRewardPlaqueWidth(update.playerId())) {
                            connection.sendPluginMessage(CHANNEL, BackendProtocol.combatRewardPlaqueWidthReady());
                        }
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.combatRewardPlaqueReady());
                        if (GeyserPackCapabilities.hasCombatRewardPlaqueTiming(update.playerId())) {
                            connection.sendPluginMessage(CHANNEL, BackendProtocol.combatRewardPlaqueTimingReady());
                        }
                    }
                    if (connection.getPlayer().getCurrentServer().filter(current -> current == connection).isPresent()
                        && GeyserPackCapabilities.hasQuestHud(update.playerId())) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.bedrockQuestHudReady());
                    }
                    String actionRingHudRevision = GeyserPackCapabilities.actionRingHudRevision(update.playerId());
                    if (actionRingHudRevision != null) {
                        connection.sendPluginMessage(CHANNEL, BackendProtocol.actionRingHudReady(actionRingHudRevision));
                    }
                }
                if (pendingChannelNotifications.remove(update.playerId(), sourceServer)) {
                    broadcastChannelConnection(connection.getPlayer(), sourceServer, settings);
                }
                refreshTabEntries();
            } else if (incoming instanceof BackendProtocol.Chat chat) {
                if (!connection.getPlayer().getUniqueId().equals(chat.playerId())) {
                    return;
                }
                String sourceServerId = connection.getServerInfo().getName();
                String currentServerId = connection.getPlayer().getCurrentServer()
                    .map(current -> current.getServerInfo().getName()).orElse(null);
                if (!isCurrentBackend(currentServerId, sourceServerId)) {
                    return;
                }
                dispatchMinecraftChat(
                    sourceServerId,
                    settings,
                    () -> broadcastMinecraftChat(sourceServerId, chat),
                    () -> api.publishMinecraftChat(chat, sourceServerId).exceptionally(failure -> {
                        logger.warn("Failed to relay Minecraft chat to API", failure);
                        return null;
                    }));
            } else if (incoming instanceof BackendProtocol.ServerMetrics metrics
                && Double.isFinite(metrics.mspt()) && metrics.mspt() >= 0.0D) {
                serverMspt.put(
                    connection.getServerInfo().getName().toLowerCase(Locale.ROOT),
                    new ServerMetric(metrics.mspt(), System.nanoTime()));
            } else if (incoming instanceof BackendProtocol.PrivateChat privateChat
                && connection.getPlayer().getUniqueId().equals(privateChat.playerId())) {
                String sourceServerId = connection.getServerInfo().getName();
                String currentServerId = connection.getPlayer().getCurrentServer()
                    .map(current -> current.getServerInfo().getName()).orElse(null);
                if (!isCurrentBackend(currentServerId, sourceServerId)) {
                    return;
                }
                broadcastPrivateChat(sourceServerId, privateChat);
            } else if (incoming instanceof BackendProtocol.DirectMessage directMessage
                && connection.getPlayer().getUniqueId().equals(directMessage.playerId())) {
                String sourceServerId = connection.getServerInfo().getName();
                String currentServerId = connection.getPlayer().getCurrentServer()
                    .map(current -> current.getServerInfo().getName())
                    .orElse(null);
                if (!isCurrentBackend(currentServerId, sourceServerId)) {
                    return;
                }
                deliverDirectMessage(sourceServerId, connection.getPlayer(), directMessage);
            }
        } catch (RuntimeException | IOException exception) {
            logger.warn("Rejected malformed AstralRecord plugin message", exception);
        }
    }

    private void openBedrockSkillMenu(ServerConnection connection, BackendProtocol.BedrockSkillMenu menu) {
        if (!isCurrentSkillMenuConnection(connection)) {
            return;
        }
        if (proxy.getPluginManager().isLoaded("geyser")) {
            try {
                if (GeyserSkillMenu.open(connection.getPlayer().getUniqueId(), menu.labels(),
                    index -> sendBedrockSkillMenuResult(connection, menu.token(), index))) {
                    return;
                }
            } catch (RuntimeException | LinkageError exception) {
                logger.warn("Could not open Bedrock skill menu", exception);
            }
        }
        sendBedrockSkillMenuResult(connection, menu.token(), BackendProtocol.SKILL_MENU_NO_SELECTION);
    }

    private void sendBedrockSkillMenuResult(ServerConnection connection, UUID token, int index) {
        if (isCurrentSkillMenuConnection(connection)) {
            connection.sendPluginMessage(CHANNEL, BackendProtocol.bedrockSkillMenuResult(token, index));
        }
    }

    private boolean isCurrentSkillMenuConnection(ServerConnection connection) {
        Player player = connection.getPlayer();
        return player.isActive()
            && proxy.getPlayer(player.getUniqueId()).orElse(null) == player
            && player.getCurrentServer().orElse(null) == connection;
    }

    /**
     * network有効なRPGのメタデータ到着後、接続通知を各backendのプレイヤーへ一度だけ送ります。
     * 受信先のDiscord除外設定は適用せず、Devチャンネルにも公開チャンネルの通知を届けます。
     *
     * @param player 接続したプレイヤー
     * @param serverId 接続先backend名
     * @param settings 現在のネットワーク設定
     */
    private void broadcastChannelConnection(Player player, String serverId, NetworkSettings settings) {
        if (settings.isDiscordSourceServerExcluded(serverId)) return;
        byte[] payload = BackendProtocol.channelConnection(player.getUsername(), settings.channelName(serverId));
        for (Player recipient : proxy.getAllPlayers()) {
            recipient.getCurrentServer().ifPresent(connection -> connection.sendPluginMessage(CHANNEL, payload));
        }
    }

    /**
     * MinecraftチャットはProxy内へ常に配信し、Discord中継だけ送信元backend設定で制御する。
     */
    static void dispatchMinecraftChat(
        String sourceServerId,
        NetworkSettings config,
        Runnable minecraftBroadcast,
        Runnable discordRelay
    ) {
        minecraftBroadcast.run();
        if (!config.isDiscordSourceServerExcluded(sourceServerId)) {
            discordRelay.run();
        }
    }

    /**
     * Proxy接続またはbackend切替のDiscord通知本文を生成する。
     *
     * @param playerName プレイヤー名
     * @param previousServer 切替元backend。初回接続ではnull
     * @param currentServer 接続先backend
     * @param config Proxy設定
     * @return 通知本文。通知対象外ならnull
     */
    static String lifecycleMessage(String playerName, String previousServer, String currentServer, NetworkSettings config) {
        LifecycleNotification notification = lifecycleNotification(playerName, previousServer, currentServer, config);
        return notification == null ? null : notification.message();
    }

    /**
     * Proxy接続またはbackend切替のDiscord通知を、本文とアクション種別の組で生成する。
     *
     * @param playerName プレイヤー名
     * @param previousServer 切替元backend。初回接続ではnull
     * @param currentServer 接続先backend
     * @param config Proxy設定
     * @return 通知本文とアクション種別。通知対象外ならnull
     */
    static LifecycleNotification lifecycleNotification(
        String playerName, String previousServer, String currentServer, NetworkSettings config
    ) {
        if (previousServer == null) {
            return currentServer == null ? null
                : new LifecycleNotification(LIFECYCLE_ACTION_JOIN, playerName + "さんがサーバーに参加しました");
        }
        if (currentServer == null || config.isDiscordSourceServerExcluded(currentServer)) return null;
        if (previousServer.equalsIgnoreCase(currentServer)
            || config.isDiscordSourceServerExcluded(previousServer)) return null;
        return new LifecycleNotification(
            LIFECYCLE_ACTION_CHANNEL_CONNECT,
            playerName + "さんが" + config.channelName(previousServer)
                + "から" + config.channelName(currentServer) + "へ接続しました");
    }

    /**
     * Proxyからの実切断のDiscord通知本文を生成する。
     *
     * @param playerName プレイヤー名
     * @param currentServer 切断元backend
     * @param config Proxy設定
     * @return 通知本文。通知対象外ならnull
     */
    static String disconnectMessage(String playerName, String currentServer, NetworkSettings config) {
        LifecycleNotification notification = disconnectNotification(playerName, currentServer, config);
        return notification == null ? null : notification.message();
    }

    /**
     * Proxyからの実切断のDiscord通知を、本文とアクション種別の組で生成する。
     *
     * @param playerName プレイヤー名
     * @param currentServer 切断元backend
     * @param config Proxy設定
     * @return 通知本文とアクション種別。通知対象外ならnull
     */
    static LifecycleNotification disconnectNotification(
        String playerName, String currentServer, NetworkSettings config
    ) {
        if (currentServer == null || config.isDiscordSourceServerExcluded(currentServer)) return null;
        return new LifecycleNotification(LIFECYCLE_ACTION_LEAVE, playerName + "さんがサーバーから退出しました");
    }

    /** backend切替の直前にManagement DBのBAN・サーバー入場権限を再照会する。 */
    private void requestConnectionWithAdmission(Player player, ServerConnection source, String targetServer) {
        if (editingPlayers.get().contains(player.getUniqueId())) {
            player.sendMessage(editingDisconnectReason());
            return;
        }
        if (player.getCurrentServer().orElse(null) != source) return;
        if (!allowsRoute(settings(), source, targetServer)) {
            player.sendMessage(Component.text("この接続先は利用できません。ゲームに入るにはロビーをご利用ください。", NamedTextColor.YELLOW));
            return;
        }
        api.getAdmission(player.getUniqueId(), targetServer).whenComplete((admission, failure) -> {
            if (player.getCurrentServer().orElse(null) != source || !allowsRoute(settings(), source, targetServer)) return;
            if (failure != null) {
                player.sendMessage(Component.text("認証サーバーに接続できません。しばらくしてから再度お試しください。", NamedTextColor.RED));
                return;
            }
            if ("player_editing".equalsIgnoreCase(admission.denyReason())) {
                markEditing(player.getUniqueId());
            }
            if (editingPlayers.get().contains(player.getUniqueId()) || !admission.admitted()) {
                Component reason = editingPlayers.get().contains(player.getUniqueId())
                    ? editingDisconnectReason() : admissionDenyComponent(admission);
                if (!editingPlayers.get().contains(player.getUniqueId()) && isBanDeny(admission)) {
                    player.disconnect(reason);
                } else {
                    player.sendMessage(reason);
                }
                return;
            }
            requestConnection(player, source, targetServer, admission.permission(), admission.hasActiveVip());
        });
    }

    private boolean allowsRoute(NetworkSettings settings, ServerConnection source, String target) {
        return SingleGameRoute.allows(source == null ? null : source.getServerInfo().getName(),
            target, settings, gameServer(settings), devServer());
    }

    private boolean allowsPreConnect(NetworkSettings settings, ServerConnection source, String target, UUID playerId) {
        return SingleGameRoute.allowsPreConnect(source == null ? null : source.getServerInfo().getName(),
            target, settings, gameServer(settings), devServer(), pendingGameConnections.contains(playerId));
    }

    private String gameServer(NetworkSettings settings) {
        return SingleGameRoute.gameServer(settings, config == null ? "" : config.gameServer());
    }

    private String devServer() {
        return config == null || config.devServer() == null ? "" : config.devServer().trim();
    }

    private void requestConnection(Player player, ServerConnection source, String targetServer, int permission, boolean activeVip) {
        NetworkSettings settings = settings();
        if (player.getCurrentServer().orElse(null) != source || !allowsRoute(settings, source, targetServer)) return;
        String dev = devServer();
        boolean isDevTarget = SingleGameRoute.isGameTarget(targetServer, dev);
        RegisteredServer target = proxy.getServer(targetServer).orElse(null);
        if (target == null) {
            player.sendMessage(Component.text("接続先サーバーが見つかりません。", NamedTextColor.RED));
            return;
        }
        if (SingleGameRoute.isGameTarget(targetServer, gameServer(settings)) || isDevTarget) {
            long remaining = cooldownRemaining(player.getUniqueId());
            if (remaining > 0L) {
                player.sendMessage(Component.text("再接続まで " + remaining + " 秒お待ちください。", NamedTextColor.YELLOW));
                return;
            }
            if (!pendingGameConnections.add(player.getUniqueId())) {
                player.sendMessage(Component.text("サーバーへ接続中です。", NamedTextColor.YELLOW));
                return;
            }
            ProxyConfig.ServerCapacity capacity = settings.capacity(targetServer);
            int connectionLimit = capacity.limitFor(permission, activeVip);
            if (connectionLimit > 0 && !reserveServerSlot(targetServer, target, connectionLimit)) {
                pendingGameConnections.remove(player.getUniqueId());
                player.sendMessage(Component.text("ゲームサーバーは満員です。", NamedTextColor.YELLOW));
                return;
            }
            connectToGameServer(player, target, targetServer, connectionLimit > 0);
            return;
        }
        player.createConnectionRequest(target).connect().thenAccept(result -> {
            if (!result.isSuccessful()) {
                player.sendMessage(Component.text("サーバーへの接続に失敗しました。", NamedTextColor.RED));
            }
        });
    }

    /** ロビーからの最高権限用の /server コマンドには、正規ゲームまたは dev サーバーへの接続を許可する。 */
    private void requestAuthorityServerCommand(Player player, String requestedTarget) {
        NetworkSettings settings = settings();
        if (settings == null) {
            player.sendMessage(Component.text("認証サーバーに接続できません。", NamedTextColor.RED));
            return;
        }
        String game = gameServer(settings);
        String dev = devServer();
        String resolvedTarget = SingleGameRoute.isGameTarget(requestedTarget, game) ? game
            : SingleGameRoute.isGameTarget(requestedTarget, dev) ? dev : "";
        if (!settings.isServerAuthority(player.getUniqueId()) || resolvedTarget.isEmpty()) {
            player.sendMessage(Component.text("ゲームへの接続はロビーで /server を使用してください。", NamedTextColor.YELLOW));
            return;
        }
        ServerConnection source = player.getCurrentServer().orElse(null);
        if (!allowsRoute(settings, source, resolvedTarget)) {
            player.sendMessage(Component.text("ロビーへ戻るには /lobby を使用してください。", NamedTextColor.YELLOW));
            return;
        }
        requestConnectionWithAdmission(player, source, resolvedTarget);
    }

    private void connectToGameServer(
        Player player,
        RegisteredServer target,
        String targetServer,
        boolean reserved
    ) {
        player.createConnectionRequest(target).connect().whenComplete((result, failure) -> {
            if (reserved) releaseServerSlot(targetServer);
            pendingGameConnections.remove(player.getUniqueId());
            if (failure == null && result != null && result.isSuccessful()) {
                lastGameConnectMillis.put(player.getUniqueId(), System.currentTimeMillis());
                return;
            }
            if (result != null) {
                Component packDenial = result.getReasonComponent().filter(AstralRecordProxyPlugin::isResourcePackDenial)
                    .orElse(null);
                if (packDenial != null) {
                    player.disconnect(packDenial);
                    return;
                }
            }
            player.sendMessage(Component.text("サーバーへの接続に失敗しました。", NamedTextColor.RED));
        });
    }

    static boolean isResourcePackDenial(Component reason) {
        return reason instanceof TranslatableComponent translated
            && RESOURCE_PACK_DENIAL_KEY.equals(translated.key());
    }

    private boolean reserveServerSlot(String serverId, RegisteredServer server, int capacity) {
        AtomicInteger reservations = serverReservations.computeIfAbsent(
            serverId.toLowerCase(Locale.ROOT), ignored -> new AtomicInteger());
        while (true) {
            int current = reservations.get();
            if (server.getPlayersConnected().size() + current >= capacity) return false;
            if (reservations.compareAndSet(current, current + 1)) return true;
        }
    }

    private void releaseServerSlot(String serverId) {
        AtomicInteger reservations = serverReservations.get(serverId.toLowerCase(Locale.ROOT));
        if (reservations != null) reservations.updateAndGet(value -> Math.max(0, value - 1));
    }

    private long cooldownRemaining(UUID playerId) {
        NetworkSettings settings = settings();
        if (settings == null) return 0L;
        Long last = lastGameConnectMillis.get(playerId);
        if (last == null) return 0L;
        long remaining = cooldownRemainingSeconds(
            last, System.currentTimeMillis(), settings.transferCooldownSeconds());
        if (remaining == 0L) lastGameConnectMillis.remove(playerId, last);
        return remaining;
    }

    /** 最終RPG接続時刻から再接続クールタイムの残秒を算出する。 */
    static long cooldownRemainingSeconds(long lastConnectMillis, long nowMillis, long cooldownSeconds) {
        long expiresAt = lastConnectMillis + TimeUnit.SECONDS.toMillis(cooldownSeconds);
        return Math.max(0L, (expiresAt - nowMillis + 999L) / 1000L);
    }

    private void sendOpenMenu(Player player) {
        NetworkSettings settings = settings();
        if (settings == null) return;
        player.getCurrentServer().ifPresent(connection -> {
            if (!connection.getServerInfo().getName().equalsIgnoreCase(settings.lobbyServer())
                || !connection.sendPluginMessage(CHANNEL, BackendProtocol.openMenu())) {
                player.sendMessage(Component.text("ゲーム参加画面を開けませんでした。", NamedTextColor.RED));
            }
        });
    }

    private void broadcastMinecraftChat(String sourceServerId, BackendProtocol.Chat chat) {
        PlayerMetadata sender = chatMetadata(metadata.get(chat.playerId()), sourceServerId, chat.displayName());
        int frame = messageFrame();
        Component message = sender == null
            ? Component.text("[" + chat.channel() + "] " + chat.displayName(), NamedTextColor.WHITE)
            : tabDisplayName(sender, frame);
        message = message
            .append(Component.text(": ", NamedTextColor.WHITE))
            .append(chatBodyComponent(chat.original(), chat.converted()));
        Component completedMessage = message;
        proxy.getAllPlayers().forEach(player -> player.sendMessage(completedMessage));
    }

    /**
     * チャットの送信元とアカウント表示名に対応するメタデータだけを採用します。
     * @param value 現在キャッシュされているメタデータ。未受信時はnull
     * @param sourceServerId パケットを受信したbackendの識別子
     * @param displayName パケットに含まれる発言時のアカウント表示名
     * @return 同じbackend・アカウントの値。移動・切替後の値ならnull
     */
    static PlayerMetadata chatMetadata(PlayerMetadata value, String sourceServerId, String displayName) {
        return value != null && isCurrentBackend(value.serverId(), sourceServerId)
            && java.util.Objects.equals(value.displayName(), displayName) ? value : null;
    }

    /** Proxy最高権限UUIDに一致するプレイヤーだけへコマンド監視を配信し、入力者本人を除外する。 */
    void broadcastCommandMonitor(String sourceServerId, Player sender, String command) {
        NetworkSettings settings = settings();
        if (settings == null) return;
        UUID senderId = sender.getUniqueId();
        PlayerMetadata senderMetadata = metadata.get(senderId);
        Component senderName = senderMetadata != null
            && senderMetadata.serverId().equalsIgnoreCase(sourceServerId)
            ? tabDisplayName(senderMetadata, messageFrame())
            : Component.text(sender.getUsername(), NamedTextColor.YELLOW);
        Component message = Component.text(
                "[監視] [コマンド] ", NamedTextColor.DARK_GRAY)
            .append(senderName)
            .append(Component.text(": ", NamedTextColor.YELLOW))
            .append(Component.text(command, NamedTextColor.WHITE));
        proxy.getAllPlayers().stream()
            .filter(player -> settings.isServerAuthority(player.getUniqueId()))
            .filter(player -> !player.getUniqueId().equals(senderId))
            .forEach(player -> player.sendMessage(message));
    }

    /** Proxy最高権限UUIDだけへ監視を配信し、DMの人物ラベルはアカウント表示名だけにする。 */
    void broadcastPrivateChat(String sourceServerId, BackendProtocol.PrivateChat chat) {
        NetworkSettings settings = settings();
        if (settings == null) return;
        PlayerMetadata senderMetadata = chatMetadata(
            metadata.get(chat.playerId()), sourceServerId, chat.senderName());
        int frame = messageFrame();
        Component message = Component.text("[監視] [" + settings.channelName(sourceServerId) + "] ", NamedTextColor.DARK_GRAY);
        if ("direct".equalsIgnoreCase(chat.type())) {
            Component targetLabel = chat.participantIds().stream()
                .filter(id -> !id.equals(chat.playerId()))
                .map(id -> chatMetadata(metadata.get(id), sourceServerId, chat.targetName()))
                .filter(java.util.Objects::nonNull)
                .map(value -> accountDisplayName(value, frame)).findFirst()
                .orElse(Component.text(chat.targetName(), NamedTextColor.LIGHT_PURPLE));
            message = message.append(Component.text("[DM] ", NamedTextColor.LIGHT_PURPLE))
                .append(senderMetadata != null
                    ? accountDisplayName(senderMetadata, frame)
                    : Component.text(chat.senderName(), NamedTextColor.LIGHT_PURPLE))
                .append(Component.text(" → ", NamedTextColor.LIGHT_PURPLE))
                .append(targetLabel)
                .append(Component.text(": ", NamedTextColor.LIGHT_PURPLE));
        } else if ("party".equalsIgnoreCase(chat.type())) {
            message = message.append(Component.text("[パーティー: " + chat.partyName() + "] ", NamedTextColor.AQUA))
                .append(senderMetadata != null
                    ? tabDisplayName(senderMetadata, frame)
                    : Component.text(chat.senderName(), NamedTextColor.AQUA))
                .append(Component.text(": ", NamedTextColor.AQUA));
        } else {
            return;
        }
        Component completed = message.append(chatBodyComponent(chat.original(), chat.converted()));
        proxy.getAllPlayers().stream()
            .filter(player -> settings.isServerAuthority(player.getUniqueId()))
            .filter(player -> !isPrivateChatParticipant(player, chat))
            .forEach(player -> player.sendMessage(completed));
    }

    /**
     * 監視対象の管理者がプライベートチャット当事者かを判定します。
     * 当事者には通常配信が届くため、監視コピーを重ねて送信しません。
     *
     * @param player 判定対象の管理者
     * @param chat 監視対象チャット
     * @return チャット当事者ならtrue
     */
    boolean isPrivateChatParticipant(Player player, BackendProtocol.PrivateChat chat) {
        UUID playerId = player.getUniqueId();
        if (chat.participantIds().contains(playerId) || playerId.equals(chat.playerId())) {
            return true;
        }
        if (!"direct".equalsIgnoreCase(chat.type())) {
            return false;
        }
        if (player.getUsername().equalsIgnoreCase(chat.targetName())) {
            return true;
        }
        PlayerMetadata playerMetadata = metadata.get(playerId);
        return playerMetadata != null
            && playerMetadata.displayName().equalsIgnoreCase(chat.targetName());
    }

    /**
     * 異なるbackendにいるオンラインプレイヤーへDMを配送します。
     * 送受信者はアカウント表示名だけとし、クラス・レベル・AFK・チャンネルを付けません。
     *
     * @param sourceServerId 送信元backend ID
     * @param sender 送信者
     * @param message 送信元backendから検証済みのDM
     */
    void deliverDirectMessage(
        String sourceServerId,
        Player sender,
        BackendProtocol.DirectMessage message
    ) {
        Player target = proxy.getAllPlayers().stream()
            .filter(player -> player.getUsername().equalsIgnoreCase(message.targetName()))
            .findFirst()
            .orElse(null);
        if (target == null) {
            sender.sendMessage(Component.text(
                "指定したプレイヤーが見つかりません: " + message.targetName(), NamedTextColor.RED));
            return;
        }
        if (sender.getUniqueId().equals(target.getUniqueId())) {
            sender.sendMessage(Component.text("自分自身にはDMを送信できません。", NamedTextColor.RED));
            return;
        }
        PlayerMetadata targetMetadata = metadata.get(target.getUniqueId());
        String targetName = targetMetadata == null ? target.getUsername() : targetMetadata.displayName();
        int frame = messageFrame();
        Component senderLabel = metadata.containsKey(sender.getUniqueId())
            ? accountDisplayName(metadata.get(sender.getUniqueId()), frame)
            : Component.text(message.senderName(), NamedTextColor.WHITE);
        Component targetLabel = targetMetadata == null
            ? Component.text(targetName, NamedTextColor.WHITE) : accountDisplayName(targetMetadata, frame);
        Component sent = directMessageComponent("DM送信", senderLabel, targetLabel, message);
        Component received = directMessageComponent("DM受信", senderLabel, targetLabel, message);
        sender.sendMessage(sent);
        target.sendMessage(received);
        broadcastPrivateChat(sourceServerId, new BackendProtocol.PrivateChat(
            sender.getUniqueId(), "direct", message.senderName(), targetName, "",
            message.original(), message.converted(), Set.of(sender.getUniqueId(), target.getUniqueId())));
    }

    /** Proxyから直接配送するDMの表示Componentを生成します。 */
    private static Component directMessageComponent(String direction, Component senderLabel,
                                                    Component targetLabel, BackendProtocol.DirectMessage message) {
        return Component.text("[", NamedTextColor.GRAY)
            .append(Component.text(direction, NamedTextColor.LIGHT_PURPLE))
            .append(Component.text("] ", NamedTextColor.GRAY))
            .append(senderLabel)
            .append(Component.text(" → ", NamedTextColor.WHITE))
            .append(targetLabel)
            .append(Component.text(": ", NamedTextColor.WHITE))
            .append(chatBodyComponent(message.original(), message.converted()));
    }

    static Component chatBodyComponent(String original, String converted) {
        Component source = Component.text(original, NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false);
        if (original.equals(converted)) {
            return source;
        }
        return source
            .append(Component.text("[", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false))
            .append(Component.text(converted, NamedTextColor.GOLD, TextDecoration.ITALIC))
            .append(Component.text("]", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
    }

    /**
     * 現在接続中のバックエンドのクエストHUDだけを送り、消去と更新をUUID単位で直列化する。
     * @param connection 通知元のバックエンド接続
     * @param message 本人へ表示する文字列。空白一文字で解除
     */
    private void forwardQuestHud(ServerConnection connection, String message) {
        Player player = connection.getPlayer();
        questHudUpdates.compute(player.getUniqueId(), (playerId, lastUpdate) -> {
            if (player.getCurrentServer().filter(current -> current == connection).isEmpty()) {
                return lastUpdate;
            }
            boolean sent = GeyserPackCapabilities.sendQuestHud(playerId, message);
            return questHudAfterSend(lastUpdate, " ".equals(message), sent, System.nanoTime());
        });
    }

    /**
     * サーバー移動で前のバックエンドのクエストHUDを解除する。
     * @param playerId 対象プレイヤーUUID
     */
    private void clearQuestHud(UUID playerId) {
        questHudUpdates.computeIfPresent(playerId, (id, lastUpdate) -> {
            return questHudAfterSend(lastUpdate, true, GeyserPackCapabilities.sendQuestHud(id, " "), 0L);
        });
    }

    /** Proxy停止時にラッチ済みのクエスト欄を解除します。
     * @param event Proxy停止イベント
     */
    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        questHudUpdates.keySet().forEach(this::clearQuestHud);
    }

    /** バックエンド停止などで更新が途絶えたクエストHUDを消去する。 */
    private void expireQuestHud() {
        long now = System.nanoTime();
        questHudUpdates.forEach((playerId, lastUpdate) -> {
            if (questHudClearDue(lastUpdate, now)) {
                questHudUpdates.computeIfPresent(playerId, (id, current) -> {
                    if (!questHudClearDue(current, now)) {
                        return current;
                    }
                    return questHudAfterSend(current, true, GeyserPackCapabilities.sendQuestHud(id, " "), now);
                });
            }
        });
    }

    /** 送信失敗で表示済み状態を捨てず、明示消去は正常送信まで再試行対象へ残す。 */
    static Long questHudAfterSend(Long previous, boolean clear, boolean sent, long now) {
        if (sent) return clear ? null : Long.valueOf(now);
        return clear && previous != null ? Long.valueOf(QUEST_HUD_CLEAR_PENDING) : previous;
    }

    /** 明示消去待ち、または最終正常表示から更新が途絶えた状態を判定する。 */
    static boolean questHudClearDue(long lastUpdate, long now) {
        return lastUpdate == QUEST_HUD_CLEAR_PENDING || now - lastUpdate >= QUEST_HUD_TIMEOUT_NANOS;
    }

    private void pollDiscordChat() {
        if (!discordPollRunning.compareAndSet(false, true)) return;
        api.getDiscordChat(discordSequence.get()).whenComplete((batch, failure) -> {
            discordPollRunning.set(false);
            if (failure != null) {
                logger.warn("Failed to poll Discord chat", failure);
                return;
            }
            String generation = discordGenerationId.get();
            if (!batch.generationId().equals(generation)) {
                discordGenerationId.set(batch.generationId());
                discordSequence.set(0L);
                return;
            }
            batch.messages().forEach(message -> {
                discordSequence.set(message.sequence());
                Component component = Component.text("[Discord] ", NamedTextColor.BLUE)
                    .append(Component.text(message.authorName() + ": ", NamedTextColor.WHITE))
                    .append(Component.text(message.message(), NamedTextColor.WHITE));
                proxy.getAllPlayers().forEach(player -> player.sendMessage(component));
            });
        });
    }

    private void refreshPresence() {
        NetworkSettings settings = settings();
        if (settings == null) return;
        long cooldownCutoff = System.currentTimeMillis()
            - TimeUnit.SECONDS.toMillis(settings.transferCooldownSeconds());
        lastGameConnectMillis.entrySet().removeIf(entry -> entry.getValue() <= cooldownCutoff
            && !pendingGameConnections.contains(entry.getKey()));
        for (Player player : proxy.getAllPlayers()) {
            String serverId = player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName()).orElse(settings.lobbyServer());
            PlayerMetadata value = metadata.computeIfAbsent(
                player.getUniqueId(), ignored -> lobbyMetadata(player, serverId));
            if (!serverId.equalsIgnoreCase(value.serverId())) {
                value = value.withServer(serverId, settings.channelName(serverId));
                metadata.put(player.getUniqueId(), value);
            }
            api.heartbeatPlayer(value).exceptionally(failure -> null);
        }
        String game = gameServer(settings);
        String dev = devServer();
        for (RegisteredServer server : proxy.getAllServers()) {
            String id = server.getServerInfo().getName();
            if (id.equalsIgnoreCase(settings.lobbyServer())
                || SingleGameRoute.isGameTarget(id, game)
                || SingleGameRoute.isGameTarget(id, dev))
                refreshServerPresence(server, settings);
        }
    }

    /**
     * Backendの到達性を非同期確認してNetwork APIへ状態を送信する。
     *
     * @param server 状態を確認するVelocity登録サーバー
     */
    private void refreshServerPresence(RegisteredServer server, NetworkSettings settings) {
        String serverId = server.getServerInfo().getName();
        ProxyConfig.ServerCapacity capacity = settings.capacity(serverId);
        server.ping().whenComplete((ignored, failure) -> {
            boolean online = failure == null;
            if (!online) serverMspt.remove(serverId.toLowerCase(Locale.ROOT));
            api.heartbeatServer(
                serverId,
                settings.channelName(serverId),
                online ? server.getPlayersConnected().size() : 0,
                online ? "online" : "offline",
                capacity
            ).exceptionally(apiFailure -> null);
        });
    }

    /** APIの永続状態と発動イベントを取得し、ロビーにも全体通知します。 */
    private void pollChannelBoosts() {
        if (!boostPollRunning.compareAndSet(false, true)) return;
        if (!boostInitialized) {
            api.getChannelBoosts().whenComplete((snapshot, failure) -> {
                boostPollRunning.set(false);
                if (failure != null) { logger.warn("Channel boosts unavailable", failure); return; }
                boostSnapshot = snapshot;
                boostEventCursor = snapshot.get("eventCursor").getAsLong();
                boostInitialized = true;
            });
            return;
        }
        long after = boostEventCursor;
        api.getChannelBoostEvents(after).thenCombine(api.getChannelBoosts(), (events, snapshot) -> {
            for (JsonElement element : events.getAsJsonArray("events")) {
                JsonObject event = element.getAsJsonObject();
                if (event.get("eventCursor").getAsLong() > after) announceBoostInLobby(event);
            }
            boostEventCursor = events.get("eventCursor").getAsLong();
            boostSnapshot = snapshot;
            return snapshot;
        }).whenComplete((ignored, failure) -> {
            boostPollRunning.set(false);
            if (failure != null) logger.warn("Channel boosts unavailable", failure);
        });
    }

    /** RPGバックエンド内の通知と重複しないようロビー接続者だけへ通知します。 */
    private void announceBoostInLobby(JsonObject event) {
        NetworkSettings settings = settings();
        if (settings == null || !SingleGameRoute.isGameTarget(event.get("channelId").getAsString(), gameServer(settings))) return;
        String kind = event.get("boostKind").getAsString();
        String label = switch (kind) {
            case "EXP" -> "EXP";
            case "DROP" -> "DROP";
            default -> "EXP・DROP";
        };
        String tier = event.has("vipTier") && !event.get("vipTier").isJsonNull()
            ? event.get("vipTier").getAsString() : "NONE";
        Component name = vipName(event.get("accountName").getAsString(), tier);
        Component message = Component.text("[AstralRecord] ", NamedTextColor.LIGHT_PURPLE)
            .append(name)
            .append(Component.text("さんが" + label + "ブースト" + event.get("multiplier").getAsDouble() + "倍を発動しました。期限: "
                + DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm").withZone(JAPAN_ZONE)
                    .format(Instant.parse(event.get("expiresAt").getAsString())), NamedTextColor.YELLOW));
        proxy.getAllPlayers().stream()
            .filter(player -> player.getCurrentServer().map(connection -> connection.getServerInfo().getName()
                .equalsIgnoreCase(settings.lobbyServer())).orElse(false))
            .forEach(player -> player.sendMessage(message));
    }

    private static Component vipName(String name, String tier) {
        if ("ASTRALDER".equalsIgnoreCase(tier)) return animatedAstralderName(name, messageFrame());
        if ("DONER".equalsIgnoreCase(tier)) return Component.text(name, NamedTextColor.AQUA);
        return Component.text(name, NamedTextColor.WHITE);
    }

    /** チャット履歴は更新できないため、送信時点の演出フレームを使用する。 */
    private static int messageFrame() {
        return (int) Math.floorMod(System.nanoTime() / TimeUnit.MILLISECONDS.toNanos(100L), 10_000L);
    }

    /** Javaクライアントのリソースパック適用完了を検知し、ダークファンタジーTABへ切り替える。 */
    @Subscribe
    public void onPlayerResourcePackStatus(PlayerResourcePackStatusEvent event) {
        if (event == null || event.getPlayer() == null) return;
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        if (!player.isActive() || isBedrockPlayer(playerId)) {
            javaResourcePackLoaded.remove(playerId);
            return;
        }
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        if (status == PlayerResourcePackStatusEvent.Status.SUCCESSFUL) {
            javaResourcePackLoaded.add(playerId);
        } else if (status != PlayerResourcePackStatusEvent.Status.ACCEPTED
            && status != PlayerResourcePackStatusEvent.Status.DOWNLOADED
            && player.getAppliedResourcePacks().isEmpty()) {
            javaResourcePackLoaded.remove(playerId);
        }
    }

    private boolean isBedrockPlayer(UUID playerId) {
        return proxy.getPluginManager().isLoaded("geyser")
            && GeyserPackCapabilities.isBedrockConnection(playerId);
    }

    private boolean isJavaTabResourcePackReady(Player viewer) {
        if (viewer == null || !viewer.isActive() || isBedrockPlayer(viewer.getUniqueId())) return false;
        return javaResourcePackLoaded.contains(viewer.getUniqueId())
            || !viewer.getAppliedResourcePacks().isEmpty();
    }

    /** 演出だけを更新し、オンライン一覧の再構築は通常のTab同期周期に任せる。 */
    private synchronized void advanceTabAnimation() {
        NetworkSettings settings = settings();
        if (settings == null) return;
        List<Player> connectedPlayers = List.copyOf(proxy.getAllPlayers());
        if (connectedPlayers.isEmpty()) return;
        tabAnimationFrame = (tabAnimationFrame + 1) % 10_000;
        List<Component> boostRows = ProxyChannelBoosts.tabRows(boostSnapshot, Instant.now(), gameServer(settings));
        long nowNanos = System.nanoTime();
        TabServerSnapshot serverSnapshot = connectedServerSnapshot(connectedPlayers);
        Map<UUID, Component> astralderNamesPlain = new HashMap<>();
        Map<UUID, Component> astralderNamesStyled = new HashMap<>();
        for (Player target : connectedPlayers) {
            PlayerMetadata value = metadata.get(target.getUniqueId());
            if (value != null && value.vipTier() == VipTier.ASTRALDER) {
                astralderNamesPlain.put(target.getUniqueId(), tabEntryDisplayName(value, tabAnimationFrame, false));
                astralderNamesStyled.put(target.getUniqueId(), tabEntryDisplayName(value, tabAnimationFrame, true));
            }
        }
        for (Player viewer : connectedPlayers) {
            boolean packReady = isJavaTabResourcePackReady(viewer);
            ProxyTabDisplay.HeaderFooter headerFooter = renderTab(viewer, settings, serverSnapshot,
                connectedPlayers.size(), boostRows, nowNanos, packReady);
            viewer.sendPlayerListHeaderAndFooter(headerFooter.header(), headerFooter.footer());
            TabList tabList = viewer.getTabList();
            Map<UUID, Component> animatedNames = packReady ? astralderNamesStyled : astralderNamesPlain;
            for (Map.Entry<UUID, Component> animated : animatedNames.entrySet()) {
                tabList.getEntry(animated.getKey()).ifPresent(entry -> {
                    if (!animated.getValue().equals(entry.getDisplayNameComponent().orElse(null))) {
                        entry.setDisplayName(animated.getValue());
                    }
                });
            }
        }
    }

    private synchronized void refreshTabEntries() {
        NetworkSettings settings = settings();
        if (settings == null) return;
        List<Player> connectedPlayers = List.copyOf(proxy.getAllPlayers());
        Set<UUID> onlineIds = new HashSet<>();
        connectedPlayers.forEach(player -> onlineIds.add(player.getUniqueId()));
        javaResourcePackLoaded.retainAll(onlineIds);
        int totalPlayers = onlineIds.size();
        List<Component> boostRows = ProxyChannelBoosts.tabRows(boostSnapshot, Instant.now(), gameServer(settings));
        long nowNanos = System.nanoTime();
        TabServerSnapshot serverSnapshot = connectedServerSnapshot(connectedPlayers);
        serverMspt.entrySet().removeIf(entry -> resolveServerMspt(entry.getValue(), nowNanos) == null);
        Map<UUID, PlayerMetadata> displayMetadata = new HashMap<>();
        Map<UUID, Component> displayNamesPlain = new HashMap<>();
        Map<UUID, Component> displayNamesStyled = new HashMap<>();
        for (Player target : connectedPlayers) {
            PlayerMetadata value = metadata.getOrDefault(
                target.getUniqueId(), lobbyMetadata(target, settings.lobbyServer()));
            displayMetadata.put(target.getUniqueId(), value);
            displayNamesPlain.put(target.getUniqueId(), tabEntryDisplayName(value, tabAnimationFrame, false));
            displayNamesStyled.put(target.getUniqueId(), tabEntryDisplayName(value, tabAnimationFrame, true));
        }
        for (Player viewer : connectedPlayers) {
            boolean packReady = isJavaTabResourcePackReady(viewer);
            ProxyTabDisplay.HeaderFooter headerFooter = renderTab(viewer, settings, serverSnapshot,
                totalPlayers, boostRows, nowNanos, packReady);
            viewer.sendPlayerListHeaderAndFooter(headerFooter.header(), headerFooter.footer());
            TabList tabList = viewer.getTabList();
            removeStaleTabEntries(tabList, onlineIds);
            Map<UUID, PlayerMetadata> cached =
                tabDisplayCache.computeIfAbsent(viewer.getUniqueId(), ignored -> new ConcurrentHashMap<>());
            cached.keySet().removeIf(playerId -> !onlineIds.contains(playerId));
            Map<UUID, Component> displayNames = packReady ? displayNamesStyled : displayNamesPlain;
            for (Player target : connectedPlayers) {
                PlayerMetadata value = displayMetadata.get(target.getUniqueId());
                Component displayName = displayNames.get(target.getUniqueId());
                var entry = tabList.getEntry(target.getUniqueId());
                if (entry.isEmpty()) {
                    tabList.addEntry(TabListEntry.builder()
                        .tabList(tabList)
                        .profile(target.getGameProfile())
                        .displayName(displayName)
                        .latency((int) Math.min(Integer.MAX_VALUE, target.getPing()))
                        .gameMode(0)
                        .build());
                } else {
                    TabListEntry currentEntry = entry.get();
                    Component currentDisplayName = currentEntry.getDisplayNameComponent().orElse(null);
                    if (!value.equals(cached.get(target.getUniqueId()))
                        || !displayName.equals(currentDisplayName)) {
                        currentEntry.setDisplayName(displayName);
                    }
                }
                cached.put(target.getUniqueId(), value);
            }
        }
    }

    private static TabServerSnapshot connectedServerSnapshot(List<Player> players) {
        Map<UUID, String> serverByPlayer = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (Player player : players) {
            String serverId = currentServerId(player);
            serverByPlayer.put(player.getUniqueId(), serverId);
            if (!serverId.isEmpty()) counts.merge(serverId, 1, Integer::sum);
        }
        return new TabServerSnapshot(Map.copyOf(serverByPlayer), Map.copyOf(counts));
    }

    private static String currentServerId(Player player) {
        return player.getCurrentServer()
            .map(connection -> connection.getServerInfo().getName().toLowerCase(Locale.ROOT))
            .orElse("");
    }

    private ProxyTabDisplay.HeaderFooter renderTab(Player viewer, NetworkSettings settings,
                                                    TabServerSnapshot serverSnapshot, int totalPlayers,
                                                    List<Component> boostRows, long nowNanos,
                                                    boolean resourcePackReady) {
        String serverId = serverSnapshot.serverByPlayer().getOrDefault(viewer.getUniqueId(), "");
        String channelName = serverId.isEmpty() ? "CONNECTING" : settings.channelName(serverId);
        return ProxyTabDisplay.render(config.tabServerAddress(), channelName,
            serverSnapshot.counts().getOrDefault(serverId, 0), viewer.getPing(),
            resolveServerMspt(serverMspt.get(serverId), nowNanos), totalPlayers, boostRows,
            tabAnimationFrame, resourcePackReady);
    }

    private record TabServerSnapshot(Map<UUID, String> serverByPlayer, Map<String, Integer> counts) {
    }

    /**
     * Proxyの現在オンライン一覧に存在しないTabエントリを削除する。
     *
     * @param tabList 同期対象のTab一覧
     * @param onlineIds Proxyに現在接続しているプレイヤーUUID
     */
    static void removeStaleTabEntries(TabList tabList, Set<UUID> onlineIds) {
        tabList.getEntries().stream()
            .map(entry -> entry.getProfile().getId())
            .filter(playerId -> !onlineIds.contains(playerId))
            .toList()
            .forEach(tabList::removeEntry);
    }

    /**
     * 退出したプレイヤーのTabエントリを全viewerから即時削除する。
     *
     * @param viewers Tabエントリを削除するviewer
     * @param playerId 退出したプレイヤーUUID
     */
    static void removeTabEntryFromAllViewers(Iterable<? extends Player> viewers, UUID playerId) {
        for (Player viewer : viewers) {
            viewer.getTabList().removeEntry(playerId);
        }
    }

    static boolean isCurrentBackend(String currentServer, String sourceServer) {
        return currentServer != null
            && sourceServer != null
            && currentServer.equalsIgnoreCase(sourceServer);
    }

    /** チャット等に使う、RPG側準拠の固定表示名を生成する。 */
    static Component tabDisplayName(PlayerMetadata value) {
        return tabDisplayName(value, -1);
    }

    /** チャットの名前に送信時点の光を適用する。frameが負の場合は固定表示を返す。 */
    static Component tabDisplayName(PlayerMetadata value, int frame) {
        return playerDisplayName(value, frame, false);
    }

    /** Tab専用のCLvと、アカウント名・PLvをまとめたタグを生成する。 */
    static Component tabEntryDisplayName(PlayerMetadata value, int frame) {
        return tabEntryDisplayName(value, frame, false);
    }

    /** Java版リソースパック適用時はダークファンタジー配色とCinzelフォントを適用する。 */
    static Component tabEntryDisplayName(PlayerMetadata value, int frame, boolean resourcePackReady) {
        if (!resourcePackReady) {
            return playerDisplayName(value, frame, true);
        }
        Component prefix = ProxyTabDisplay.tabText("[", ProxyTabDisplay.STONE_DIM)
            .append(ProxyTabDisplay.tabText(value.channel(), ProxyTabDisplay.SILVER))
            .append(ProxyTabDisplay.tabText("] ", ProxyTabDisplay.STONE_DIM));
        if (value.accountNameOnly()) {
            return prefix.append(darkFantasyTabAccountDisplayName(value, frame));
        }
        if (value.level() == null || value.className() == null) {
            return prefix.append(ProxyTabDisplay.tabText(value.mcid(), ProxyTabDisplay.PARCHMENT));
        }
        Component className = LEGACY_SERIALIZER.deserialize(value.className())
            .colorIfAbsent(ProxyTabDisplay.DIAMOND);
        Component classTag = ProxyTabDisplay.tabText("[", ProxyTabDisplay.STONE_DIM)
            .append(className);
        if (value.classLevelMax()) {
            classTag = classTag
                .append(ProxyTabDisplay.tabText(" ", ProxyTabDisplay.STONE_MUTED))
                .append(ProxyTabDisplay.decorText(ProxyTabDisplay.ICON_GOLD_STAR))
                .append(ProxyTabDisplay.tabText("MAX", ProxyTabDisplay.GOLD_BRIGHT));
        } else {
            classTag = classTag
                .append(ProxyTabDisplay.tabText(" CLv.", ProxyTabDisplay.STONE_MUTED))
                .append(ProxyTabDisplay.tabText(String.valueOf(value.level()), ProxyTabDisplay.GOLD_BRIGHT));
        }
        classTag = classTag.append(ProxyTabDisplay.tabText("] ", ProxyTabDisplay.STONE_DIM));
        Component afk = value.afk()
            ? ProxyTabDisplay.tabText("[", ProxyTabDisplay.STONE_DIM)
                .append(ProxyTabDisplay.decorText(ProxyTabDisplay.ICON_CRIMSON_GEM))
                .append(ProxyTabDisplay.tabText("AFK", NamedTextColor.RED))
                .append(ProxyTabDisplay.tabText("] ", ProxyTabDisplay.STONE_DIM))
            : Component.empty();
        return prefix
            .append(classTag)
            .append(afk)
            .append(darkFantasyTabAccountDisplayName(value, frame));
    }

    private static Component darkFantasyTabAccountDisplayName(PlayerMetadata value, int frame) {
        return accountDisplayName(value, frame)
            .append(ProxyTabDisplay.tabText(" PLv.", ProxyTabDisplay.STONE_MUTED))
            .append(ProxyTabDisplay.tabText(
                value.playerLevel() == null ? "--" : String.valueOf(Math.max(1, value.playerLevel())),
                ProxyTabDisplay.GOLD_BRIGHT));
    }

    /** 用途とアニメーションフレームを独立して判定し、名前の装飾を組み立てる。 */
    private static Component playerDisplayName(PlayerMetadata value, int frame, boolean tab) {
        Component prefix = Component.text("[" + value.channel() + "] ", NamedTextColor.GRAY);
        if (value.accountNameOnly()) {
            return prefix.append(tab ? tabAccountDisplayName(value, frame) : accountDisplayName(value, frame));
        }
        if (value.level() == null || value.className() == null) {
            return prefix.append(Component.text(value.mcid(), NamedTextColor.WHITE));
        }
        Component className = LEGACY_SERIALIZER.deserialize(value.className())
            .colorIfAbsent(NamedTextColor.AQUA);
        Component classTag = Component.text("[", NamedTextColor.DARK_GRAY)
            .append(className);
        if (value.classLevelMax()) {
            classTag = classTag
                .append(Component.text(tab ? " CLv." : " Lv.", NamedTextColor.GRAY))
                .append(Component.text("max", NamedTextColor.RED, TextDecoration.BOLD));
        } else {
            classTag = classTag
                .append(Component.text(tab ? " CLv." : " Lv.", NamedTextColor.GRAY))
                .append(Component.text(String.valueOf(value.level()), NamedTextColor.YELLOW));
        }
        classTag = classTag.append(Component.text("] ", NamedTextColor.DARK_GRAY));
        Component afk = value.afk() ? Component.text("[AFK] ", NamedTextColor.RED) : Component.empty();
        return prefix
            .append(classTag)
            .append(afk)
            .append(tab ? tabAccountDisplayName(value, frame) : accountDisplayName(value, frame));
    }

    /** アカウント名とプレイヤーレベルを同じ括弧にまとめ、名前の装飾範囲を維持する。 */
    private static Component tabAccountDisplayName(PlayerMetadata value, int frame) {
        return Component.text("[", NamedTextColor.DARK_GRAY)
            .append(accountDisplayName(value, frame))
            .append(tabPlayerDetails(value));
    }

    /** アカウント名タグの末尾へPLvと閉じ括弧を独立した装飾で表示する。 */
    private static Component tabPlayerDetails(PlayerMetadata value) {
        return Component.text(" PLv.", ProxyTabDisplay.MUTED)
            .append(Component.text(value.playerLevel() == null ? "--" : String.valueOf(Math.max(1, value.playerLevel())),
                ProxyTabDisplay.WHITE))
            .append(Component.text("]", NamedTextColor.DARK_GRAY));
    }

    private static Component accountDisplayName(PlayerMetadata value, int frame) {
        String displayName = value.displayName();
        int slotSeparator = displayName.lastIndexOf('#');
        boolean hasSlotSuffix = slotSeparator >= 0
            && slotSeparator < displayName.length() - 1
            && displayName.substring(slotSeparator + 1).chars().allMatch(Character::isDigit);
        String accountName = hasSlotSuffix ? displayName.substring(0, slotSeparator) : displayName;
        Component name = value.vipTier() == VipTier.ASTRALDER && frame >= 0
            ? animatedAstralderName(accountName, frame)
            : Component.text(accountName,
                value.vipTier() == VipTier.ASTRALDER ? NamedTextColor.GOLD
                    : value.vipTier() == VipTier.DONER ? NamedTextColor.AQUA : NamedTextColor.WHITE);
        if (value.vipTier() == VipTier.ASTRALDER && frame < 0) name = name.decorate(TextDecoration.BOLD);
        return hasSlotSuffix
            ? name.append(Component.text(displayName.substring(slotSeparator), NamedTextColor.GRAY)
                .decoration(TextDecoration.BOLD, false))
            : name;
    }

    private static Component animatedAstralderName(String accountName, int frame) {
        return ProxyTabDisplay.shimmer(accountName, ASTRALDER_GOLD, ASTRALDER_GLOW, frame, true);
    }

    private PlayerMetadata lobbyMetadata(Player player, String serverId) {
        NetworkSettings settings = settings();
        String channel = settings == null ? serverId : settings.channelName(serverId);
        return new PlayerMetadata(
            player.getUniqueId(), player.getUsername(), serverId, channel,
            player.getUsername(), null, null, false, 0, false, false);
    }

    private NetworkSettings settings() {
        return managedSettings.get();
    }

    static boolean isBanDeny(NetworkApiClient.Admission admission) {
        return "banned".equalsIgnoreCase(admission.denyReason())
            || admission.banIndefinite() || admission.banExpiresAtUtc() != null;
    }

    static Component admissionDenyComponent(NetworkApiClient.Admission admission) {
        if ("player_editing".equalsIgnoreCase(admission.denyReason())) {
            return editingDisconnectReason();
        }
        if (isBanDeny(admission)) {
            return banDisconnectReason(
                admission.banIndefinite(), admission.banExpiresAtUtc(), admission.banReason(), OffsetDateTime.now());
        }
        if ("vip_required".equalsIgnoreCase(admission.denyReason())) {
            return Component.text("このサーバーに参加するには有効なVIP特典が必要です。", NamedTextColor.RED);
        }
        if ("role_not_allowed".equalsIgnoreCase(admission.denyReason())) {
            return Component.text("現在の役職ではこのサーバーに参加できません。", NamedTextColor.RED);
        }
        return Component.text("このチャンネルは許可されたプレイヤーのみ参加できます。", NamedTextColor.RED);
    }

    static Component permissionDisconnectReason(NetworkApiClient.Admission admission) {
        return Component.text("権限によりサーバーから切断されました。", NamedTextColor.RED)
            .append(Component.newline())
            .append(admissionDenyComponent(admission));
    }

    static Component permissionEvacuationNotice(String channelDisplayName, NetworkApiClient.Admission admission) {
        return Component.text("権限により" + channelDisplayName + "から切断され、ロビーへ移動しました。", NamedTextColor.RED)
            .append(Component.newline())
            .append(admissionDenyComponent(admission));
    }

    static Component editingDisconnectReason() {
        return Component.text("管理者によるプレイヤー情報の編集が行われているため参加できません。管理者にお問い合わせください。",
            NamedTextColor.RED);
    }

    private void markEditing(UUID playerId) {
        editingPlayers.updateAndGet(previous -> {
            Set<UUID> updated = new HashSet<>(previous);
            updated.add(playerId);
            return Set.copyOf(updated);
        });
    }

    /** Re-register this boot after API recovery and drain only after RPG has saved its state. */
    private void pollEditDrains() {
        if (!editDrainPollRunning.compareAndSet(false, true)) return;
        CompletableFuture<Void> registered = runtimeRegistered
            ? CompletableFuture.completedFuture(null)
            : api.registerRuntimeServer(config.runtimeServerId(), runtimeSessionId)
                .thenRun(() -> runtimeRegistered = true);
        registered.thenCompose(ignored -> api.getEditDrains(config.runtimeServerId(), runtimeSessionId))
            .whenComplete((drains, failure) -> {
                if (failure != null) {
                    String operation = runtimeRegistered ? "drain polling" : "runtime registration";
                    runtimeRegistered = false;
                    if (editDrainFailureLogged.compareAndSet(false, true)) {
                        NetworkApiClient.NetworkApiException httpFailure = NetworkApiClient.findHttpFailure(failure);
                        if (httpFailure != null) {
                            logger.warn("Player edit {} failed; retrying. {}", operation, httpFailure.getMessage());
                        } else {
                            logger.warn("Player edit {} failed; retrying.", operation, failure);
                        }
                    }
                    return;
                }
                Set<UUID> active = new HashSet<>();
                for (NetworkApiClient.EditDrain drain : drains) active.add(drain.userUuid());
                editingPlayers.set(Set.copyOf(active));
                if (editDrainFailureLogged.getAndSet(false)) {
                    logger.info("Player edit runtime registration and drain polling recovered.");
                }
                editAckIds.keySet().retainAll(drains.stream()
                    .map(NetworkApiClient.EditDrain::editSessionId).collect(java.util.stream.Collectors.toSet()));
                for (NetworkApiClient.EditDrain drain : drains) {
                    if (!drain.safeToDisconnect()) continue;
                    Player player = proxy.getPlayer(drain.userUuid()).orElse(null);
                    if (player != null) {
                        player.disconnect(editingDisconnectReason());
                        continue;
                    }
                    if (pendingLogins.contains(drain.userUuid()) || pendingGameConnections.contains(drain.userUuid())) {
                        continue;
                    }
                    UUID ackId = editAckIds.computeIfAbsent(drain.editSessionId(), ignored -> UUID.randomUUID());
                    api.acknowledgeEditDrain(config.runtimeServerId(), runtimeSessionId, drain, ackId)
                        .exceptionally(ackFailure -> {
                            logger.warn("Failed to acknowledge player edit drain {}", drain.editSessionId(), ackFailure);
                            return null;
                        });
                }
            }).whenComplete((ignored, failure) -> editDrainPollRunning.set(false));
    }

    /** BAN種別・期限・理由を含むプレイヤー向けの切断理由を生成する。 */
    static Component banDisconnectReason(
        boolean indefinite,
        OffsetDateTime expiresAtUtc,
        String reason,
        OffsetDateTime now
    ) {
        Component message = Component.text("このサーバーへの参加は禁止されています。", NamedTextColor.RED);
        if (indefinite || expiresAtUtc == null) {
            message = message.append(Component.newline())
                .append(Component.text("BAN期限: 無期限", NamedTextColor.YELLOW));
        } else {
            long remainingDays = Math.max(0L, ChronoUnit.DAYS.between(
                now.atZoneSameInstant(JAPAN_ZONE).toLocalDate(),
                expiresAtUtc.atZoneSameInstant(JAPAN_ZONE).toLocalDate()));
            message = message.append(Component.newline())
                .append(Component.text("BAN期限: あと" + remainingDays + "日", NamedTextColor.YELLOW))
                .append(Component.newline())
                .append(Component.text("解除日時: " + BAN_EXPIRY_FORMAT.format(expiresAtUtc), NamedTextColor.YELLOW));
        }
        String displayedReason = reason == null || reason.isBlank() ? "運営にお問い合わせください。" : reason.trim();
        return message.append(Component.newline())
            .append(Component.text("理由: " + displayedReason, NamedTextColor.WHITE));
    }

    /**
     * 受信済みMSPTが有効期限内の場合だけ表示値として返す。
     *
     * @param metric 受信済みサーバーメトリクス
     * @param nowNanos 現在時刻
     * @return 有効なMSPT。未受信または期限切れの場合はnull
     */
    static Double resolveServerMspt(ServerMetric metric, long nowNanos) {
        if (metric == null) return null;
        long ageNanos = nowNanos - metric.receivedAtNanos();
        return ageNanos >= 0L && ageNanos <= SERVER_METRICS_TTL_NANOS ? metric.mspt() : null;
    }

    record ServerMetric(double mspt, long receivedAtNanos) {
    }

    record LifecycleNotification(String action, String message) {
    }

    private final class ServerInfoCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            invocation.source().sendMessage(Component.text("EXP/DROPブースト状況:", NamedTextColor.YELLOW));
            for (String line : ProxyChannelBoosts.lines(boostSnapshot, Instant.now(), gameServer(settings())))
                invocation.source().sendMessage(Component.text(line, NamedTextColor.GRAY));
        }
    }

    private final class ServerMenuCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            if (!(invocation.source() instanceof Player player)) {
                invocation.source().sendMessage(Component.text("プレイヤー専用コマンドです。"));
                return;
            }
            String[] arguments = invocation.arguments();
            if (arguments.length == 1 && !arguments[0].isBlank()) {
                requestAuthorityServerCommand(player, arguments[0].trim());
                return;
            }
            if (arguments.length > 0) {
                player.sendMessage(Component.text("使用方法: /server", NamedTextColor.YELLOW));
                return;
            }
            NetworkSettings settings = settings();
            if (settings == null) {
                player.sendMessage(Component.text("認証サーバーに接続できません。", NamedTextColor.RED));
                return;
            }
            String current = player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName()).orElse("");
            if (current.equalsIgnoreCase(settings.lobbyServer())) {
                sendOpenMenu(player);
                return;
            }
            player.sendMessage(Component.text("RPGサーバーから戻る場合は /lobby を使用してください。", NamedTextColor.YELLOW));
        }

    }
}
