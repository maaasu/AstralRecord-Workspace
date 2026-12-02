using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed partial class PlayerStateSnapshotRepositoryTests
{
    [Fact]
    public async Task SaveAsync_MarksDiscardedInstancesAfterUpdatingInventoryAndGold()
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var equipment = CreateDiscardTestEquipment(fixture, fixture.AccountId);
        var pet = CreateDiscardTestPet(fixture, fixture.AccountId);
        var equipmentEntry = CreateDiscardTestEntry(fixture, fixture.FirstInventoryId, 0,
            equipment.EquipmentInstanceId, equipment.ItemId, "EQUIPMENT");
        var petEntry = CreateDiscardTestEntry(fixture, fixture.FirstInventoryId, 1,
            pet.InstanceId, pet.ItemId, "PET_EGG");
        fixture.DbContext.EquipmentInstances.Add(equipment);
        fixture.DbContext.PetInstances.Add(pet);
        fixture.DbContext.InventoryEntries.AddRange(equipmentEntry, petEntry);
        var oldLoadoutId = Guid.NewGuid();
        fixture.DbContext.EquipmentLoadouts.Add(new EquipmentLoadoutEntity
        {
            EquipmentLoadoutId = oldLoadoutId, AccountId = fixture.AccountId, LoadoutName = "旧プリセット",
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        fixture.DbContext.EquipmentLoadoutSlots.Add(new EquipmentLoadoutSlotEntity
        {
            EquipmentLoadoutSlotId = Guid.NewGuid(), EquipmentLoadoutId = oldLoadoutId,
            EquipmentInstanceId = equipment.EquipmentInstanceId, SlotType = "MAIN_HAND", IsDeleted = true,
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        await fixture.DbContext.SaveChangesAsync();

        var request = new PlayerStateSnapshotSaveRequest
        {
            SnapshotId = Guid.NewGuid(),
            AccountId = fixture.AccountId,
            UpdatedBy = fixture.AccountId,
            DeletedEquipmentInstanceIds = [equipment.EquipmentInstanceId],
            DeletedPetInstanceIds = [pet.InstanceId],
            Inventories =
            [
                new PlayerStateInventorySnapshot
                {
                    InventoryId = fixture.FirstInventoryId,
                    EntryMode = "DELTA",
                    ExpectedEntries =
                    [
                        new() { InventoryEntryId = fixture.EntryId, UpdatedAt = fixture.BaseTime },
                        new() { InventoryEntryId = equipmentEntry.InventoryEntryId, UpdatedAt = fixture.BaseTime },
                        new() { InventoryEntryId = petEntry.InventoryEntryId, UpdatedAt = fixture.BaseTime },
                    ],
                    DeletedEntryIds = [equipmentEntry.InventoryEntryId, petEntry.InventoryEntryId],
                    Entries =
                    [
                        new()
                        {
                            InventoryEntryId = fixture.EntryId, ExpectedUpdatedAt = fixture.BaseTime,
                            ItemCategory = "CURRENCY", ItemId = "gold", Quantity = 25,
                        },
                    ],
                },
            ],
        };

        var result = await new PlayerStateSnapshotRepository(fixture.DbContext).SaveAsync(request);

        Assert.True(result.Succeeded, result.Detail);
        fixture.DbContext.ChangeTracker.Clear();
        var persistedEquipment = await fixture.DbContext.EquipmentInstances.SingleAsync();
        var persistedPet = await fixture.DbContext.PetInstances.SingleAsync();
        Assert.True(persistedEquipment.IsDeleted);
        Assert.True(persistedPet.IsDeleted);
        Assert.NotNull(persistedEquipment.DeletedAt);
        Assert.Equal(persistedEquipment.DeletedAt, persistedPet.DeletedAt);
        Assert.Equal(persistedEquipment.DeletedAt, (await fixture.DbContext.EquipmentLoadoutSlots.SingleAsync()).DeletedAt);
        var deletedEntries = await fixture.DbContext.InventoryEntries.Where(entry => entry.IsDeleted).ToListAsync();
        Assert.Equal(2, deletedEntries.Count);
        Assert.All(deletedEntries, entry => Assert.Equal(persistedEquipment.DeletedAt, entry.DeletedAt));
        var gold = await fixture.DbContext.InventoryEntries.SingleAsync(entry => !entry.IsDeleted);
        Assert.Equal(fixture.EntryId, gold.InventoryEntryId);
        Assert.Equal(25, gold.Quantity);
    }

    [Fact]
    public async Task SaveAsync_PreservesDiscardRequestsThatStillHaveReferencesOrBelongToAnotherAccount()
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var otherAccountId = Guid.NewGuid();
        var user = await fixture.DbContext.Users.SingleAsync();
        fixture.DbContext.Accounts.Add(new AccountEntity
        {
            Uuid = otherAccountId, UserId = user.Uuid, AccountName = "other", SlotIndex = 1,
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = otherAccountId, UpdatedBy = otherAccountId,
        });
        var storage = await fixture.DbContext.Inventories.SingleAsync(
            inventory => inventory.InventoryId == fixture.SecondInventoryId);
        storage.InventoryType = "STORAGE";
        var storedEquipment = CreateDiscardTestEquipment(fixture, fixture.AccountId);
        var loadoutEquipment = CreateDiscardTestEquipment(fixture, fixture.AccountId);
        var foreignEquipment = CreateDiscardTestEquipment(fixture, otherAccountId);
        var storedPet = CreateDiscardTestPet(fixture, fixture.AccountId);
        var foreignPet = CreateDiscardTestPet(fixture, otherAccountId);
        fixture.DbContext.EquipmentInstances.AddRange(storedEquipment, loadoutEquipment, foreignEquipment);
        fixture.DbContext.PetInstances.AddRange(storedPet, foreignPet);
        fixture.DbContext.InventoryEntries.AddRange(
            CreateDiscardTestEntry(fixture, storage.InventoryId, 0,
                storedEquipment.EquipmentInstanceId, storedEquipment.ItemId, " EQUIPMENT "),
            CreateDiscardTestEntry(fixture, storage.InventoryId, 1,
                storedPet.InstanceId, storedPet.ItemId, "PET_EGG"));
        var loadoutId = Guid.NewGuid();
        fixture.DbContext.EquipmentLoadouts.Add(new EquipmentLoadoutEntity
        {
            EquipmentLoadoutId = loadoutId, AccountId = fixture.AccountId, LoadoutName = "保存済み",
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        fixture.DbContext.EquipmentLoadoutSlots.Add(new EquipmentLoadoutSlotEntity
        {
            EquipmentLoadoutSlotId = Guid.NewGuid(), EquipmentLoadoutId = loadoutId,
            EquipmentInstanceId = loadoutEquipment.EquipmentInstanceId, SlotType = "MAIN_HAND",
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        await fixture.DbContext.SaveChangesAsync();

        var request = new PlayerStateSnapshotSaveRequest
        {
            SnapshotId = Guid.NewGuid(),
            AccountId = fixture.AccountId,
            UpdatedBy = fixture.AccountId,
            DeletedEquipmentInstanceIds =
                [storedEquipment.EquipmentInstanceId, loadoutEquipment.EquipmentInstanceId, foreignEquipment.EquipmentInstanceId],
            DeletedPetInstanceIds = [storedPet.InstanceId, foreignPet.InstanceId],
        };
        var result = await new PlayerStateSnapshotRepository(fixture.DbContext).SaveAsync(request);

        Assert.True(result.Succeeded, result.Detail);
        fixture.DbContext.ChangeTracker.Clear();
        Assert.All(await fixture.DbContext.EquipmentInstances.ToListAsync(), equipment =>
        {
            Assert.False(equipment.IsDeleted);
            Assert.Null(equipment.DeletedAt);
        });
        Assert.All(await fixture.DbContext.PetInstances.ToListAsync(), pet =>
        {
            Assert.False(pet.IsDeleted);
            Assert.Null(pet.DeletedAt);
        });
    }

    [Fact]
    public async Task SaveAsync_CreatesAndDiscardsEquipmentInOneSnapshotAndReplaysAck()
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var equipment = CreateLocallyModifiedEquipmentRequest(fixture, 1, 0, false, false).Equipment.Single();
        var request = new PlayerStateSnapshotSaveRequest
        {
            SnapshotId = Guid.NewGuid(),
            AccountId = fixture.AccountId,
            UpdatedBy = fixture.AccountId,
            Equipment = [equipment],
            DeletedEquipmentInstanceIds = [equipment.EquipmentInstanceId],
        };
        var repository = new PlayerStateSnapshotRepository(fixture.DbContext);

        var first = await repository.SaveAsync(request);

        Assert.True(first.Succeeded, first.Detail);
        fixture.DbContext.ChangeTracker.Clear();
        var persisted = await fixture.DbContext.EquipmentInstances.SingleAsync();
        Assert.True(persisted.IsDeleted);
        Assert.NotNull(persisted.DeletedAt);
        Assert.Equal(persisted.UpdatedAt, first.Ack!.Equipment.Single().UpdatedAt);

        var replay = await repository.SaveAsync(request);

        Assert.True(replay.Succeeded, replay.Detail);
        Assert.Equal(first.Ack!.SnapshotId, replay.Ack!.SnapshotId);
        Assert.Equal(first.Ack.Equipment.Single().UpdatedAt, replay.Ack.Equipment.Single().UpdatedAt);
        Assert.Equal(persisted.DeletedAt, (await fixture.DbContext.EquipmentInstances.SingleAsync()).DeletedAt);
        Assert.Single(await fixture.DbContext.PlayerStateSnapshots.ToListAsync());
    }

    private static EquipmentInstanceEntity CreateDiscardTestEquipment(SnapshotFixture fixture, Guid owner) => new()
    {
        EquipmentInstanceId = Guid.NewGuid(), AccountId = owner, ItemId = "test_spear",
        CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime, CreatedBy = owner, UpdatedBy = owner,
    };

    private static PetInstanceEntity CreateDiscardTestPet(SnapshotFixture fixture, Guid owner) => new()
    {
        InstanceId = Guid.NewGuid(), AccountId = owner, SpeciesId = "test_pet", ItemId = "test_pet_egg",
        IsEgg = true, CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime, CreatedBy = owner, UpdatedBy = owner,
    };

    private static InventoryEntryEntity CreateDiscardTestEntry(
        SnapshotFixture fixture, Guid inventoryId, int slot, Guid instanceId, string itemId, string instanceType) => new()
    {
        InventoryEntryId = Guid.NewGuid(), InventoryId = inventoryId, SlotIndex = slot, ItemCategory = instanceType,
        ItemId = itemId, InstanceId = instanceId, InstanceType = instanceType, Quantity = 1,
        CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
        CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
    };
}
