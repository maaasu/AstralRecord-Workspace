package io.github.maaasu.astralrecordproxy;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

record ProxyConfig(
    String apiBaseUrl,
    String apiKey,
    int apiTimeoutMillis,
    long discordPollMillis,
    long settingsRefreshSeconds,
    boolean allowInsecureTls,
    String tabServerAddress,
    String runtimeServerId,
    String gameServer,
    String devServer,
    String moderationKey
) {
    ProxyConfig(
        String apiBaseUrl,
        String apiKey,
        int apiTimeoutMillis,
        long discordPollMillis,
        long settingsRefreshSeconds,
        boolean allowInsecureTls,
        String tabServerAddress,
        String runtimeServerId,
        String gameServer,
        String devServer
    ) {
        this(apiBaseUrl, apiKey, apiTimeoutMillis, discordPollMillis, settingsRefreshSeconds,
            allowInsecureTls, tabServerAddress, runtimeServerId, gameServer, devServer, "");
    }

    ProxyConfig {
        moderationKey = moderationKey == null ? "" : moderationKey.trim();
    }
    static ProxyConfig load(Path dataDirectory) throws IOException {
        Files.createDirectories(dataDirectory);
        Path path = dataDirectory.resolve("config.yml");
        if (Files.notExists(path)) {
            try (InputStream source = ProxyConfig.class.getResourceAsStream("/config.yml")) {
                if (source == null) {
                    throw new IOException("Bundled config.yml is missing");
                }
                Files.copy(source, path);
            }
        }

        Map<String, Object> root;
        try (InputStream input = Files.newInputStream(path)) {
            Object loaded = new Yaml().load(input);
            root = loaded instanceof Map<?, ?> map ? stringMap(map) : Map.of();
        }
        Map<String, Object> api = child(root, "api");
        Map<String, Object> tab = child(root, "tab");
        return new ProxyConfig(
            text(api, "baseUrl", "http://127.0.0.1:5261"),
            text(api, "apiKey", ""),
            (int) number(api, "timeoutMillis", 3000L),
            Math.max(250L, number(api, "discordPollMillis", 500L)),
            Math.max(1L, number(api, "settingsRefreshSeconds", 5L)),
            bool(api, "allowInsecureTls", false),
            text(tab, "serverAddress", "mc.astralrecord.com"),
            text(child(root, "runtime"), "serverId", "proxy"),
            text(child(root, "routing"), "gameServer", ""),
            text(child(root, "routing"), "devServer", ""),
            text(api, "moderationKey", "")
        );
    }

    private static Map<String, Object> stringMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private static Map<String, Object> child(Map<String, Object> source, String key) {
        Object value = source.get(key);
        return value instanceof Map<?, ?> map ? stringMap(map) : Map.of();
    }

    private static String text(Map<String, Object> source, String key, String fallback) {
        Object value = source.get(key);
        return value == null ? fallback : String.valueOf(value).trim();
    }

    private static long number(Map<String, Object> source, String key, long fallback) {
        Object value = source.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? fallback : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean bool(Map<String, Object> source, String key, boolean fallback) {
        Object value = source.get(key);
        if (value instanceof Boolean flag) {
            return flag;
        }
        return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value).trim());
    }

    record ServerCapacity(int maxPlayers, int donorExtraPlayers, int adminExtraPlayers) {
        /**
         * 指定権限で利用できる接続上限を返す。
         *
         * @param permission APIユーザー権限
         * @return 一般枠と利用可能な追加枠の合計
         */
        int limitFor(int permission) {
            return limitFor(permission, false);
        }

        /** 選択中アカウントの有効VIPに追加枠を認める。旧権限5だけでは追加しない。 */
        int limitFor(int permission, boolean activeVip) {
            long limit = maxPlayers;
            if (permission >= 99) {
                limit += (long) donorExtraPlayers + adminExtraPlayers;
            } else if (activeVip) {
                limit += donorExtraPlayers;
            }
            return (int) Math.min(Integer.MAX_VALUE, limit);
        }

        /**
         * 全権限を含むサーバーの物理的な最大接続数を返す。
         *
         * @return 一般枠・寄付者枠・管理者枠の合計
         */
        int totalCapacity() {
            return (int) Math.min(Integer.MAX_VALUE,
                (long) maxPlayers + donorExtraPlayers + adminExtraPlayers);
        }
    }
}
