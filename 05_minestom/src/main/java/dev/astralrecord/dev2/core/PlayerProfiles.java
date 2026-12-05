package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

final class PlayerProfiles {
    private final AstralApi api;
    private final MasterData masters;
    private final InventoryActions inventory;
    private final PlayerSessions sessions;
    private final LoginPresentation login;
    private final LobbyTransfers transfers;
    private final TrashActions trash;
    private final Consumer<Player> refreshQuestTracking;

    PlayerProfiles(
            AstralApi api,
            MasterData masters,
            InventoryActions inventory,
            PlayerSessions sessions,
            LoginPresentation login,
            LobbyTransfers transfers,
            TrashActions trash,
            Consumer<Player> refreshQuestTracking) {
        this.api = api;
        this.masters = masters;
        this.inventory = inventory;
        this.sessions = sessions;
        this.login = login;
        this.transfers = transfers;
        this.trash = trash;
        this.refreshQuestTracking = refreshQuestTracking;
    }

    void begin(Player player, Session session) {
        try {
            session.language = api.playerLanguage(player.getUuid());
        } catch (IOException invalid) {
            System.err.println("表示言語を取得できないため日本語を使用します。");
        }
        session.login = login.begin(player, session.language);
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

    void load(Player player, Session session, boolean joining) {
        if (session == null) return;
        synchronized (session) {
            if (session.transferring || session.reloading) return;
            session.reloading = true;
        }
        if (trash.isOpen(player)) player.closeInventory();
        boolean accepted =
                sessions.submit(
                        session,
                        () -> {
                            if (!sessions.isCurrent(player, session)) return;
                            try {
                                Loaded loaded = read(player, session, joining);
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            try {
                                                if (!session.transferring) show(player, session, joining, loaded);
                                            } finally {
                                                session.reloading = false;
                                            }
                                            if (!session.transferring) refreshQuestTracking.accept(player);
                                        });
                            } catch (Exception error) {
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            session.reloading = false;
                                            if (joining) {
                                                session.joining = false;
                                                login.failed(session.login, null);
                                            } else message(player, session, "unavailable");
                                            System.err.println("登録情報の取得に失敗しました。");
                                        });
                            }
                        });
        if (!accepted) {
            session.reloading = false;
            message(player, session, "request_pending");
        }
    }

    // REST照会と保存権限の更新は、この接続のキュー内でのみ実行する。
    private Loaded read(Player player, Session session, boolean joining) throws IOException {
        UUID id = player.getUuid();
        if (joining || session.character == null) {
            sessions.awaitPriorDeparture(id);
            transfers.retryDeparture(id);
        } else inventory.flush(session);
        JsonObject profile = joining ? null : api.player(id, false);
        var snapshot = masters.snapshot();
        CharacterLoad loaded = api.loadCharacter(id, snapshot);
        CharacterState next = loaded.state();
        boolean writable = session.updateLease(api, next);
        var bag =
                next != null && next.gameplay()
                        ? inventory.store.load(id, next.accountId(), snapshot)
                        : null;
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
    private void show(Player player, Session session, boolean joining, Loaded loaded) {
        if (joining) session.joining = false;
        if (loaded.profile() != null) {
            session.language = loaded.profile().get("language").getAsString();
            loaded.profile()
                    .getAsJsonArray("lines")
                    .forEach(line -> player.sendMessage(Component.text(line.getAsString())));
        }
        CharacterState previous = session.character;
        if (loaded.character().status() != CharacterLoad.Status.READY) {
            session.character = null;
            session.inventory.initialize(null);
            session.inventoryDefinitions = null;
            inventory.menus.invalidate(player);
            if (previous != null) {
                player.closeInventory();
                CharacterState.clearProjection(player);
            }
            if (joining) login.failed(session.login, loaded.character().status());
            else message(player, session, "character_not_selected");
            return;
        }
        CharacterState character = loaded.character().state();
        boolean switched = previous == null || !previous.accountId().equals(character.accountId());
        if (previous != null && switched) player.closeInventory();
        try {
            session.inventoryDefinitions = loaded.masters();
            session.inventory.initialize(loaded.bag(), loaded.writable());
            var view = session.inventory.view();
            if (view != null) character = view.project(character);
            projectCharacter(player, character, switched, loaded.resetControls());
            if (view != null)
                inventory.menus.projectBag(
                        player,
                        InventoryActions.inventoryData(
                                view, loaded.masters(), session, character));
            else inventory.menus.invalidate(player);
        } catch (IOException | RuntimeException badItem) {
            inventory.menus.invalidate(player);
            session.inventory.initialize(null);
            session.inventoryDefinitions = null;
            CharacterState.clearProjection(player);
            session.character = null;
            if (joining) login.failed(session.login, null);
            else message(player, session, "unavailable");
            System.err.println("プレイヤーへの所持品反映に失敗しました　" + badItem.getClass().getSimpleName());
            return;
        }
        session.character = character;
        if (switched || loaded.resetControls()) {
            session.observedSlot = character.selectedHotbarSlot();
            session.controlsDue = 0;
        }
        if (joining) {
            login.ready(
                    session.login,
                    character,
                    character.slotIndex(),
                    loaded.sameIp(),
                    line ->
                            MinecraftServer.getConnectionManager()
                                    .getOnlinePlayers()
                                    .forEach(viewer -> viewer.sendMessage(line)));
            login.unread(player, session.language, loaded.unread());
        } else message(player, session, "character_ready");
        if (character.gameplay() && !loaded.writable()) message(player, session, "quest_read_only");
        System.out.println("キャラクターの装備・ホットバーをプレイヤーに反映しました。");
    }

    static void projectCharacter(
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

    void kickDuringShutdown(Player player) {
        player.kick(api.messages().component("ja", "server_stopping"));
    }

    private Boolean sameIp(Player player) {
        if (!(player.getPlayerConnection().getRemoteAddress() instanceof InetSocketAddress peer)
                || peer.getAddress() == null) return null;
        try {
            return api.hasOtherByGlobalIp(player.getUuid(), peer.getAddress());
        } catch (IOException unavailable) {
            return null;
        }
    }

    private int unreadCount(CharacterState state) {
        try {
            return api.unreadMailCount(state.accountId());
        } catch (IOException unavailable) {
            return 0;
        }
    }
}
