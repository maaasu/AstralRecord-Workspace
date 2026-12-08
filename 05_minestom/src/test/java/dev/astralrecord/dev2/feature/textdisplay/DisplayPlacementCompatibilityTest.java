package dev.astralrecord.dev2.feature.textdisplay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DisplayPlacementCompatibilityTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void diagnosesAbsentAndUnresolvedPlacementsWithoutOverwritingIntentionalEmptyFile() throws Exception {
        Path root = directory.getRoot().toPath();
        Path previous = Files.createDirectories(root.resolve("legacy"));
        Path primary = root.resolve("data/text_displays.yml");
        try (var displays = new DisplayPlacements(world -> null,
                new DisplayDataFile(root, previous, "text_displays.yml"), false,
                value -> true, DisplayPlacements::displayText)) {
            assertEquals(0, displays.reload());
            assertEquals(DisplayDataFile.Origin.MISSING, displays.diagnostics().origin());
            assertFalse(Files.exists(primary));

            Path old = previous.resolve("text_displays.yml");
            Files.writeString(old, """
                    textDisplays:
                    - id: sign
                      text: アルネリア
                      world: arneria_island
                      x: 1
                      y: 64
                      z: 1
                    """);
            assertEquals(1, displays.reload());
            assertEquals(DisplayDataFile.Origin.PAPER_IMPORT, displays.diagnostics().origin());
            assertEquals(java.util.Map.of("arneria_island", 1), displays.diagnostics().unresolvedWorlds());

            Files.writeString(primary, "textDisplays: []");
            assertEquals(0, displays.reload());
            assertEquals(DisplayDataFile.Origin.DEV2, displays.diagnostics().origin());
            assertTrue(displays.diagnostics().unresolvedWorlds().isEmpty());
            assertTrue(Files.readString(old).contains("arneria_island"));
        }
    }

    @Test
    public void importsLegacyYamlAndKeepsPreviousPlacementOnInvalidReload() throws Exception {
        Path root = directory.getRoot().toPath();
        Path previous = Files.createDirectories(root.resolve("plugins/AstralRecord"));
        Path source = previous.resolve("text_displays.yml");
        String yaml = """
                textDisplays:
                - id: welcome
                  text: |-
                    &6おかえり
                    2行目
                  world: plugins/AstralRecord/worlds/base/starlit_nox
                  x: -2.5
                  y: 66.0
                  z: 4.5
                  yaw: 53.0
                  pitch: -10.0
                """;
        Files.writeString(source, yaml);

        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        try (var displays = new DisplayPlacements(world -> instance,
                new DisplayDataFile(root, previous, "text_displays.yml"),
                false, value -> !value.isBlank(), DisplayPlacements::displayText)) {
            assertEquals(1, displays.reload());
            assertEquals(yaml, Files.readString(root.resolve("data/text_displays.yml")));
            assertTrue(instance.getEntities().isEmpty());
            var position = new Pos(-2.5, 66.0, 4.5, 53f, -10f);
            var chunk = instance.loadChunk(position).join();
            displays.chunkLoaded(chunk);
            Entity original = instance.getEntities().iterator().next();
            assertEquals(position, original.getPosition());
            assertFalse("常設の案内は Java の壁越しフラグを使わない",
                    ((TextDisplayMeta) original.getEntityMeta()).isSeeThrough());
            assertEquals("おかえり\n2行目", PlainTextComponentSerializer.plainText().serialize(
                    ((TextDisplayMeta) original.getEntityMeta()).getText()));
            assertEquals(1, displays.reload());
            assertEquals(original, instance.getEntities().iterator().next());

            Path data = root.resolve("data/text_displays.yml");
            Files.writeString(data, "textDisplays: invalid");
            assertThrows(IOException.class, displays::reload);
            assertEquals(original, instance.getEntities().iterator().next());
            assertEquals(1, displays.list().size());

            instance.unloadChunk(chunk);
            displays.chunkUnloaded(chunk);
            assertTrue(instance.getEntities().isEmpty());
            var reloaded = instance.loadChunk(position).join();
            displays.chunkLoaded(reloaded);
            assertEquals(1, instance.getEntities().size());

            assertTrue(displays.remove("welcome"));
            assertTrue(instance.getEntities().isEmpty());
            assertEquals(0, displays.reload());
            assertEquals(yaml, Files.readString(source));
        } finally {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    @Test
    public void readableLegacyPlacementsRemainVisibleWhenLocalImportCopyCannotBeSaved() throws Exception {
        Path root = directory.getRoot().toPath();
        org.junit.Assume.assumeTrue(Files.getFileStore(root).supportsFileAttributeView("posix"));
        Path previous = Files.createDirectories(root.resolve("legacy"));
        Path source = previous.resolve("text_displays.yml");
        String yaml = """
                textDisplays:
                - id: arneria-sign
                  text: アルネリア
                  world: arneria_island
                  x: 1
                  y: 64
                  z: 1
                """;
        Files.writeString(source, yaml);
        Path data = Files.createDirectory(root.resolve("data"));
        Path target = data.resolve(source.getFileName());
        var writable = Files.getPosixFilePermissions(data);
        var log = java.util.logging.Logger.getLogger(DisplayDataFile.class.getName());
        var warnings = new java.util.ArrayList<java.util.logging.LogRecord>();
        var handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) { warnings.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        log.addHandler(handler);
        try (var displays = new DisplayPlacements(world -> instance,
                new DisplayDataFile(root, previous, "text_displays.yml"), false,
                value -> !value.isBlank(), DisplayPlacements::displayText)) {
            Files.setPosixFilePermissions(data, java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"));
            org.junit.Assume.assumeFalse(Files.isWritable(data));
            var chunk = instance.loadChunk(new Pos(1, 64, 1)).join();
            assertEquals(1, displays.reload());
            displays.chunkLoaded(chunk);
            assertEquals(1, instance.getEntities().size());
            assertEquals(DisplayDataFile.Origin.PAPER_IMPORT, displays.diagnostics().origin());
            assertTrue(warnings.stream().anyMatch(w -> w.getLevel() == java.util.logging.Level.WARNING
                    && w.getMessage().contains("保存できません") && w.getThrown() instanceof IOException));
            assertFalse(Files.exists(target));
            // 帰還地点のように保存が必要な読込は、従来どおり失敗を呼出側へ返す。
            var strict = new DisplayDataFile(root, previous, "text_displays.yml");
            assertThrows(IOException.class, () -> strict.read(rows -> rows));
            assertThrows(IOException.class, () -> displays.remove("arneria-sign"));
            assertEquals(1, instance.getEntities().size());
            assertEquals(yaml, Files.readString(source));

            Files.setPosixFilePermissions(data, writable);
            assertEquals(1, displays.reload());
            assertEquals(yaml, Files.readString(target));
        } finally {
            log.removeHandler(handler);
            Files.setPosixFilePermissions(data, writable);
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    @Test
    public void writeFailureDoesNotPublishPlacementAndInvalidLegacyIsNotCopied() throws Exception {
        Path root = directory.getRoot().toPath();
        Path previous = Files.createDirectories(root.resolve("legacy"));
        Path target = root.resolve("data/text_displays.yml");
        Files.writeString(previous.resolve("text_displays.yml"), "textDisplays: invalid");
        try (var displays = new DisplayPlacements(world -> null,
                new DisplayDataFile(root, previous, "text_displays.yml"),
                false, value -> !value.isBlank(), DisplayPlacements::displayText)) {
            assertThrows(IOException.class, displays::reload);
            assertFalse(Files.exists(target));
            Files.writeString(previous.resolve("text_displays.yml"), "textDisplays: []");
            assertEquals(0, displays.reload());
            Files.delete(target);
            Files.createDirectory(target);
            Files.writeString(target.resolve("existing"), "retained");
            assertThrows(IOException.class, () -> displays.place(null, "textdisplay",
                    new DisplayLocation("starlit_nox", new Pos(1.0, 70.0, 2.0)), "看板"));
            assertTrue(displays.list().isEmpty());
            assertEquals("retained", Files.readString(target.resolve("existing")));
        }
    }
}
