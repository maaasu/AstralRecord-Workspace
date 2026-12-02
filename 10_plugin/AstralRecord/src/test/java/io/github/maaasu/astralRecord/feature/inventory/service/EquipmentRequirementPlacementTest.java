package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentClassRequirement;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.status.model.StatusRequirement;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EquipmentRequirementPlacementTest {
    @Test
    void changesToProgressionAloneResendEquipmentRequirements() {
        InventoryService inventory = new InventoryService(mock(InventoryRepository.class),
            mock(EquipmentLoadoutRepository.class), mock(ItemService.class), mock(ItemStackFactory.class),
            new PlayerInventoryStateRegistry(), mock(InventoryPersistence.class), mock(InventorySaveCoordinator.class));
        AstPlayer player = mock(AstPlayer.class);
        Player bukkit = mock(Player.class);
        AccountModel account = mock(AccountModel.class);
        when(player.getBukkit()).thenReturn(bukkit);
        when(bukkit.getInventory()).thenReturn(mock(PlayerInventory.class));
        when(player.getAccount()).thenReturn(account);
        when(account.getUuid()).thenReturn(UUID.randomUUID());
        when(account.getMode()).thenReturn(AccountMode.ADMIN);
        when(account.getLevel()).thenReturn(3);
        when(player.getClassId()).thenReturn("first_class");
        when(player.getClassLevel()).thenReturn(1);

        ItemEquipment equipment = mock(ItemEquipment.class);
        when(equipment.getRequiredLevel()).thenReturn(4);
        when(equipment.getRequiredClasses()).thenReturn(List.of(
            new ItemEquipmentClassRequirement("first_class", 1),
            new ItemEquipmentClassRequirement("second_class", 2)));
        when(equipment.getRequiredStatuses()).thenReturn(List.of());
        Map<StatusType, Double> values = Map.of();
        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        verify(bukkit, never()).updateInventory();
        assertFalse(EquipmentRequirementService.check(player, equipment, values).allowed());

        when(account.getMode()).thenReturn(AccountMode.PLAYER);
        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        verify(bukkit, never()).updateInventory();

        when(account.getLevel()).thenReturn(4);
        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        assertTrue(EquipmentRequirementService.check(player, equipment, values).allowed());
        verify(bukkit).updateInventory();

        when(player.getClassId()).thenReturn("second_class");
        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        assertFalse(EquipmentRequirementService.check(player, equipment, values).allowed());
        verify(bukkit, times(2)).updateInventory();

        when(player.getClassLevel()).thenReturn(2);
        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        assertTrue(EquipmentRequirementService.check(player, equipment, values).allowed());
        verify(bukkit, times(3)).updateInventory();

        inventory.updateEquippedSetEffectDisplayCounts(player, Map.of(), values);
        verify(bukkit, times(3)).updateInventory();
        verify(bukkit, never()).getOpenInventory();
    }

    @Test
    void equipmentGuiRejectsPlacementUntilTheBaseStatusMeetsTheMinimum() {
        ItemService items = mock(ItemService.class);
        InventoryService inventory = new InventoryService(mock(InventoryRepository.class),
            mock(EquipmentLoadoutRepository.class), items, mock(ItemStackFactory.class),
            new PlayerInventoryStateRegistry(), mock(InventoryPersistence.class), mock(InventorySaveCoordinator.class));
        InventoryEntryModel entry = mock(InventoryEntryModel.class);
        when(entry.getItemId()).thenReturn("helmet");
        when(entry.getItemCategory()).thenReturn("equipment");
        ItemModel model = mock(ItemModel.class);
        ItemEquipment helmet = mock(ItemEquipment.class);
        when(model.getEquipment()).thenReturn(helmet);
        when(items.findLoadedById("helmet")).thenReturn(model);
        when(helmet.getSlot()).thenReturn(ItemEquipmentSlot.HEAD);
        when(helmet.getRequiredStatuses()).thenReturn(List.of(new StatusRequirement(StatusType.VITALITY, 10)));

        AstPlayer player = mock(AstPlayer.class);
        Player bukkit = mock(Player.class);
        when(player.getBukkit()).thenReturn(bukkit);
        when(player.getAccount()).thenReturn(mock(AccountModel.class));
        AstralRecord plugin = mock(AstralRecord.class);
        StatusService statuses = mock(StatusService.class);
        when(plugin.getStatusService()).thenReturn(statuses);
        when(statuses.getEquipmentRequirementStatuses(player)).thenReturn(
            Map.of(StatusType.VITALITY, 8.0D), Map.of(StatusType.VITALITY, 10.0D));

        var messages = mock(PlayerMessageService.class);
        try (var plugins = mockStatic(AstralRecord.class); var messageServices = mockStatic(PlayerMessageService.class)) {
            plugins.when(AstralRecord::getInstance).thenReturn(plugin);
            messageServices.when(PlayerMessageService::getInstance).thenReturn(messages);
            assertFalse(inventory.canPlaceInEquipmentGuiSlot(player, entry, EquipmentType.HEAD, null));
            verify(messages).send(bukkit, PlayerMsgId.P_5275, "体力", "10", "8");
            assertTrue(inventory.canPlaceInEquipmentGuiSlot(player, entry, EquipmentType.HEAD, null));
        }
    }
}
