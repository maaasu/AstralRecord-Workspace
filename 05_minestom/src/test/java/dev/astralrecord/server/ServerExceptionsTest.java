package dev.astralrecord.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ServerExceptionsTest {
    private static final List<String> MANAGED_PROPERTIES = List.of(
            ServerExceptions.SUPPRESS_IO_ERRORS_PROPERTY,
            ServerExceptions.KEEP_ALIVE_KICK_PROPERTY,
            ServerExceptions.DISPATCHER_THREADS_PROPERTY,
            ServerExceptions.CHUNK_VIEW_DISTANCE_PROPERTY,
            ServerExceptions.ENTITY_VIEW_DISTANCE_PROPERTY,
            ServerExceptions.MAX_CHUNKS_PER_TICK_PROPERTY);

    @Test
    void configureSystemPropertiesSetsMaxChunksPerTickDefault() {
        Map<String, String> previous = snapshotProperties();
        try {
            for (String key : MANAGED_PROPERTIES) {
                System.clearProperty(key);
            }
            ServerExceptions.configureSystemProperties();
            assertEquals(
                    ServerExceptions.DEFAULT_MAX_CHUNKS_PER_TICK,
                    System.getProperty(ServerExceptions.MAX_CHUNKS_PER_TICK_PROPERTY));
            assertEquals(12.0f, Float.parseFloat(System.getProperty(ServerExceptions.MAX_CHUNKS_PER_TICK_PROPERTY)));
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void configureSystemPropertiesPreservesExplicitMaxChunksPerTickOverride() {
        Map<String, String> previous = snapshotProperties();
        try {
            System.setProperty(ServerExceptions.MAX_CHUNKS_PER_TICK_PROPERTY, "24.0");
            ServerExceptions.configureSystemProperties();
            assertEquals("24.0", System.getProperty(ServerExceptions.MAX_CHUNKS_PER_TICK_PROPERTY));
        } finally {
            restoreProperties(previous);
        }
    }

    private static Map<String, String> snapshotProperties() {
        Map<String, String> snapshot = new LinkedHashMap<>();
        for (String key : MANAGED_PROPERTIES) {
            snapshot.put(key, System.getProperty(key));
        }
        return snapshot;
    }

    private static void restoreProperties(Map<String, String> snapshot) {
        for (var entry : snapshot.entrySet()) {
            if (entry.getValue() == null) {
                System.clearProperty(entry.getKey());
            } else {
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }
    }
}
