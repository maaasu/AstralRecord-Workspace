package io.github.maaasu.astralarchitect.worldedit;

import org.junit.jupiter.api.Test;
import org.patchbukkit.bootstrap.HeadlessPaperServer;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchematicServiceTest {

    @Test
    void selectsNativeAccessOnlyForAnActivePatchBukkitServer() {
        assertFalse(SchematicService.isPatchBukkitBooted(ClassLoader.getPlatformClassLoader()));
        ClassLoader server = SchematicServiceTest.class.getClassLoader();
        assertFalse(SchematicService.isPatchBukkitBooted(server));
        HeadlessPaperServer.booted = true;
        try {
            assertTrue(SchematicService.isPatchBukkitBooted(server));
        } finally {
            HeadlessPaperServer.booted = false;
        }
    }

    @Test
    void acceptsCompleteVarIntBlockData() {
        byte[] data = new byte[]{0, 1, (byte) 0xAC, 0x02};

        assertDoesNotThrow(() -> SchematicService.validateBlockData(
                Path.of("candidate.schem"),
                data,
                3L,
                Set.of(0, 1, 300)));
    }

    @Test
    void rejectsMissingPaletteReference() {
        byte[] data = new byte[]{0, 2};

        assertThrows(CandidateValidationException.class, () -> SchematicService.validateBlockData(
                Path.of("candidate.schem"),
                data,
                2L,
                Set.of(0, 1)));
    }

    @Test
    void rejectsIncompleteOrWrongLengthBlockData() {
        assertThrows(CandidateValidationException.class, () -> SchematicService.validateBlockData(
                Path.of("candidate.schem"),
                new byte[]{(byte) 0x80},
                1L,
                Set.of(0)));
        assertThrows(CandidateValidationException.class, () -> SchematicService.validateBlockData(
                Path.of("candidate.schem"),
                new byte[]{0},
                2L,
                Set.of(0)));
    }
}
