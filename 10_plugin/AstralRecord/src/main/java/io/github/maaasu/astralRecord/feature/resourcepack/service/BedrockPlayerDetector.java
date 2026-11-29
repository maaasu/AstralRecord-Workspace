package io.github.maaasu.astralRecord.feature.resourcepack.service;

import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bedrock Edition 接続判定の共通処理を提供します。
 */
public final class BedrockPlayerDetector {
    private static final String FLOODGATE_PLUGIN = "floodgate";
    private static final String FLOODGATE_API = "org.geysermc.floodgate.api.FloodgateApi";

    private BedrockPlayerDetector() {
    }

    /** バックエンドの Floodgate が認証済みの接続を、Java 版と同じ名前でも識別します。 */
    static Predicate<UUID> floodgatePlayerCheck(Plugin plugin) {
        Plugin floodgate = plugin.getServer().getPluginManager().getPlugin(FLOODGATE_PLUGIN);
        if (floodgate == null || !floodgate.isEnabled()) return playerId -> false;

        try {
            // Floodgate 未導入のバックエンドも起動できるよう、導入済みの公開 API だけを参照する。
            Class<?> apiClass = Class.forName(FLOODGATE_API, false, floodgate.getClass().getClassLoader());
            Object api = apiClass.getMethod("getInstance").invoke(null);
            var check = apiClass.getMethod("isFloodgatePlayer", UUID.class);
            if (api != null) {
                return playerId -> {
                    try {
                        return Boolean.TRUE.equals(check.invoke(api, playerId));
                    } catch (ReflectiveOperationException | LinkageError exception) {
                        Logger.log(LogId.W_5558, exception);
                        return false;
                    }
                };
            }
        } catch (ReflectiveOperationException | LinkageError exception) {
            Logger.log(LogId.W_5558, exception);
        }
        return playerId -> false;
    }

    /**
     * 指定名が設定済み Bedrock prefix のいずれかに一致するか判定します。
     *
     * @param playerName プレイヤー名
     * @param prefixes Bedrock 判定用 prefix
     * @return Bedrock Edition 接続として扱う場合は {@code true}
     */
    public static boolean isBedrock(@NotNull String playerName, @Nullable List<String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) {
            return false;
        }
        return prefixes.stream()
            .filter(prefix -> prefix != null && !prefix.isBlank())
            .anyMatch(playerName::startsWith);
    }

    /**
     * user.mcid にドットを含むかで Bedrock Edition 接続を判定します。
     *
     * @param mcid user.mcid。未設定の場合は Java 版として扱います。
     * @return mcid にドットを含む場合は {@code true}
     */
    public static boolean isBedrockMcid(@Nullable String mcid) {
        return mcid != null && mcid.contains(".");
    }
}
