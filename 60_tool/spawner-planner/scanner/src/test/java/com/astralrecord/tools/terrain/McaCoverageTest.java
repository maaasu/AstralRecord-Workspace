package com.astralrecord.tools.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.astralrecord.tools.terrain.RegionTerrainScannerPlugin.McaCoverage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class McaCoverageTest {
    @TempDir
    Path regions;

    @Test
    void emptyRegionDoesNotExpandBoundsOfAllocatedChunks() throws IOException {
        writeRegionWithAllocatedChunk("r.-1.0.mca", 31);
        writeRegionWithAllocatedChunk("r.0.0.mca", 2);
        Files.createFile(regions.resolve("r.50.40.mca"));

        McaCoverage coverage = McaCoverage.read(regions);

        assertEquals(-1, coverage.minChunkX());
        assertEquals(0, coverage.minChunkZ());
        assertEquals(4, coverage.widthChunks());
        assertEquals(1, coverage.heightChunks());
        assertEquals(BitSet.valueOf(new long[] {0b1001}), coverage.allocated());
    }

    @Test
    void nonemptyTruncatedHeaderNamesTheFileAndByteCount() throws IOException {
        writeRegionWithAllocatedChunk("r.0.0.mca", 0);
        Path truncated = Files.write(regions.resolve("r.1.0.mca"), new byte[] {1});

        IOException error = assertThrows(IOException.class, () -> McaCoverage.read(regions));

        assertTrue(error.getMessage().contains("1/4096 bytes"));
        assertTrue(error.getMessage().contains(truncated.toString()));
    }

    @Test
    void emptyRegionAloneDoesNotProduceCoverage() throws IOException {
        Files.createFile(regions.resolve("r.0.0.mca"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> McaCoverage.read(regions));

        assertTrue(error.getMessage().contains("No allocated MCA chunks"));
    }

    private void writeRegionWithAllocatedChunk(String name, int index) throws IOException {
        ByteBuffer region = ByteBuffer.allocate(3 * 4096);
        region.putInt(index * Integer.BYTES, (2 << 8) | 1);
        Files.write(regions.resolve(name), region.array());
    }
}
