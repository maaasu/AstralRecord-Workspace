package dev.astralrecord.server.feature.world.buildticket;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/**
 * 既存のプレイヤーデータ保存（PlayerSettings / dbo.player_setting の BUILDER_SESSION）を使い、
 * クリエイティブモードの退出座標・モード・飛行速度を永続化・復元する。
 * アドベンチャーモードで退出した場合はクリエイティブ記録を消し、常にアドベンチャー＋初期スポーン固定とする。
 */
public final class BuilderSessionState {
    private static final float MIN_FLY_SPEED = 0.0f;
    private static final float MAX_FLY_SPEED = 0.5f;

    private BuilderSessionState() {}

    /** 切断時の保存キュー（transfers.endSession の flushSettings）直前に呼び出す。 */
    public static void captureOnDisconnect(Player player, Worlds worlds, AdminCommandAccess access) {
        PlayerSettings settings = player.getTag(PlayerSettings.TAG);
        // PlayerDisconnectEvent 発火時は player.isOnline() が既に false のため cachedBuilder(UUID) を使用する。
        if (settings == null || !access.cachedBuilder(player.getUuid())) return;

        JsonObject json = parseExisting(settings);
        float flySpeed = player.getFlyingSpeed();
        if (Float.isFinite(flySpeed) && flySpeed >= MIN_FLY_SPEED && flySpeed <= MAX_FLY_SPEED) {
            json.addProperty("flySpeed", flySpeed);
        }

        GameMode mode = player.getGameMode();
        Instance inst = player.getInstance();
        String worldId = inst == null ? null : worlds.id(inst);
        if (mode == GameMode.CREATIVE && worldId != null) {
            Pos pos = player.getPosition();
            json.addProperty("creative", true);
            json.addProperty("mode", "CREATIVE");
            json.addProperty("world", worldId);
            json.addProperty("x", pos.x());
            json.addProperty("y", pos.y());
            json.addProperty("z", pos.z());
            json.addProperty("yaw", pos.yaw());
            json.addProperty("pitch", pos.pitch());
        } else {
            json.addProperty("creative", false);
            json.addProperty("mode", mode == GameMode.ADVENTURE ? "ADVENTURE" : mode.name());
            json.remove("world");
            json.remove("x");
            json.remove("y");
            json.remove("z");
            json.remove("yaw");
            json.remove("pitch");
        }

        String encoded = json.toString();
        if (!encoded.equals(settings.value(PlayerSettingKey.BUILDER_SESSION))) {
            settings.edit(Map.of(PlayerSettingKey.BUILDER_SESSION, encoded));
        }
    }

    /** /flyspeed 変更時に既存のプレイヤー設定保存フローへ即座に反映する。 */
    public static void saveFlySpeed(Player player, float speed, Consumer<Player> scheduleSave) {
        PlayerSettings settings = player.getTag(PlayerSettings.TAG);
        if (settings == null || !Float.isFinite(speed) || speed < MIN_FLY_SPEED || speed > MAX_FLY_SPEED) return;
        JsonObject json = parseExisting(settings);
        json.addProperty("flySpeed", speed);
        String encoded = json.toString();
        if (!encoded.equals(settings.value(PlayerSettingKey.BUILDER_SESSION))) {
            settings.edit(Map.of(PlayerSettingKey.BUILDER_SESSION, encoded));
            if (scheduleSave != null) scheduleSave.accept(player);
        }
    }

