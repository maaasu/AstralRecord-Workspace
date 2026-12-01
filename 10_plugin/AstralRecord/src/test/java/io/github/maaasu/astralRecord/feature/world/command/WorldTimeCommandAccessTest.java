package io.github.maaasu.astralRecord.feature.world.command;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.user.model.UserPermission;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class WorldTimeCommandAccessTest {
    @Test
    void nonAdminCannotDiscoverTimeOrItsTargets() {
        var worlds = mock(WorldService.class);
        var sender = mock(Player.class);
        var player = mock(AstPlayer.class);
        var command = new WorldCommand(worlds, ignored -> { });
        var completer = new WorldTabCompleter(worlds);

        try (var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.get(sender)).thenReturn(player);
            assertFalse(command.canUse(sender));
            assertTrue(completer.onTabComplete(sender, null, "world", new String[]{""}).isEmpty());
            assertTrue(completer.onTabCompleteAsync(sender, null, "world", new String[]{"time", "night", ""})
                    .join().isEmpty());
        }
    }

    @Test
    void adminGetsUsableCompletionsForEachArgument() {
        var worlds = mock(WorldService.class);
        var sender = mock(Player.class);
        var player = mock(AstPlayer.class);
        when(player.hasPermissionLevel(UserPermission.ADMIN.getValue())).thenReturn(true);
        var command = new WorldCommand(worlds, ignored -> { });
        var completer = new WorldTabCompleter(worlds);
        var overworld = mock(World.class);
        when(overworld.getName()).thenReturn("Adventures");
        var fixed = mock(World.class);
        when(fixed.getName()).thenReturn("AdventuresEnd");
        when(fixed.isFixedTime()).thenReturn(true);
        var unsupportedName = mock(World.class);
        when(unsupportedName.getName()).thenReturn("Adventures West");

        try (var cache = mockStatic(AstPlayerCache.class); var bukkit = mockStatic(Bukkit.class)) {
            cache.when(() -> AstPlayerCache.get(sender)).thenReturn(player);
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(overworld, fixed, unsupportedName));
            assertTrue(command.canUse(sender));
            assertTrue(completer.onTabComplete(sender, null, "world", new String[]{""}).contains("time"));
            assertEquals(List.of("time"), completer.onTabComplete(sender, null, "world", new String[]{"TI"}));
            assertEquals(List.of("night"), completer.onTabComplete(sender, null, "world", new String[]{"time", "NI"}));
            assertEquals(List.of("18:00"), completer.onTabComplete(sender, null, "world", new String[]{"time", "18:"}));
            assertEquals(List.of("Adventures"), completer.onTabCompleteAsync(sender, null, "world",
                    new String[]{"time", "23999", "adv"}).join());
            assertTrue(completer.onTabComplete(sender, null, "world", new String[]{"time", "24000", ""}).isEmpty());
        }
    }
}
