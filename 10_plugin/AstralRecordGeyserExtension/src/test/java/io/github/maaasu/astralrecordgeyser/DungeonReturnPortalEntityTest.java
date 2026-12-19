package io.github.maaasu.astralrecordgeyser;

import java.nio.charset.StandardCharsets;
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

class DungeonReturnPortalEntityTest {
    private static final long MARKER = 0x415354445250544CL;

    @Test
    void decodesYawWithoutChangingEntityIdBits() {
        assertEquals(new DungeonReturnPortalEntity.Frame(0),
            DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x0000_0000_1234_5678L), 0x1234_5678));
        assertEquals(new DungeonReturnPortalEntity.Frame(3599),
            DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x000e_0f00_fedc_ba98L), 0xfedc_ba98));
    }

    @Test
    void checksCompletePortalTextureSequence(@TempDir Path temp) throws Exception {
        assertTrue(packsWithFrames(temp.resolve("complete.zip"), null));
        assertFalse(packsWithFrames(temp.resolve("missing-last.zip"), "portal_31.png"));
    }

    private static boolean packsWithFrames(Path target, String missing) throws Exception {
        try (var out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (String entry : new String[] {
                "animations/dungeon_return_portal.animation.json",
                "models/entity/dungeon_return_portal.geo.json",
                "render_controllers/dungeon_return_portal.render_controllers.json",
                "textures/entity/world/dungeon_return_portal.png"
            }) {
                put(out, entry);
            }
            var textures = new com.google.gson.JsonObject();
            for (int frame = 0; frame < 32; frame++) {
                String suffix = (frame < 10 ? "0" : "") + frame;
                String name = "textures/entity/world/dungeon_return_portal_animation/portal_" + suffix;
                textures.addProperty("frame_" + suffix, name);
                if (!("portal_" + suffix + ".png").equals(missing)) {
                    put(out, name + ".png");
                }
            }
            out.putNextEntry(new ZipEntry("entity/dungeon_return_portal.entity.json"));
            out.write(("{\"minecraft:client_entity\":{\"description\":{\"textures\":" + textures + "}}}")
                .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        try (var zip = new ZipFile(target.toFile())) {
            return DamagePack.hasDungeonReturnPortalTextures(zip);
        }
    }

    private static void put(ZipOutputStream out, String name) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(1);
        out.closeEntry();
    }

    @Test
    void rejectsInvalidMarkerEntityIdOrReservedBits() {
        assertNull(DungeonReturnPortalEntity.decode(new UUID(0L, 0x1234L), 0x1234));
        assertNull(DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x1234L), 0x4321));
        assertNull(DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x0000_0001_0000_1234L), 0x1234));
        assertNull(DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x000e_1000_0000_1234L), 0x1234));
        assertNull(DungeonReturnPortalEntity.decode(new UUID(MARKER, 0x0100_0000_0000_1234L), 0x1234));
    }
}
