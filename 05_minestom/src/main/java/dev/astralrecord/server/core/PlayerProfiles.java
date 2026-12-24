package dev.astralrecord.server.core;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterLoad;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.account.login.LoginPresentation;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.TrashActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;
import dev.astralrecord.server.feature.economy.sell.SellCommands;
import dev.astralrecord.server.feature.economy.trade.TradeCommands;

public final class PlayerProfiles {
    private static final PerfSection LOGIN_APPLY = Perf.section("login.apply");
    private static final PerfSection LOGIN_INVENTORY = Perf.section("login.inventory");
    private static final PerfSection LOGIN_READY = Perf.section("login.ready");
    private final LoginQueue logins = new LoginQueue(task -> MinecraftServer.getSchedulerManager().scheduleNextTick(task));

    @FunctionalInterface
    public interface AccountChange<T> {
        T run() throws IOException;
    }

    public static final class ChangeBusy extends IOException {}

    public static final class ChangeCursor extends IOException {}

    public static final class ChangeReloadFailed extends IOException {
        public ChangeReloadFailed(Throwable cause) { super(cause); }
    }

    private record AccountTransition(Player player, Session session, PlayerControls.Values controls,
                                     CompletableFuture<Void> prepared, CompletableFuture<Void> restored) {
        public AccountTransition(Player player, Session session) {
            this(player, session, LobbyTransfers.captureControls(player),
                    new CompletableFuture<>(), new CompletableFuture<>());
        }
    }

    private final AstralApi api;
    private final MasterData masters;
    private final InventoryActions inventory;
    private final PlayerSessions sessions;
    private final LoginPresentation login;
    private final LobbyTransfers transfers;
    private final TrashActions trash;
    private final Consumer<Player> beforeReload;
    private final Consumer<Player> characterReady;
    private Consumer<Player> initialLogin = player -> {};
    private Consumer<Player> profileReloadStarted = player -> {};
    private final Map<UUID, CompletableFuture<Void>> accountChanges = new ConcurrentHashMap<>();

    public PlayerProfiles(
            AstralApi api,
            MasterData masters,
            InventoryActions inventory,
            PlayerSessions sessions,
            LoginPresentation login,
            LobbyTransfers transfers,
            TrashActions trash,
            Consumer<Player> beforeReload,
            Consumer<Player> characterReady) {
        this.api = api;
        this.masters = masters;
        this.inventory = inventory;
        this.sessions = sessions;
        this.login = login;
        this.transfers = transfers;
        this.trash = trash;
        this.beforeReload = beforeReload;
        this.characterReady = characterReady;
    }

    public void begin(Player player, Session session) {
        player.setTag(dev.astralrecord.server.feature.combat.CombatLog.MESSAGES,
                (key, args) -> api.messages().sendSystem(player, session.language, key, args));
        session.onSettingsRebased = () -> sessions.onTick(player, session, () -> {
            PlayerSettingActions.applyLoadedLanguage(session, api, sessions);
            if (!session.transferring && session.character != null) PlayerSettingActions.projectSettings(player, session.settings);
        });
        session.login = login.begin(player, () -> session.language);
    }

    private record Loaded(
            CharacterLoad character,
            MasterData.Snapshot masters,
            InventoryStore.View bag,
            JsonObject profile,
            boolean writable,
            boolean resetControls,
            Boolean sameIp,
            int unread) {}

    public void initialLogin(Consumer<Player> listener) { initialLogin = listener; }

    public void profileReloadStarted(Consumer<Player> listener) { profileReloadStarted = listener; }

    public void load(Player player, Session session, boolean joining) {
        load(player, session, joining, !joining, () -> {});
    }

    public void reloadInventoryDefinitions(Player player, Session session, Runnable afterReload) {
        load(player, session, false, true, afterReload);
    }

    /** マスターデータ更新後に、ログインバナーを再出力せずセッションの所持品・定義だけ最新世代へ揃える。 */
    public void reloadForMasterUpdate(Player player, Session session, Runnable afterReload) {
        load(player, session, false, false, afterReload);
    }

