package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.account.service.AccountService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.GameModeChangeGuard;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.save.PlayerSaveCoordinator;
import io.github.maaasu.astralRecord.feature.player.save.PlayerSaveTrigger;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.user.model.UserModel;
import io.github.maaasu.astralRecord.feature.user.service.UserService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * プレイヤー機能のビジネスロジックを担うサービスクラス。
 * ログイン時の AstPlayer 構築・キャッシュ登録・OP権限付与を管理します。
 */
public class PlayerService {

    private static final long JOIN_SAVE_WAIT_SECONDS = 30L;

    private io.github.maaasu.astralRecord.feature.pet.service.PetService petService;
    private io.github.maaasu.astralRecord.feature.pet.service.PetRuntimeService petRuntime;
    /** 読み込み・退出保存と同じ境界にペットを接続します。構築時に一度呼びます。 */
    public void setPetServices(io.github.maaasu.astralRecord.feature.pet.service.PetService service,
        io.github.maaasu.astralRecord.feature.pet.service.PetRuntimeService runtime){petService=service;petRuntime=runtime;}
    private final UserService userService;
    private final AccountService accountService;
    private final InventoryService inventoryService;
    private final InventorySaveCoordinator inventorySaveCoordinator;
    private final InventoryPersistence inventoryPersistence;
    private final PlayerInventoryStateRegistry inventoryStateRegistry;
    private final StatusService statusService;
    private final PlayerSaveCoordinator playerSaveCoordinator;
    private final PlayerRegionService playerRegionService;
    private PlayerPlayTimeService playTimeService;
    private PlayerControlsService controlsService;

    /** 操作状態を参加transactionと保存境界へ接続します。初期化時に一度呼びます。
     * @param service 操作状態の捕捉・復元サービス
     */
    public void setControlsService(@NotNull PlayerControlsService service) { controlsService = java.util.Objects.requireNonNull(service); }
    private java.util.function.Consumer<AstPlayer> logoutStateSavedListener = ignored -> { };

    /** 全退出保存のACK後、inventory解放前に呼ぶ非同期境界処理を登録する。Bukkit APIは使用しない。 */
    public void setLogoutStateSavedListener(@NotNull java.util.function.Consumer<AstPlayer> listener) {
        logoutStateSavedListener = java.util.Objects.requireNonNull(listener);
    }

    /**
     * プレイ時間を参加確定と退出保存の境界へ接続します。初期化時に一度呼び出します。
     * @param service アカウント別の計測・保存サービス
     */
    public void setPlayTimeService(@NotNull PlayerPlayTimeService service) {
        playTimeService = java.util.Objects.requireNonNull(service);
    }

    /**
     * プレイヤーサービスを構築します。
     *
     * @param userService ユーザーサービス
     * @param accountService アカウントサービス
     * @param inventoryService インベントリサービス
     * @param inventorySaveCoordinator インベントリ保存コーディネーター
     * @param inventoryPersistence インベントリ永続化
     * @param inventoryStateRegistry インベントリ状態レジストリ
     * @param statusService ステータスサービス
     * @param playerSaveCoordinator プレイヤー保存コーディネーター
     * @param playerRegionService プレイヤー地域サービス
     */
    public PlayerService(
        UserService userService,
        AccountService accountService,
        InventoryService inventoryService,
        InventorySaveCoordinator inventorySaveCoordinator,
        InventoryPersistence inventoryPersistence,
        PlayerInventoryStateRegistry inventoryStateRegistry,
        StatusService statusService,
        PlayerSaveCoordinator playerSaveCoordinator,
        PlayerRegionService playerRegionService
    ) {
        this.userService = userService;
        this.accountService = accountService;
        this.inventoryService = inventoryService;
        this.inventorySaveCoordinator = inventorySaveCoordinator;
        this.inventoryPersistence = inventoryPersistence;
        this.inventoryStateRegistry = inventoryStateRegistry;
        this.statusService = statusService;
        this.playerSaveCoordinator = playerSaveCoordinator;
        this.playerRegionService = playerRegionService;
    }

