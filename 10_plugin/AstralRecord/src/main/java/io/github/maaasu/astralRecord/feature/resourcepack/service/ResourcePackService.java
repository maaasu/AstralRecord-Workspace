package io.github.maaasu.astralRecord.feature.resourcepack.service;

import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.resourcepack.repository.ResourcePackRepository;
import io.github.maaasu.astralRecord.feature.skill.service.SkillIconCatalog;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigProperties;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.SocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Java 版の参加条件と、両版の適用済みリソースパックの機能を管理します。
 */
public class ResourcePackService {

    private static final Duration APPLY_TIMEOUT = Duration.ofSeconds(60);
    private static final Pattern JAVA_ACCOUNT_NAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final String REQUIRED_PACK_KICK_KEY = "astralrecord.resource_pack.required";

    private final Plugin plugin;
    private final ConfigProperties configProperties;
    private final ResourcePackRepository repository;
    private final Predicate<UUID> floodgatePlayer;
    private final AtomicReference<CompletableFuture<ResourcePackRepository.JavaPack>> manifestInFlight = new AtomicReference<>();
    private final Map<JavaConnectionKey, ConfiguredJavaPack> configuredJavaPacks = new ConcurrentHashMap<>();
    private final Map<UUID, AppliedJavaPack> appliedJavaPacks = new ConcurrentHashMap<>();
    private final Set<UUID> readyBedrockGameplaySounds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockSeleneaPresentation = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockArchmagePhoenixPresentation = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockNyxeronPresentation = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockItemTooltips = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockSkillTooltips = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockWeaponAttackProjectiles = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockSkillEffects = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockChallengeCountdown = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockDungeonClearSound = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockLevelUpSounds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockCombatRewardPlaque = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockCombatRewardPlaqueTiming = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockCombatRewardPlaqueWidth = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readyBedrockQuestHud = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> bedrockActionRingHudRevisions = new ConcurrentHashMap<>();

    private Consumer<Player> refreshWornHelmetView = player -> {};

    /**
     * リソースパックサービスを生成します。
     *
     * @param plugin 現在のプレイヤー接続の確認に使用するプラグイン
     * @param configProperties プラグイン設定
     */
    public ResourcePackService(Plugin plugin, ConfigProperties configProperties) {
        this(plugin, configProperties, new ResourcePackRepository(), BedrockPlayerDetector.floodgatePlayerCheck(plugin));
    }

    ResourcePackService(Plugin plugin, ConfigProperties configProperties, ResourcePackRepository repository,
                        Predicate<UUID> floodgatePlayer) {
        this.plugin = plugin;
        this.configProperties = configProperties;
        this.repository = repository;
        this.floodgatePlayer = floodgatePlayer;
    }