    private void load(Player player, Session session, boolean joining, boolean includeProfile, Runnable afterReload) {
        if (session == null) return;
        synchronized (session) {
            if (session.transferring || session.reloading || session.economyBusy
                    || (!joining && (session.joining || session.inventoryOperationPending()))) return;
            PlayerSettingMenu.finish(player);
            session.reloading = true;
            session.characterGeneration++;
            BedrockInventoryBridge.discardPageRequest(player);
            session.questTracking = null;
        }
        if (!joining) profileReloadStarted.accept(player);
        beforeReload.accept(player);
        if (trash.isOpen(player)) player.closeInventory();
        boolean bedrock = joining && BedrockInventoryBridge.isBedrock(player);
        boolean accepted =
                sessions.submit(
                        session,
                        () -> {
                            if (!sessions.isCurrent(player, session)) return;
                            try {
                                Loaded loaded = read(player, session, joining, includeProfile);
                                if (joining) {
                                    prepareLogin(player, session, loaded, bedrock, null);
                                    return;
                                }
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            try {
                                                if (!session.transferring) show(player, session, loaded, null);
                                            } finally {
                                                session.reloading = false;
                                                if (!session.transferring) player.refreshCommands();
                                            }
                                            if (!session.transferring && session.character != null) {
                                                characterReady.accept(player);
                                            }
                                            afterReload.run();
                                        });
                            } catch (Exception error) {
                                ServerExceptions.report("PlayerProfiles#load(" + player.getUsername() + ")", error);
                                if (joining) {
                                    sessions.onTick(player, session, () -> failedLogin(player, session));
                                    return;
                                }
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            session.reloading = false;
                                            message(player, session, "unavailable");
                                            if (!session.transferring && session.character != null)
                                                characterReady.accept(player);
                                            System.err.println("登録情報の取得に失敗しました。");
                                            afterReload.run();
                                        });
                            }
                        });
        if (!accepted) {
            if (joining) {
                failedLogin(player, session);
                return;
            }
            session.reloading = false;
            if (!session.transferring && session.character != null) characterReady.accept(player);
            message(player, session, "request_pending");
            afterReload.run();
        }
    }

    private record PreparedLogin(InventoryMemory.Initial inventory, CharacterState character,
                                 InventoryMenus.PreparedBag bag, boolean retried) {}

    // 保存キューの読込に続けて、未公開の表示データだけを組み立てる。
    private void prepareLogin(Player player, Session session, Loaded loaded, boolean bedrock, PreparedLogin previous) {
        if (!sessions.isCurrent(player, session) || session.transferring) return;
        try {
            var initial = previous == null ? new InventoryMemory.Initial(loaded.bag(), loaded.writable()) : previous.inventory();
            var view = initial.view();
            var character = previous != null ? previous.character()
                    : view == null ? loaded.character().state() : view.project(loaded.character().state());
            var bag = view == null ? null : inventory.menus.new PreparedBag(
                    InventoryActions.inventoryData(view, loaded.masters(), session, character),
                    character, session.guiPackReady, bedrock);
            var prepared = new PreparedLogin(initial, character, bag, previous != null);
            sessions.onTick(player, session, () -> logins.submit(
                    () -> LOGIN_APPLY.call(() -> applyLogin(player, session, loaded, prepared)),
                    () -> LOGIN_INVENTORY.call(() -> renderLogin(player, session, loaded, prepared)),
                    LOGIN_READY.wrap(() -> ready(player, session, loaded, prepared))));
        } catch (IOException | RuntimeException invalid) {
            ServerExceptions.report("PlayerProfiles#prepareLogin", invalid);
            sessions.onTick(player, session, () -> resetLogin(player, session));
        }
    }

    private boolean currentLogin(Player player, Session session) {
        return player.isOnline() && sessions.isCurrent(player, session)
                && session.joining && session.reloading && !session.transferring;
    }

    private void failedLogin(Player player, Session session) {
        if (!currentLogin(player, session)) return;
        session.joining = false;
        session.reloading = false;
        login.failed(session.login, null);
    }

    // 言語・パックの変更は完了直前まで起こる。旧段階を打ち切り、同じ所持版から表示だけ作り直す。
    private boolean displayCurrent(Player player, Session session, Loaded loaded, PreparedLogin prepared) {
        if (prepared.bag() == null || prepared.bag().matches(player, session.language)) return true;
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        if (!sessions.submit(session, () -> prepareLogin(player, session, loaded, bedrock, prepared)))
            resetLogin(player, session);
        return false;
    }

    private boolean applyLogin(Player player, Session session, Loaded loaded, PreparedLogin prepared) {
        if (!currentLogin(player, session)) return false;
        try {
            if (!displayCurrent(player, session, loaded, prepared)) return false;
            if (prepared.bag() != null && session.character == prepared.character()) {
                // 適用済みの所持品・選択枠・視線は初期化し直さない。
                prepared.bag().apply(player, false);
                return true;
            }
            if (show(player, session, loaded, prepared)) return true;
            session.joining = false;
            session.reloading = false;
            player.refreshCommands();
        } catch (RuntimeException failed) {
            ServerExceptions.report("PlayerProfiles#applyLogin", failed);
            resetLogin(player, session);
        }
        return false;
    }

    private boolean renderLogin(Player player, Session session, Loaded loaded, PreparedLogin prepared) {
        if (!currentLogin(player, session) || session.character != prepared.character()) return false;
        try {
            if (!displayCurrent(player, session, loaded, prepared)) return false;
            if (prepared.bag() != null) prepared.bag().render(player);
            return true;
        } catch (RuntimeException failed) {
            ServerExceptions.report("PlayerProfiles#renderLogin", failed);
            resetLogin(player, session);
            return false;
        }
    }

    private void resetLogin(Player player, Session session) {
        if (!currentLogin(player, session)) return;
        try {
            clearProjection(player, session);
        } finally {
            failedLogin(player, session);
            player.refreshCommands();
        }
    }

    /** オンラインの関係者を凍結し、接続ごとの保存キューを保持したまま変更を確定します。 */
    public <T> T changeAccounts(Set<UUID> users, AccountChange<T> change) throws IOException {
        return changeAccounts(users, change, null);
    }

    public <T> T changeLiveCharacter(Player target, AccountChange<T> change) throws IOException {
        return changeAccounts(Set.of(target.getUuid()), change, target);
    }

    private <T> T changeAccounts(Set<UUID> users, AccountChange<T> change, Player liveTarget) throws IOException {
        var completed = new CompletableFuture<Void>();
        synchronized (accountChanges) {
            for (UUID user : users) if (accountChanges.containsKey(user)) throw new ChangeBusy();
            users.forEach(user -> accountChanges.put(user, completed));
        }
        try {
            return changeConnectedAccounts(users, change, liveTarget);
        } finally {
            users.forEach(user -> accountChanges.remove(user, completed));
            completed.complete(null);
        }
    }

    private <T> T changeConnectedAccounts(Set<UUID> users, AccountChange<T> change, Player liveTarget) throws IOException {
        var targets = result(nextTick(() -> {
            if (liveTarget != null) {
                var session = sessions.gameplay(liveTarget);
                if (session == null || !liveTarget.isOnline() || liveTarget.isDead() || session.inventoryOperationPending()
                        || session.inventory.questRewardPending() || session.uncertainInventory
                        || trash.isOpen(liveTarget) || SellCommands.isOpen(liveTarget) || TradeCommands.isTrading(liveTarget))
                    throw new ChangeBusy();
            }
            return beginAccountChanges(users);
        }));
        var scheduled = new ArrayList<AccountTransition>();
        var updated = new CompletableFuture<Void>();
        IOException failed = null;
        try {
            // 退出中の保存とアカウント変更を直列化する。
            for (UUID user : users) {
                sessions.awaitPriorDeparture(user);
            }
            for (var target : targets) {
                if (!sessions.submit(target.session(), () -> transitionAccount(target, updated, liveTarget != null))) throw new ChangeBusy();
                scheduled.add(target);
            }
            for (var target : targets) result(target.prepared());
            for (var target : targets) if (!isChanging(target)) throw new ChangeBusy();
            return change.run();
        } catch (IOException failure) {
            failed = failure;
            throw failure;
        } finally {
            updated.complete(null);
            IOException recoveryFailure = null;
            for (var target : scheduled) {
                try {
                    result(target.restored());
                } catch (IOException failure) {
                    if (recoveryFailure == null) recoveryFailure = failure;
                    else recoveryFailure.addSuppressed(failure);
                }
            }
            result(nextTick(() -> {
                for (var target : targets) {
                    target.session().reloading = false;
                    if (isChanging(target)) {
                        if (target.session().character != null) characterReady.accept(target.player());
                        target.player().refreshCommands();
                    }
                }
                return null;
            }));
            if (recoveryFailure != null) {
                if (failed == null) throw recoveryFailure;
                if (failed != recoveryFailure) failed.addSuppressed(recoveryFailure);
            }
        }
    }

    private List<AccountTransition> beginAccountChanges(Set<UUID> users) throws IOException {
        var connecting = MinecraftServer.getConnectionManager().getConfigPlayers();
        if (connecting.stream().anyMatch(player -> users.contains(player.getUuid()))) throw new ChangeBusy();
        var connected = new HashMap<UUID, Player>();
        sessions.forEach((player, session) -> {
            if (users.contains(player.getUuid())) connected.put(player.getUuid(), player);
        });
        var targets = new ArrayList<AccountTransition>();
        try {
            for (UUID user : users) {
                Player player = connected.get(user);
                if (player == null) player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(user);
                if (player == null) continue;
                if (!player.isOnline()) throw new ChangeBusy();
                Session session = sessions.get(player);
                if (session == null) throw new ChangeBusy();
                synchronized (session) {
                    if (session.joining || session.transferring || session.reloading || session.economyBusy)
                        throw new ChangeBusy();
                    if (!player.getInventory().getCursorItem().isAir()) throw new ChangeCursor();
                    targets.add(new AccountTransition(player, session));
                    PlayerSettingMenu.finish(player);
                    session.reloading = true;
                }
                if (player.getOpenInventory() != null) player.closeInventory();
            }
            for (var target : targets) {
                target.session().characterGeneration++;
                BedrockInventoryBridge.discardPageRequest(target.player());
                target.session().questTracking = null;
                beforeReload.accept(target.player());
            }
            return targets;
        } catch (IOException | RuntimeException failed) {
            targets.forEach(target -> target.session().reloading = false);
            throw failed;
        }
    }

    private void transitionAccount(AccountTransition target, CompletableFuture<Void> updated, boolean keepLease) {
        var session = target.session();
        var player = target.player();
        boolean reload = false;
        ChangeReloadFailed unconfirmedClose = null;
        try {
            if (!isChanging(target)) throw new ChangeBusy();
            inventory.flush(session);
            if (session.uncertainInventory) throw new ChangeBusy();
            transfers.flushControls(session, session.character, target.controls());
            if (keepLease) {
                if (!api.hasCharacterRuntime(player.getUuid(), session.character.accountId(), session.leaseId)) throw new ChangeBusy();
            } else releaseAccountLease(session);
            reload = true;
            target.prepared().complete(null);
        } catch (ChangeReloadFailed failed) {
            unconfirmedClose = failed;
            target.prepared().completeExceptionally(failed);
        } catch (IOException | RuntimeException failed) {
            target.prepared().completeExceptionally(failed);
        }
        try {
            updated.join();
            if (unconfirmedClose != null) throw unconfirmedClose;
            if (reload && keepLease) {
                releaseAccountLease(session);
                session.controlsConflict = true;
            }
            if (reload && isChanging(target)) {
                var loaded = readState(player, session, false, null);
                boolean restored = result(nextTick(() -> !isChanging(target) || show(player, session, loaded, null)));
                if (!restored) throw new IOException("変更後のキャラクターを表示できません");
            }
            target.restored().complete(null);
        } catch (IOException | RuntimeException failed) {
            // 応答が途切れても古い選択状態をゲームに戻さず、再参加時に正本を読み直します。
            session.inventory.initialize(null);
            session.inventoryDefinitions = null;
            session.controls = null;
            session.closeLease(api);
            nextTick(() -> {
                if (isChanging(target)) {
                    session.character = null;
                    inventory.menus.invalidate(player);
                    CharacterState.clearProjection(player);
                    player.setDisplayName(null);
                    player.kick(api.messages().component(session.language, "unavailable"));
                }
                return null;
            }).whenComplete((ignored, cleanupFailure) -> {
                if (cleanupFailure != null) {
                    ServerExceptions.report("PlayerProfiles#transitionAccount", cleanupFailure);
                }
                target.restored().completeExceptionally(
                        failed instanceof ChangeReloadFailed unrecovered ? unrecovered : new ChangeReloadFailed(failed));
            });
        }
    }

    private void releaseAccountLease(Session session) throws ChangeReloadFailed {
        if (session.leaseId == null) return;
        try {
            session.finishPlayTime();
            api.closeCharacterRuntime(session.leaseAccount, session.leaseId);
        } catch (IOException | RuntimeException unconfirmed) {
            // ローカルのリースは終了済みでも、API側の終了が確認できるまで古いセッションを再利用しない。
            throw new ChangeReloadFailed(unconfirmed);
        } finally {
            session.leaseId = null;
            session.leaseAccount = null;
        }
    }

    private boolean isChanging(AccountTransition target) {
        return target.player().isOnline() && sessions.isCurrent(target.player(), target.session())
                && !target.session().transferring;
    }

    private static <T> CompletableFuture<T> nextTick(AccountChange<T> action) {
        var future = new CompletableFuture<T>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            try {
                future.complete(action.run());
            } catch (IOException | RuntimeException failed) {
                future.completeExceptionally(failed);
            }
        });
        return future;
    }

    private static <T> T result(CompletableFuture<T> future) throws IOException {
        try {
            return future.join();
        } catch (CompletionException failed) {
            if (failed.getCause() instanceof IOException failure) throw failure;
            throw new IOException("キャラクターの変更処理に失敗しました", failed.getCause());
        }
    }

    // REST照会と保存権限の更新は、この接続のキュー内でのみ実行する。
    private Loaded read(Player player, Session session, boolean joining, boolean includeProfile) throws IOException {
        UUID id = player.getUuid();
        if (joining || session.character == null) {
            var change = accountChanges.get(id);
            if (change != null) result(change);
            sessions.awaitPriorDeparture(id);
        } else inventory.flushCharacter(session);
        JsonObject profile = includeProfile ? api.player(id, false, session.language) : null;
        return readState(player, session, joining, profile);
    }

    private Loaded readState(Player player, Session session, boolean joining, JsonObject profile) throws IOException {
        UUID id = player.getUuid();
        var snapshot = masters.snapshot();
        CharacterLoad loaded = api.loadCharacter(id, snapshot);
        CharacterState next = loaded.state();
        if (next != null) session.flushSettings(api);
        if (session.settings == null) {
            try {
                PlayerSettingActions.loadSettings(player, session, api, sessions);
            } catch (IOException unavailable) {
                ServerExceptions.report("PlayerProfiles#readState:loadSettings", unavailable);
                System.err.println("プレイヤー設定を読み込めませんでした。定期保存時に再取得します。");
            }
        }
        var bag =
                next != null && next.gameplay()
                        ? inventory.store.load(id, next.accountId(), snapshot)
                        : null;
        boolean writable = session.updateLease(api, next);
        if (writable && next != null && bag != null && SkillTreeDisplays.modifiersEnabled()) {
            try {
                var tree = api.readSkillTreeModifiers(next, session.leaseId);
                if (tree.isPresent()) {
                    next = next.withTreeBonuses(tree.get());
                    bag = bag.withTreeBonuses(tree.get());
                    loaded = new CharacterLoad(loaded.status(), next);
                }
            } catch (IOException unavailable) {
                // 保存済みの能力補正が取れなくても入場を妨げず、読み込み失敗を記録する。
                ServerExceptions.report("PlayerProfiles#readState:skillTreeModifiers", unavailable);
                System.err.println("スキルツリーの能力補正を読み込めませんでした。");
            }
        }
        boolean reset = next != null && session.controlsConflict;
        if (next != null
                && (session.controls == null
                        || reset
                        || !next.accountId().equals(session.controls.account()))) {
            session.controls = new PlayerControls(next);
            session.controlsConflict = false;
        }
        session.uncertainInventory = false;
        Boolean sameIp = joining && next != null ? sameIp(player) : null;
        int unread = joining && next != null ? unreadCount(next) : 0;
        return new Loaded(loaded, snapshot, bag, profile, writable, reset, sameIp, unread);
    }

    // キャラクター・装備・画面・チャットの反映は同一接続のサーバーtick上で行う。
    private boolean show(Player player, Session session, Loaded loaded, PreparedLogin prepared) {
        boolean joining = prepared != null;
        if (loaded.profile() != null) {
            loaded.profile()
                    .getAsJsonArray("lines")
                    .forEach(line -> api.messages().sendSystemBody(player, session.language,
                            dev.astralrecord.server.shared.text.MessageCatalog.legacy(line.getAsString())));
        }
        CharacterState previous = session.character;
        if (loaded.character().status() != CharacterLoad.Status.READY) {
            session.pausePlayTime();
            session.character = null;
            session.inventory.initialize(null);
            session.inventoryDefinitions = null;
            inventory.menus.invalidate(player);
            if (previous != null) {
                player.closeInventory();
                CharacterState.clearProjection(player);
                player.setDisplayName(null);
            }
            if (joining) login.failed(session.login, loaded.character().status());
            else message(player, session, "character_not_selected");
            return false;
        }
        CharacterState character = joining ? prepared.character() : loaded.character().state();
        boolean switched = previous == null || !previous.accountId().equals(character.accountId());
        if (previous != null && switched) player.closeInventory();
        try {
            session.inventoryDefinitions = loaded.masters();
            if (joining) session.inventory.install(prepared.inventory());
            else session.inventory.initialize(loaded.bag(), loaded.writable());
            var view = session.inventory.view();
            if (!joining && view != null) character = view.project(character);
            if (session.settings != null)
                PlayerSettingActions.projectSettings(player, session.settings);
            if (joining && prepared.bag() != null) {
                prepared.bag().apply(player, switched);
            } else {
                projectCharacter(player, character, switched, loaded.resetControls());
                if (view != null)
                    inventory.menus.projectBag(player, InventoryActions.inventoryData(view, loaded.masters(), session, character));
                else inventory.menus.invalidate(player);
            }
        } catch (IOException | RuntimeException badItem) {
            ServerExceptions.report("PlayerProfiles#show(" + player.getUsername() + ")", badItem);
            clearProjection(player, session);
            if (joining) login.failed(session.login, null);
            else message(player, session, "unavailable");
            return false;
        }
        session.character = character;
        if (!joining) session.resumePlayTime(character);
        PlayerSettingMenu.refresh(player);
        if (previous == null || !previous.name().equals(character.name())) {
            player.setDisplayName(Component.text(character.name()));
        }
        if (switched || loaded.resetControls()) {
            session.observedSlot = character.selectedHotbarSlot();
            session.controlsDue = 0;
        }
        if (joining) return true;
        if (loaded.profile() != null) message(player, session, "character_ready");
        if (character.gameplay() && !loaded.writable()) message(player, session, "quest_read_only");
        return true;
    }

    private void clearProjection(Player player, Session session) {
        session.pausePlayTime();
        session.character = null;
        session.inventory.initialize(null);
        session.inventoryDefinitions = null;
        inventory.menus.invalidate(player);
        CharacterState.clearProjection(player);
        player.setDisplayName(null);
    }

    private void ready(Player player, Session session, Loaded loaded, PreparedLogin prepared) {
        var character = prepared.character();
        if (!currentLogin(player, session) || session.character != character) return;
        try {
            if (!displayCurrent(player, session, loaded, prepared)) return;
            // 持ち替え中の再投影で HP が下がった場合も、最終的な保持枠の上限に合わせる。
            if (character.gameplay() && (prepared.retried() || player.getHeldSlot() != session.observedSlot))
                character.health().apply(player, true);
            if (prepared.bag() != null) prepared.bag().publish(player);
            session.resumePlayTime(character);
            login.ready(
                    session.login,
                    character,
                    character.slotIndex(),
                    loaded.sameIp(),
                    line ->
                            MinecraftServer.getConnectionManager()
                                    .getOnlinePlayers()
                                    .forEach(viewer -> viewer.sendMessage(line)));
            sessions.activity.loggedIn(player, character);
            login.unread(player, session.language, loaded.unread());
            if (character.gameplay() && !loaded.writable()) message(player, session, "quest_read_only");
        } catch (RuntimeException failed) {
            ServerExceptions.report("PlayerProfiles#ready", failed);
            resetLogin(player, session);
            return;
        }
        session.joining = false;
        session.reloading = false;
        player.refreshCommands();
        characterReady.accept(player);
        initialLogin.accept(player);
    }

    public static void projectCharacter(
            Player player, CharacterState character, boolean switched, boolean resetControls) {
        if (resetControls && !switched) {
            player.setHeldItemSlot((byte) character.selectedHotbarSlot());
            player.setView(character.yaw(), character.pitch());
        }
        character.apply(player, switched);
    }

    private void message(Player player, Session session, String key) {
        api.messages().sendSystem(player, session.language, key);
    }

    public void kickDuringShutdown(Player player) {
        player.kick(api.messages().component("ja", "server_stopping"));
    }

    private Boolean sameIp(Player player) {
        if (!(player.getPlayerConnection().getRemoteAddress() instanceof InetSocketAddress peer)
                || peer.getAddress() == null) return null;
        try {
            return api.hasOtherByGlobalIp(player.getUuid(), peer.getAddress());
        } catch (IOException unavailable) {
            ServerExceptions.report("PlayerProfiles#sameIp", unavailable);
            return null;
        }
    }

    private int unreadCount(CharacterState state) {
        try {
            return api.unreadMailCount(state.accountId());
        } catch (IOException unavailable) {
            ServerExceptions.report("PlayerProfiles#unreadCount", unavailable);
            return 0;
        }
    }
}
