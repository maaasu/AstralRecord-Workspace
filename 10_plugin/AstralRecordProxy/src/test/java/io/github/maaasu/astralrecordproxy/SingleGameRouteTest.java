package io.github.maaasu.astralrecordproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SingleGameRouteTest {
    @TempDir Path dataDirectory;

    @Test
    void legacyMultipleGamesRequireExplicitConfigurationAndNeverFallBackFromInvalidSelection() throws Exception {
        ProxyConfig config = loadConfig("gameServers:\n  - ch1\n  - ch2\n  - dev2\nrouting:\n  gameServer: DEV2\n");
        var settings = config.legacySettings();
        assertEquals("dev2", SingleGameRoute.gameServer(settings, config.gameServer()));
        assertEquals("", SingleGameRoute.gameServer(settings, ""));
        assertEquals("", SingleGameRoute.gameServer(settings, "lobby"));
        assertEquals("", SingleGameRoute.gameServer(settings, "missing"));
        assertEquals("dev2", SingleGameRoute.gameServer(loadConfig("gameServers: [dev2]\n").legacySettings(), ""));
    }

    @Test
    void onlyLobbyMayJoinTheSingleGameAndAnyHistoricalBackendMayReturnToLobby() throws Exception {
        ProxyConfig config = loadConfig("gameServers: [ch1, ch2, dev2]\n");
        var settings = config.legacySettings();
        assertEquals(true, SingleGameRoute.allows("lobby", "DEV2", settings, "dev2"));
        assertEquals(false, SingleGameRoute.allows(null, "dev2", settings, "dev2"));
        assertEquals(false, SingleGameRoute.allows("ch1", "dev2", settings, "dev2"));
        assertEquals(false, SingleGameRoute.allows("dev2", "dev2", settings, "dev2"));
        assertEquals(false, SingleGameRoute.allows("lobby", "ch2", settings, "dev2"));
        assertEquals(false, SingleGameRoute.allows("lobby", "dev2", settings, ""));
        assertEquals(true, SingleGameRoute.allows("dev2", "lobby", settings, "dev2"));
        assertEquals(true, SingleGameRoute.allows("ch1", "lobby", settings, ""));
        assertEquals(true, SingleGameRoute.allows(null, "lobby", settings, ""));
        assertEquals(false, SingleGameRoute.allowsPreConnect("lobby", "dev2", settings, "dev2", false));
        assertEquals(true, SingleGameRoute.allowsPreConnect("lobby", "dev2", settings, "dev2", true));
        assertEquals(false, SingleGameRoute.allowsPreConnect("lobby", "ch1", settings, "dev2", true));
        assertEquals(true, SingleGameRoute.allowsPreConnect("dev2", "lobby", settings, "dev2", false));
    }

    @Test
    void configuredDevServerIsAllowedFromLobbyWithPendingConnection() throws Exception {
        ProxyConfig config = loadConfig("gameServers: [prod]\nrouting:\n  gameServer: prod\n  devServer: dev\n  devMinPermission: 99\n");
        var settings = config.legacySettings();
        assertEquals("dev", config.devServer());
        assertEquals(99, config.devMinPermission());
        assertEquals(true, SingleGameRoute.allows("lobby", "prod", settings, "prod", "dev"));
        assertEquals(true, SingleGameRoute.allows("lobby", "dev", settings, "prod", "dev"));
        assertEquals(false, SingleGameRoute.allows("prod", "dev", settings, "prod", "dev"));
        assertEquals(false, SingleGameRoute.allowsPreConnect("lobby", "dev", settings, "prod", "dev", false));
        assertEquals(true, SingleGameRoute.allowsPreConnect("lobby", "dev", settings, "prod", "dev", true));
    }

    private ProxyConfig loadConfig(String source) throws Exception {
        Files.writeString(dataDirectory.resolve("config.yml"), source);
        return ProxyConfig.load(dataDirectory);
    }
}
