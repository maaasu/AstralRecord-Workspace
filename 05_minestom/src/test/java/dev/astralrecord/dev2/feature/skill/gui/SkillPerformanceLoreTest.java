package dev.astralrecord.dev2.feature.skill.gui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public final class SkillPerformanceLoreTest {
    @Test
    public void showsSamePerLevelAndSigilValuesAsTheSkillResolver() {
        var skill = definition("""
                {"id":"fixture","resourceType":"ENERGY","manaCost":3,"resourceCost":8,
                 "castTimeTicks":20,"cooldownTicks":30,"allowedSigilIds":["sigil"],
                 "sigilSlotsByLevel":[{"level":2,"slots":1}],
                 "levels":[{"level":2,"castTimeTicksDelta":-5,"cooldownTicksDelta":-4,"resourceCostDelta":-2}]}
                """);
        assertEquals(List.of("発動性能（能力補正前）", "発動  詠唱 1秒", "基準CT  1.5秒", "MP消費  3", "ENG消費  8"),
                plain(SkillPerformanceLore.rows(skill, null, ignored -> null)));
        var learned = new CharacterState.Skill("fixture", 2, UUID.randomUUID(), 1, List.of(
                new CharacterState.Sigil(UUID.randomUUID(), "sigil", "fixture-group", 0)));
        assertEquals(List.of("発動性能（能力補正前）", "発動  詠唱 0.75秒", "基準CT  1.3秒", "MP消費  6", "ENG消費  12"),
                plain(SkillPerformanceLore.rows(skill, learned, ignored -> JsonParser.parseString("""
                        {"sigil":{"equipGroupId":"fixture-group"}}
                        """).getAsJsonObject())));
    }

    @Test
    public void passiveOrInvalidDefinitionsDoNotShowAFalseActivation() {
        var passive = definition("{\"id\":\"passive\",\"passive\":{},\"cooldownTicks\":20}");
        var invalid = definition("{\"id\":\"invalid\",\"resourceType\":\"NONEXISTENT\"}");
        assertTrue(SkillPerformanceLore.rows(passive, null, ignored -> null).isEmpty());
        assertTrue(SkillPerformanceLore.rows(invalid, null, ignored -> null).isEmpty());
    }

    @Test
    public void assignedSkillSlotKeepsPerformanceLoreAndAppendsItsOwnHelp() {
        net.minestom.server.MinecraftServer.init();
        var name = net.kyori.adventure.text.Component.text("装備中スキル");
        var card = net.minestom.server.item.ItemStack.of(net.minestom.server.item.Material.BOOK)
                .withCustomName(name).withLore(net.kyori.adventure.text.Component.text("基準CT  1.3秒"));
        var lore = net.minestom.server.component.DataComponents.LORE;
        var customName = net.minestom.server.component.DataComponents.CUSTOM_NAME;
        var ready = SkillMenus.bindingSlotIcon(card, "リング 1", true);
        assertEquals(name, ready.get(customName));
        assertEquals(List.of("基準CT  1.3秒", "", "リング 1", "クリックで割り当て"), plain(ready.get(lore)));
        var locked = SkillMenus.bindingSlotIcon(card, "リング 2", false);
        assertEquals(List.of("基準CT  1.3秒", "", "リング 2", "未解放"), plain(locked.get(lore)));
        assertEquals(List.of("基準CT  1.3秒"), plain(card.get(lore)));
    }

    @Test
    public void passivePickerPaginatesOnlyEligibleEntriesAndKeepsTheCurrentBinding() {
        var entries = java.util.stream.IntStream.range(0, 46)
                .mapToObj(i -> new CharacterState.Skill("passive-" + i, 1, UUID.randomUUID(), 1, List.of())).toList();
        var current = entries.get(0);
        var other = entries.get(1);
        var bound = List.of(current.learnedId().toString(), other.learnedId().toString());
        var category = dev.astralrecord.dev2.feature.skill.SkillLoadout.Slot.PASSIVE;
        var selection = SkillMenus.pickerPage(entries, category, bound, 0, 1);
        assertEquals(0, selection.index());
        assertEquals(45, selection.total());
        assertEquals(45, selection.visible().size());
        assertEquals(current, selection.visible().getFirst());
        assertEquals(entries.get(2), selection.visible().get(1));
        assertEquals(entries.getLast(), selection.visible().getLast());

        var active = SkillMenus.pickerPage(entries, dev.astralrecord.dev2.feature.skill.SkillLoadout.Slot.ACTIVE,
                bound, 0, 1);
        assertEquals(1, active.index());
        assertEquals(46, active.total());
        assertEquals(List.of(entries.getLast()), active.visible());
    }

    private static List<String> plain(List<net.kyori.adventure.text.Component> rows) {
        return rows.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
    }

    private static SkillDefinition definition(String json) {
        return new SkillDefinition(JsonParser.parseString(json).getAsJsonObject());
    }
}
