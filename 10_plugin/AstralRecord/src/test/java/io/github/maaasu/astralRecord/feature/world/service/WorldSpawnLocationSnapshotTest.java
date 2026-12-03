package io.github.maaasu.astralRecord.feature.world.service;

import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldSpawnLocation;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.repository.WorldRepository;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorldSpawnLocationSnapshotTest {
    @Test
    void discoversPluginTemporaryWorldUsingItsLogicalNameOutsideTheWorldContainer(@TempDir Path root) throws IOException {
        Path pluginData = root.resolve("paper-data");
        WorldMasterData world = discoverTemporaryWorld(root.resolve("container"), pluginData,
                pluginData.resolve("worlds/system/_temp"));
        assertEquals("plugins/AstralRecord/worlds/system/_temp/boss1", world.baseWorldPath());
        assertTrue(world.autoLoad());
    }

    @Test
    void preservesContainerRelativeAndAbsolutePathsForOtherTemporaryRoots(@TempDir Path root) throws IOException {
        Path container = root.resolve("container");
        Path pluginData = root.resolve("paper-data");
        assertEquals("legacy/temp/boss1", discoverTemporaryWorld(container, pluginData,
                container.resolve("legacy/temp")).baseWorldPath());
        Path external = root.resolve("external");
        assertEquals(external.resolve("boss1").toAbsolutePath().normalize().toString().replace('\\', '/'),
                discoverTemporaryWorld(container, pluginData, external).baseWorldPath());
    }

    private static WorldMasterData discoverTemporaryWorld(Path container, Path pluginData, Path tempRoot)
            throws IOException {
        Path temporary = Files.createDirectories(tempRoot.resolve("boss1"));
        Files.writeString(temporary.resolve("level.dat"), "world");
        WorldRepository repository = mock(WorldRepository.class);
        when(repository.findAll()).thenReturn(List.of());
        WorldService service = new WorldService(repository, container::toFile, List::of,
                tempRoot::toFile, pluginData.toFile());
        return service.loadDefinitionSnapshot().worldsById().get("[temp]boss1");
    }

    @Test
    void autoloadUsesTheConfiguredLogicalNameForWorldsInTheActualDataFolder(@TempDir Path root) throws IOException {
        String logical = "plugins/AstralRecord/worlds/hub/skill_tree";
        Path actualData = root.resolve("paper-data");
        Path folder = Files.createDirectories(actualData.resolve("worlds/hub/skill_tree"));
        Files.writeString(folder.resolve("level.dat"), "world");
        var service = new WorldService(mock(WorldRepository.class), () -> root.resolve("container").toFile(),
                List::of, () -> null, actualData.toFile());
        var world = data("skill_tree", logical, 2.5, true);
        var requestedNames = new ArrayList<String>();
        try (var bukkit = mockStatic(Bukkit.class); var logger = mockStatic(Logger.class);
             var creators = mockConstruction(WorldCreator.class,
                     (creator, context) -> requestedNames.add((String) context.arguments().getFirst()))) {
            service.activateDefinitionSnapshot(new WorldService.DefinitionSnapshot(List.of(world), Map.of(world.id(), world)));
            bukkit.verify(() -> Bukkit.createWorld(creators.constructed().getFirst()));
        }
        assertEquals(List.of(logical), requestedNames);
    }

    @Test
    void matchesTheFullDataPathAndRejectsAnUnrelatedWorldWithTheSameLeaf(@TempDir Path root) {
        Path actualData = root.resolve("paper-data");
        Path actualWorld = actualData.resolve("worlds/hub/skill_tree");
        World world = mock(World.class);
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(world.getWorldFolder()).thenReturn(actualWorld.toFile());
        when(world.getName()).thenReturn("skill_tree");
        var service = new WorldService(mock(WorldRepository.class), () -> root.resolve("container").toFile(),
                () -> List.of(world), () -> null, actualData.toFile());
        var definition = data("tree", "plugins/AstralRecord/worlds/hub/skill_tree", 2.5);
        try (var bukkit = mockStatic(Bukkit.class); var logger = mockStatic(Logger.class)) {
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            bukkit.when(() -> Bukkit.getWorld("skill_tree")).thenReturn(world);
            assertSame(world, service.resolveLoadedWorld(definition));
            assertSame(world, service.resolveLoadedWorld(definition));
            assertSame(world, service.resolveLoadedWorld(data("absolute", actualWorld.toString(), 2.5)));
            assertNull(service.resolveLoadedWorld(data("other", "plugins/Other/worlds/hub/skill_tree", 2.5)));
            assertNull(service.resolveLoadedWorld(data("other", "plugins/AstralRecord/worlds/base/skill_tree", 2.5)));
        }
    }

    /**
     * 非同期用スポーン地点は独立したコピーとして取得でき、Bukkitのワールド状態に触れない。
     */
    @Test
    void readingSnapshotDoesNotAccessWorldAndCannotMutatePublishedLocation() {
        try (MockedStatic<Logger> ignored = mockStatic(Logger.class)) {
            Fixture fixture = new Fixture();
            fixture.publishAndResolve(data("join_base", 2.5));
            clearInvocations(fixture.world);

            Location first = fixture.service.getLoadedSpawnLocationSnapshot("join_base");
            first.setX(999);
            first.setYaw(180);
            Location second = fixture.service.getLoadedSpawnLocationSnapshot("join_base");

            assertSame(fixture.world, second.getWorld());
            assertEquals(2.5, second.getX());
            assertEquals(0, second.getYaw());
            verifyNoInteractions(fixture.world);
        }
    }

    /**
     * 同じ実ワールドの再公開ではactivation前も新座標を利用でき、パス変更では失効する。
     */
    @Test
    void reloadKeepsSameWorldAvailableWithNewCoordinatesButInvalidatesChangedPath() {
        try (MockedStatic<Logger> ignored = mockStatic(Logger.class)) {
            Fixture fixture = new Fixture();
            fixture.publishAndResolve(data("join_base", 2.5));
            fixture.publish(data("join_base", 12.5));
            assertEquals(12.5, fixture.service.getLoadedSpawnLocationSnapshot("join_base").getX());

            fixture.publish(data("different_folder", 12.5));
            assertNull(fixture.service.getLoadedSpawnLocationSnapshot("join_base"));
        }
    }

    /**
     * アンロード・定義削除で位置を失効させ、ワールドの再解決で最新位置を再公開する。
     */
    @Test
    void unloadAndDefinitionRemovalInvalidateSpawnSnapshot() {
        try (MockedStatic<Logger> ignored = mockStatic(Logger.class)) {
            Fixture fixture = new Fixture();
            fixture.publishAndResolve(data("join_base", 2.5));
            fixture.service.invalidateSpawnLocationSnapshots(fixture.world);
            assertNull(fixture.service.getLoadedSpawnLocationSnapshot("join_base"));

            fixture.publishAndResolve(data("join_base", 2.5));
            assertSame(fixture.world, fixture.service.getLoadedSpawnLocationSnapshot("join_base").getWorld());
            fixture.service.replaceDefinitionSnapshot(new WorldService.DefinitionSnapshot(List.of(), Map.of()));
            assertNull(fixture.service.getLoadedSpawnLocationSnapshot("join_base"));
        }
    }

    /** 目的地が未ロードでも配置のパスから解決でき、曖昧な配置名では候補を返さない。 */
    @Test
    void resolvesAnUnloadedBaseWorldOnlyForAnUnambiguousPlacementPath() {
        try (MockedStatic<Logger> ignored = mockStatic(Logger.class)) {
            Fixture fixture = new Fixture();
            var world = data("first", "plugins/example/worlds/base", 2.5);
            fixture.publish(world);

            assertSame(world, fixture.service.findByBaseWorldName("./plugins//example//worlds/base"));
            assertNull(fixture.service.findByBaseWorldName("base"));

            var other = data("other", world.baseWorldPath(), 2.5);
            fixture.service.replaceDefinitionSnapshot(
                new WorldService.DefinitionSnapshot(List.of(world, other), Map.of(world.id(), world, other.id(), other))
            );
            assertNull(fixture.service.findByBaseWorldName(world.baseWorldPath()));
        }
    }

    private static WorldMasterData data(String path, double x) {
        return data("join_base", path, x);
    }

    private static WorldMasterData data(String id, String path, double x) {
        return data(id, path, x, false);
    }

    private static WorldMasterData data(String id, String path, double x, boolean autoLoad) {
        return new WorldMasterData(1, id, "Base", WorldType.BASE, path, "", autoLoad, false,
                0, false, false, false, false, new WorldSpawnLocation(x, 72, -4.5, 0, 0), "",
                null, null, null, null);
    }

    private static final class Fixture {
        private final World world = mock(World.class);
        private final WorldService service;

        private Fixture() {
            File container = new File("snapshot-container").getAbsoluteFile();
            when(world.getUID()).thenReturn(new UUID(1, 2));
            when(world.getWorldFolder()).thenReturn(new File(container, "join_base"));
            service = new WorldService(mock(WorldRepository.class), () -> container, () -> List.of(world), () -> null);
        }

        private void publish(WorldMasterData data) {
            service.replaceDefinitionSnapshot(new WorldService.DefinitionSnapshot(List.of(data), Map.of(data.id(), data)));
        }

        private void publishAndResolve(WorldMasterData data) {
            publish(data);
            service.resolveLoadedWorld(data);
        }
    }
}
