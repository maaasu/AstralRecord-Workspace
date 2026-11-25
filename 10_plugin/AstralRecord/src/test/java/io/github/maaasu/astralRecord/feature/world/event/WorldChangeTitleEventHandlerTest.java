package io.github.maaasu.astralRecord.feature.world.event;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerRegionService;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldSpawnLocation;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.repository.WorldRepository;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorldChangeTitleEventHandlerTest {
    /** 登録済みの実インスタンスへ移動したときだけ、状態同期を保ちながら即時・遅延の両表示を抑止する。 */
    @Test
    void instanceEntryCancelsEarlierTitlesAndOrdinaryWorldsStillDisplayThem() {
        for (WorldType type : List.of(WorldType.DUNGEON, WorldType.BOSS_FIELD)) {
            verifyInstanceEntryAndReturn(type);
        }
    }

    private static void verifyInstanceEntryAndReturn(WorldType type) {
        WorldService worlds = spy(new WorldService(mock(WorldRepository.class)));
        World instance = world("instance");
        World ordinary = world(type == WorldType.DUNGEON ? "dungeon-lookalike" : "boss-lookalike");
        World hub = world("hub");
        worlds.registerRuntimeWorld(instance, new WorldMasterData(
                1, "challenge", "挑戦", type, "", "instances", false, true, 4,
                false, false, false, false, WorldSpawnLocation.defaultLocation(), "",
                null, null, null, null));
        doReturn(WorldType.HUB).when(worlds).resolveWorldType(hub);

        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        BukkitTask pending = mock(BukkitTask.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenReturn(pending);
        var handler = new WorldChangeTitleEventHandler(worlds, new PlayerRegionService(plugin, worlds));

        Player player = mock(Player.class);
        UUID viewerId = new UUID(0, 1);
        when(player.getUniqueId()).thenReturn(viewerId);
        when(player.isOnline()).thenReturn(true);
        AstPlayer session = mock(AstPlayer.class);
        when(session.getBukkit()).thenReturn(player);
        AtomicReference<String> region = new AtomicReference<>();
        when(session.getCurrentRegion()).thenAnswer(call -> region.get());
        doAnswer(call -> {
            region.set(call.getArgument(0));
            return null;
        }).when(session).setCurrentRegion(anyString());
        try (var bukkit = mockStatic(Bukkit.class); var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.get(player)).thenReturn(session);
            cache.when(() -> AstPlayerCache.get(viewerId)).thenReturn(session);
            when(player.getWorld()).thenReturn(ordinary);
            handler.onWorldChange(new PlayerChangedWorldEvent(player, hub));
            verify(player).showTitle(any(Title.class));
            ArgumentCaptor<Runnable> previous = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), previous.capture(), anyLong());
            clearInvocations(player, scheduler, session);
            bukkit.clearInvocations();

            when(player.getWorld()).thenReturn(instance);
            try (var messages = mockStatic(PlayerMsgResource.class)) {
                handler.onWorldChange(new PlayerChangedWorldEvent(player, ordinary));
                verify(pending).cancel();
                verify(session).setCurrentRegionLevel(0);
                assertEquals(type.getRegionDisplayName(), region.get());
                verify(worlds, never()).resolveDisplayName(instance);
                verifyNoInteractions(scheduler);
                previous.getValue().run();
                verify(player, never()).showTitle(any(Title.class));
                messages.verifyNoInteractions();
                bukkit.verifyNoInteractions();
            }

            when(player.getWorld()).thenReturn(hub);
            handler.onWorldChange(new PlayerChangedWorldEvent(player, instance));
            verify(worlds).resolveDisplayName(hub);
            ArgumentCaptor<Runnable> next = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), next.capture(), anyLong());
            next.getValue().run();
            verify(player, times(2)).showTitle(any(Title.class));
            assertEquals(WorldType.HUB.getRegionDisplayName(), region.get());
        }
        worlds.unregisterRuntimeWorld(instance);
        assertFalse(worlds.isChallengeInstance(instance));
    }

    private static World world(String name) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)));
        when(world.getName()).thenReturn(name);
        return world;
    }
}