    /**
     * プレイヤーのログインに必要な外部データを取得します。
     * <p>
     * Repository 層で HTTP API / DB 通信が発生するため、必ず Bukkit メインスレッド外から呼び出してください。
     *
     * @param playerUuid ログインしたプレイヤー UUID
     * @param playerName ログ出力用のプレイヤー名
     * @return ログイン反映に必要なデータ。先行保存の待機に失敗した場合など、取得できない場合は null
     */
    public @Nullable PlayerJoinData loadPlayerJoinData(@NotNull UUID playerUuid, @NotNull String playerName) {
        var user = loadPlayerJoinUser(playerUuid, playerName);
        if (user == null) {
            return null;
        }

        var account = loadPlayerJoinAccount(user, playerName);
        if (account == null) {
            return null;
        }

        // インベントリ・装備ロードアウトを API から取得し、in-memory state として構築する。
        // 以降のゲームロジックは PlayerInventoryState のみを参照し、API 通信は autosave/logout のみで発生する。
        try {
            return new PlayerJoinData(user, account, loadPlayerJoinInventoryState(account));
        } catch (CompletionException failure) {
            Logger.error(LogId.E_5070, failure, playerName);
            return null;
        }
    }

    /**
     * プレイヤー参加時に必要なユーザーデータを取得します。
     * <p>
     * API 通信を伴うため Bukkit メインスレッド外から呼び出してください。取得できない場合は警告ログを残し、
     * 後続の参加ロードを中断できるよう {@code null} を返します。
     *
     * @param playerUuid ログインしたプレイヤー UUID
     * @param playerName ログ出力用のプレイヤー名
     * @return ユーザーデータ。取得できない場合は {@code null}
     */
    public @Nullable UserModel loadPlayerJoinUser(@NotNull UUID playerUuid, @NotNull String playerName) {
        var user = userService.getUser(playerUuid);
        if (user == null) {
            Logger.log(LogId.W_5070, playerName);
        }
        return user;
    }

    /**
     * 接続前処理で確認した、参加者本人以外の同一IPユーザーの有無を取得して破棄します。
     *
     * @param playerUuid 参加したプレイヤー UUID
     * @return 同一IPで登録済みの他ユーザーが存在する場合は true
     */
    public boolean consumePendingSameIpUser(@NotNull UUID playerUuid) {
        return userService.consumePendingSameIpUser(playerUuid);
    }

    /**
     * プレイヤー参加時に使用する選択中アカウントを取得します。
     * <p>
     * API 通信を伴うため Bukkit メインスレッド外から呼び出してください。
     *
     * @param user ユーザーデータ
     * @param playerName ログ出力用のプレイヤー名
     * @return 選択中アカウント。取得できない場合は {@code null}
     */
    public @Nullable AccountModel loadPlayerJoinAccount(@NotNull UserModel user, @NotNull String playerName) {
        var account = accountService.getSelectedAccount(user.getUuid(), user.getAccountId());
        if (account == null) {
            Logger.log(LogId.W_5070, playerName);
        }
        return account;
    }

    /**
     * プレイヤー参加時のインベントリ state を API から読み込みます。
     * <p>
     * API 通信を伴うため Bukkit メインスレッド外から呼び出してください。レジストリへの公開は、
     * ログイン試行が現在も有効と確認した後に {@link #applyPlayerJoin(Player, PlayerJoinData)} が行います。
     *
     * @param account 選択中アカウント
     * @return 読み込んだインベントリ state と保持 state 引き継ぎ情報
     * @throws CompletionException 先行保存の待機が失敗、中断、または期限切れになった場合
     */
    public @NotNull PlayerJoinInventoryState loadPlayerJoinInventoryState(@NotNull AccountModel account) {
        awaitRecoveryBeforePlayerJoin(account.getUuid());
        if (petService != null) {
            awaitJoinSave(petService.flush(account.getUuid()), "pet save");
            petService.loadAccount(account.getUuid());
        }
        var controls = controlsService == null ? null : controlsService.load(account.getUuid());
        InventorySaveCoordinator.RetainedStateLease retainedLease =
            inventorySaveCoordinator.claimRetainedState(account.getUuid());
        if (retainedLease != null) {
            return new PlayerJoinInventoryState(retainedLease.state(), retainedLease, controls);
        }
        PlayerInventoryState inventoryState = inventoryPersistence.load(account.getUuid());
        return new PlayerJoinInventoryState(inventoryState, null, controls);
    }

    /**
     * 中断されたログイン試行が保持 state を取得していた場合、後続試行へ返却します。
     *
     * @param inventoryState 中断したログイン試行のインベントリ state
     */
    public void discardPlayerJoinInventoryState(@NotNull PlayerJoinInventoryState inventoryState) {
        if (inventoryState.retainedLease() != null) {
            inventorySaveCoordinator.releaseRetainedStateLease(inventoryState.retainedLease());
            return;
        }
        inventoryStateRegistry.remove(inventoryState.state().getAccountId(), inventoryState.state());
    }

