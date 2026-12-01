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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorldDaylightCycleTest {

    /** Paper の自然進行中は書き込まず、後からロードしたワールドだけが共通時計に追いつきます。 */
    @Test
    void normalAdvancementDoesNotRewriteTimeAndLateWorldJoinsTheClock() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World first = world(container, "first");
        World second = world(container, "second");
        World fixed = world(container, "fixed");
        when(fixed.getTime()).thenReturn(6_000L);
        List<World> worlds = new ArrayList<>(List.of(first, fixed));
        when(first.getGameTime()).thenReturn(100L);
        WorldService service = service(container, worlds);
        WorldMasterData firstData = data("first", true);
        WorldMasterData secondData = data("second", true);
        WorldMasterData fixedData = data("fixed", false);

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, firstData, secondData, fixedData);
            service.registerLoadedDaylightCycleWorld(first);
            service.tickDaylightCycle();
            verify(service).setDaylightAdvancement(first, true);
            verify(first, never()).setFullTime(anyLong());

            // ワールド更新が同期タスクの後に走る場合の 1 tick 差は補正しません。
            when(first.getFullTime()).thenReturn(19L);
            when(first.getTime()).thenReturn(19L);
            when(first.getGameTime()).thenReturn(120L);
            worlds.add(second);
            service.registerLoadedDaylightCycleWorld(second);
            service.tickDaylightCycle();

            verify(first, never()).setFullTime(anyLong());
            verify(second).setFullTime(20L);
            assertEquals(19L, service.resolveWorldTime(first));
            assertEquals(6_000L, service.resolveWorldTime(fixed));
            verify(service, never()).setDaylightAdvancement(fixed, true);
            verify(service, never()).setDaylightAdvancement(fixed, false);
            verify(fixed, never()).setFullTime(anyLong());

            // 再読込で無効になったワールドだけ時刻進行を戻し、既存の共通時計は続けます。
            publish(service, data("first", false), secondData, fixedData);
            service.registerLoadedDaylightCycleWorld(second);
            when(first.getGameTime()).thenReturn(140L);
            service.tickDaylightCycle();
            assertFalse(service.isDaylightCycleEnabled(first));
            verify(service).setDaylightAdvancement(first, false);
            verify(first, never()).setFullTime(anyLong());
            verify(second).setFullTime(40L);

            publish(service, data("first", false), fixedData);
            service.tickDaylightCycle();
            verify(service).setDaylightAdvancement(second, false);
        }
    }

    /** 共通時計の同期だけが時刻を変更でき、固定ワールドの時刻変更は既存どおり許可されます。 */
    @Test
    void synchronizationIsAllowedWhileExternalTimeSkipsAreBlocked() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World managed = world(container, "managed");
        World fixed = world(container, "fixed");
        when(managed.getGameTime()).thenReturn(100L);
        WorldService service = service(container, List.of(managed, fixed));
        doAnswer(invocation -> {
            assertFalse(service.shouldBlockDaylightTimeSkip(managed));
            return null;
        }).when(managed).setFullTime(20L);

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, data("managed", true), data("fixed", false));
            service.registerLoadedDaylightCycleWorld(managed);
            assertTrue(service.shouldBlockDaylightTimeSkip(managed));
            service.tickDaylightCycle();
            when(managed.getGameTime()).thenReturn(120L);
            service.tickDaylightCycle();
            verify(managed).setFullTime(20L);
            assertTrue(service.shouldBlockDaylightTimeSkip(managed));
            assertFalse(service.shouldBlockDaylightTimeSkip(fixed));
        }
    }

    /** 管理者の時刻指定は共通ワールドに即時反映し、同期タスクの途中で指定しても余分に進めません。 */
    @Test
    void administratorSetsTheSharedClockBetweenChecks() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World first = world(container, "first");
        World second = world(container, "second");
        World fixed = world(container, "fixed");
        when(first.getGameTime()).thenReturn(100L);
        WorldService service = service(container, List.of(first, second, fixed));

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, data("first", true), data("second", true), data("fixed", false));
            service.registerLoadedDaylightCycleWorld(first);
            service.registerLoadedDaylightCycleWorld(second);
            service.tickDaylightCycle();

            when(first.getGameTime()).thenReturn(107L);
            service.setWorldTime(first, 18_000L);
            verify(first).setFullTime(18_000L);
            verify(second).setFullTime(18_000L);
            verify(fixed, never()).setFullTime(anyLong());

            when(first.getGameTime()).thenReturn(120L);
            when(first.getFullTime()).thenReturn(18_013L);
            when(second.getFullTime()).thenReturn(18_014L);
            service.tickDaylightCycle();
            verify(first, never()).setFullTime(18_013L);
            verify(second, never()).setFullTime(18_013L);

            service.setWorldTime(fixed, 6_000L);
            verify(fixed).setTime(6_000L);
            verify(first, never()).setTime(anyLong());
            verify(second, never()).setTime(anyLong());

            assertThrows(IllegalArgumentException.class, () -> service.setWorldTime(first, 24_000L));
            when(fixed.isFixedTime()).thenReturn(true);
            assertThrows(IllegalArgumentException.class, () -> service.setWorldTime(fixed, 1_000L));
            verify(fixed, never()).setTime(1_000L);
        }
    }

    /** 同期タスクが回り続けても、基準ワールドが休止中なら共通時計を進めません。 */
    @Test
    void pausedWorldTimeDoesNotCauseCorrectionsWhilePausedOrAfterResuming() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World reference = world(container, "reference");
        World managed = world(container, "managed");
        when(reference.getGameTime()).thenReturn(100L);
        WorldService service = service(container, List.of(reference, managed));

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, data("managed", true));
            service.registerLoadedDaylightCycleWorld(managed);
            service.tickDaylightCycle();

            when(reference.getGameTime()).thenReturn(120L);
            when(managed.getFullTime()).thenReturn(20L);
            service.tickDaylightCycle();
            service.tickDaylightCycle();
            service.tickDaylightCycle();

            when(reference.getGameTime()).thenReturn(140L);
            when(managed.getFullTime()).thenReturn(40L);
            service.tickDaylightCycle();
            verify(managed, never()).setFullTime(anyLong());
        }
    }

    /** 基準を切り替える際は最後までの経過を保存し、次のワールドの既存ティックを加えません。 */
    @Test
    void unloadedReferenceKeepsElapsedTimeUntilAnotherWorldIsLoaded() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World first = world(container, "first");
        World second = world(container, "second");
        List<World> worlds = new ArrayList<>(List.of(first));
        when(first.getGameTime()).thenReturn(100L);
        WorldService service = service(container, worlds);

        try (var ignored = mockStatic(Logger.class)) {
            publish(service, data("second", true));
            service.tickDaylightCycle();
            when(first.getGameTime()).thenReturn(107L);
            service.releaseDaylightWorld(first);
            worlds.clear();
            service.tickDaylightCycle();

            when(second.getGameTime()).thenReturn(900L);
            worlds.add(second);
            service.registerLoadedDaylightCycleWorld(second);
            service.tickDaylightCycle();
            verify(second).setFullTime(7L);

            when(second.getGameTime()).thenReturn(920L);
            when(second.getFullTime()).thenReturn(27L);
            service.tickDaylightCycle();
            verify(second, never()).setFullTime(27L);
        }
    }

    /** 外部ロードと起動時の既存ワールドでは、登録済み固定時刻の時刻進行ルールだけを戻します。 */
    @Test
    void matchingFixedDefinitionsResetOnlyTimeAdvancement() {
        File container = new File("daylight-cycle-test").getAbsoluteFile();
        World externalFixed = world(container, "external_fixed");
        World alreadyLoadedFixed = world(container, "loaded_fixed");
        World unmanaged = world(container, "unmanaged");
        List<World> worlds = new ArrayList<>(List.of(alreadyLoadedFixed, unmanaged));
        WorldService service = service(container, worlds);

        try (var ignored = mockStatic(Logger.class)) {
            WorldService.DefinitionSnapshot snapshot = publish(service, data("external_fixed", false),
                    data("loaded_fixed", false));
            service.registerLoadedDaylightCycleWorld(externalFixed);
            verify(service).setDaylightAdvancement(externalFixed, false);
            assertNull(service.findByBukkitWorld(externalFixed));

            worlds.add(externalFixed);
            service.activateDefinitionSnapshot(snapshot);
            verify(service).setDaylightAdvancement(alreadyLoadedFixed, false);
            verify(service, never()).applyRpgGameRules(any(World.class));
            verify(service, never()).setDaylightAdvancement(unmanaged, false);
            verify(externalFixed, never()).setFullTime(anyLong());
            verify(alreadyLoadedFixed, never()).setFullTime(anyLong());
        }
    }

    private static WorldService service(File container, List<World> worlds) {
        WorldService service = spy(new WorldService(mock(WorldRepository.class), () -> container, () -> worlds));
        doNothing().when(service).setDaylightAdvancement(any(World.class), anyBoolean());
        return service;
    }

    private static WorldService.DefinitionSnapshot publish(WorldService service, WorldMasterData... definitions) {
        var worlds = List.of(definitions);
        var snapshot = new WorldService.DefinitionSnapshot(worlds, worlds.stream()
                .collect(Collectors.toUnmodifiableMap(WorldMasterData::id, Function.identity())));
        service.replaceDefinitionSnapshot(snapshot);
        return snapshot;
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
