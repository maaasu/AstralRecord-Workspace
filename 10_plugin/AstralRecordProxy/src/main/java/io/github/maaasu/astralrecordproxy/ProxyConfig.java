package io.github.maaasu.astralrecordproxy;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

record ProxyConfig(
    String lobbyServer,
    List<String> gameServers,
    Map<String, String> channelNames,
    Map<String, ServerCapacity> serverCapacities,
    long transferCooldownSeconds,
    long tabRefreshSeconds,
    long presenceHeartbeatSeconds,
    String apiBaseUrl,
    String apiKey,
    String authoritySyncKey,
    int apiTimeoutMillis,
    long discordPollMillis,
    long settingsRefreshSeconds,
    boolean allowInsecureTls,
    String tabServerAddress,
    List<String> discordExcludedSourceServers,
    Set<UUID> serverAuthorityUsers,
    String runtimeServerId,
    String gameServer,
    String devServer,
    int devMinPermission
) implements NetworkSettings {
    ProxyConfig(String lobbyServer, List<String> gameServers, Map<String, String> channelNames,
                Map<String, ServerCapacity> serverCapacities, long transferCooldownSeconds,
                long tabRefreshSeconds, long presenceHeartbeatSeconds, String apiBaseUrl,
                String apiKey, String authoritySyncKey, int apiTimeoutMillis, long discordPollMillis,
                long settingsRefreshSeconds, boolean allowInsecureTls, String tabServerAddress,
                List<String> discordExcludedSourceServers, Set<UUID> serverAuthorityUsers) {
        this(lobbyServer, gameServers, channelNames, serverCapacities, transferCooldownSeconds,
            tabRefreshSeconds, presenceHeartbeatSeconds, apiBaseUrl, apiKey, authoritySyncKey,
            apiTimeoutMillis, discordPollMillis, settingsRefreshSeconds, allowInsecureTls,
            tabServerAddress, discordExcludedSourceServers, serverAuthorityUsers, "proxy", "", "", 99);
    }

    ProxyConfig(String lobbyServer, List<String> gameServers, Map<String, String> channelNames,
                Map<String, ServerCapacity> serverCapacities, long transferCooldownSeconds,
                long tabRefreshSeconds, long presenceHeartbeatSeconds, String apiBaseUrl,
                String apiKey, String authoritySyncKey, int apiTimeoutMillis, long discordPollMillis,
                long settingsRefreshSeconds, boolean allowInsecureTls, String tabServerAddress,
                List<String> discordExcludedSourceServers, Set<UUID> serverAuthorityUsers,
                String runtimeServerId, String gameServer) {
        this(lobbyServer, gameServers, channelNames, serverCapacities, transferCooldownSeconds,
            tabRefreshSeconds, presenceHeartbeatSeconds, apiBaseUrl, apiKey, authoritySyncKey,
            apiTimeoutMillis, discordPollMillis, settingsRefreshSeconds, allowInsecureTls,
            tabServerAddress, discordExcludedSourceServers, serverAuthorityUsers, runtimeServerId, gameServer, "", 99);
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
        Map<String, Object> discord = child(root, "discord");
        Map<String, Object> tab = child(root, "tab");
        Map<String, String> channels = new LinkedHashMap<>();
        child(root, "channelNames").forEach((key, value) -> channels.put(key, String.valueOf(value)));
        Map<String, ServerCapacity> capacities = new LinkedHashMap<>();
        child(root, "serverCapacities").forEach((key, value) ->
            capacities.put(key, serverCapacity(value)));
        List<String> games = new ArrayList<>();
        Object rawGames = root.get("gameServers");
        if (rawGames instanceof List<?> list) {
            list.stream().map(String::valueOf).map(String::trim).filter(value -> !value.isEmpty()).forEach(games::add);
        }
        return new ProxyConfig(
            text(root, "lobbyServer", "lobby"),
            List.copyOf(games),
            Map.copyOf(channels),
            Map.copyOf(capacities),
            number(root, "transferCooldownSeconds", 30L),
            Math.max(1L, number(root, "tabRefreshSeconds", 2L)),
            Math.max(1L, number(root, "presenceHeartbeatSeconds", 10L)),
            text(api, "baseUrl", "http://127.0.0.1:5261"),
            text(api, "apiKey", ""),
            text(api, "authoritySyncKey", ""),
            (int) number(api, "timeoutMillis", 3000L),
            Math.max(250L, number(api, "discordPollMillis", 500L)),
            Math.max(1L, number(api, "settingsRefreshSeconds", 5L)),
            bool(api, "allowInsecureTls", false),
            text(tab, "serverAddress", "mc.astralrecord.com"),
            textList(discord, "excludedSourceServers"),
            uuidSet(root, "serverAuthorityUsers"),
            text(child(root, "runtime"), "serverId", "proxy"),
            text(child(root, "routing"), "gameServer", ""),
            text(child(root, "routing"), "devServer", ""),
            (int) number(child(root, "routing"), "devMinPermission", 99L)
        );
    }

    public String channelName(String serverId) {
        return channelNames.getOrDefault(serverId, serverId);
    }

    public boolean isGameServer(String serverId) {
        return gameServers.stream().anyMatch(value -> value.equalsIgnoreCase(serverId));
    }

    public boolean isDiscordSourceServerExcluded(String serverId) {
        return serverId != null
            && discordExcludedSourceServers.stream().anyMatch(value -> value.equalsIgnoreCase(serverId));
    }

    /** 指定UUIDがProxy最高権限設定に含まれる場合trueを返す。 */
    public boolean isServerAuthority(UUID playerId) {
        return playerId != null && serverAuthorityUsers.contains(playerId);
    }

    public ServerCapacity capacity(String serverId) {
        return serverCapacities.getOrDefault(serverId, ServerCapacity.NONE);
    }

    /** YAML旧設定を初回Management DB bootstrap専用の設定値へ変換する。 */
    ManagedNetworkSettings legacySettings() {
        Map<String, ManagedNetworkSettings.Channel> channels = new LinkedHashMap<>();
        channels.put(lobbyServer.toLowerCase(java.util.Locale.ROOT), new ManagedNetworkSettings.Channel(
            lobbyServer, channelName(lobbyServer), false, capacity(lobbyServer),
            !isDiscordSourceServerExcluded(lobbyServer), false, false, false, Set.of(), Set.of()));
        for (String serverId : gameServers) {
            channels.putIfAbsent(serverId.toLowerCase(java.util.Locale.ROOT), new ManagedNetworkSettings.Channel(
                serverId, channelName(serverId), true, capacity(serverId),
                !isDiscordSourceServerExcluded(serverId), false, false, false, Set.of(), Set.of()));
        }
        return new ManagedNetworkSettings(
            0, lobbyServer, transferCooldownSeconds, tabRefreshSeconds, presenceHeartbeatSeconds,
            serverAuthorityUsers, Map.copyOf(channels));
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

    private static List<String> textList(Map<String, Object> source, String key) {
        Object value = source.get(key);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
            .filter(item -> item != null)
            .map(String::valueOf)
            .map(String::trim)
            .filter(item -> !item.isEmpty())
            .toList();
    }

    /** UUIDリスト設定を解析し、空値と不正値を除外した集合を返す。 */
    private static Set<UUID> uuidSet(Map<String, Object> source, String key) {
        return textList(source, key).stream()
            .map(value -> {
                try {
                    return UUID.fromString(value);
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
            })
            .filter(java.util.Objects::nonNull)
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 新形式の権限別定員、または旧形式の単一定員を読み込む。
     *
     * @param value YAML上の定員設定
     * @return 0未満を補正した定員設定
     */
    private static ServerCapacity serverCapacity(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> values = stringMap(map);
            return new ServerCapacity(
                nonNegativeInt(values, "maxPlayers"),
                nonNegativeInt(values, "donorExtraPlayers"),
                nonNegativeInt(values, "adminExtraPlayers"));
        }
        try {
            return new ServerCapacity(Math.max(0, Integer.parseInt(String.valueOf(value))), 0, 0);
        } catch (NumberFormatException ignored) {
            return ServerCapacity.NONE;
        }
    }

    /**
     * YAMLの整数値を0以上へ補正して取得する。
     *
     * @param source 読み取り元
     * @param key キー
     * @return 0以上の整数。未定義または不正値は0
     */
    private static int nonNegativeInt(Map<String, Object> source, String key) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, number(source, key, 0L)));
    }

    record ServerCapacity(int maxPlayers, int donorExtraPlayers, int adminExtraPlayers) {
        private static final ServerCapacity NONE = new ServerCapacity(0, 0, 0);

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