    /**
     * 取得済みデータを Bukkit プレイヤーへ反映します。
     * <p>
     * {@link AstPlayer} の構築、権限・ゲームモード・インベントリ GUI の反映は Bukkit API を触るため、
     * 必ず Bukkit メインスレッドから呼び出してください。
     *
     * @param player ログインした Bukkit プレイヤー
     * @param joinData 非同期で取得済みのログインデータ
     * @return ログインデータを反映できた場合は {@code true}
     */
    public boolean applyPlayerJoin(@NotNull Player player, @NotNull PlayerJoinData joinData) {
        PlayerJoinApplication application = applyPlayerJoinTransactional(player, joinData);
        if (application == null) {
            return false;
        }
        try {
            commitPlayerJoin(application);
            return true;
        } catch (RuntimeException | Error failure) {
            rollbackPlayerJoin(application);
            throw failure;
        }
    }

    /**
     * 取得済みデータをロールバック可能な参加反映として Bukkit プレイヤーへ適用します。
     * <p>
     * メソッド内で例外が発生した場合は、公開済みの GUI・地域・キャッシュ・inventory state と
     * Bukkit プレイヤー状態を逆順に復元してから例外を再送出します。呼び出し後の処理に失敗した場合は、
     * 戻り値を {@link #rollbackPlayerJoin(PlayerJoinApplication)} へ渡してください。
     * 初回参加とアカウント再ロードの両方で、API から読み込んだ account.mode を正本にします。
     * Bukkit の保存済みゲームモードによる補正は行いません。
     *
     * @param player ログインした Bukkit プレイヤー
     * @param joinData 非同期で取得済みのログインデータ
     * @return 反映済み参加処理。参加条件を満たさない場合は {@code null}
     * @throws RuntimeException 参加反映中に処理が失敗した場合
     */
    public @Nullable PlayerJoinApplication applyPlayerJoinTransactional(
        @NotNull Player player,
        @NotNull PlayerJoinData joinData
    ) {
        if (!player.isOnline() || AstPlayerCache.contains(player.getUniqueId())) {
            return null;
        }

        PlayerJoinApplication application = new PlayerJoinApplication(
            player,
            joinData,
            capturePlayerRuntime(player),
            inventoryStateRegistry.get(joinData.account().getUuid())
        );
        try {
            AccountModel joinAccount = joinData.account();
            application.astPlayer = new AstPlayer(player, joinData.user(), joinAccount);
            inventoryStateRegistry.put(joinData.inventoryState().state());
            application.inventoryPublished = true;
            application.inventorySnapshot = inventoryService.snapshotState(joinData.account().getUuid());

            AstPlayerCache.put(application.astPlayer);
            application.cachePublished = true;
            application.regionInitialized = true;
            playerRegionService.initializeRegion(application.astPlayer);
            // AstPlayerCache 登録後にコマンドツリーを再送し、permission 反映後の公開条件で同期する。
            player.updateCommands();
            // hotbar描画と初回status計算は、復元した選択slotを装備正本として参照する。
            if (controlsService != null && joinData.inventoryState().controls() != null)
                controlsService.apply(player, joinData.inventoryState().controls());
            if (joinAccount.getMode().shouldReflectInventoryToGui()) {
                inventoryService.applyInventoriesToGuiOnJoin(application.astPlayer);
            } else if (isToolInventoryMode(joinAccount.getMode())) {
                inventoryService.applyToolInventoryToGui(application.astPlayer);
            }
            var refreshed = statusService.refreshStatus(application.astPlayer);
            application.astPlayer.getDodgeCharges().reset(refreshed.getMaxValue(StatusType.DODGE_COUNT));
            return application;
        } catch (RuntimeException | Error failure) {
            rollbackPlayerJoin(application);
            throw failure;
        }
    }

