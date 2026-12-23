package io.github.maaasu.astralrecordproxy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProxyConfigTest {
    @TempDir
    Path dataDirectory;

    @Test
    void allowInsecureTlsDefaultsToFalse() throws Exception {
        Files.writeString(dataDirectory.resolve("config.yml"), "api:\n  baseUrl: https://localhost:7296\n", StandardCharsets.UTF_8);

        ProxyConfig config = ProxyConfig.load(dataDirectory);

        assertFalse(config.allowInsecureTls());
    }

    @Test
    void allowInsecureTlsCanBeEnabledExplicitly() throws Exception {
        Files.writeString(
            dataDirectory.resolve("config.yml"),
            "api:\n  baseUrl: https://localhost:7296\n  allowInsecureTls: true\n",
            StandardCharsets.UTF_8);

        ProxyConfig config = ProxyConfig.load(dataDirectory);

        assertTrue(config.allowInsecureTls());
    }

    @Test
    void localRoleSettingsNeverOverrideTheManagementApi() throws Exception {
        UUID formerAdmin = UUID.randomUUID();
        Path path = dataDirectory.resolve("config.yml");
        Files.writeString(path, "api: {apiKey: shared}\nrouting: {devServer: dev}\n");
        ProxyConfig current = ProxyConfig.load(dataDirectory);
        Files.writeString(path, """
            serverAuthorityUsers: [%s]
            serverCapacities: {dev: {maxPlayers: 40, adminExtraPlayers: 100}}
            api: {apiKey: shared, authoritySyncKey: legacy}
            routing: {devServer: dev, devMinPermission: 99}
            """.formatted(formerAdmin));
        assertEquals(current, ProxyConfig.load(dataDirectory));
        assertEquals("shared", current.apiKey());
        assertFalse(NetworkFixture.settings("dev").isServerAuthority(formerAdmin));
    }

    @Test
    void managedCapacityKeepsVipAndAdminLimits() {
        var capacity = new ProxyConfig.ServerCapacity(40, 5, 1);
        assertEquals(40, capacity.limitFor(0));
        assertEquals(40, capacity.limitFor(5));
        assertEquals(45, capacity.limitFor(0, true));
        assertEquals(46, capacity.limitFor(99));
        assertEquals(46, capacity.totalCapacity());
    }

    @Test
    void managedSettingsUsesChannelIdsForRoutingAndDiscordControl() {
        UUID authority = UUID.randomUUID();
        ManagedNetworkSettings settings = ManagedNetworkSettings.fromJson(JsonParser.parseString("""
            {"revision":4,"lobbyServerId":"lobby","transferCooldownSeconds":45,
             "tabRefreshSeconds":3,"presenceHeartbeatSeconds":12,"authorityUsers":["%s"],
             "channels":[
              {"serverId":"lobby","displayName":"ロビー","isGame":false,"maxPlayers":100,"discordEnabled":true},
              {"serverId":"ch1","displayName":"第一","isGame":true,"maxPlayers":30,"donorExtraPlayers":5,"adminExtraPlayers":1,"discordEnabled":false,"networkBoostEnabled":true}
             ]}
            """.formatted(authority)).getAsJsonObject());

        assertEquals(List.of("ch1"), settings.gameServers());
        assertEquals("第一", settings.channelName("CH1"));
        assertTrue(settings.isServerAuthority(authority));
        assertTrue(settings.isDiscordSourceServerExcluded("ch1"));
        assertEquals(36, settings.capacity("ch1").limitFor(99));
        assertTrue(settings.channels().get("ch1").networkBoostEnabled());
        assertFalse(settings.channels().get("lobby").networkBoostEnabled());
    }

    @Test
    void moderationKeyLoadsFromApiSection() throws Exception {
        Files.writeString(
            dataDirectory.resolve("config.yml"),
            "api:\n  baseUrl: https://localhost:7296\n  apiKey: shared\n  moderationKey: mod-only\n",
            StandardCharsets.UTF_8);

        ProxyConfig config = ProxyConfig.load(dataDirectory);

        assertEquals("mod-only", config.moderationKey());
        assertTrue(new NetworkApiClient(config).hasModerationKey());
    }

    @Test
    void managedSettingsParsesAllowedRolesPerChannel() {
        UUID webAdminId = UUID.randomUUID();
        UUID gameAdminId = UUID.randomUUID();
        ManagedNetworkSettings settings = ManagedNetworkSettings.fromJson(JsonParser.parseString("""
            {"revision":5,"lobbyServerId":"lobby",
             "authorityUsers":["%s"],"gameAdminUsers":["%s"],
             "channels":[
              {"serverId":"lobby","displayName":"ロビー","isGame":false,"allowedRoles":["web_admin","player"]},
              {"serverId":"prod","displayName":"本番","isGame":true,"allowedRoles":["web_admin"]}
             ]}
            """.formatted(webAdminId, gameAdminId)).getAsJsonObject());

        assertTrue(settings.allowsGeneralPlayers("lobby"));
        assertFalse(settings.allowsGeneralPlayers("prod"));
        assertTrue(settings.isDefinitelyAllowedByStaticRoles("prod", webAdminId));
        assertFalse(settings.isDefinitelyAllowedByStaticRoles("prod", gameAdminId));
    }

    @Test
    void oneSecondHeartbeatSurvivesManagedRead() {
        ManagedNetworkSettings settings = ManagedNetworkSettings.fromJson(JsonParser.parseString("""
            {"revision":1,"lobbyServerId":"lobby","presenceHeartbeatSeconds":1,
             "channels":[{"serverId":"lobby","displayName":"Lobby","isGame":false}]}
            """).getAsJsonObject());
        assertEquals(1L, settings.presenceHeartbeatSeconds());
    }
}
