package io.github.maaasu.astralrecordproxy;

import java.util.List;
import java.util.UUID;

/** Proxyが接続制御に使うManagement DB由来のネットワーク設定です。 */
interface NetworkSettings {
    String lobbyServer();

    List<String> gameServers();

    long transferCooldownSeconds();

    long tabRefreshSeconds();

    long presenceHeartbeatSeconds();

    String channelName(String serverId);

    boolean isGameServer(String serverId);

    boolean isDiscordSourceServerExcluded(String serverId);

    boolean isServerAuthority(UUID playerId);

    boolean allowsGeneralPlayers(String serverId);

    boolean isDefinitelyAllowedByStaticRoles(String serverId, UUID playerId);

    ProxyConfig.ServerCapacity capacity(String serverId);
}
