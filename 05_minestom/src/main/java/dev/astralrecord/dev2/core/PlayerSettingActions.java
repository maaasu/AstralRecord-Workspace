package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.mob.SpawnerDisplays;
import dev.astralrecord.dev2.feature.playersetting.LanguagePreference;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;

final class PlayerSettingActions {
    final MessageCatalog messages;
    final PlayerSessions sessions;
    private final AstralApi api;
    private final UserAccess access;
    private final Predicate<Player> spawnerViewer;
    private SpawnerDisplays displays;

    void bind(SpawnerDisplays displays) { this.displays = displays; }

    SpawnerDisplays.ModeStore spawnerModes() {
        return new SpawnerDisplays.ModeStore() {
            public SpawnerDisplays.Mode read(Player player) {
                var session = sessions.get(player);
                if (session == null || session.settings == null) return null;
                return SpawnerDisplays.Mode.valueOf(session.settings.value(SPAWNER_VISUAL_MODE));
            }

            public CompletableFuture<Void> save(Player player, SpawnerDisplays.Mode mode) {
                var session = sessions.get(player);
                if (session == null) return CompletableFuture.failedFuture(new IOException("接続が終了しました"));
                return PlayerSettingActions.this.save(player, session, Map.of(SPAWNER_VISUAL_MODE, mode.name()), false);
            }
        };
    }

    PlayerSettingActions(AstralApi api, PlayerSessions sessions, UserAccess access, Predicate<Player> spawnerViewer) {
        this.api = api;
        this.messages = api.messages();
        this.sessions = sessions;
        this.access = access;
        this.spawnerViewer = spawnerViewer;
    }

    static void projectSettings(Player player, PlayerSettings settings) {
        player.setTag(PlayerSettings.TAG, settings);
        applyLoaded(player, settings);
    }

    static void applyLoaded(Player player, PlayerSettings settings) {
        // 停止準備の取り消しで、まだ投影していないキャラクターの効果を有効にしない。
        if (player.getTag(PlayerSettings.TAG) != settings) return;
        nightVision(player);
        PlayerSettingPresentation.refreshEquipment(player);
        PlayerSettingMenu.refresh(player);
    }

    static void readLocalLanguage(Session session, AstralApi api) throws IOException {
        var saved = api.savedLanguagePreference(session.userId);
        synchronized (session) {
            if (session.choseLanguage) return;
            session.localLanguage = saved == null ? null : saved.language();
            session.pendingLanguage = saved != null && saved.pending() ? saved.language() : null;
        }
    }

    static void loadSettings(Player player, Session session, AstralApi api, PlayerSessions sessions) throws IOException {
        if (session.settings != null) return;
        var loaded = api.loadPlayerSettings(player.getUuid());
        // 前回の退出保存が、参加時の仮読込の後で完了することがある。
        try {
            readLocalLanguage(session, api);
        } catch (IOException unavailable) {
            System.err.println("保存済みの表示言語を取得できませんでした。");
        }
        session.settings = loaded;
        sessions.onTick(player, session, () -> applyLoadedLanguage(player, session, api, sessions));
    }

    static void applyLoadedLanguage(Player player, Session session, AstralApi api, PlayerSessions sessions) {
        synchronized (session) {
            var decision = LanguagePreference.resolve(
                    session.pendingLanguage, session.settings.explicit(LANGUAGE), session.localLanguage);
            String language = decision.language();
            if (language == null) return;
            session.language = language;
            decision.apply(session.settings);
            session.pendingLanguage = null;
            if (session.settings.pending(LANGUAGE)) {
                // キャラクターの画面反映より先に、接続キューへ設定の保存を積める。
                sessions.scheduleSettingsSave(session, api, () -> {});
            } else if (!language.equals(session.localLanguage)) {
                sessions.finish(session, () -> {
                    if (language.equals(session.language)) cacheLanguage(player, session, api, language, false);
                });
            }
        }
    }

    static boolean cacheLanguage(Player player, Session session, AstralApi api, String language, boolean choice) {
        try {
            boolean pending;
            synchronized (session) {
                // 先行する保存処理が、直前の tick で受け付けた選択もすでに確定した場合がある。
                pending = choice && (session.settings == null || session.pendingLanguage != null
                        || session.settings.pending(LANGUAGE) || !language.equals(session.settings.explicit(LANGUAGE)));
            }
            if (pending) api.savePendingLanguage(player.getUuid(), language);
            else api.savePlayerLanguageCache(player.getUuid(), language);
            session.localLanguage = language;
            return true;
        } catch (IOException | RuntimeException failure) {
            System.err.println("表示言語のキャッシュを更新できませんでした。");
            return false;
        }
    }

    private static void nightVision(Player player) {
        if (PlayerSettings.enabled(player, NIGHT_VISION))
            player.addEffect(new Potion(PotionEffect.NIGHT_VISION, 0, Potion.INFINITE_DURATION, Potion.ICON_FLAG));
        else player.removeEffect(PotionEffect.NIGHT_VISION);
    }

