package io.github.maaasu.astralRecord.feature.world.service;

import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldSpawnLocation;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.repository.WorldRepository;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorldDaylightCycleTest {

    /** 後から参加したワールドと再公開後の定義にも、稼働中のサーバー時刻が引き継がれます。 */
    @Test
    void loadedWorldsShareTheClockAcrossDefinitionChanges() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World first = world(container, "first");
        World second = world(container, "second");
        World fixed = world(container, "fixed");
        when(fixed.getTime()).thenReturn(6_000L);
        List<World> worlds = new ArrayList<>(List.of(first, fixed));
        WorldService service = new WorldService(mock(WorldRepository.class), () -> container, () -> worlds);
        WorldMasterData firstData = data("first", true);
        WorldMasterData secondData = data("second", true);
        WorldMasterData fixedData = data("fixed", false);

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, firstData, secondData, fixedData);
            service.registerLoadedDaylightCycleWorld(first);
            service.tickDaylightCycle();
            verify(first).setFullTime(20L);

            worlds.add(second);
            service.registerLoadedDaylightCycleWorld(second);
            assertEquals(service.resolveWorldTime(first), service.resolveWorldTime(second));
            service.tickDaylightCycle();

            verify(first).setFullTime(40L);
            verify(second).setFullTime(40L);
            assertEquals(6_000L, service.resolveWorldTime(fixed));
            verify(fixed, never()).setFullTime(anyLong());

            publish(service, data("first", false), secondData, fixedData);
            service.registerLoadedDaylightCycleWorld(second);
            service.tickDaylightCycle();
            assertFalse(service.isDaylightCycleEnabled(first));
            verify(first, never()).setFullTime(60L);
            verify(second).setFullTime(60L);
        }
    }

    /** 共通時計の同期だけが時刻を変更でき、固定ワールドの時刻変更は既存どおり許可されます。 */
    @Test
    void synchronizationIsAllowedWhileExternalTimeSkipsAreBlocked() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World managed = world(container, "managed");
        World fixed = world(container, "fixed");
        WorldService service = new WorldService(mock(WorldRepository.class), () -> container,
                () -> List.of(managed, fixed));
        doAnswer(invocation -> {
            assertFalse(service.shouldBlockDaylightTimeSkip(managed));
            return null;
        }).when(managed).setFullTime(20L);

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, data("managed", true), data("fixed", false));
            service.registerLoadedDaylightCycleWorld(managed);
            assertTrue(service.shouldBlockDaylightTimeSkip(managed));
            service.tickDaylightCycle();
            verify(managed).setFullTime(20L);
            assertTrue(service.shouldBlockDaylightTimeSkip(managed));
            assertFalse(service.shouldBlockDaylightTimeSkip(fixed));
        }
    }

    private static void publish(WorldService service, WorldMasterData... definitions) {
        var worlds = List.of(definitions);
        service.replaceDefinitionSnapshot(new WorldService.DefinitionSnapshot(worlds, worlds.stream()
                .collect(Collectors.toUnmodifiableMap(WorldMasterData::id, Function.identity()))));
    }

    private static World world(File container, String id) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getWorldFolder()).thenReturn(new File(container, id));
        when(world.getName()).thenReturn(id);
        return world;
    }

    private static WorldMasterData data(String id, boolean enabled) {
        return new WorldMasterData(1, id, id, WorldType.BASE, id, "", false, false, 0,
                false, false, false, false, WorldSpawnLocation.defaultLocation(), "", null, null,
                null, null, false, enabled);
    }
}
