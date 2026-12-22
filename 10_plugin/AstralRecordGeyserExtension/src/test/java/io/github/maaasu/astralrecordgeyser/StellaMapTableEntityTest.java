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
        assertTrue(available(temp.resolve("complete.zip"), '1', true));
        assertFalse(available(temp.resolve("unsupported.zip"), '2', true));
        assertFalse(available(temp.resolve("incomplete.zip"), '1', false));
    }

    private static boolean available(Path path, char version, boolean geometry) throws IOException {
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
            return DamagePack.hasStellaMapTable(zip);
        }
    }

    @Test
    void decodesTableSitesAndDiagonalRoutes() {
        assertEquals(new StellaMapTableEntity.Frame(0, 0, 0, 0),
            StellaMapTableEntity.decode(new UUID(TABLE, 0x80345678L), 0x80345678));
        assertEquals(new StellaMapTableEntity.Frame(7, 1, 1, 0),
            StellaMapTableEntity.decode(new UUID(TABLE, 0x0307_80345678L), 0x80345678));
        assertEquals(new StellaMapTableEntity.Frame(9, 0, 1, 3),
            StellaMapTableEntity.decode(new UUID(TABLE, 0x0e09_80345678L), 0x80345678));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 0x1000_00000001L), 1));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 0x000a_00000001L), 1));
        assertNull(StellaMapTableEntity.decode(new UUID(TABLE, 2), 1));
        assertNull(StellaMapTableEntity.decode(new UUID(0x415354535350544CL, 1), 1));
    }
}
