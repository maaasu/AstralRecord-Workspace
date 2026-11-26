package io.github.maaasu.astralRecord.feature.skill.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCaster;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.registry.SkillRegistry;
import io.github.maaasu.astralRecord.feature.skill.repository.SkillRepository;
import io.github.maaasu.astralRecord.feature.status.model.StatusRequirement;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SkillStatusRequirementsTest {
    @Test
    void skillRepositoryRejectsInvalidLists() {
        for (String requiredStatuses : List.of(
            "[{\"status\":\"ATTACK\",\"value\":8}]",
            "[{\"status\":\"STRENGTH\",\"value\":0}]",
            "[{\"status\":\"STRENGTH\",\"value\":-1}]",
            "[{\"status\":\"STRENGTH\",\"value\":8},{\"status\":\"STRENGTH\",\"value\":9}]"
        )) {
            JsonObject definition = JsonParser.parseString("""
                {"id":"strike","implementationId":"strike","name":"一撃","requiredStatuses":%s}
                """.formatted(requiredStatuses)).getAsJsonObject();
            var error = assertThrows(InvocationTargetException.class, () -> parse(definition));
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
        }
    }

    @Test
    void passiveRejectsNonEmptyRequirementsFromApi() {
        var error = assertThrows(InvocationTargetException.class, () -> parseResponse("""
            {"id":"guard","implementationId":"guard","name":"防御","passive":{"bindRequired":false},
             "requiredStatuses":[{"status":"STRENGTH","value":8}]}
            """));
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
    }

    @Test
    void passiveAcceptsTheDefaultEmptyArrayInTheTypedResponse() throws Exception {
        var definition = parseResponse("""
            {"id":"guard","implementationId":"guard","name":"防御","passive":{"bindRequired":false},
             "requiredStatuses":[]}
            """);
        assertTrue(definition.getRequiredStatuses().isEmpty());
        assertFalse(definition.getPassiveBindRequired());
    }

    @Test
    void smashUsesBothThresholdsAndAstralEdgeKeepsItsExistingCastGuard() throws Exception {
        SkillDefinition smash = parseResponse("""
            {"id":"adventurer_smash","implementationId":"adventurer_smash","name":"&bスマッシュ",
             "requiredLevel":1,"resourceType":"ENERGY","resourceCost":30,
             "requiredStatuses":[{"status":"STRENGTH","value":8},{"status":"VITALITY","value":7}]}
            """);
        SkillDefinition astralEdge = parseResponse("""
            {"id":"adventurer_astral_edge","implementationId":"adventurer_astral_edge","name":"&bアストラルエッジ",
             "requiredLevel":1,"resourceType":"MANA","resourceCost":8,"requiredStatuses":[]}
            """);
        assertEquals(List.of(new StatusRequirement(StatusType.STRENGTH, 8),
            new StatusRequirement(StatusType.VITALITY, 7)), smash.getRequiredStatuses());

        var service = new SkillService(new SkillRepository(), new SkillRegistry(), null);
        SkillCaster caster = mock(SkillCaster.class);
        when(caster.casterId()).thenReturn(UUID.randomUUID());
        when(caster.level()).thenReturn(1);
        when(caster.currentMana()).thenReturn(100.0D);
        when(caster.currentEnergy()).thenReturn(100.0D);

        setStatuses(caster, 6, 7);
        var strength = service.canCast(caster, smash);
        assertFalse(strength.success());
        assertEquals(PlayerMsgId.P_5892, strength.messageId());
        assertEquals(List.of("スマッシュ", "筋力", "8", "6"), strength.messageArguments());
        assertTrue(service.canCast(caster, astralEdge).success());

        setStatuses(caster, 8, 6);
        var vitality = service.canCast(caster, smash);
        assertEquals(PlayerMsgId.P_5892, vitality.messageId());
        assertEquals(List.of("スマッシュ", "体力", "7", "6"), vitality.messageArguments());

        setStatuses(caster, 8, 7);
        assertTrue(service.canCast(caster, smash).success());
    }

    private static void setStatuses(SkillCaster caster, double strength, double vitality) {
        when(caster.statusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(
            Map.of(StatusType.STRENGTH, strength, StatusType.VITALITY, vitality), 100.0D, 100.0D, 100.0D));
    }

    private static SkillDefinition parseResponse(String json) throws Exception {
        return parse(JsonParser.parseString(json).getAsJsonObject());
    }

    private static SkillDefinition parse(JsonObject definition) throws Exception {
        var method = SkillRepository.class.getDeclaredMethod("toDefinition", JsonObject.class);
        method.setAccessible(true);
        return (SkillDefinition) method.invoke(new SkillRepository(), definition);
    }
}
