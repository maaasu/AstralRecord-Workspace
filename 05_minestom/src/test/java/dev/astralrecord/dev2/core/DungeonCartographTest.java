package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.UUID;

public class DungeonCartographTest {
    @Test
    public void registrationUsesIndividualGearPlayerAccountAndRun() throws Exception {
        UUID run = UUID.randomUUID(),
                player = UUID.randomUUID(),
                account = UUID.randomUUID(),
                equipment = UUID.randomUUID();
        var known = new HashSet<DungeonCartograph.Binding>();
        assertTrue(known.add(new DungeonCartograph.Binding(run, player, account, equipment)));
        assertFalse(known.add(new DungeonCartograph.Binding(run, player, account, equipment)));
        assertTrue(
                known.add(
                        new DungeonCartograph.Binding(
                                UUID.randomUUID(), player, account, equipment)));
        assertTrue(
                known.add(new DungeonCartograph.Binding(run, player, account, UUID.randomUUID())));
        assertTrue(
                known.add(
                        new DungeonCartograph.Binding(run, player, UUID.randomUUID(), equipment)));
        assertEquals(225, DungeonCartograph.remainingAfterRegistration(300));
        assertEquals(0, DungeonCartograph.remainingAfterRegistration(75));
        assertThrows(IOException.class, () -> DungeonCartograph.remainingAfterRegistration(74));
        assertTrue(
                DungeonCartograph.isCartograph(
                        JsonParser.parseString(
                                        "{\"equipment\":{\"slot\":\"TOOL\",\"tag\":\"CARTOGRAPH\"}}")
                                .getAsJsonObject()));
        assertFalse(
                DungeonCartograph.isCartograph(
                        JsonParser.parseString(
                                        "{\"equipment\":{\"slot\":\"WEAPON\",\"tag\":\"CARTOGRAPH\"}}")
                                .getAsJsonObject()));
    }
}
