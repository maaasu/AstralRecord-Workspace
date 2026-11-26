package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.status.model.StatusRequirement;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EquipmentRequirementPlacementTest {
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
