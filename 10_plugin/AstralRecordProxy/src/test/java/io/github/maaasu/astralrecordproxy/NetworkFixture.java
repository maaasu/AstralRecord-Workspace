package io.github.maaasu.astralrecordproxy;

import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

final class NetworkFixture {
    private NetworkFixture() {}

    static ManagedNetworkSettings settings(String... servers) {
        return settings(Set.of(), true, servers);
    }

    static ManagedNetworkSettings settings(Set<UUID> admins, boolean relay, String... servers) {
        var channels = new LinkedHashMap<String, ManagedNetworkSettings.Channel>();
        channels.put("lobby", new ManagedNetworkSettings.Channel("lobby", "ロビー", false, null, true, false));
        for (String id : servers) {
            channels.put(id, new ManagedNetworkSettings.Channel(
                id, id.equals("ch1") ? "チャンネル1" : id, true, null, relay, false));
        }
        return new ManagedNetworkSettings(1, "lobby", 30L, 2L, 10L, admins, channels);
    }
}