    /**
     * 参加反映後の後続処理が失敗した場合に、当該参加処理が公開した状態だけを破棄します。
     * 同じ処理を複数回渡しても二重解放せず、後続セッションのキャッシュは削除しません。
     *
     * @param application {@link #applyPlayerJoinTransactional(Player, PlayerJoinData)} の戻り値
     */
    public void rollbackPlayerJoin(@NotNull PlayerJoinApplication application) {
        if (!application.beginRollback()) {
            return;
        }

        if(petRuntime!=null&&application.astPlayer!=null)petRuntime.dismiss(application.astPlayer);
        Player player = application.player;
        UUID playerId = player.getUniqueId();
        UUID accountId = application.joinData.account().getUuid();

        runJoinRollbackStep(player, player::closeInventory);
        runJoinRollbackStep(player, () -> restoreInventoryContents(player, application.runtimeSnapshot.inventoryContents()));
        if (application.inventorySnapshot != null) {
            runJoinRollbackStep(player, () -> inventoryService.restoreState(application.inventorySnapshot));
        }
        if (application.regionInitialized) {
            runJoinRollbackStep(player, () -> playerRegionService.clearPlayer(playerId));
        }
        if (application.cachePublished && application.astPlayer != null) {
            runJoinRollbackStep(player, () -> AstPlayerCache.remove(playerId, application.astPlayer));
        }
        runJoinRollbackStep(player, () -> inventoryService.clearClickGuard(accountId));
        if (application.inventoryPublished) {
            runJoinRollbackStep(player, () -> discardPlayerJoinInventoryState(application.joinData.inventoryState()));
            PlayerInventoryState previousState = application.previousInventoryState;
            if (previousState != null
                && previousState != application.joinData.inventoryState().state()
                && inventoryStateRegistry.get(accountId) == null) {
                runJoinRollbackStep(player, () -> inventoryStateRegistry.put(previousState));
            }
        }
        restorePlayerRuntime(player, application.runtimeSnapshot);
        runJoinRollbackStep(player, player::updateInventory);
        runJoinRollbackStep(player, player::updateCommands);
    }

    /**
     * 後続 feature を含む参加反映が完了したことを確定し、retained-state lease をオンライン状態へ移します。
     * 参加確定後からアカウントの通常プレイ時間を計測します。
     * より新しいログイン試行が lease を取得済みの場合は確定せず、呼び出し元でロールバックできるよう例外を返します。
     *
     * @param application 確定する参加反映
     * @throws IllegalStateException retained-state lease の所有世代が失効している場合
     */
    public void commitPlayerJoin(@NotNull PlayerJoinApplication application) {
        if (application.committed || application.rolledBack) {
            return;
        }
        InventorySaveCoordinator.RetainedStateLease retainedLease =
            application.joinData.inventoryState().retainedLease();
        if (retainedLease != null && !inventorySaveCoordinator.commitRetainedStateLease(retainedLease)) {
            throw new IllegalStateException("retained inventory state lease is no longer current");
        }
        application.committed = true;
        if (controlsService != null && application.astPlayer != null && application.joinData.inventoryState().controls() != null)
            controlsService.commit(application.astPlayer, application.joinData.inventoryState().controls());
        if(petRuntime!=null&&application.astPlayer!=null)petRuntime.refresh(application.astPlayer);
        if (playTimeService != null && application.astPlayer != null) {
            playTimeService.startSession(application.astPlayer);
        }
    }

