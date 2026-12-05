package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.mob.SpawnerDisplays;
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

    static void applyLoaded(Player player, PlayerSettings settings) {
        player.setTag(PlayerSettings.TAG, settings);
        nightVision(player);
        PlayerSettingPresentation.refreshEquipment(player);
        PlayerSettingMenu.refresh(player);
    }

    private static void nightVision(Player player) {
        if (PlayerSettings.enabled(player, NIGHT_VISION))
            player.addEffect(new Potion(PotionEffect.NIGHT_VISION, 0, Potion.INFINITE_DURATION, Potion.ICON_FLAG));
        else player.removeEffect(PotionEffect.NIGHT_VISION);
    }

    boolean canSuggest(Player player, PlayerSettingKey key) {
        return key != null && available(player, key)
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
                if (session.settings == null) session.settings = api.loadPlayerSettings(player.getUuid());
                sessions.onTick(player, session, () -> {
                    applyLoaded(player, session.settings);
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
                if (key == PERFORMANCE_INFO_DISPLAY || key == ADVENTURE_RECORD_SUPER_MODE
                        || key == SPAWNER_VISUAL_MODE && !spawnerViewer.test(player)) continue;
                if (!available(player, key)) send(player, "P_6812", name(player, key));
                else send(player, "P_5322", name(player, key), Component.text(key.label(session.settings.value(key))));
            }
        });
    }

    void change(Player player, String input, String value) {
        var key = PlayerSettingKey.find(input);
        if (key == null) { send(player, "P_5323", Component.text(input)); return; }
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
        player.setTag(PlayerSettings.TAG, session.settings);
        if (changes.containsKey(NIGHT_VISION)) nightVision(player);
        if (changes.containsKey(ARMOR_DISPLAY) || changes.containsKey(RANDOM_STATUS_RANGE_DISPLAY))
            PlayerSettingPresentation.refreshEquipment(player);
        if (announce && changes.containsKey(SPAWNER_VISUAL_MODE)) displays.settingsUpdated(player);
        if (announce) changes.forEach((key, value) ->
                send(player, "P_5321", name(player, key), Component.text(key.label(value))));
        return sessions.scheduleSettingsSave(session, api,
                () -> { if (announce) sessions.onTick(player, session, () -> send(player, "P_5326")); });
    }

    Component name(Player player, PlayerSettingKey key) {
        return messages.component(sessions.language(player), key.messageKey());
    }

    void send(Player player, String key, Component... args) {
        messages.sendSystem(player, sessions.language(player), key, args);
    }
}
