package io.github.maaasu.astralrecordgeyser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StellaMapTableEntityTest {
    private static final long TABLE = 0x415354535354424CL;

    @Test
    void requiresBothVersionAndModels(@TempDir Path temp) throws IOException {
        assertEquals(1, version(temp.resolve("legacy.zip"), '1', true));
        assertEquals(2, version(temp.resolve("v2.zip"), '2', true));
        assertEquals(3, version(temp.resolve("v3.zip"), '3', true));
        assertEquals(0, version(temp.resolve("unsupported.zip"), '4', true));
        assertEquals(0, version(temp.resolve("incomplete.zip"), '3', false));
    }

    private static int version(Path path, char version, boolean geometry) throws IOException {
        try (var out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (String file : new String[] {
                "stella-map-table-version.txt", "entity/stella_map_table.entity.json",
                "animations/stella_map_table.animation.json", "models/entity/stella_map_table.geo.json",
                "render_controllers/stella_map_table.render_controllers.json", "textures/entity/world/stella_map_table.png"
            }) {
                if (!geometry && file.endsWith(".geo.json")) continue;
                out.putNextEntry(new ZipEntry(file));
                out.write(version);
                out.closeEntry();
            }
        }
        try (var zip = new ZipFile(path.toFile())) {
            return DamagePack.readStellaMapTableVersion(zip);
        }
    }

    @Test
    void decodesLegacyAndV3Markers() {
        // 旧 v1/v2 互換
        var legacy = StellaMapTableEntity.decode(new UUID(TABLE, 0x80345678L), 0x80345678);
        assertEquals(0, legacy.kind());
        assertFalse(legacy.v3());
        assertEquals(1, legacy.requiredPackVersion());

        for (int r = 1; r <= 4; r++) {
            UUID marker = new UUID(TABLE, ((long) (r - 1) << 44) | 0x0d08_00000001L);
            var f = StellaMapTableEntity.decode(marker, 1);
            assertEquals(8, f.kind());
            assertEquals(r, f.radius());
            assertEquals(r > 1 ? 2 : 1, f.requiredPackVersion());
        }

        // v3: kind=25 (cluster), cleared=1, secondary=1, variant=2, scaleQ=300, yawQ=128
        long lsb = 42L | (25L << 32) | (1L << 40) | (1L << 41) | (2L << 42) | (300L << 44) | (128L << 54) | (1L << 63);
        var v3 = StellaMapTableEntity.decode(new UUID(TABLE, lsb), 42);
        assertTrue(v3.v3());
        assertEquals(25, v3.kind());
        assertEquals(1, v3.cleared());
        assertEquals(1, v3.compact());
        assertEquals(2, v3.variant());
        assertEquals(300, v3.scale());
        assertEquals(128, v3.yaw());
        assertEquals(3, v3.requiredPackVersion());

        // v3 操作ボタン (kind=33 ctrl_home)
        long ctrlLsb = 7L | (33L << 32) | (256L << 44) | (1L << 63);
        var ctrl = StellaMapTableEntity.decode(new UUID(TABLE, ctrlLsb), 7);
        assertTrue(ctrl.v3());
        assertEquals(33, ctrl.kind());
        assertEquals(256, ctrl.scale());

        // 不正値拒否
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 7L | (34L << 32) | (256L << 44) | (1L << 63)), 7));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 7L | (1L << 32) | (0L << 44) | (1L << 63)), 7));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 0x000a_00000001L), 1));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 2), 1));
        assertNull(StellaMapTableEntity.decode(new UUID(0x415354535350544CL, 1), 1));
    }
}
