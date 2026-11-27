package io.github.maaasu.astralRecord.feature.account.repository;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgressionPresetHoldingTest {
    @Test
    void readsHoldingsPerCheckpointAndKeepsLegacyCheckpointsEmpty() {
        var preset = read("    hotbar: [{slot: 9, item: 'item:20a00013'}]\n"
            + "    inventory: [{item: 'item:40a00003', amount: 5}, {slot: 3, item: 'item:10a00001', amount: 2}]\n");
        assertSame(preset, ProgressionPreset.findById(List.of(preset), "PROBE"));
        assertEquals(10, preset.defaultLevel());
        var first = preset.atLevel(9);
        assertEquals(List.of(new Holding(9, "item:20a00013", 1)), first.hotbar());
        assertEquals(List.of(new Holding(null, "item:40a00003", 5), new Holding(3, "item:10a00001", 2)), first.inventory());
        assertThrows(UnsupportedOperationException.class, () -> first.inventory().clear());
        assertTrue(preset.atLevel(10).hotbar().isEmpty());
        assertTrue(preset.atLevel(10).inventory().isEmpty());
    }

    @Test
    void rejectsMalformedHoldingsInEitherSection() {
        for (String line : List.of(
            "hotbar: {}", "hotbar: [item:sword]", "hotbar: [{item: 'item:sword'}]",
            "hotbar: [{slot: 1, item: 'item:sword'}]", "hotbar: [{slot: 10, item: 'item:sword'}]",
            "hotbar: [{slot: 2, item: 'item:sword'}, {slot: 2, item: 'item:potion'}]",
            "inventory: [{slot: 1, item: 'item:sword'}, {slot: 1, item: 'item:potion'}]",
            "inventory: [{slot: 0, item: 'item:potion'}]", "inventory: [{slot: '3', item: 'item:potion'}]",
            "inventory: [{item: 'skill:strike'}]", "inventory: [{slot: 2}]",
            "inventory: [{item: 'item:potion', amount: 0}]", "inventory: [{item: 'item:potion', amount: 1.0}]",
            "inventory: [{item: 'item:potion', amount: 2147483648}]", "inventory: [{item: 'item:potion', quality: 1}]"
        )) {
            assertThrows(IllegalArgumentException.class, () -> read("    " + line + "\n"), line);
        }
    }

    private static ProgressionPreset read(String holdings) {
        String raw = """
            schemaVersion: 1
            type: PROGRESSION_PRESET
            id: probe
            name: Probe
            classId: fighter
            buildId: default
            levels:
              - level: 1
                classLevel: 1
                nodes: []
                equipment: [{slot: MAIN_HAND, item: "item:sword"}]
                skills: [{slot: 1, skill: "skill:strike"}]
            """ + holdings + """
              - level: 10
                classLevel: 5
                nodes: []
                equipment: [{slot: MAIN_HAND, item: "item:sword"}]
                skills: [{slot: 1, skill: "skill:strike"}]
            """;
        var entry = new RuntimeFilebaseSnapshot.Entry("90.shared.progression_preset/v1.probe.yml", raw);
        return ProgressionPresetRepository.load(new RuntimeFilebaseSnapshot(List.of(entry))).getFirst();
    }
}