    boolean canSuggest(Player player, PlayerSettingKey key) {
        return key != null && key != LANGUAGE && available(player, key)
                && (key != SPAWNER_VISUAL_MODE || spawnerViewer.test(player))
                && (key != ADVENTURE_RECORD_SUPER_MODE || access.maySuggest(player.getUuid(), false));
    }

    static boolean available(Player player, PlayerSettingKey key) {
        return !BedrockInventoryBridge.isBedrock(player) || key.bedrockAvailable();
    }

    void ready(Player player, Consumer<Session> action) {
        var session = sessions.get(player);
        if (session == null || session.joining || session.character == null || session.reloading || session.transferring) {
            send(player, "P_5325");
            return;
        }
        if (session.settings != null) {
            action.accept(session);
            return;
        }
        var previous = player.getOpenInventory();
        if (!sessions.submit(session, () -> {
            try {
                loadSettings(player, session, api, sessions);
                sessions.onTick(player, session, () -> {
                    if (session.character == null) return;
                    projectSettings(player, session.settings);
                    if (!session.transferring && previous == player.getOpenInventory()) action.accept(session);
                });
            } catch (IOException unavailable) {
                sessions.onTick(player, session, () -> send(player, "P_5325"));
            }
        })) send(player, "request_pending");
    }

    void list(Player player) {
        ready(player, session -> {
            for (var key : PlayerSettingKey.values()) {
                if (key == LANGUAGE || key == PERFORMANCE_INFO_DISPLAY || key == ADVENTURE_RECORD_SUPER_MODE
                        || key == SPAWNER_VISUAL_MODE && !spawnerViewer.test(player)) continue;
                if (!available(player, key)) send(player, "P_6812", name(player, key));
                else send(player, "P_5322", name(player, key), Component.text(key.label(session.settings.value(key))));
            }
        });
    }

    void change(Player player, String input, String value) {
        var key = PlayerSettingKey.find(input);
        if (key == null) { send(player, "P_5323", Component.text(input)); return; }
        if (key == LANGUAGE) { send(player, "P_5324", Component.text(key.name()), Component.text(value)); return; }
        if (!available(player, key)) { send(player, "P_6812", name(player, key)); return; }
        if (key == SPAWNER_VISUAL_MODE && !spawnerViewer.test(player)) { send(player, "P_5719"); return; }
        String parsed = key.parse(value);
        if (parsed == null) { send(player, "P_5324", Component.text(key.name()), Component.text(value)); return; }
        ready(player, session -> {
            if (key != ADVENTURE_RECORD_SUPER_MODE) {
                save(player, session, Map.of(key, parsed), true);
            } else if (!sessions.submit(session, () -> {
                try {
                    boolean allowed = access.isAdministrator(player.getUuid());
                    sessions.onTick(player, session, () -> {
                        if (allowed) save(player, session, Map.of(key, parsed), true);
                        else send(player, "P_5061");
                    });
                } catch (IOException failure) {
                    sessions.onTick(player, session, () -> send(player, "P_5326"));
                }
            })) send(player, "request_pending");
        });
    }

    CompletableFuture<Void> save(Player player, Session session, Map<PlayerSettingKey, String> changes, boolean announce) {
        if (session.settings == null || session.character == null || !sessions.isCurrent(player, session)
                || session.transferring || changes.containsKey(SPAWNER_VISUAL_MODE) && !spawnerViewer.test(player))
            return CompletableFuture.failedFuture(new IOException("設定を保存できる接続ではありません"));
        session.settings.edit(changes);
        return publish(player, session, changes, announce);
    }

    CompletableFuture<Void> publish(Player player, Session session, Map<PlayerSettingKey, String> changes, boolean announce) {
        // 画面更新や通知は、保存キューが登録された後に行う。
        var saved = sessions.scheduleSettingsSave(session, api, () -> {
            if (announce) sessions.onTick(player, session, () ->
                    settingNotice(player, "設定の保存を確認できませんでした。", () -> send(player, "P_5326")));
        });
        player.setTag(PlayerSettings.TAG, session.settings);
        if (changes.containsKey(NIGHT_VISION)) nightVision(player);
        if (changes.containsKey(ARMOR_DISPLAY) || changes.containsKey(RANDOM_STATUS_RANGE_DISPLAY))
            PlayerSettingPresentation.refreshEquipment(player);
        if (announce && changes.containsKey(SPAWNER_VISUAL_MODE)) displays.settingsUpdated(player);
        if (announce) changes.forEach((key, value) -> settingNotice(player,
                "設定を変更しました（" + key.label(value) + "）。",
                () -> send(player, "P_5321", name(player, key), Component.text(key.label(value)))));
        return saved;
    }

    private static void settingNotice(Player player, String fallback, Runnable notify) {
        if (!player.isOnline()) return;
        try {
            notify.run();
        } catch (IllegalArgumentException missing) {
            player.sendMessage(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                    .deserialize("&8[&6AstralRecord&8]&r " + fallback));
        }
    }

    Component name(Player player, PlayerSettingKey key) {
        return messages.component(sessions.language(player), key.messageKey());
    }

    void send(Player player, String key, Component... args) {
        messages.sendSystem(player, sessions.language(player), key, args);
    }
}
