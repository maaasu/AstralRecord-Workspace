package io.github.maaasu.astralRecord.feature.skilltree.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkillTreePluginConfigTest {
    @TempDir
    Path tempDirectory;

    /**
     * loadFileは共有cacheでなく呼出時点のdisk上config.ymlを毎回読む。
     */
    @Test
    void loadFileReadsTheCurrentDiskSnapshot() throws IOException {
        Path configFile = tempDirectory.resolve("config.yml");
        Files.writeString(configFile, """
                skilltree:
                  worldName: custom/world
                  structureId: first
                  center:
                    x: 10
                    y: 20
                    z: 30
                """, StandardCharsets.UTF_8);

        SkillTreePluginConfig first = SkillTreePluginConfig.loadFile(configFile.toFile());
        Files.writeString(configFile, """
                skilltree:
                  worldName: custom/world
                  structureId: second
                  center:
                    x: -10
                    y: 64
                    z: 500
                  initialPassivePoints: 9
                  initialClassPoints: 2
                """, StandardCharsets.UTF_8);
        SkillTreePluginConfig second = SkillTreePluginConfig.loadFile(configFile.toFile());

        assertEquals("first", first.structureId());
        assertEquals(new SkillTreePluginConfig.Center(10, 20, 30), first.center());
        assertEquals(5, first.initialPassivePoints());
        assertEquals(4, first.initialClassPoints());
        assertEquals("second", second.structureId());
        assertEquals(new SkillTreePluginConfig.Center(-10, 64, 500), second.center());
        assertEquals(9, second.initialPassivePoints());
        assertEquals(2, second.initialClassPoints());
    }

    /** 設定済みの YAML からゼロを読み、各初期値に指定された負数を拒否します。 */
    @Test
    void loadAcceptsZeroAndRejectsNegativeInitialPoints() {
        var config = new YamlConfiguration();
        config.set("skilltree.initialPassivePoints", 0);
        config.set("skilltree.initialClassPoints", 0);
        var loaded = SkillTreePluginConfig.load(config);
        assertEquals(0, loaded.initialPassivePoints());
        assertEquals(0, loaded.initialClassPoints());

        config.set("skilltree.initialPassivePoints", -1);
        assertThrows(IllegalArgumentException.class, () -> SkillTreePluginConfig.load(config));
        config.set("skilltree.initialPassivePoints", 5);
        config.set("skilltree.initialClassPoints", -1);
        assertThrows(IllegalArgumentException.class, () -> SkillTreePluginConfig.load(config));
        config.set("skilltree.initialClassPoints", -2_147_483_649L);
        assertThrows(IllegalArgumentException.class, () -> SkillTreePluginConfig.load(config));
    }

    /**
     * structure IDを小文字英数字始まりかつ小文字英数字/_/-だけに制限する。
     */
    @Test
    void rejectsStructureIdOutsideTheStructureSchemaRule() throws IOException {
        Path configFile = tempDirectory.resolve("config.yml");
        Files.writeString(configFile, """
                skilltree:
                  worldName: custom/world
                  structureId: Starter
                  center: {x: 0, y: 0, z: 0}
                """, StandardCharsets.UTF_8);

        assertThrows(
                IllegalArgumentException.class,
                () -> SkillTreePluginConfig.loadFile(configFile.toFile())
        );
    }
}
