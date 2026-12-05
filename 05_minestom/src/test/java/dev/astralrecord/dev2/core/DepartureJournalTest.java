package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DepartureJournalTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void preservesTheUnacknowledgedControlsAndTheFinalSelectionAcrossRestart() throws Exception {
        UUID user = UUID.randomUUID(), account = UUID.randomUUID(), recordId = UUID.randomUUID();
        var initial = new PlayerControls.Values(0, 20, 10);
        var accepted = new PlayerControls.Values(2, 380, 15);
        var latest = new PlayerControls.Values(5, -45, 10);
        var character = new CharacterState(user, account, "fixture", 0, 0, 1, 0, "test", "fixture", 1, 0,
                3, initial.slot(), initial.yaw(), initial.pitch(), false, Map.of(), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(30d, Map.of()));
        var controls = new PlayerControls(character);
        var operations = new ArrayList<UUID>();
        assertThrows(IOException.class, () -> controls.flush(accepted, (id, version, values) -> {
            operations.add(id);
            throw new IOException("確定後の応答喪失を模擬");
        }));

        var root = temporary.getRoot().toPath();
        var journal = new DepartureJournal(root);
        long createdAt = System.currentTimeMillis();
        journal.write(new DepartureJournal.Entry(user, recordId, createdAt, DepartureJournal.Character.from(character),
                null, null, null, null,
                controls.departure(latest)));
        var recovered = new ArrayList<DepartureJournal.Entry>();
        new DepartureJournal(root).restore(recovered::add);
        assertEquals(1, recovered.size());
        var state = recovered.getFirst().controls();
        assertEquals(operations.getFirst(), state.operation());
        assertEquals(3, state.version());
        assertEquals(accepted, state.values());
        assertEquals(latest, state.latest());

        var restarted = PlayerControls.restoreDeparture(account, state);
        var versions = new ArrayList<Integer>();
        var selections = new ArrayList<PlayerControls.Values>();
        restarted.flush(state.latest(), (id, version, values) -> {
            operations.add(id);
            versions.add(version);
            selections.add(values);
            return version + 1;
        });
        assertEquals(List.of(3, 4), versions);
        assertEquals(List.of(accepted, latest), selections);
        assertEquals(operations.getFirst(), operations.get(1));
        assertNotEquals(operations.get(1), operations.getLast());
        assertNull(restarted.departure(latest));
    }
}
