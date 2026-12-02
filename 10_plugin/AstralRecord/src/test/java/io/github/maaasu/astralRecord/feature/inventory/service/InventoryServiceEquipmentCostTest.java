package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryProfile;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryType;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InventoryServiceEquipmentCostTest {
    private static final String COST_ITEM = "weapon_base";

    @Test
    void consumesDistinctUnprotectedOwnedInstancesInExistingInventoryOrder() {
        var fixture = new Fixture(27);
        UUID bagInstance = UUID.randomUUID();
        UUID hotbarInstance = UUID.randomUUID();
        UUID storageInstance = UUID.randomUUID();
        UUID protectedInstance = UUID.randomUUID();
        UUID foreignInstance = UUID.randomUUID();
        var reservedEntry = fixture.entry(fixture.bag, UUID.randomUUID(), 4);
        fixture.load(bagInstance);
        fixture.load(hotbarInstance);
        fixture.load(storageInstance);
        fixture.load(reservedEntry.getInstanceId());
        when(fixture.items.findLoadedEquipmentInstanceById(protectedInstance.toString()))
            .thenReturn(DesignTestFixtures.equipmentInstance(
                protectedInstance, fixture.account, COST_ITEM, "ATTACK", "1", "1").withProtection(true));
        when(fixture.items.findLoadedEquipmentInstanceById(foreignInstance.toString()))
            .thenReturn(DesignTestFixtures.equipmentInstance(
                foreignInstance, UUID.randomUUID(), COST_ITEM, "ATTACK", "1", "1"));
        fixture.state.replaceEntriesFromLoad(fixture.bag.getInventoryId(), List.of(
            fixture.entry(fixture.bag, bagInstance, 1), fixture.entry(fixture.bag, protectedInstance, 2),
            fixture.entry(fixture.bag, foreignInstance, 3), reservedEntry));
        fixture.state.replaceEntriesFromLoad(fixture.hotbar.getInventoryId(), List.of(
            fixture.entry(fixture.hotbar, bagInstance, 1), fixture.entry(fixture.hotbar, hotbarInstance, 2)));
        fixture.state.replaceEntriesFromLoad(fixture.storage.getInventoryId(), List.of(
            fixture.entry(fixture.storage, storageInstance, 1)));
        fixture.service.hideOwnedEntryFromGui(fixture.player, reservedEntry.getInventoryEntryId());

        assertEquals(2L, fixture.service.getSpendableEquipmentCostAmount(fixture.account, COST_ITEM, false));
        assertEquals(3L, fixture.service.getSpendableEquipmentCostAmount(fixture.account, COST_ITEM, true));
        assertFalse(fixture.service.consumeEquipmentCostStateOnly(fixture.account, COST_ITEM, 3, false));
        assertTrue(fixture.service.consumeEquipmentCostStateOnly(fixture.account, COST_ITEM, 1, true));
        verify(fixture.items).evictEquipmentInstanceFromCache(bagInstance.toString());
        assertEquals(List.of(protectedInstance, foreignInstance, reservedEntry.getInstanceId()),
            fixture.ids(fixture.bag));
        assertEquals(List.of(hotbarInstance), fixture.ids(fixture.hotbar));
        assertEquals(List.of(storageInstance), fixture.ids(fixture.storage));
        assertTrue(fixture.service.consumeEquipmentCostStateOnly(fixture.account, COST_ITEM, 2, true));
        verify(fixture.items).evictEquipmentInstanceFromCache(hotbarInstance.toString());
        verify(fixture.items).evictEquipmentInstanceFromCache(storageInstance.toString());
        assertFalse(fixture.service.consumeEquipmentCostStateOnly(fixture.account, COST_ITEM, 1, true));
    }

    @Test
    void previewsCapacityFreedByEquipmentPaymentWithoutRemovingEquipment() {
        var fixture = new Fixture(1);
        UUID instance = UUID.randomUUID();
        fixture.load(instance);
        fixture.state.replaceEntriesFromLoad(fixture.bag.getInventoryId(),
            List.of(fixture.entry(fixture.bag, instance, 1)));
        var product = DesignTestFixtures.item("weapon_product", ItemCategory.EQUIPMENT, 1);

        assertFalse(fixture.service.canAddItemToNormalInventory(fixture.player, product, 1));
        assertTrue(fixture.service.canAddItemAfterEquipmentCosts(
            fixture.player, product, 1, Map.of(COST_ITEM, 1), false));
        assertFalse(fixture.service.canAddItemAfterEquipmentCosts(
            fixture.player, product, 2, Map.of(COST_ITEM, 1), false));
        assertEquals(List.of(instance), fixture.ids(fixture.bag));
    }

    @Test
    void rollbackRestoresConsumedInstanceMappingAndSelection() {
        var fixture = new Fixture(27);
        UUID instance = UUID.randomUUID();
        fixture.load(instance);
        var state = fixture.state;
        state.replaceEntriesFromLoad(fixture.hotbar.getInventoryId(),
            List.of(fixture.entry(fixture.hotbar, instance, 2)));
        state.setSelectedHotbarSlot(2);
        LocalDateTime now = LocalDateTime.now();
        state.putLoadout(new EquipmentLoadoutModel(UUID.randomUUID(), fixture.account,
            InventoryProfile.GAME.getCode(), "active", 0, true, null, List.of(),
            now, now, fixture.account, fixture.account, false));
        state.upsertActiveLoadoutSlot(InventoryProfile.GAME, "OFF_HAND", 1, instance, fixture.account);
        var rollback = fixture.service.captureShopPurchaseInventoryRollback(fixture.account);

        assertTrue(fixture.service.consumeEquipmentCostStateOnly(fixture.account, COST_ITEM, 1, false));
        assertNull(state.getSelectedHotbarSlot());
        assertTrue(state.findActiveLoadout(InventoryProfile.GAME).getSlots().isEmpty());
        assertTrue(rollback.getAsBoolean());
        assertEquals(2, state.getSelectedHotbarSlot());
        assertEquals(List.of(instance), fixture.ids(fixture.hotbar));
        assertEquals(instance, state.findActiveLoadout(InventoryProfile.GAME).getSlots().getFirst().getEquipmentInstanceId());
    }

    private static final class Fixture {
        private final UUID account = UUID.randomUUID();
        private final PlayerInventoryState state = new PlayerInventoryState(account);
        private final InventoryModel bag;
        private final InventoryModel hotbar = DesignTestFixtures.inventory(account, InventoryType.HOTBAR);
        private final InventoryModel storage = DesignTestFixtures.inventory(account, InventoryType.STORAGE);
        private final ItemService items = mock(ItemService.class);
        private final AstPlayer player = mock(AstPlayer.class, RETURNS_DEEP_STUBS);
        private final InventoryService service;

        private Fixture(int bagCapacity) {
            bag = DesignTestFixtures.inventory(account, InventoryType.BAG, bagCapacity);
            state.putInventory(bag);
            state.setBagSlotCapacity(bagCapacity);
            state.putInventory(hotbar);
            state.putInventory(storage);
            PlayerInventoryStateRegistry registry = new PlayerInventoryStateRegistry();
            registry.put(state);
            when(player.getAccount().getUuid()).thenReturn(account);
            when(player.getAccount().getMode()).thenReturn(AccountMode.ADMIN);
            service = new InventoryService(mock(InventoryRepository.class), mock(EquipmentLoadoutRepository.class),
                items, mock(ItemStackFactory.class), registry, mock(InventoryPersistence.class),
                mock(InventorySaveCoordinator.class));
        }

        private InventoryEntryModel entry(InventoryModel inventory, UUID instance, int slot) {
            LocalDateTime now = LocalDateTime.now();
            return new InventoryEntryModel(UUID.randomUUID(), inventory.getInventoryId(), slot,
                ItemCategory.EQUIPMENT.getApiValue(), COST_ITEM, "EQUIPMENT", instance,
                1L, null, now, now, account, account, false);
        }

        private void load(UUID instance) {
            when(items.findLoadedEquipmentInstanceById(instance.toString()))
                .thenReturn(DesignTestFixtures.equipmentInstance(
                    instance, account, COST_ITEM, "ATTACK", "1", "1"));
        }

        private List<UUID> ids(InventoryModel inventory) {
            return state.snapshotEntries(inventory.getInventoryId()).stream()
                .map(InventoryEntryModel::getInstanceId).toList();
        }
    }
}
