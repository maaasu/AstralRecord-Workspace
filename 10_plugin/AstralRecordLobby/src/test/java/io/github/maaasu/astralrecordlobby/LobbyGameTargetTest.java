package io.github.maaasu.astralrecordlobby;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class LobbyGameTargetTest {
    @Test
    void explicitBackendPrecedesLegacyEntriesWithoutExposingTheOthers() throws Exception {
        var config = yaml("""
            selector:
              gameServer: dev2
              entries:
                ch1: {server: ch1}
                dev: {server: dev}
            """);
        assertEquals("dev2", LobbyGameTarget.gameServer(config, "lobby"));
        config.set("selector.gameServer", "lobby");
        assertEquals("", LobbyGameTarget.gameServer(config, "LOBBY"));
    }

    @Test
    void legacyFallbackRequiresOneBackendAndDoesNotInheritTheNewExample() throws Exception {
        var old = yaml("selector: {entries: {old: {server: dev2}}}");
        old.setDefaults(yaml("selector: {gameServer: game}"));
        assertEquals("dev2", LobbyGameTarget.gameServer(old, "lobby"));
        old.set("selector.entries.another.server", "prod");
        assertEquals("", LobbyGameTarget.gameServer(old, "lobby"));
        old.set("selector.entries.another.server", "DEV2");
        assertEquals("dev2", LobbyGameTarget.gameServer(old, "lobby"));
    }

    @Test
    void devServerRequiresEnabledFlagAndIgnoresLobbySelf() throws Exception {
        var config = yaml("""
            selector:
              devEntry:
                enabled: false
                server: dev
            """);
        assertEquals("", LobbyGameTarget.devServer(config, "lobby"));
        config.set("selector.devEntry.enabled", true);
        assertEquals("dev", LobbyGameTarget.devServer(config, "lobby"));
        config.set("selector.devEntry.minPermission", 99);
        assertEquals("dev", LobbyGameTarget.devServer(config, "lobby"));
        config.set("selector.devEntry.server", "LOBBY");
        assertEquals("", LobbyGameTarget.devServer(config, "lobby"));
    }

    private static YamlConfiguration yaml(String source) throws Exception {
        var value = new YamlConfiguration();
        value.loadFromString(source);
        return value;
    }

}
