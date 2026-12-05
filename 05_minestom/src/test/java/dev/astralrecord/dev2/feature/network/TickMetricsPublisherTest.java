package dev.astralrecord.dev2.feature.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import org.junit.Test;

public final class TickMetricsPublisherTest {
    @Test
    public void averagesValidTicksOnlyAndResetsAfterEachInterval() {
        var publisher = new TickMetricsPublisher();
        publisher.recordTick(Double.NaN);
        publisher.recordTick(Double.POSITIVE_INFINITY);
        publisher.recordTick(-1.0);
        assertTrue(Double.isNaN(publisher.takeAverage()));
        assertTrue(Double.isNaN(publisher.latestMspt()));

        publisher.recordTick(0.0);
        publisher.recordTick(4.0);
        publisher.recordTick(8.0);
        publisher.recordTick(-1.0);
        assertEquals(4.0, publisher.takeAverage(), 0.0);
        assertTrue(Double.isNaN(publisher.takeAverage()));
        assertEquals(4.0, publisher.latestMspt(), 0.0);

        publisher.recordTick(12.5);
        assertEquals(4.0, publisher.latestMspt(), 0.0);
        assertEquals(12.5, publisher.takeAverage(), 0.0);
        assertEquals(12.5, publisher.latestMspt(), 0.0);
    }

    @Test
    public void encodesServerMetricsInTheExistingVelocityFormat() throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(TickMetricsPublisher.encode(12.34)))) {
            assertEquals("server_metrics", input.readUTF());
            assertEquals(12.34, input.readDouble(), 0.0);
            assertEquals(-1, input.read());
        }
    }
}
