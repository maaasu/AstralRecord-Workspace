package io.github.maaasu.astralRecord.feature.account.repository;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgressionPresetGuideTest {
    @Test
    void readsCompletedGuidesPerCheckpointAndKeepsLegacyCheckpointsEmpty() {
        var preset = read("[beginner_onboarding, beginner_grassboar_hunt]");
        var ids = preset.atLevel(9).completedGuideIds();
        assertEquals(List.of("beginner_onboarding", "beginner_grassboar_hunt"), ids);
        assertThrows(UnsupportedOperationException.class, ids::clear);
        assertTrue(preset.atLevel(10).completedGuideIds().isEmpty());
        assertTrue(read("[]").atLevel(1).completedGuideIds().isEmpty());
    }

    @Test
    void rejectsNonListOrInvalidGuideIds() {
        for (String value : List.of("{}", "[3]", "['']", "[guide:beginner_onboarding]",
            "[Beginner]", "[beginner_onboarding, beginner_onboarding]")) {
            assertThrows(IllegalArgumentException.class, () -> read(value), value);
        }
    }

    private static ProgressionPreset read(String guideIds) {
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
                completedGuideIds: %s
              - level: 10
                classLevel: 5
                nodes: []
                equipment: [{slot: MAIN_HAND, item: "item:sword"}]
                skills: [{slot: 1, skill: "skill:strike"}]
            """.formatted(guideIds);
        var entry = new RuntimeFilebaseSnapshot.Entry("90.shared.progression_preset/v1.probe.yml", raw);
        return ProgressionPresetRepository.load(new RuntimeFilebaseSnapshot(List.of(entry))).getFirst();
    }
}
