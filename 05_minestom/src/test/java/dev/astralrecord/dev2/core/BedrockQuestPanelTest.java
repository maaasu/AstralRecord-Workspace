package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class BedrockQuestPanelTest {
    @Test public void usesWireParityAndHeartbeatsThenClearsOnlyOnce() {
        var events = new ArrayList<String>();
        var ready = new AtomicBoolean();
        var clock = new AtomicLong(1);
        var rows = new AtomicReference<>("§6調査\n§f◇ 討伐 1/2");
        var panel = new BedrockQuestPanel(player -> ready.get(), player -> rows.get(), (player, wire) -> {
            events.add(decode(wire));
            return true;
        }, clock::get);
        var state = new BedrockQuestPanel.State();
        assertFalse(panel.update(null, state, true));
        assertTrue(events.isEmpty());
        ready.set(true);
        assertTrue(panel.update(null, state, true));
        assertTrue(panel.update(null, state, true));
        assertEquals(List.of(rows.get()), events);
        clock.addAndGet(2_000_000_000);
        assertTrue(panel.update(null, state, true));
        assertEquals(List.of(rows.get(), rows.get()), events);
        assertFalse(panel.update(null, state, false));
        clock.addAndGet(2_000_000_000);
        assertFalse(panel.update(null, state, false));
        panel.clear(null, state);
        assertEquals(List.of(rows.get(), rows.get(), " "), events);
    }

    @Test public void failedSendKeepsFallbackAndForceClearAllowsFreshTransfer() {
        var events = new ArrayList<String>();
        var available = new AtomicBoolean();
        var panel = new BedrockQuestPanel(p -> true, p -> "§6受注", (p, wire) -> {
            if (!available.get()) return false;
            events.add(decode(wire));
            return true;
        }, () -> 1);
        var state = new BedrockQuestPanel.State();
        assertFalse(panel.update(null, state, true));
        assertTrue(events.isEmpty());
        available.set(true);
        assertTrue(panel.update(null, state, true));
        panel.clear(null, state);
        assertTrue(panel.update(null, state, true));
        assertEquals(List.of("§6受注", " ", "§6受注"), events);
    }

    static String decode(byte[] wire) {
        try (var input = new DataInputStream(new ByteArrayInputStream(wire))) {
            assertEquals("bedrock_quest_hud_v2", input.readUTF());
            String value = input.readUTF();
            assertEquals(-1, input.read());
            return value;
        } catch (IOException e) { throw new AssertionError(e); }
    }
}