    /**
     * Paper の非同期構成段階でパックを要求し、対象パックの最終応答を待ちます。
     * 対応パックを適用できない Java 版接続は、ワールドへ入る前に切断します。
     *
     * @param connection 現在構成中の接続
     */
    public void configureJavaPack(PlayerConfigurationConnection connection) {
        var profile = connection.getProfile();
        String playerName = profile.getName();
        if (usesBedrockPack(profile.getId(), playerName)) return;

        var key = new JavaConnectionKey(profile.getId(), connection.getAddress());
        try {
            if (!configProperties.isResourcePackManagedEnabled()) {
                Logger.log(LogId.W_5555);
                disconnect(connection, PlayerMsgId.P_5554);
                return;
            }
            ResourcePackRepository.JavaPack pack = loadManifest();
            if (pack == null) {
                disconnect(connection, PlayerMsgId.P_5554);
                return;
            }
            if (!SkillIconCatalog.hudRevision().equals(pack.actionRingPanel())) {
                Logger.log(LogId.W_5556, pack.sha1());
                disconnect(connection, PlayerMsgId.P_5555);
                return;
            }
            URI url = managedPackUrl(pack.sha1());
            if (url == null) {
                disconnect(connection, PlayerMsgId.P_5551);
                return;
            }
            if (!connection.isConnected()) return;

            var application = new JavaPackApplication();
            String prompt = configProperties.getResourcePackPrompt();
            var request = ResourcePackRequest.resourcePackRequest()
                    .packs(ResourcePackInfo.resourcePackInfo(application.packId(), url, pack.sha1()))
                    .prompt(prompt == null || prompt.isBlank() ? null : Component.text(prompt.trim()))
                    // Velocity の既定の拒否理由より先に、Paper の参加制御で日本語の案内を返す。
                    .required(false)
                    .callback((id, status, audience) -> {
                        if (application.record(id, status)) logStatus(playerName, status);
                    })
                    .build();
            connection.getAudience().sendResourcePacks(request);
            Logger.log(LogId.I_5550, playerName, url);

            ResourcePackStatus status = application.await(APPLY_TIMEOUT, connection::isConnected);
            if (status != ResourcePackStatus.SUCCESSFULLY_LOADED) {
                disconnect(connection, status == null ? PlayerMsgId.P_5557 : failureMessage(status));
                return;
            }
            var finished = new ConfiguredJavaPack(connection, application.packId(), pack);
            configuredJavaPacks.put(key, finished);
            if (!connection.isConnected()) configuredJavaPacks.remove(key, finished);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            disconnect(connection, PlayerMsgId.P_5557);
        } catch (ExecutionException exception) {
            Logger.log(LogId.W_5553, exception);
            disconnect(connection, PlayerMsgId.P_5554);
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_5550, exception, playerName);
            disconnect(connection, PlayerMsgId.P_5554);
        }
    }

    /** 同時に構成中の接続は一回の API 取得を共有し、完了後の新規接続では取得し直します。 */
    private @Nullable ResourcePackRepository.JavaPack loadManifest() throws InterruptedException, ExecutionException {
        var request = new CompletableFuture<ResourcePackRepository.JavaPack>();
        var current = manifestInFlight.compareAndExchange(null, request);
        if (current != null) return current.get();

        try {
            request.complete(repository.loadJavaPack());
        } catch (InterruptedException exception) {
            request.completeExceptionally(exception);
            throw exception;
        } catch (IOException | RuntimeException exception) {
            request.completeExceptionally(exception);
        } finally {
            manifestInFlight.compareAndSet(request, null);
        }
        return request.get();
    }

    /** SHA-1 を公開する固定パスを構築します。API 内部の URL はクライアントへ渡しません。 */
    private @Nullable URI managedPackUrl(String sha1) {
        try {
            URI base = URI.create(configProperties.getResourcePackPublicBaseUrl().trim());
            if (base.getHost() != null && base.getRawUserInfo() == null && base.getRawQuery() == null
                    && base.getRawFragment() == null
                    && ("https".equalsIgnoreCase(base.getScheme()) || "http".equalsIgnoreCase(base.getScheme()))) {
                return base.resolve("/resource-packs/java/" + sha1 + ".zip");
            }
        } catch (IllegalArgumentException ignored) {
            // 不正な公開ベースURLを配布設定の問題として扱う。
        }
        Logger.log(LogId.W_5554);
        return null;
    }

    /**
     * Java 版が現在の構成接続で適用を完了したことを、Paper の参加確定時に再確認します。
     *
     * @param connection 参加を確定する構成接続
     * @return 参加を拒否する場合の切断理由。統合版または適用済みなら null
     */
    public @Nullable Component javaPackLoginRejection(PlayerConfigurationConnection connection) {
        var profile = connection.getProfile();
        if (usesBedrockPack(profile.getId(), profile.getName())) return null;
        var key = new JavaConnectionKey(profile.getId(), connection.getAddress());
        var configured = configuredJavaPacks.get(key);
        return configured != null && configured.connection() == connection
                ? null : kickMessage(PlayerMsgId.P_5554);
    }

    /**
     * 構成段階で確認済みのパックを、同じソケット上のオンライン接続へ引き継ぎます。
     *
     * @param player ワールドへ参加するプレイヤー
     */
    public void registerAppliedJavaPack(Player player) {
        UUID playerId = player.getUniqueId();
        if (usesBedrockPack(playerId, player.getName())) return;

        var key = new JavaConnectionKey(playerId, player.getConnection().getAddress());
        var configured = configuredJavaPacks.remove(key);
        if (configured == null || !configured.connection().isConnected()) {
            player.kick(kickMessage(PlayerMsgId.P_5554));
            return;
        }
        var pack = configured.pack();
        appliedJavaPacks.put(playerId, new AppliedJavaPack(player, configured.packId(), pack));
        if (!pack.wornHelmetModels().isEmpty()) {
            refreshWornHelmetView.accept(player);
        } else if (pack.itemTooltips()) {
            player.updateInventory();
        }
    }

    /**
     * ワールドに参加する前に閉じた接続の確認結果を破棄します。
     *
     * @param playerId 切断通知の UUID。同じ UUID で接続中の別ソケットは残します。
     */
    public void forgetClosedConfiguration(UUID playerId) {
        configuredJavaPacks.entrySet().removeIf(entry -> playerId.equals(entry.getKey().playerId())
                && !entry.getValue().connection().isConnected());
    }

    /**
     * プレイ中の同じ接続から、適用済みパックの失敗・破棄を受け取った場合に切断します。
     *
     * @param player 通知を送ったプレイヤー
     * @param packId 通知のパック UUID
     * @param status クライアントからのステータス
     */
    public void handleStatus(Player player, UUID packId, PlayerResourcePackStatusEvent.Status status) {
        var applied = appliedJavaPacks.get(player.getUniqueId());
        if (applied == null || applied.player() != player || !applied.packId().equals(packId)) return;

        var packStatus = ResourcePackStatus.valueOf(status.name());
        if (!packStatus.intermediate() && packStatus != ResourcePackStatus.SUCCESSFULLY_LOADED) {
            appliedJavaPacks.remove(player.getUniqueId(), applied);
            logStatus(player.getName(), packStatus);
            player.kick(kickMessage(failureMessage(packStatus)));
        }
    }

    private static void logStatus(String playerName, ResourcePackStatus status) {
        switch (status) {
            case ACCEPTED -> Logger.log(LogId.I_5552, playerName);
            case DOWNLOADED -> Logger.log(LogId.I_5553, playerName);
            case SUCCESSFULLY_LOADED -> Logger.log(LogId.I_5554, playerName);
            case DECLINED -> Logger.log(LogId.W_5552, playerName);
            case DISCARDED -> Logger.log(LogId.W_5551, playerName);
            default -> Logger.log(LogId.W_5557, playerName, status);
        }
    }

    private static PlayerMsgId failureMessage(ResourcePackStatus status) {
        return switch (status) {
            case DECLINED -> PlayerMsgId.P_5553;
            case FAILED_DOWNLOAD -> PlayerMsgId.P_5550;
            case INVALID_URL -> PlayerMsgId.P_5551;
            case FAILED_RELOAD -> PlayerMsgId.P_5552;
            case DISCARDED -> PlayerMsgId.P_5556;
            default -> PlayerMsgId.P_5557;
        };
    }

    private static void disconnect(PlayerConfigurationConnection connection, PlayerMsgId message) {
        if (connection.isConnected()) connection.disconnect(kickMessage(message));
    }

    private static Component kickMessage(PlayerMsgId message) {
        return Component.translatable()
                .key(REQUIRED_PACK_KICK_KEY)
                .fallback(PlayerMsgResource.getMessage(message.getId()))
                .color(NamedTextColor.RED)
                .build();
    }

    private boolean usesBedrockPack(@Nullable UUID playerId, @Nullable String playerName) {
        if (playerId != null && floodgatePlayer.test(playerId)) return true;
        // Floodgate API が利用できない構成では、Java のアカウント名に使えない接頭辞を照合する。
        return playerName != null && !JAVA_ACCOUNT_NAME.matcher(playerName).matches() && isBedrock(playerName);
    }

    private record JavaConnectionKey(UUID playerId, SocketAddress address) {}
    private record ConfiguredJavaPack(PlayerConfigurationConnection connection, UUID packId,
                                      ResourcePackRepository.JavaPack pack) {}
    private record AppliedJavaPack(Player player, UUID packId, ResourcePackRepository.JavaPack pack) {}

    private @Nullable ResourcePackRepository.JavaPack appliedJavaPack(UUID playerId) {
        var applied = appliedJavaPacks.get(playerId);
        return applied == null ? null : applied.pack();
    }

    /**
     * 管理配布された Java 版パックを適用済みか判定します。パケット送信スレッドからも参照できます。
     *
     * @param playerId 閲覧者のUUID
     * @return 現在の Java 版接続で対応版の適用を確認済みなら true
     */
    public boolean hasManagedJavaPack(UUID playerId) {
        return appliedJavaPacks.containsKey(playerId);
    }

    /**
     * 現在の接続で参加に必要な固定 HUD 対応パックの適用を確認済みか返します。
     * 統合版は Geyser が確認したリビジョンの Proxy 通知が届いた時点から true になります。
     *
     * @param playerId 閲覧者の UUID
     * @return 接続中の版について、RPG と一致する固定 HUD パックが確認済みなら true
     */
    public boolean hasRequiredPack(UUID playerId) {
        return hasActionRingPanel(playerId, SkillIconCatalog.hudRevision())
                || hasBedrockActionRingHud(playerId, SkillIconCatalog.bedrockHudRevision());
    }

    /**
     * 着用ヘルメット用モデルの利用可否が変わったときの装備再送を登録します。
     * 登録と呼び出しは Bukkit メインスレッドで行います。
     *
     * @param refresh 本人と追跡中プレイヤーの装備表示を再同期する処理
     */
    public void onWornHelmetModelsChanged(Consumer<Player> refresh) {
        refreshWornHelmetView = refresh;
    }

    /**
     * 適用済みの管理パックに含まれる Java 版の着用ヘルメット用モデルIDを返します。
     * パケット送信スレッドから参照できます。
     *
     * @param playerId 閲覧者のUUID
     * @return 着用モデルの不変集合。未適用・非対応なら空集合
     */
    public Set<Integer> wornHelmetModels(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack == null ? Set.of() : pack.wornHelmetModels();
    }

    /**
     * 適用済みの管理パックが RPG プラグインと同じスプライト台帳を含むか判定します。
     *
     * @param playerId 閲覧者の UUID
     * @param revision RPG プラグインの台帳の SHA-256
     * @return 台帳が一致するパックを適用済みなら true
     */
    public boolean hasActionRingPanel(UUID playerId, String revision) {
        var pack = appliedJavaPack(playerId);
        return pack != null && revision.equals(pack.actionRingPanel());
    }

    /**
     * GUIフォント互換版1を含む管理パックの適用が成功しているか確認します。
     * 適用済みパックに対応情報が含まれる間、専用字形を使用できます。
     *
     * @param playerId 閲覧者のUUID
     * @return 対応版の適用が成功済みならtrue
     */
    public boolean hasGuiTheme(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && "1".equals(pack.guiTheme());
    }

    /**
     * 接続が通常攻撃・GUI用の専用音を再生できるか判定します。
     * Java 版はパックの適用成功、統合版は Proxy からの対応パック通知を確認します。
     *
     * @param player 再生対象のオンラインプレイヤー
     * @return 専用音を送信できる場合は true
     */
    public boolean hasGameplaySounds(Player player) {
        UUID viewer = player.getUniqueId();
        var pack = appliedJavaPack(viewer);
        return readyBedrockGameplaySounds.contains(viewer) || (pack != null && pack.hasGameplaySounds());
    }

    /**
     * 焚き火回復の字形と効果音を含む管理パックが適用済みか確認します。
     *
     * @param player 現在の接続
     * @return 対応パックを適用済みのJava版接続ならtrue
     */
    public boolean hasJavaCampfireRecovery(Player player) {
        UUID viewer = player.getUniqueId();
        var pack = appliedJavaPack(viewer);
        if (pack == null || !pack.campfireRecovery()) {
            return false;
        }
        var astPlayer = AstPlayerCache.get(player);
        return astPlayer == null ? !isBedrock(player.getName()) : !astPlayer.isBedrock();
    }

    /**
     * 接続中の閲覧者が通常攻撃の軌跡・着弾テクスチャに対応するか判定します。
     *
     * @param player 閲覧者
     * @return 適用済みの管理 Java パックまたは準備済みの統合版パックが対応する場合は true
     */
    public boolean hasWeaponAttackProjectiles(Player player) {
        UUID viewer = player.getUniqueId();
        var astPlayer = AstPlayerCache.get(player);
        boolean bedrock = astPlayer == null ? isBedrock(player.getName()) : astPlayer.isBedrock();
        if (bedrock) {
            return readyBedrockWeaponAttackProjectiles.contains(viewer);
        }
        var pack = appliedJavaPack(viewer);
        return pack != null && pack.weaponAttackProjectiles();
    }

    /**
     * Proxy が通知した統合版パックの通常攻撃飛翔演出の対応状態を現在の接続へ登録します。
     *
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockWeaponAttackProjectilesReady(Player player) {
        if (player.isOnline()) {
            readyBedrockWeaponAttackProjectiles.add(player.getUniqueId());
        }
    }

    /**
     * 接続のスキル演出の描画方式を返します。統合版判定はプレイヤーの初期化前にも行います。
     * @param player 閲覧者
     * @return 対応版。互換パックが未適用なら NONE
     */
    public SkillEffectsClient skillEffectsClient(Player player) {
        UUID viewer = player.getUniqueId();
        var astPlayer = AstPlayerCache.get(player);
        boolean bedrock = astPlayer == null ? isBedrock(player.getName()) : astPlayer.isBedrock();
        if (bedrock) {
            return readyBedrockSkillEffects.contains(viewer) ? SkillEffectsClient.BEDROCK : SkillEffectsClient.NONE;
        }
        var pack = appliedJavaPack(viewer);
        return pack != null && pack.skillEffects()
                ? SkillEffectsClient.JAVA : SkillEffectsClient.NONE;
    }

    /** スキル演出の閲覧者別描画方式です。 */
    public enum SkillEffectsClient { NONE, JAVA, BEDROCK }

    /**
     * @param playerId 現在の閲覧者UUID
     * @return 対応管理パックの適用成功を受けたJava接続ならtrue
     */
    public boolean hasJavaQuestHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.questHudVersion() >= 2;
    }

    /** ガイドとクエストを描けるJava版パックの適用を確認します。 */
    public boolean hasJavaGuideHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.questHudVersion() >= 3;
    }

    /** 標準風ドット文字とその字幅に対応するパックの適用を確認します。 */
    public boolean hasJavaPixelQuestHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.questHudVersion() == 4;
    }

    /** @param playerId 閲覧者UUID @return リングCTを描画できる管理パックの適用成功後のみtrue */
    public boolean hasJavaActionRingCooldownHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.actionRingCooldownHud();
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return ドッジ回数HUD互換版2の管理パックを適用したJava接続ならtrue
     */
    public boolean hasJavaDodgeChargesHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.dodgeChargesHud();
    }

    /**
     * @param playerId 対象接続UUID
     * @return 32行のCT一覧に対応する管理パック適用済みならtrue
     */
    public boolean hasJavaSkillCooldownHud(UUID playerId) {
        return javaLocationHudVersion(playerId) >= 5;
    }

    /**
     * @param playerId 表示対象の接続UUID
     * @return 現在地HUDを含む管理配布パックの適用に成功した場合true
     */
    public boolean hasJavaLocationHud(UUID playerId) {
        return javaLocationHudVersion(playerId) != 0;
    }

    /**
     * @param playerId 表示対象の接続UUID
     * @return 適用済み管理パックの現在地HUD互換版。未適用または未対応の場合は0
     */
    public int javaLocationHudVersion(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack == null ? 0 : pack.locationHudVersion();
    }

    /**
     * @param playerId Java 版の閲覧者
     * @return 適用済みパックが一人称の新しい釣り竿位置に対応する場合はtrue
     */
    public boolean hasJavaFishingRodTip(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.fishingRodTip();
    }

    /** @param playerId 閲覧者UUID @return 対応パックを登録しログインした統合版接続ならtrue */
    public boolean hasBedrockQuestHud(UUID playerId) {
        return readyBedrockQuestHud.contains(playerId);
    }

    /** @param player Proxyが現在の接続の対応パックを確認したオンライン閲覧者 */
    public void markBedrockQuestHudReady(Player player) {
        if (player.isOnline()) readyBedrockQuestHud.add(player.getUniqueId());
    }

    /**
     * Proxy から対応パックの通知を受けた統合版接続を記録します。
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockSkillEffectsReady(Player player) {
        if (player.isOnline()) {
            readyBedrockSkillEffects.add(player.getUniqueId());
        }
    }

    /**
     * Proxy が対応パックを確認した統合版の接続を、メインスレッドで記録します。
     *
     * @param player 通知が届いた現在のオンラインプレイヤー
     */
    public void markBedrockGameplaySoundsReady(Player player) {
        if (player.isOnline()) {
            readyBedrockGameplaySounds.add(player.getUniqueId());
        }
    }

    /**
     * 対応する管理パックを適用済みの Java 版接続か判定します。パケット送信スレッドから参照できます。
     *
     * @param playerId 閲覧者の UUID
     * @return ツールチップの互換版が一致し、適用に成功した場合は true
     */
    public boolean hasJavaItemTooltips(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.itemTooltips();
    }

    /**
     * 対応パックの通知を受け取った統合版接続か判定します。パケット送信スレッドから参照できます。
     *
     * @param playerId 閲覧者の UUID
     * @return 接続時のパックがツールチップに対応する場合は true
     */
    public boolean hasBedrockItemTooltips(UUID playerId) {
        return readyBedrockItemTooltips.contains(playerId) || hasBedrockSkillTooltips(playerId);
    }

    public boolean hasJavaSkillTooltips(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.itemTooltips() && pack.skillTooltips();
    }

    public boolean hasBedrockSkillTooltips(UUID playerId) {
        return readyBedrockSkillTooltips.contains(playerId);
    }

    /**
     * @param playerId 閲覧者 UUID
     * @param revision RPG が要求するアクションリング HUD 互換性識別子
     * @return 現在の統合版接続で互換性識別子が一致する場合は true
     */
    public boolean hasBedrockActionRingHud(UUID playerId, String revision) {
        return revision.equals(bedrockActionRingHudRevisions.get(playerId));
    }

    /**
     * Proxy から確認を受けた接続にアクションリング HUD の利用を許可します。
     *
     * @param player 対象プレイヤー
     * @param revision 接続中に選んだパックの互換性識別子
     */
    public void markBedrockActionRingHudReady(Player player, String revision) {
        if (usesBedrockPack(player.getUniqueId(), player.getName())
                && plugin.getServer().getPlayer(player.getUniqueId()) == player) {
            bedrockActionRingHudRevisions.put(player.getUniqueId(), revision);
        }
    }

    /**
     * Proxy が通知した統合版接続をメインスレッドで記録し、初回だけ表示を再送します。
     *
     * @param player 通知が届いた現在のオンラインプレイヤー
     */
    public void markBedrockItemTooltipsReady(Player player) {
        if (player.isOnline() && readyBedrockItemTooltips.add(player.getUniqueId())
            && !hasBedrockSkillTooltips(player.getUniqueId())) {
            player.updateInventory();
        }
    }

    /** 接続した統合版クライアントの技別字形が使用可能になったため、所持品の表示を更新します。 */
    public void markBedrockSkillTooltipsReady(Player player) {
        if (player.isOnline() && readyBedrockSkillTooltips.add(player.getUniqueId())) {
            player.updateInventory();
        }
    }

    /**
     * 個人情報HUDを含むJava版の管理パックを適用済みか判定します。
     * @param playerId 表示対象のUUID
     * @return 対応パックの適用が成功済みならtrue
     */
    public boolean hasJavaProfileHud(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.profileHud() != null;
    }

    /**
     * 横長の戦闘ゲージ字形を含む管理パックが適用済みか判定します。
     * @param playerId 表示対象のUUID
     * @return 対応パックの適用が成功済みならtrue
     */
    public boolean hasWideJavaCombatMeter(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        ResourcePackRepository.ProfileHud profileHud = pack == null ? null : pack.profileHud();
        return profileHud != null && profileHud.wideCombatMeter();
    }

    /**
     * 読みやすさを調整した字形を含む管理Javaパックを適用済みか判定します。
     * @param playerId 表示対象のUUID
     * @return 読みやすさ調整版の適用が成功済みならtrue
     */
    public boolean hasReadableJavaHudTypeface(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        ResourcePackRepository.ProfileHud profileHud = pack == null ? null : pack.profileHud();
        return profileHud != null && profileHud.version() >= 3;
    }

    /**
     * 正式クラス名と状態異常アイコンを収録したJavaパックが適用済みか判定します。
     * @param playerId 表示対象のUUID
     * @return 互換版4の適用が成功済みならtrue
     */
    public boolean hasJavaHudV4(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        ResourcePackRepository.ProfileHud profileHud = pack == null ? null : pack.profileHud();
        return profileHud != null && profileHud.version() >= 4;
    }

    /**
     * Minecraft調の書体とバフアイコンを含むJava版パックの適用を確認します。
     * @param playerId 表示対象のUUID
     * @return 対応パックの適用が成功済みならtrue
     */
    public boolean hasJavaHudV5(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        ResourcePackRepository.ProfileHud profileHud = pack == null ? null : pack.profileHud();
        return profileHud != null && profileHud.version() >= 5;
    }

    /**
     * 小さい正式クラス名の字形を含むJava版パックの適用を確認します。
     * @param playerId 表示対象のUUID
     * @return 横長HUD用の対応パックの適用が成功済みならtrue
     */
    public boolean hasJavaHudV6(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        ResourcePackRepository.ProfileHud profileHud = pack == null ? null : pack.profileHud();
        return profileHud != null && profileHud.version() >= 6;
    }

    /**
     * Sunbird演出の互換版1を含む管理Javaパックを適用済みか確認します。
     *
     * @param playerId 閲覧者のUUID
     * @return 対応版の適用が成功済みならtrue
     */
    public boolean hasSunbirdPresentation(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.sunbirdPresentation();
    }

    /** 分割モデルと連続エフェクトを含む管理 Java パックの適用成功を確認します。 */
    public boolean hasSunbirdPresentationV2(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.sunbirdPresentationV2();
    }

    /**
     * セレネアの互換版1を含む管理Javaパックの適用成功を確認します。
     * @param playerId 閲覧者のUUID
     * @return 対応版が適用済みならtrue
     */
    public boolean hasJavaSeleneaPresentation(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.seleneaPresentation();
    }

    /** 苔むしたゾンビのモデルを含む管理パックの読み込み成功を確認します。 */
    public boolean hasJavaMossZombiePresentation(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.mossZombiePresentation();
    }

    /** 安全床と灯籠を収録した互換版3のJavaパックを適用済みの場合だけ表示します。 */
    public boolean hasJavaMossZombieRefuge(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.mossZombieVersion() == 3;
    }

    /**
     * Proxyが確認した統合版パックの対応状態を調べます。
     * @param playerId 閲覧者のUUID
     * @return 現在の接続が対応パックを読み込んだ場合はtrue
     */
    public boolean hasBedrockSeleneaPresentation(UUID playerId) {
        return readyBedrockSeleneaPresentation.contains(playerId);
    }

    /**
     * Proxyから届いた互換版1の通知を現在のオンライン接続に登録します。
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockSeleneaPresentationReady(Player player) {
        if (player.isOnline()) readyBedrockSeleneaPresentation.add(player.getUniqueId());
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 不死鳥の本体モデルを含む管理Javaパックの適用に成功した場合はtrue
     */
    public boolean hasJavaArchmagePhoenixPresentation(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.archmagePhoenixPresentation();
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 現在の統合版接続で不死鳥の本体モデルを描画できる場合はtrue
     */
    public boolean hasBedrockArchmagePhoenixPresentation(UUID playerId) {
        return readyBedrockArchmagePhoenixPresentation.contains(playerId);
    }

    /**
     * Proxyの互換版1の通知をオンライン接続に登録します。
     * @param player 通知対象の閲覧者
     */
    public void markBedrockArchmagePhoenixPresentationReady(Player player) {
        if (player.isOnline()) readyBedrockArchmagePhoenixPresentation.add(player.getUniqueId());
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 天球心臓ニクセロンの本体と技を含む管理Javaパックの適用に成功した場合はtrue
     */
    public boolean hasJavaNyxeronPresentation(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.nyxeronPresentation();
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 現在の統合版接続でニクセロンの本体と技を描画できる場合はtrue
     */
    public boolean hasBedrockNyxeronPresentation(UUID playerId) {
        return readyBedrockNyxeronPresentation.contains(playerId);
    }

    /**
     * Proxyの互換版1の通知をオンライン接続に登録します。
     * @param player 通知対象の閲覧者
     */
    public void markBedrockNyxeronPresentationReady(Player player) {
        if (player.isOnline()) readyBedrockNyxeronPresentation.add(player.getUniqueId());
    }

    /**
     * 戦闘報酬プレートの互換版1を含む管理Javaパックの適用成功を確認します。
     *
     * @param playerId 閲覧者のUUID
     * @return 対応版が適用済みならtrue
     */
    public boolean hasJavaCombatRewardPlaque(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.combatRewardPlaque();
    }

    /** @param playerId 閲覧者UUID @return 適用済みJavaパックが挑戦演出v1に対応する場合true */
    public boolean hasJavaChallengeCountdown(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.challengeCountdown();
    }

    /**
     * @param playerId 表示先の接続UUID
     * @return ダンジョン生成演出v1を含む管理パックの適用に成功したJava版接続ならtrue
     */
    public boolean hasJavaDungeonGeneration(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        if (pack == null || !pack.dungeonGeneration()) return false;
        var astPlayer = AstPlayerCache.get(playerId);
        return astPlayer == null || !astPlayer.isBedrock();
    }

    /**
     * @param playerId 表示先の接続UUID
     * @return 挑戦開始の組み合わせ表示と関連素材が揃ったJavaパックの適用に成功した場合true
     */
    public boolean hasJavaChallengeEntry(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.challengeEntry() && hasJavaDungeonGeneration(playerId);
    }

    /** @param playerId 閲覧者UUID @return 現在の統合版接続が挑戦演出v1に対応する場合true */
    public boolean hasBedrockChallengeCountdown(UUID playerId) {
        return readyBedrockChallengeCountdown.contains(playerId);
    }

    /** @param player Proxyが確認した現在のオンライン接続 */
    public void markBedrockChallengeCountdownReady(Player player) {
        if (player.isOnline()) readyBedrockChallengeCountdown.add(player.getUniqueId());
    }

    /**
     * 対応する管理パックを適用した接続だけがダンジョンクリア音を使えます。
     * @param player 再生対象のプレイヤー
     * @return 専用音を含むパックの適用を確認済みなら true
     */
    public boolean hasDungeonClearSound(Player player) {
        UUID viewer = player.getUniqueId();
        var pack = appliedJavaPack(viewer);
        return readyBedrockDungeonClearSound.contains(viewer) || (pack != null && pack.dungeonClearSound());
    }

    /**
     * Proxy が検証した Bedrock パックのダンジョンクリア音対応を記録します。
     * @param player 対応通知を受信したオンラインプレイヤー
     */
    public void markBedrockDungeonClearSoundReady(Player player) {
        if (player.isOnline()) readyBedrockDungeonClearSound.add(player.getUniqueId());
    }

    /**
     * プレイヤーの現在の接続で、レベルアップ専用音を使用できるか判定します。
     *
     * @param player 接続を確認するプレイヤー
     * @return 対応する Java 版パックの適用、または統合版の専用音対応を確認済みなら true
     */
    public boolean hasLevelUpSounds(Player player) {
        UUID viewer = player.getUniqueId();
        var pack = appliedJavaPack(viewer);
        return readyBedrockLevelUpSounds.contains(viewer) || (pack != null && pack.levelUpSounds());
    }

    /**
     * プロキシが通知した統合版セッションのレベルアップ音対応を記録します。
     *
     * @param player 現在のバックエンドに接続中のプレイヤー
     */
    public void markBedrockLevelUpSoundsReady(Player player) {
        if (player.isOnline()) readyBedrockLevelUpSounds.add(player.getUniqueId());
    }

    /**
     * 受付モデル対応の管理Javaパックが現在の接続で適用済みか確認します。
     * @param playerId 閲覧者のUUID
     * @return 受付モデル対応を宣言したパックの適用が成功済みならtrue
     */
    public boolean hasJavaReceptionDisplay(UUID playerId) {
        var pack = appliedJavaPack(playerId);
        return pack != null && pack.receptionDisplay();
    }

    /**
     * Proxyが確認した統合版パックの戦闘報酬プレート対応状態を調べます。
     *
     * @param playerId 閲覧者のUUID
     * @return 現在の接続が対応パックを読み込んだ場合はtrue
     */
    public boolean hasBedrockCombatRewardPlaque(UUID playerId) {
        return readyBedrockCombatRewardPlaque.contains(playerId);
    }

    /**
     * Proxyから届いた戦闘報酬プレートの対応通知を現在の接続に登録します。
     *
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockCombatRewardPlaqueReady(Player player) {
        if (player.isOnline()) {
            readyBedrockCombatRewardPlaque.add(player.getUniqueId());
        }
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 現在の統合版接続が表示寿命を指定できる場合はtrue
     */
    public boolean hasBedrockCombatRewardPlaqueTiming(UUID playerId) {
        return readyBedrockCombatRewardPlaqueTiming.contains(playerId);
    }

    /**
     * 表示寿命に対応したパックを通知された接続に記録します。
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockCombatRewardPlaqueTimingReady(Player player) {
        if (player.isOnline()) {
            readyBedrockCombatRewardPlaqueTiming.add(player.getUniqueId());
            readyBedrockCombatRewardPlaque.add(player.getUniqueId());
        }
    }

    /**
     * @param playerId 閲覧者のUUID
     * @return 現在の統合版接続が横幅を指定できる場合はtrue
     */
    public boolean hasBedrockCombatRewardPlaqueWidth(UUID playerId) {
        return readyBedrockCombatRewardPlaqueWidth.contains(playerId);
    }

    /**
     * 可変幅のパックに対応した接続として、従来の描画・時間への対応も記録します。
     * @param player 通知の対象プレイヤー
     */
    public void markBedrockCombatRewardPlaqueWidthReady(Player player) {
        if (player.isOnline()) {
            markBedrockCombatRewardPlaqueTimingReady(player);
            readyBedrockCombatRewardPlaqueWidth.add(player.getUniqueId());
        }
    }

    /**
     * 退出時に、この接続の取得待ちと適用状態を解除します。
     *
     * @param player 退出した接続
     */
    public void forgetViewer(Player player) {
        UUID playerId = player.getUniqueId();
        var applied = appliedJavaPacks.get(playerId);
        if (applied != null && applied.player() == player) appliedJavaPacks.remove(playerId, applied);
        readyBedrockGameplaySounds.remove(playerId);
        readyBedrockChallengeCountdown.remove(playerId);
        readyBedrockDungeonClearSound.remove(playerId);
        readyBedrockLevelUpSounds.remove(playerId);
        readyBedrockSeleneaPresentation.remove(playerId);
        readyBedrockArchmagePhoenixPresentation.remove(playerId);
        readyBedrockNyxeronPresentation.remove(playerId);
        readyBedrockItemTooltips.remove(playerId);
        readyBedrockSkillTooltips.remove(playerId);
        readyBedrockWeaponAttackProjectiles.remove(playerId);
        readyBedrockSkillEffects.remove(playerId);
        readyBedrockCombatRewardPlaque.remove(playerId);
        readyBedrockCombatRewardPlaqueTiming.remove(playerId);
        readyBedrockCombatRewardPlaqueWidth.remove(playerId);
        readyBedrockQuestHud.remove(playerId);
        bedrockActionRingHudRevisions.remove(playerId);
    }

    /**
     * 統合版接続かを設定済みのFloodgate名prefixで判定します。
     *
     * @param playerName Bukkit接続名
     * @return 統合版向けに扱う接続ならtrue
     */
    public boolean isBedrock(String playerName) {
        return BedrockPlayerDetector.isBedrock(playerName, configProperties.getResourcePackBedrockNamePrefixes());
    }

}
