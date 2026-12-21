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

class StellaSeedPortalEntityTest {
    private static final long MARKER = 0x415354535350544CL;
    private static final long UPDATE_MARKER = 0x415354535350554CL;

    @Test
    void decodesYawAndScaleWithoutChangingEntityIdBits() {
        assertEquals(new StellaSeedPortalEntity.Frame(0, 1.0f),
            StellaSeedPortalEntity.decode(new UUID(MARKER, 0x0000_0000_1234_5678L), 0x1234_5678));
        assertEquals(new StellaSeedPortalEntity.Frame(3599, 0.25f),
            StellaSeedPortalEntity.decode(new UUID(MARKER, 0x000e_0f19_fedc_ba98L), 0xfedc_ba98));
    }

    @Test
    void decodesScaleUpdateMarker() {
        assertEquals(new StellaSeedPortalEntity.ScaleUpdate(0x1234_5678, 0.5f),
            StellaSeedPortalEntity.decodeUpdate(new UUID(UPDATE_MARKER, 0x0000_0032_1234_5678L)));
        assertNull(StellaSeedPortalEntity.decodeUpdate(new UUID(UPDATE_MARKER, 0x0000_0000_1234_5678L)));
        assertNull(StellaSeedPortalEntity.decodeUpdate(new UUID(UPDATE_MARKER, 0x0000_00c9_1234_5678L)));
        assertNull(StellaSeedPortalEntity.decodeUpdate(new UUID(UPDATE_MARKER, 0x0001_0032_1234_5678L)));
    }

    @Test
    void checksCompletePortalTextureSequence(@TempDir Path temp) throws Exception {
        assertTrue(packsWithFrames(temp.resolve("complete.zip"), null));
        assertFalse(packsWithFrames(temp.resolve("missing-last.zip"), "portal_31.png"));
    }

    private static boolean packsWithFrames(Path target, String missing) throws Exception {
        try (var out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (String entry : new String[] {
                "animations/stella_seed_portal.animation.json",
                "models/entity/stella_seed_portal.geo.json",
                "render_controllers/stella_seed_portal.render_controllers.json",
                "textures/entity/world/stella_seed_portal.png"
            }) {
                put(out, entry);
            }
            var textures = new com.google.gson.JsonObject();
            for (int frame = 0; frame < 32; frame++) {
                String suffix = (frame < 10 ? "0" : "") + frame;
                String name = "textures/entity/world/stella_seed_portal_animation/portal_" + suffix;
                textures.addProperty("frame_" + suffix, name);
                if (!("portal_" + suffix + ".png").equals(missing)) {
                    put(out, name + ".png");
                }
            }
            out.putNextEntry(new ZipEntry("entity/stella_seed_portal.entity.json"));
            out.write(("{\"minecraft:client_entity\":{\"description\":{\"textures\":" + textures + "}}}")
                .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        try (var zip = new ZipFile(target.toFile())) {
            return DamagePack.hasStellaSeedPortalTextures(zip);
        }
    }

    private static void put(ZipOutputStream out, String name) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(1);
        out.closeEntry();
    }

    @Test
    void rejectsInvalidMarkerEntityIdOrReservedBits() {
        assertNull(StellaSeedPortalEntity.decode(new UUID(0L, 0x1234L), 0x1234));
        assertNull(StellaSeedPortalEntity.decode(new UUID(MARKER, 0x1234L), 0x4321));
        assertNull(StellaSeedPortalEntity.decode(new UUID(MARKER, 0x0000_00c9_0000_1234L), 0x1234));
        assertNull(StellaSeedPortalEntity.decode(new UUID(MARKER, 0x000e_1000_0000_1234L), 0x1234));
        assertNull(StellaSeedPortalEntity.decode(new UUID(MARKER, 0x0100_0000_0000_1234L), 0x1234));
    }
}
