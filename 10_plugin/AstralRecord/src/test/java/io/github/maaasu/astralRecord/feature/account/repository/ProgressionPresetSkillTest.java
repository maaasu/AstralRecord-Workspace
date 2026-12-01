package io.github.maaasu.astralRecord.feature.account.repository;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Checkpoint;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Sigil;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgressionPresetSkillTest {
    @Test
    void readsLearnedSkillsSeparatelyFromActiveAndPassiveSlots() {
        Checkpoint checkpoint = read("""
            learnedSkills: [{skill: "skill:basic"}, {skill: "skill:strike", skillLevel: 3, sigils: [{slot: 1, item: "item:stone"}]}, {skill: "skill:ward"}]
            skills: [{slot: 3, skill: "skill:strike"}]
            passives: [{slot: 2, skill: "skill:ward"}]
            """);
        assertEquals(3, checkpoint.learnedSkills().size());
        assertEquals("skill:basic", checkpoint.learnedSkills().getFirst().skill());
        assertNull(checkpoint.learnedSkills().getFirst().configuration());
        var configuration = checkpoint.learnedSkills().get(1).configuration();
        assertEquals(3, configuration.level());
        assertEquals(List.of(new Sigil(1, "item:stone")), configuration.sigils());
        assertEquals(3, checkpoint.skills().getFirst().slot());
        assertEquals(2, checkpoint.passives().getFirst().slot());
        assertNull(checkpoint.skills().getFirst().configuration());
    }

    @Test
    void allowsLearningWithoutBindingAndPreservesLegacySettings() {
        Checkpoint unbound = read("""
            learnedSkills: [{skill: "skill:strike"}]
            skills: []
            """);
        assertEquals(1, unbound.learnedSkills().size());
        assertTrue(unbound.skills().isEmpty());
        Checkpoint legacy = read("""
            skills: [{slot: 1, skill: "skill:strike", skillLevel: 1}]
            """);
        assertNull(legacy.learnedSkills());
        assertEquals(1, legacy.skills().getFirst().configuration().level());
        assertTrue(read("learnedSkills: []\nskills: []").learnedSkills().isEmpty());
    }

    @Test
    void rejectsDuplicateLearnedSkillsAndConflictingExplicitSlotSettings() {
        assertThrows(IllegalArgumentException.class, () -> read("""
            learnedSkills: [{skill: "skill:strike"}, {skill: "skill:strike"}]
            skills: []
            """));
        assertThrows(IllegalArgumentException.class, () -> read("""
            learnedSkills: []
            skills: []
            passives: [{slot: 1, skill: "skill:ward"}]
            """));
        assertThrows(IllegalArgumentException.class, () -> read("""
            learnedSkills: [{skill: "skill:strike"}]
            skills: [{slot: 1, skill: "skill:strike", skillLevel: 1}]
            """));
    }

    private static Checkpoint read(String skills) {
        String yaml = """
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
            """ + skills.indent(4);
        var entry = new RuntimeFilebaseSnapshot.Entry("90.shared.progression_preset/v1.probe.yml", yaml);
        return ProgressionPresetRepository.load(new RuntimeFilebaseSnapshot(List.of(entry))).getFirst().atLevel(1);
    }
}
