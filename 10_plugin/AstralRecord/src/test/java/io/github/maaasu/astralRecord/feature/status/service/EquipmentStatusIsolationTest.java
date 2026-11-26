package io.github.maaasu.astralRecord.feature.status.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.buff.model.BuffModifier;
import io.github.maaasu.astralRecord.feature.buff.model.BuffModifierType;
import io.github.maaasu.astralRecord.feature.buff.model.BuffType;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.ItemReference;
import io.github.maaasu.astralRecord.feature.item.model.SetEffect;
import io.github.maaasu.astralRecord.feature.item.model.SetEffectPiece;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService;
import io.github.maaasu.astralRecord.feature.status.model.StatusRequirement;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentStatRoll;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentStat;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentStatType;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EquipmentStatusIsolationTest {
    @Test
    void loadsRelativeRollSeparatelyFromLegacyFlatRoll() {
        Fixture fixture = fixture();
        var relative = StatusType.CRITICAL_RATE_RELATIVE_INCREASE;
        var increase = new EquipmentStatRoll("increase", relative.getId(), "100", "100", 1);
        var flat = new EquipmentStatRoll("rate", "CRITICAL_RATE", "5", "5", 0);
        when(fixture.instance.getStatRolls()).thenReturn(List.of(flat, increase));
        when(fixture.equipment.findStatDefinition(increase)).thenReturn(
                new ItemEquipmentStat(relative.getId(), ItemEquipmentStatType.FLAT, 100, 100));
        assertEquals(5, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
                StatusType.CRITICAL_RATE).getMaxValue());
        assertEquals(100, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
                relative).getMaxValue());
    }

    /**
     * 装備単体の取得はプレイヤー合計や外部APIを参照せず、指定したインスタンスの値だけを返す。
     */
    @Test
    void readsInstanceWithoutPlayerTotalOrRepositoryAccess() {
        Fixture fixture = fixture();
        when(fixture.instance.getStatRolls()).thenReturn(List.of(
            new EquipmentStatRoll("roll", StatusType.ATTACK.getId(), "7", "11", 0)));
        var result = fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance, StatusType.ATTACK);
        assertEquals(7, result.getMinValue());
        assertEquals(11, result.getMaxValue());
        verifyNoInteractions(fixture.items);
    }

    /**
     * 新しい道具レベルを持たない既存インスタンスへだけマスタ値を補完し、既存ロールへ二重加算しない。
     */
    @Test
    void supplementsMissingToolLevelWithoutDoubleCountingRoll() {
        Fixture fixture = fixture();
        var definition = new ItemEquipmentStat(StatusType.FISHING_LEVEL.getId(), ItemEquipmentStatType.FLAT, 3, 3);
        when(fixture.equipment.getStats()).thenReturn(List.of(definition));
        assertEquals(3, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
            StatusType.FISHING_LEVEL).getMaxValue());
        var roll = new EquipmentStatRoll("roll", StatusType.FISHING_LEVEL.getId(), "5", "5", 0);
        when(fixture.instance.getStatRolls()).thenReturn(List.of(roll));
        when(fixture.equipment.findStatDefinition(roll)).thenReturn(definition);
        assertEquals(5, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
            StatusType.FISHING_LEVEL).getMaxValue());
    }

    /**
     * 不一致のインスタンスと破損・装備条件未達の装備は性能を返さない。
     */
    @Test
    void rejectsMismatchedBrokenAndUnusableEquipment() {
        Fixture fixture = fixture();
        when(fixture.equipment.getStats()).thenReturn(List.of(
            new ItemEquipmentStat(StatusType.FISHING_LEVEL.getId(), ItemEquipmentStatType.FLAT, 3, 3)));
        when(fixture.instance.getItemId()).thenReturn("different");
        assertEquals(0, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
            StatusType.FISHING_LEVEL).getMaxValue());
        when(fixture.instance.getItemId()).thenReturn("tool");
        when(fixture.instance.getDurabilityMax()).thenReturn(10);
        when(fixture.instance.getDurabilityValue()).thenReturn(0);
        assertEquals(0, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
            StatusType.FISHING_LEVEL).getMaxValue());
        when(fixture.instance.getDurabilityValue()).thenReturn(10);
        when(fixture.equipment.getRequiredLevel()).thenReturn(2);
        assertEquals(0, fixture.service.getEquipmentStatus(fixture.player, fixture.model, fixture.instance,
            StatusType.FISHING_LEVEL).getMaxValue());
    }

    @Test
    void equipmentCannotSupplyItsOwnRequirementsAndDropsFromSetWhenBuffEnds() {
        Fixture fixture = fixture();
        InventoryService inventory = mock(InventoryService.class);
        AstPlayer player = fixture.player;
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(player.getAccount().getUuid()).thenReturn(UUID.randomUUID());
        when(player.getBukkit().getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getStatusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(
            Map.of(StatusType.STRENGTH, 25.0D), 10.0D, 0.0D, 0.0D));
        var activeBuffs = new ArrayList<ActiveBuff>();
        when(player.getActiveBuffs()).thenReturn(activeBuffs);
        when(fixture.equipment.getRequiredStatuses()).thenReturn(List.of(new StatusRequirement(StatusType.STRENGTH, 8)));
        when(fixture.equipment.getSetId()).thenReturn("test_set");
        when(fixture.instance.getStatRolls()).thenReturn(List.of(
            new EquipmentStatRoll("strength", StatusType.STRENGTH.getId(), "10", "10", 0)));
        when(fixture.items.findLoadedById("tool")).thenReturn(fixture.model);
        when(fixture.items.findEquipmentInstanceById("equipped")).thenReturn(fixture.instance);
        when(fixture.items.findSetEffectById("test_set")).thenReturn(
            new SetEffect("test_set", "セット", List.of(new SetEffectPiece(1, List.of()))));
        when(inventory.getEquippedItemReferences(player)).thenReturn(List.of(new ItemReference("tool", "equipment", "equipped")));

        var service = new StatusService(fixture.items, inventory);
        assertEquals(5.0D, service.getEquipmentRequirementStatuses(player).get(StatusType.STRENGTH));
        assertEquals(EquipmentRequirementService.Failure.STATUS, EquipmentRequirementService.check(
            player, fixture.equipment, service.getEquipmentRequirementStatuses(player)).failure());
        assertEquals(5.0D, service.getValueExcludingPassiveSkills(player, StatusType.STRENGTH));
        assertTrue(service.getActiveSetEffects(player).isEmpty());
        assertEquals(0.0D, service.getEquipmentStatus(player, fixture.model, fixture.instance, StatusType.STRENGTH).getMaxValue());

        var now = LocalDateTime.now();
        var buff = new BuffType("strength_test", "BUFF", "検証バフ", 20, false, false, null,
            List.of(new BuffModifier(StatusType.STRENGTH, BuffModifierType.FLAT, 3.0D)));
        activeBuffs.add(new ActiveBuff(buff, now, now.plusHours(1)));
        assertEquals(8.0D, service.getEquipmentRequirementStatuses(player).get(StatusType.STRENGTH));
        assertEquals(18.0D, service.getValueExcludingPassiveSkills(player, StatusType.STRENGTH));
        assertEquals(1, service.getActiveSetEffects(player).getFirst().equippedCount());

        activeBuffs.set(0, new ActiveBuff(buff, now.minusHours(1), now.minusMinutes(1)));
        assertEquals(5.0D, service.getValueExcludingPassiveSkills(player, StatusType.STRENGTH));
        assertTrue(service.getActiveSetEffects(player).isEmpty());
    }

    private Fixture fixture() {
        AstPlayer player = mock(AstPlayer.class, RETURNS_DEEP_STUBS);
        when(player.getAccount().getLevel()).thenReturn(1);
        ItemService items = mock(ItemService.class);
        ItemModel model = mock(ItemModel.class);
        ItemEquipment equipment = mock(ItemEquipment.class);
        EquipmentInstance instance = mock(EquipmentInstance.class);
        when(model.getId()).thenReturn("tool");
        when(model.getEquipment()).thenReturn(equipment);
        when(equipment.getRequiredClasses()).thenReturn(List.of());
        when(equipment.getStats()).thenReturn(List.of());
        when(instance.getItemId()).thenReturn("tool");
        when(instance.getStatRolls()).thenReturn(List.of());
        when(instance.getEnchants()).thenReturn(List.of());
        when(instance.getRunes()).thenReturn(List.of());
        return new Fixture(player, items, model, equipment, instance, new StatusService(items, null));
    }

    private record Fixture(AstPlayer player, ItemService items, ItemModel model, ItemEquipment equipment,
                           EquipmentInstance instance, StatusService service) { }
}
