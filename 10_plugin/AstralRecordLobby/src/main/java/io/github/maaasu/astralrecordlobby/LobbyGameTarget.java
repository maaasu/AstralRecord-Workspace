package io.github.maaasu.astralrecordlobby;

import java.util.LinkedHashMap;
import java.util.Locale;
import org.bukkit.configuration.ConfigurationSection;

/** ロビーの表示名と独立した、環境内の唯一の公開ゲーム接続先。 */
final class LobbyGameTarget {
    private LobbyGameTarget() {}

    /** 旧設定が一接続先だけなら引き継ぐ。複数なら環境別IDの明示を必須にする。 */
    static String gameServer(ConfigurationSection config, String lobbyServer) {
        if (config.contains("selector.gameServer", true)) {
            String server = config.getString("selector.gameServer", "").trim();
            return server.equalsIgnoreCase(lobbyServer) ? "" : server;
        }
        var candidates = new LinkedHashMap<String, String>();
        ConfigurationSection entries = config.getConfigurationSection("selector.entries");
        if (entries != null) {
            for (String key : entries.getKeys(false)) {
                ConfigurationSection entry = entries.getConfigurationSection(key);
                if (entry == null) continue;
                String server = entry.getString("server", key).trim();
                if (!server.isBlank() && !server.equalsIgnoreCase(lobbyServer))
                    candidates.putIfAbsent(server.toLowerCase(Locale.ROOT), server);
            }
        }
        return candidates.size() == 1 ? candidates.values().iterator().next() : "";
    }

    /** 先行体験・開発検証用のサブ接続先。無効またはロビー自身なら空を返す。 */
    static String devServer(ConfigurationSection config, String lobbyServer) {
        if (config == null || !config.getBoolean("selector.devEntry.enabled", false)) {
            return "";
        }
        String server = config.getString("selector.devEntry.server", "").trim();
        return server.equalsIgnoreCase(lobbyServer) ? "" : server;
    }

}
