package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.io.*;
import java.util.*;
import org.junit.Test;

public final class PlayerControlsTest {
    @Test public void lostReplyReusesOperationBeforeNewSelection() throws Exception {
        var initial = new PlayerControls.Values(0, 20, 10);
        var second = new PlayerControls.Values(2, 380, 10);
        var last = new PlayerControls.Values(5, 370, 15);
        var state = new PlayerControls(UUID.randomUUID(), 3, initial);
        List<UUID> ids = new ArrayList<>();
        List<Integer> versions = new ArrayList<>();
        List<PlayerControls.Values> values = new ArrayList<>();
        PlayerControls.Writer writer = (id, version, v) -> {
            ids.add(id); versions.add(version); values.add(v);
            if (ids.size() == 1) throw new IOException("応答不明");
            return version + 1;
        };
        state.flush(initial, writer);
        assertTrue(ids.isEmpty());
        assertThrows(IOException.class, () -> state.flush(second, writer));
        state.flush(last, writer);
        state.flush(last, writer);
        assertEquals(List.of(3, 3, 4), versions);
        assertEquals(List.of(second, second, last), values);
        assertEquals(ids.get(0), ids.get(1));
        assertNotEquals(ids.get(1), ids.get(2));
        assertEquals(20f, second.yaw(), 0);
    }

    @Test public void lobbyUsesExistingProxyMessageFormat() throws Exception {
        try (var stream = new DataInputStream(new ByteArrayInputStream(LobbyTransfers.lobbyPayload()))) {
            assertEquals("connect", stream.readUTF());
            assertEquals("Lobby", stream.readUTF());
            assertEquals(0, stream.available());
        }
    }
}