    /**
     * プレイヤーのログアウト処理を行います。
     * {@link AstPlayerCache} からプレイヤーを削除します。
     * 保存登録前に通常プレイ時間の最終経過分を捕捉し、計測を終了します。
     *
     * @param player ログアウトした Bukkit プレイヤー
     * @return ログアウト保存の完了結果
     */
    public @NotNull CompletableFuture<Boolean> onPlayerQuit(Player player) {
        CompletableFuture<Boolean> save = CompletableFuture.completedFuture(true);
        var astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null) {
            UUID accountId = astPlayer.getAccount().getUuid();
            if (playTimeService != null) playTimeService.stopSession(astPlayer);
            if(petRuntime!=null)petRuntime.dismiss(astPlayer);
            playerRegionService.clearPlayer(player.getUniqueId());
            // Bukkit inventory の参照だけをメインスレッドで完了させ、API I/O は保存キューへ委譲する。
            playerSaveCoordinator.prepare(astPlayer, PlayerSaveTrigger.LOGOUT);
            PlayerInventoryState state = inventoryStateRegistry.get(accountId);
            save = inventorySaveCoordinator.saveOnLogoutWithResult(
                accountId,
                state,
                () -> {
                    boolean saved = playerSaveCoordinator.save(astPlayer, PlayerSaveTrigger.LOGOUT)
                            && !accountService.hasPendingClassProgress(accountId)
                            && (state == null || !inventoryPersistence.hasPendingChanges(state));
                    return saved;
                }
            );
            inventoryService.clearClickGuard(accountId);
            inventoryService.clearEquippedSetEffectDisplayCounts(accountId);
        }
        if (astPlayer != null) {
            statusService.clearShieldRuntimeState(astPlayer);
        } else {
            statusService.clearShieldRuntimeState(player.getUniqueId());
        }
        AstPlayerCache.remove(player.getUniqueId());
        if (astPlayer != null) {
            AstPlayer logoutPlayer = astPlayer;
            UUID accountId = logoutPlayer.getAccount().getUuid();
            long petGeneration = petService == null ? -1 : petService.generation(accountId);
            CompletableFuture<Void> petFlush = petService == null
                ? CompletableFuture.completedFuture(null) : petService.flush(accountId);
            return finishLogoutAfterRelatedSaves(save, petFlush, () -> {
                if (petService != null) petService.releaseSavedAccount(accountId, petGeneration);
                if (controlsService != null) controlsService.releaseSaved(logoutPlayer);
                logoutStateSavedListener.accept(logoutPlayer);
            });
        }
        return save;
    }

    /** Core と pet の保存が両方成功した後だけ旧 runtime account session の終了を始める。 */
    static CompletableFuture<Boolean> finishLogoutAfterRelatedSaves(
        CompletableFuture<Boolean> coreSave, CompletableFuture<Void> petFlush, Runnable onSaved) {
        return coreSave.thenCombine(petFlush, (saved, ignored) -> saved).thenApply(saved -> {
            if (saved) onSaved.run();
            return saved;
        });
    }

    /**
     * 保存不能と判定されたオンラインセッションを保存せずに切り離し、再ロード前の runtime state を破棄します。
     * <p>
     * Bukkit API を操作するため、呼出し元は Bukkit メインスレッドで実行してください。
     * 保存 lane または外部原子操作が残っている場合、返却 future はそれらの終了後に完了します。
     * 完了後は {@link InventorySaveCoordinator#finishAccountRecovery(UUID)} を呼び、再ロードした
     * account の通常操作受付を再開してください。
     *
     * @param player 破棄対象の Bukkit プレイヤー
     * @return 旧 inventory state と保存補助 cache の破棄完了 future
     */
    public @NotNull CompletableFuture<Void> discardOnlineSessionForRecovery(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return CompletableFuture.completedFuture(null);
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        if (playTimeService != null) playTimeService.stopSession(astPlayer);
        if(petRuntime!=null)petRuntime.dismiss(astPlayer);
        if(petService!=null)petService.forgetAccount(accountId);
        CompletableFuture<Void> disposal = inventorySaveCoordinator.discardAccountForRecovery(accountId);

        player.closeInventory();
        playerRegionService.clearPlayer(player.getUniqueId());
        inventoryService.clearClickGuard(accountId);
        inventoryService.clearHiddenEntriesFromGui(accountId);
        inventoryService.clearEquippedSetEffectDisplayCounts(accountId);
        statusService.clearShieldRuntimeState(astPlayer);
        AstPlayerCache.remove(player.getUniqueId(), astPlayer);
        player.updateCommands();
        return disposal.thenRun(() -> {
            if (playTimeService != null) playTimeService.discardAccountState(accountId);
            if (controlsService != null) controlsService.discard(accountId);
        });
    }

    /**
     * ログアウト済み account の保存不能 runtime state を保存せずに破棄します。
     *
     * @param accountId 破棄対象 account ID
     * @return 旧 state と保存補助 cache の破棄完了 future
     */
    public @NotNull CompletableFuture<Void> discardAccountStateForRecovery(@NotNull UUID accountId) {
        return inventorySaveCoordinator.discardAccountForRecovery(accountId).thenRun(() -> {
            if (playTimeService != null) playTimeService.discardAccountState(accountId);
            if (controlsService != null) controlsService.discard(accountId);
        });
    }

    /**
     * 再ロード終了後に、対象 account の保存・操作受付を再開します。
     *
     * @param accountId 復旧を終了する account ID
     */
    public void finishAccountRecovery(@NotNull UUID accountId) {
        inventorySaveCoordinator.finishAccountRecovery(accountId);
    }

    /**
     * Bukkit メインスレッド外で、同一 account の保存不能復旧と先行保存を最大30秒待機します。
     *
     * @param accountId 読み込む account ID
     * @throws CompletionException 待機が失敗、中断、または期限切れになった場合
     */
    public void awaitRecoveryBeforePlayerJoin(@NotNull UUID accountId) {
        awaitJoinSave(inventorySaveCoordinator.awaitQueuedSaves(accountId), "inventory save or recovery");
    }

    /**
     * 先行処理の future を変更せず、参加ロード側の待機だけに期限を設定します。
     *
     * @param save 先行処理の完了を表す future
     * @param stage 例外ログで識別する待機段階
     * @throws CompletionException 待機が失敗、中断、または期限切れになった場合
     */
    private static void awaitJoinSave(CompletableFuture<Void> save, String stage) {
        try {
            save.get(JOIN_SAVE_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            throw new CompletionException(
                "Player join timed out waiting for " + stage + " after " + JOIN_SAVE_WAIT_SECONDS + " seconds",
                timeout
            );
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompletionException(interrupted);
        } catch (ExecutionException failure) {
            throw new CompletionException(failure.getCause());
        }
    }

    /**
     * チャンネル移動前に Bukkit 上の最新状態を取り込み、統合プレイヤー状態を SQL へ確定します。
     * セッションと各 runtime cache は保持したままなので、保存失敗時も現在チャンネルで継続できます。
     *
     * @param player 移動するオンラインプレイヤー
     * @return SQL ACK まで完了した場合だけ {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveForChannelTransfer(@NotNull AstPlayer player) {
        Player bukkit = player.getBukkit();
        if (AstPlayerCache.get(bukkit) != player) {
            return CompletableFuture.completedFuture(false);
        }
        if (playTimeService != null) playTimeService.flushSession(player);
        if (!playerSaveCoordinator.prepare(player, PlayerSaveTrigger.MANUAL)) {
            return CompletableFuture.completedFuture(false);
        }
        var save=inventorySaveCoordinator.saveForBoundary(player.getAccount().getUuid());
        return petService==null?save:petService.flush(player.getAccount().getUuid()).thenCombine(save,(ignored,saved)->saved);
    }

    /**
     * アカウント削除前に、対象アカウントのオンライン実行状態を保存せず破棄します。
     * 削除処理が完了するまで当該 state を保存キューへ渡さないため、削除後に古いデータを再保存しません。
     *
     * @param player 削除対象アカウントを使用中のオンラインプレイヤー
     */
    public void discardOnlineSessionForAccountDeletion(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        if (playTimeService != null) playTimeService.discardAccountState(accountId);
        if (controlsService != null) controlsService.discard(accountId);
        if(petRuntime!=null)petRuntime.dismiss(astPlayer);
        if(petService!=null)petService.forgetAccount(accountId);
        player.closeInventory();
        playerRegionService.clearPlayer(player.getUniqueId());
        inventoryStateRegistry.remove(accountId);
        inventoryService.clearClickGuard(accountId);
        inventoryService.clearHiddenEntriesFromGui(accountId);
        inventoryService.clearEquippedSetEffectDisplayCounts(accountId);
        statusService.clearShieldRuntimeState(astPlayer);
        AstPlayerCache.remove(player.getUniqueId(), astPlayer);
        player.updateCommands();
    }

    /**
     * アカウント削除の直前に、そのアカウントに対して既に受け付けたインベントリ保存を完了させます。
     * 呼び出し元は Bukkit メインスレッド外で待機し、以後は削除前に runtime state を破棄して新しい保存を投入しません。
     *
     * @param accountId 削除するアカウント UUID
     */
    public void awaitQueuedSavesForAccountDeletion(@NotNull UUID accountId) {
        if(petService!=null)petService.flush(accountId).join();
        inventorySaveCoordinator.awaitQueuedSaves(accountId).join();
    }

    /**
     * アカウント切替前に、同一アカウントへ既に登録された保存を完了させます。
     * 呼び出し元は Bukkit メインスレッド外で待機してください。
     *
     * @param accountId 切替前のアカウント UUID
     */
    public void awaitQueuedSavesForAccountSwitch(@NotNull UUID accountId) {
        inventorySaveCoordinator.awaitQueuedSavesOrThrow(accountId).join();
    }

    /**
     * アカウント切替前の旧セッション保存結果と同一アカウントの先行保存を確認します。
     *
     * @param accountId 切替前のアカウント UUID
     * @param logoutSave {@link #onPlayerQuit(Player)} が登録した旧セッション保存
     */
    public void awaitQueuedSavesForAccountSwitch(
        @NotNull UUID accountId,
        @NotNull CompletableFuture<Boolean> logoutSave
    ) {
        inventorySaveCoordinator.awaitQueuedSavesOrThrow(accountId).join();
        if (!Boolean.TRUE.equals(logoutSave.join())) {
            throw new IllegalStateException("旧アカウントの保存に失敗したため切替できません: " + accountId);
        }
    }

    /**
     * プレイヤーログイン履歴を API へ登録します。
     *
     * @param playerUuid プレイヤー UUID
     * @param playerName プレイヤー名
     */
    public void recordLoginHistory(@NotNull UUID playerUuid, @NotNull String playerName) {
        userService.recordUserHistory(playerUuid, "PLAYER_LOGIN", "PLUGIN", "Player login: " + playerName);
    }

    /**
     * プレイヤーログアウト履歴を API へ登録します。
     *
     * @param playerUuid プレイヤー UUID
     * @param playerName プレイヤー名
     */
    public void recordLogoutHistory(@NotNull UUID playerUuid, @NotNull String playerName) {
        userService.recordUserHistory(playerUuid, "PLAYER_LOGOUT", "PLUGIN", "Player logout: " + playerName);
    }

    /**
     * キャッシュ済みオンラインプレイヤーの停止保存をアカウントlaneへ登録します。
     * accepted済みオーブ操作と正本照合の後ろで保存し、成功したセッションだけstate/cacheを解放します。
     * 通常プレイ時間は保存登録前に停止し、最後の経過分を同じsnapshotへ渡します。
     *
     * @return 各プレイヤーの停止保存future
     */
    public @NotNull List<CompletableFuture<Boolean>> saveAllOnlinePlayersAndClear() {
        List<CompletableFuture<Boolean>> saves = new ArrayList<>();
        for (AstPlayer astPlayer : List.copyOf(AstPlayerCache.getAll())) {
            UUID accountId = astPlayer.getAccount().getUuid();
            if (playTimeService != null) playTimeService.stopSession(astPlayer);
            if (inventorySaveCoordinator.hasUnresolvedExternalOperation(accountId)) {
                continue;
            }
            inventoryService.refreshEquipmentDisplaysForSave(astPlayer);
            playerSaveCoordinator.prepare(astPlayer, PlayerSaveTrigger.PLUGIN_DISABLE);
            PlayerInventoryState state = inventoryStateRegistry.get(accountId);
            CompletableFuture<Boolean> save = inventorySaveCoordinator.saveOnLogout(
                accountId,
                state,
                () -> playerSaveCoordinator.save(astPlayer, PlayerSaveTrigger.PLUGIN_DISABLE)
            );
            save.whenComplete((succeeded, throwable) -> {
                if (throwable == null && Boolean.TRUE.equals(succeeded)) {
                    AstPlayerCache.remove(astPlayer.getBukkit().getUniqueId(), astPlayer);
                }
            });
            saves.add(save);
        }
        return List.copyOf(saves);
    }

    /**
     * ログイン反映に必要な外部データ。
     *
     * @param user ユーザーデータ
     * @param account 選択中アカウントデータ
     * @param inventoryState 公開待ちのインベントリ state
     */
    public record PlayerJoinData(
        @NotNull UserModel user,
        @NotNull AccountModel account,
        @NotNull PlayerJoinInventoryState inventoryState
    ) {
    }

    /** ログイン試行で読み込んだインベントリと操作state、保持stateの引き継ぎ情報です。
     * @param state 未公開のinventory state
     * @param retainedLease 保持inventoryのlease。新規読込ならnull
     * @param controls 未公開の操作state。互換呼出しの場合null
     */
    public record PlayerJoinInventoryState(
        @NotNull PlayerInventoryState state,
        @Nullable InventorySaveCoordinator.RetainedStateLease retainedLease,
        @Nullable io.github.maaasu.astralRecord.feature.player.save.AccountControlsState controls
    ) {
        /** 操作stateがない既存のテスト・呼出し元に互換な構築です。
         * @param state 読込inventory state
         * @param retainedLease 保持inventory leaseまたはnull
         */
        public PlayerJoinInventoryState(PlayerInventoryState state, InventorySaveCoordinator.RetainedStateLease retainedLease) {
            this(state, retainedLease, null);
        }
    }

    /**
     * ロールバック対象となる一回のプレイヤー参加反映です。
     * インスタンスの生成と破棄は {@link PlayerService} が管理します。
     */
    public static final class PlayerJoinApplication {
        private final Player player;
        private final PlayerJoinData joinData;
        private final PlayerRuntimeSnapshot runtimeSnapshot;
        private final PlayerInventoryState previousInventoryState;
        private AstPlayer astPlayer;
        private InventoryService.InventoryStateSnapshot inventorySnapshot;
        private boolean inventoryPublished;
        private boolean cachePublished;
        private boolean regionInitialized;
        private boolean rolledBack;
        private boolean committed;

        private PlayerJoinApplication(
            @NotNull Player player,
            @NotNull PlayerJoinData joinData,
            @NotNull PlayerRuntimeSnapshot runtimeSnapshot,
            @Nullable PlayerInventoryState previousInventoryState
        ) {
            this.player = player;
            this.joinData = joinData;
            this.runtimeSnapshot = runtimeSnapshot;
            this.previousInventoryState = previousInventoryState;
        }

        private boolean beginRollback() {
            if (rolledBack || committed) {
                return false;
            }
            rolledBack = true;
            return true;
        }
    }

    private @NotNull PlayerRuntimeSnapshot capturePlayerRuntime(@NotNull Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory == null ? null : cloneContents(inventory.getContents());
        return new PlayerRuntimeSnapshot(
            player.isOp(),
            player.getGameMode(),
            attributeBaseValue(player, Attribute.ENTITY_INTERACTION_RANGE),
            attributeBaseValue(player, Attribute.BLOCK_INTERACTION_RANGE),
            contents, player.getInventory().getHeldItemSlot(), player.getLocation().getYaw(), player.getLocation().getPitch()
        );
    }

    private void restorePlayerRuntime(
        @NotNull Player player,
        @NotNull PlayerRuntimeSnapshot snapshot
    ) {
        if (snapshot.gameMode() != null) {
            runJoinRollbackStep(player, () -> GameModeChangeGuard.setGameMode(player, snapshot.gameMode()));
        }
        runJoinRollbackStep(player, () -> player.setOp(snapshot.op()));
        runJoinRollbackStep(player, () -> player.getInventory().setHeldItemSlot(snapshot.selectedHotbarSlot()));
        runJoinRollbackStep(player, () -> io.github.maaasu.astralRecord.shared.teleport.PlayerTeleportService.restoreLookDirection(
            player, snapshot.viewYaw(), snapshot.viewPitch()));
        restoreAttributeBaseValue(player, Attribute.ENTITY_INTERACTION_RANGE, snapshot.entityInteractionRange());
        restoreAttributeBaseValue(player, Attribute.BLOCK_INTERACTION_RANGE, snapshot.blockInteractionRange());
    }

    private void restoreInventoryContents(@NotNull Player player, @Nullable ItemStack[] contents) {
        if (contents == null) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        if (inventory != null) {
            inventory.setContents(cloneContents(contents));
        }
    }

    private @Nullable Double attributeBaseValue(@NotNull Player player, @NotNull Attribute attribute) {
        AttributeInstance instance = player.getAttribute(attribute);
        return instance == null ? null : instance.getBaseValue();
    }

    private void restoreAttributeBaseValue(
        @NotNull Player player,
        @NotNull Attribute attribute,
        @Nullable Double value
    ) {
        if (value == null) {
            return;
        }
        runJoinRollbackStep(player, () -> {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null) {
                instance.setBaseValue(value);
            }
        });
    }

    private @Nullable ItemStack[] cloneContents(@Nullable ItemStack[] contents) {
        if (contents == null) {
            return null;
        }
        ItemStack[] copied = new ItemStack[contents.length];
        for (int index = 0; index < contents.length; index++) {
            ItemStack item = contents[index];
            copied[index] = item == null ? null : item.clone();
        }
        return copied;
    }

    private void runJoinRollbackStep(@NotNull Player player, @NotNull Runnable rollbackStep) {
        try {
            rollbackStep.run();
        } catch (RuntimeException rollbackFailure) {
            Logger.log(LogId.E_5070, rollbackFailure, player.getName());
        }
    }

    private record PlayerRuntimeSnapshot(
        boolean op,
        @Nullable GameMode gameMode,
        @Nullable Double entityInteractionRange,
        @Nullable Double blockInteractionRange,
        @Nullable ItemStack[] inventoryContents,
        int selectedHotbarSlot, float viewYaw, float viewPitch
    ) {
    }

    private boolean isToolInventoryMode(@NotNull AccountMode mode) {
        return mode == AccountMode.ADMIN;
    }
}
