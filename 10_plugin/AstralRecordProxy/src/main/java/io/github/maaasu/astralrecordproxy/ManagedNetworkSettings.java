package io.github.maaasu.astralrecordproxy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Management DBのネットワーク設定スナップショットです。 */
record ManagedNetworkSettings(
    int revision,
    String lobbyServer,
    long transferCooldownSeconds,
    long tabRefreshSeconds,
    long presenceHeartbeatSeconds,
    Set<UUID> webAdminUsers,
    Set<UUID> gameAdminUsers,
    Set<UUID> builderUsers,
    Set<UUID> whitelistUsers,
    Map<String, Channel> channels
) implements NetworkSettings {
    ManagedNetworkSettings(
        int revision,
        String lobbyServer,
        long transferCooldownSeconds,
        long tabRefreshSeconds,
        long presenceHeartbeatSeconds,
        Set<UUID> serverAuthorityUsers,
        Map<String, Channel> channels
    ) {
        this(revision, lobbyServer, transferCooldownSeconds, tabRefreshSeconds, presenceHeartbeatSeconds,
            serverAuthorityUsers, Set.of(), Set.of(), Set.of(), channels);
    }

    ManagedNetworkSettings {
        lobbyServer = requiredServerId(lobbyServer, "lobbyServerId");
        transferCooldownSeconds = Math.max(0L, transferCooldownSeconds);
        tabRefreshSeconds = Math.max(1L, tabRefreshSeconds);
        presenceHeartbeatSeconds = Math.max(1L, presenceHeartbeatSeconds);
        webAdminUsers = webAdminUsers == null ? Set.of() : Set.copyOf(webAdminUsers);
        gameAdminUsers = gameAdminUsers == null ? Set.of() : Set.copyOf(gameAdminUsers);
        builderUsers = builderUsers == null ? Set.of() : Set.copyOf(builderUsers);
        whitelistUsers = whitelistUsers == null ? Set.of() : Set.copyOf(whitelistUsers);
        Map<String, Channel> normalizedChannels = Map.copyOf(channels);
        channels = normalizedChannels;
        String effectiveLobbyServer = lobbyServer;
        if (!normalizedChannels.keySet().stream().anyMatch(serverId -> serverId.equalsIgnoreCase(effectiveLobbyServer))) {
            throw new IllegalArgumentException("Managed settings does not contain the lobby channel");
        }
    }

    Set<UUID> serverAuthorityUsers() {
        Set<UUID> all = new java.util.LinkedHashSet<>(webAdminUsers);
        all.addAll(gameAdminUsers);
        return Set.copyOf(all);
    }

    static ManagedNetworkSettings fromJson(JsonObject json) {
        if (json == null) throw new IllegalArgumentException("Managed settings response is empty");
        Map<String, Channel> channelMap = new LinkedHashMap<>();
        JsonArray rawChannels = array(json, "channels");
        for (JsonElement element : rawChannels) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("Managed channel is invalid");
            Channel channel = Channel.fromJson(element.getAsJsonObject());
            String key = channel.serverId().toLowerCase(Locale.ROOT);
            if (channelMap.putIfAbsent(key, channel) != null) {
                throw new IllegalArgumentException("Managed channel serverId is duplicated: " + channel.serverId());
            }
        }
        Set<UUID> webAdmins = uuidSet(array(json, "authorityUsers"));
        Set<UUID> gameAdmins = uuidSet(array(json, "gameAdminUsers"));
        Set<UUID> builders = uuidSet(array(json, "builderUsers"));
        Set<UUID> whitelisted = uuidSet(array(json, "whitelistUsers"));
        return new ManagedNetworkSettings(
            number(json, "revision", 0), text(json, "lobbyServerId"),
            number(json, "transferCooldownSeconds", 30), number(json, "tabRefreshSeconds", 2),
            number(json, "presenceHeartbeatSeconds", 10), webAdmins, gameAdmins, builders, whitelisted, channelMap);
    }

    @Override
    public List<String> gameServers() {
        return channels.values().stream().filter(Channel::game).map(Channel::serverId).toList();
    }

    @Override
    public String channelName(String serverId) {
        Channel channel = channel(serverId);
        return channel == null ? serverId : channel.displayName();
    }

    @Override
    public boolean isGameServer(String serverId) {
        Channel channel = channel(serverId);
        return channel != null && channel.game();
    }

    @Override
    public boolean isDiscordSourceServerExcluded(String serverId) {
        Channel channel = channel(serverId);
        return channel == null || !channel.discordEnabled();
    }

    @Override
    public boolean isServerAuthority(UUID playerId) {
        return playerId != null && (webAdminUsers.contains(playerId) || gameAdminUsers.contains(playerId));
    }

    @Override
    public boolean allowsGeneralPlayers(String serverId) {
        Channel channel = channel(serverId);
        return channel != null && channel.allowsRole(Channel.ROLE_PLAYER);
    }

    @Override
    public boolean isDefinitelyAllowedByStaticRoles(String serverId, UUID playerId) {
        Channel channel = channel(serverId);
        if (channel == null || playerId == null) return false;
        if (channel.allowedRoles().containsAll(Channel.ALL_ROLES)) return true;
        boolean webAdmin = webAdminUsers.contains(playerId);
        boolean gameAdmin = !webAdmin && gameAdminUsers.contains(playerId);
        boolean builder = !webAdmin && !gameAdmin && builderUsers.contains(playerId);
        boolean whitelisted = whitelistUsers.contains(playerId);
        if (webAdmin && channel.allowsRole("web_admin")) return true;
        if (gameAdmin && channel.allowsRole("game_admin")) return true;
        if (builder && channel.allowsRole("builder")) return true;
        if (whitelisted && channel.allowsRole("whitelist")) return true;
        return !webAdmin && !gameAdmin && !builder && !whitelisted
            && channel.allowsRole(Channel.ROLE_PLAYER) && channel.allowsRole("vip");
    }

    @Override
    public ProxyConfig.ServerCapacity capacity(String serverId) {
        Channel channel = channel(serverId);
        return channel == null ? new ProxyConfig.ServerCapacity(0, 0, 0) : channel.capacity();
    }

    private Channel channel(String serverId) {
        if (serverId == null) return null;
        return channels.get(serverId.toLowerCase(Locale.ROOT));
    }

    private static JsonArray array(JsonObject source, String name) {
        JsonElement value = source.get(name);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    private static String text(JsonObject source, String name) {
        JsonElement value = source.get(name);
        return value == null || value.isJsonNull() ? "" : value.getAsString().trim();
    }

    private static int number(JsonObject source, String name, int fallback) {
        JsonElement value = source.get(name);
        return value == null || value.isJsonNull() ? fallback : value.getAsInt();
    }

    private static Set<UUID> uuidSet(JsonArray values) {
        return values.asList().stream().filter(value -> !value.isJsonNull()).map(JsonElement::getAsString)
            .map(value -> {
                try { return UUID.fromString(value); } catch (IllegalArgumentException ignored) { return null; }
            }).filter(java.util.Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }

    private static String requiredServerId(String value, String field) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException(field + " is required");
        return trimmed;
    }

    record Channel(
        String serverId,
        String displayName,
        boolean game,
        ProxyConfig.ServerCapacity capacity,
        boolean discordEnabled,
        boolean networkBoostEnabled,
        Set<String> allowedRoles
    ) {
        static final String ROLE_PLAYER = "player";
        static final Set<String> ALL_ROLES = Set.of(
            "web_admin", "game_admin", "builder", "whitelist", "vip", ROLE_PLAYER);

        Channel(
            String serverId,
            String displayName,
            boolean game,
            ProxyConfig.ServerCapacity capacity,
            boolean discordEnabled,
            boolean networkBoostEnabled
        ) {
            this(serverId, displayName, game, capacity, discordEnabled, networkBoostEnabled, ALL_ROLES);
        }

        Channel {
            serverId = requiredServerId(serverId, "serverId");
            displayName = displayName == null || displayName.isBlank() ? serverId : displayName.trim();
            capacity = capacity == null ? new ProxyConfig.ServerCapacity(0, 0, 0) : capacity;
            allowedRoles = allowedRoles == null ? ALL_ROLES
                : allowedRoles.stream()
                    .filter(value -> value != null && !value.isBlank())
                    .map(value -> value.trim().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        }

        boolean allowsRole(String role) {
            return role != null && allowedRoles.contains(role.toLowerCase(Locale.ROOT));
        }

        static Channel fromJson(JsonObject json) {
            JsonElement rawRoles = json.get("allowedRoles");
            Set<String> roles = rawRoles != null && rawRoles.isJsonArray()
                ? rawRoles.getAsJsonArray().asList().stream()
                    .filter(value -> !value.isJsonNull())
                    .map(JsonElement::getAsString)
                    .map(value -> value.trim().toLowerCase(Locale.ROOT))
                    .filter(value -> !value.isEmpty())
                    .collect(Collectors.toUnmodifiableSet())
                : ALL_ROLES;
            return new Channel(text(json, "serverId"), text(json, "displayName"), bool(json, "isGame", false),
                new ProxyConfig.ServerCapacity(Math.max(0, number(json, "maxPlayers", 0)),
                    Math.max(0, number(json, "donorExtraPlayers", 0)),
                    Math.max(0, number(json, "adminExtraPlayers", 0))),
                bool(json, "discordEnabled", true),
                bool(json, "networkBoostEnabled", false),
                roles);
        }

        private static boolean bool(JsonObject source, String name, boolean fallback) {
            JsonElement value = source.get(name);
            return value == null || value.isJsonNull() ? fallback : value.getAsBoolean();
        }
    }
}