    /** 初回ログイン完了時（PlayerProfiles.initialLogin）に DB のプレイヤー設定から復元する。 */
    public static void restoreOnLogin(Player player, Worlds worlds, AdminCommandAccess access) {
        if (!player.isOnline()) return;
        PlayerSettings settings = player.getTag(PlayerSettings.TAG);
        boolean builder = access.maySuggestBuilder(player);
        if (!builder) return;

        Float savedSpeed = null;
        boolean restoreCreative = false;
        String savedMode = null;
        String targetWorldId = null;
        Pos targetPos = null;

        if (settings != null) {
            JsonObject json = parseExisting(settings);
            if (json.has("flySpeed") && json.get("flySpeed").isJsonPrimitive()) {
                try {
                    float speed = json.get("flySpeed").getAsFloat();
                    if (Float.isFinite(speed) && speed >= MIN_FLY_SPEED && speed <= MAX_FLY_SPEED) {
                        savedSpeed = speed;
                    }
                } catch (RuntimeException ignored) {
                    // Ignore malformed flySpeed.
                }
            }
            if (json.has("mode") && json.get("mode").isJsonPrimitive()) {
                savedMode = json.get("mode").getAsString();
            }
            if (json.has("creative") && json.get("creative").isJsonPrimitive() && json.get("creative").getAsBoolean()) {
                restoreCreative = true;
                targetWorldId = json.has("world") && json.get("world").isJsonPrimitive()
                        ? json.get("world").getAsString() : null;
                if (json.has("x") && json.has("y") && json.has("z")) {
                    try {
                        targetPos = new Pos(
                                json.get("x").getAsDouble(),
                                json.get("y").getAsDouble(),
                                json.get("z").getAsDouble(),
                                json.has("yaw") ? json.get("yaw").getAsFloat() : 0.0f,
                                json.has("pitch") ? json.get("pitch").getAsFloat() : 0.0f);
                    } catch (RuntimeException ignored) {
                        // 座標の書式不正時は位置復元をスキップする。
                        targetPos = null;
                    }
                }
            }
        }

        final Float finalSpeed = savedSpeed;
        if (restoreCreative) {
            applyCreativeAbilities(player, finalSpeed);
            Instance target = targetWorldId == null ? null : worlds.instance(targetWorldId);
            if (target != null && targetPos != null && target != player.getInstance()) {
                final String finalWorld = targetWorldId;
                final Pos finalPos = targetPos;
                System.out.printf("[BuilderSession] クリエイティブ復元（ワールド移動）: %s -> %s (%.1f, %.1f, %.1f) flySpeed=%s%n",
                        player.getUsername(), finalWorld, finalPos.x(), finalPos.y(), finalPos.z(), finalSpeed);
                ServerExceptions.observe("BuilderSessionState#restoreOnLogin",
                        player.setInstance(target, finalPos).thenRun(() -> {
                            if (!player.isOnline()) return;
                            applyCreativeAbilities(player, finalSpeed);
                            notifyWorldAndReady(player, finalWorld);
                        }));
                return;
            }
            if (target != null && targetPos != null) {
                ServerExceptions.observe("BuilderSessionState#restoreOnLogin", player.teleport(targetPos));
                applyCreativeAbilities(player, finalSpeed);
            }
            String currentWorld = player.getInstance() == null ? null : worlds.id(player.getInstance());
            System.out.printf("[BuilderSession] クリエイティブ復元: %s world=%s flySpeed=%s%n",
                    player.getUsername(), currentWorld, finalSpeed);
            notifyWorldAndReady(player, currentWorld);
            return;
        }

        // アドベンチャーで退出した場合は初期スポーン＋アドベンチャー固定
        if ("ADVENTURE".equals(savedMode) && player.getGameMode() != GameMode.ADVENTURE) {
            player.setGameMode(GameMode.ADVENTURE);
        }
        if (finalSpeed != null) {
            player.setFlyingSpeed(finalSpeed);
        }
        String currentWorld = player.getInstance() == null ? null : worlds.id(player.getInstance());
        notifyWorldAndReady(player, currentWorld);
    }

    private static void applyCreativeAbilities(Player player, Float flySpeed) {
        player.setGameMode(GameMode.CREATIVE);
        player.setAllowFlying(true);
        player.setFlying(true);
        if (flySpeed != null) {
            player.setFlyingSpeed(flySpeed);
        }
    }

    private static void notifyWorldAndReady(Player player, String worldId) {
        if (worldId != null && !worldId.isBlank()) {
            player.sendPluginMessage(BuildCommands.UI_CHANNEL, ("WORLD:" + worldId).getBytes(StandardCharsets.UTF_8));
        }
        player.sendPluginMessage(BuildCommands.UI_CHANNEL, "SERVER_READY".getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject parseExisting(PlayerSettings settings) {
        try {
            var el = JsonParser.parseString(settings.value(PlayerSettingKey.BUILDER_SESSION));
            if (el != null && el.isJsonObject()) return el.getAsJsonObject().deepCopy();
        } catch (RuntimeException ignored) {
            // Start fresh on invalid JSON.
        }
        return new JsonObject();
    }
}
