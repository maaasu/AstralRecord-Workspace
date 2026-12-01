package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutSlotModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryProfile;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryType;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService.ProgressionPresetGear;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService.ProgressionPresetInventoryResult;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProgressionPresetInventoryTest {
    @Test
    void replacesHoldingsPreservingPetInstancesCurrencyAndStorage() {
        var fixture = new Fixture();

        assertEquals(ProgressionPresetInventoryResult.APPLIED, fixture.apply(() -> { }));
        var hotbar = fixture.bySlot(fixture.hotbar);
        assertEquals(2, hotbar.size());
        assertEquals(fixture.weaponId, hotbar.get(1).getInstanceId());
        assertEquals("potion", hotbar.get(9).getItemId());
        var bag = fixture.bySlot(fixture.bag);
        assertEquals(6, bag.size());
        assertEquals(fixture.carriedId, bag.get(1).getInstanceId());
        assertEquals(fixture.createdId, bag.get(2).getInstanceId());
        assertEquals(2L, bag.get(3).getQuantity());
        assertEquals(1L, bag.get(4).getQuantity());
        assertEquals(fixture.egg.getInstanceId(), bag.get(5).getInstanceId());
        assertEquals(fixture.pet.getInstanceId(), bag.get(6).getInstanceId());
        assertNull(fixture.state.getSelectedHotbarSlot());
        assertTrue(fixture.state.snapshotLoadouts(InventoryProfile.GAME).getFirst().getSlots().isEmpty());
        assertEquals(List.of(fixture.gold), fixture.state.snapshotEntries(fixture.currency));
        assertEquals(List.of(fixture.stored), fixture.state.snapshotEntries(fixture.storage));
        verify(fixture.items).evictEquipmentInstanceFromCache(fixture.discardedId.toString());
        verify(fixture.items, never()).evictEquipmentInstanceFromCache(fixture.carriedId.toString());
    }

    @Test
    void leavesStateIntactOnCapacityReservationAndMidApplyFailure() {
        var fixture = new Fixture();
        var before = fixture.state.snapshotInventoryMutationState();
        Runnable unexpected = () -> { throw new AssertionError("Progress must remain unchanged"); };
        fixture.state.setBagSlotCapacity(5);
        assertEquals(ProgressionPresetInventoryResult.BAG_FULL, fixture.apply(unexpected));
        assertEquals(before, fixture.state.snapshotInventoryMutationState());

        fixture.state.setBagSlotCapacity(6);
        fixture.service.hideOwnedEntryFromGui(fixture.player, fixture.pet.getInventoryEntryId());
        assertEquals(ProgressionPresetInventoryResult.UNAVAILABLE, fixture.apply(unexpected));
        assertEquals(before, fixture.state.snapshotInventoryMutationState());
        verify(fixture.items, never()).evictEquipmentInstanceFromCache(anyString());
        fixture.service.releaseHiddenEntryQuantity(fixture.accountId, fixture.pet.getInventoryEntryId(), 1);

        assertThrows(IllegalStateException.class, () -> fixture.apply(() -> { throw new IllegalStateException("failure"); }));
        assertEquals(before, fixture.state.snapshotInventoryMutationState());
        assertEquals(7, fixture.state.getSelectedHotbarSlot());
        assertEquals(fixture.discardedId,
            fixture.state.findActiveLoadout(InventoryProfile.GAME).getSlots().getFirst().getEquipmentInstanceId());
        assertFalse(fixture.state.isDirty());
        verify(fixture.items).evictEquipmentInstanceFromCache(fixture.createdId.toString());
        verify(fixture.items, never()).evictEquipmentInstanceFromCache(fixture.discardedId.toString());
    }

    private static final class Fixture {
        private final UUID accountId = UUID.randomUUID();
        private final UUID bag = UUID.randomUUID();
        private final UUID hotbar = UUID.randomUUID();
        private final UUID currency = UUID.randomUUID();
        private final UUID storage = UUID.randomUUID();
        private final UUID weaponId = UUID.randomUUID();
        private final UUID carriedId = UUID.randomUUID();
        private final UUID createdId = UUID.randomUUID();
        private final UUID discardedId = UUID.randomUUID();
        private final LocalDateTime time = LocalDateTime.of(2026, 11, 1, 0, 0);
        private final PlayerInventoryState state = new PlayerInventoryState(accountId);
        private final ItemService items = mock(ItemService.class);
        private final AstPlayer player = mock(AstPlayer.class);
        private final InventoryService service;
        private final ItemModel weapon = model("sword", ItemCategory.EQUIPMENT);
        private final InventoryEntryModel egg = entry(bag, 4, ItemCategory.PET_EGG, "egg", InventoryInstanceType.PET_EGG, UUID.randomUUID());
        private final InventoryEntryModel pet = entry(hotbar, 4, ItemCategory.PET, "pet", InventoryInstanceType.PET, UUID.randomUUID());
        private final InventoryEntryModel gold = entry(currency, 1, ItemCategory.CURRENCY, "gold", null, null);
        private final InventoryEntryModel stored = entry(storage, 1, ItemCategory.MATERIAL, "stored", null, null);

        private Fixture() {
            AccountModel account = mock(AccountModel.class);
            when(player.getAccount()).thenReturn(account);
            when(account.getUuid()).thenReturn(accountId);
            // 所持状態のみを検証するため、表示予約を追加する際は GUI 更新を行わない。
            when(account.getMode()).thenReturn(AccountMode.ADMIN);
            var registry = new PlayerInventoryStateRegistry();
            registry.put(state);
            service = new InventoryService(mock(InventoryRepository.class), mock(EquipmentLoadoutRepository.class),
                items, mock(ItemStackFactory.class), registry, mock(InventoryPersistence.class), mock(InventorySaveCoordinator.class));

            var carried = model("helmet", ItemCategory.EQUIPMENT);
            var potion = model("potion", ItemCategory.CONSUMABLE);
            when(potion.getMaxStack()).thenReturn(2);
            when(items.findLoadedById("helmet")).thenReturn(carried);
            when(items.findLoadedById("potion")).thenReturn(potion);
            when(items.findLoadedEquipmentInstanceById(weaponId.toString())).thenReturn(equipment(weaponId, "sword"));
            when(items.findLoadedEquipmentInstanceById(carriedId.toString())).thenReturn(equipment(carriedId, "helmet"));
            when(items.createLocalEquipmentInstance(carried, accountId, 0, List.of())).thenReturn(equipment(createdId, "helmet"));

            putInventory(bag, InventoryType.BAG,
                entry(bag, 1, ItemCategory.MATERIAL, "old", null, null),
                entry(bag, 2, ItemCategory.EQUIPMENT, "helmet", InventoryInstanceType.EQUIPMENT, carriedId), egg);
            putInventory(hotbar, InventoryType.HOTBAR,
                entry(hotbar, 9, ItemCategory.EQUIPMENT, "sword", InventoryInstanceType.EQUIPMENT, weaponId),
                entry(hotbar, 10, ItemCategory.CONSUMABLE, "old_potion", null, null), pet);
            putInventory(currency, InventoryType.CURRENCY, gold);
            putInventory(storage, InventoryType.STORAGE, stored);
            UUID loadoutId = UUID.randomUUID();
            var head = new EquipmentLoadoutSlotModel(UUID.randomUUID(), loadoutId, "HEAD", 0, discardedId,
                time, time, accountId, accountId, false);
            state.putLoadout(new EquipmentLoadoutModel(loadoutId, accountId, "GAME", "Default", 0, true, null,
                List.of(head), time, time, accountId, accountId, false));
            state.setBagSlotCapacity(6);
            state.setSelectedHotbarSlot(7);
        }

        private ProgressionPresetInventoryResult apply(Runnable progress) {
            synchronized (state) {
                return service.applyProgressionPresetEquipment(player, Map.of("MAIN_HAND", new ProgressionPresetGear(weapon, 0, List.of())),
                    List.of(new Holding(9, "item:potion", 1)),
                    List.of(new Holding(null, "item:helmet", 2), new Holding(null, "item:potion", 3)), progress);
            }
        }

        private void putInventory(UUID inventoryId, InventoryType type, InventoryEntryModel... entries) {
            state.putInventory(new InventoryModel(inventoryId, accountId, type, "GAME", null, true, null,
                time, time, accountId, accountId, false));
            state.replaceEntriesFromLoad(inventoryId, List.of(entries));
        }

        private Map<Integer, InventoryEntryModel> bySlot(UUID inventoryId) {
            return state.snapshotEntries(inventoryId).stream()
                .collect(Collectors.toMap(InventoryEntryModel::getSlotIndex, Function.identity()));
        }

        private InventoryEntryModel entry(UUID inventoryId, int slot, ItemCategory category, String itemId,
                                          InventoryInstanceType type, UUID instanceId) {
            return new InventoryEntryModel(UUID.randomUUID(), inventoryId, slot, category.getApiValue(), itemId,
                type == null ? null : type.getCode(), instanceId, 1L, null, time, time, accountId, accountId, false);
        }

        private ItemModel model(String id, ItemCategory category) {
            ItemModel model = mock(ItemModel.class);
            when(model.getId()).thenReturn(id);
            when(model.getCategory()).thenReturn(category.getApiValue());
            if (category == ItemCategory.EQUIPMENT) {
                ItemEquipment equipment = mock(ItemEquipment.class);
                when(model.getEquipment()).thenReturn(equipment);
                when(model.getMaxStack()).thenReturn(1);
            }
            return model;
        }

        private EquipmentInstance equipment(UUID id, String itemId) {
            return new EquipmentInstance(id.toString(), accountId.toString(), itemId, 0, 0, 0, 10, 10,
                time.toString(), time.toString(), List.of(), List.of(), List.of());
        }
    }
}
