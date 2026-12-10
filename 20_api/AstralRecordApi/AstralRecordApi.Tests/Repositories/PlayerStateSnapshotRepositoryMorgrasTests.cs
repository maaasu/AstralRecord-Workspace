using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed partial class PlayerStateSnapshotRepositoryTests
{
    private const string ScriptureItemId = "20a00474";
    private static readonly Guid MorgrasOperation = Guid.Parse("6006a853-15c5-3c72-b9bf-13e708c90a12");
    // Same name UUIDs as the Java candidate for this fixed operation.
    private static readonly Guid ScriptureInstance = Guid.Parse("49131ca6-89ab-3267-ab4e-bf4f16c575d1");
    private static readonly Guid ScriptureEntry = Guid.Parse("eef79354-121b-3b9f-bee8-a8925d371451");

    [Fact]
    public async Task SaveAsync_MorgrasScriptureKeepsOriginAndOverflowBagEntryInOneIdempotentReceipt()
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var (bag, original) = await SeedFullMorgrasBagAsync(fixture);
        var request = MorgrasDropRequest(fixture, bag, original, "morgras");

        var first = await new PlayerStateSnapshotRepository(fixture.DbContext).SaveAsync(request);
        Assert.True(first.Succeeded, first.Detail);
        fixture.DbContext.ChangeTracker.Clear();
        var replay = await new PlayerStateSnapshotRepository(fixture.DbContext).SaveAsync(request);
        Assert.True(replay.Succeeded, replay.Detail);
        Assert.Equal(MorgrasOperation, first.Ack!.SnapshotId);
        Assert.Equal(fixture.AccountId, first.Ack.AccountId);
        Assert.Equivalent(first.Ack, replay.Ack);
        var receiptRepository = new PlayerStateSnapshotRepository(fixture.DbContext);
        var recovered = await receiptRepository.FindCompletedAsync(MorgrasOperation, fixture.AccountId);
        Assert.NotNull(recovered);
        Assert.Equivalent(first.Ack, recovered);
        Assert.Null(await receiptRepository.FindCompletedAsync(MorgrasOperation, Guid.NewGuid()));
        Assert.Equal(ScriptureInstance, Assert.Single(first.Ack.Equipment).EquipmentInstanceId);
        Assert.False(Assert.Single(first.Ack.Entries, row => row.InventoryEntryId == ScriptureEntry).IsDeleted);

        // Even another API-accepted origin cannot change this already-confirmed operation.
        var altered = await new PlayerStateSnapshotRepository(fixture.DbContext)
            .SaveAsync(MorgrasDropRequest(fixture, bag, original, "test_a"));
        Assert.Equal(PlayerStateSnapshotSaveFailure.Conflict, altered.Failure);

        fixture.DbContext.ChangeTracker.Clear();
        var stored = Assert.Single(await fixture.DbContext.EquipmentInstances.AsNoTracking()
            .Where(gear => gear.AccountId == fixture.AccountId).ToListAsync());
        Assert.Equal(ScriptureInstance, stored.EquipmentInstanceId);
        Assert.Equal(ScriptureItemId, stored.ItemId);
        Assert.Equal("[\"morgras\"]", stored.NexusOriginsJson);
        var rows = await fixture.DbContext.InventoryEntries.AsNoTracking()
            .Where(row => row.InventoryId == bag && !row.IsDeleted)
            .OrderBy(row => row.SlotIndex).ToListAsync();
        Assert.Equal(2, rows.Count);
        Assert.Equal(original, rows[0].InventoryEntryId);
        Assert.Equal(64L, rows[0].Quantity);
        Assert.Equal(ScriptureEntry, rows[1].InventoryEntryId);
        Assert.Equal(ScriptureInstance, rows[1].InstanceId);
        Assert.Equal("EQUIPMENT", rows[1].InstanceType);
        Assert.Equal(ScriptureItemId, rows[1].ItemId);
        Assert.Equal(1L, rows[1].Quantity);
        Assert.Equal(2, rows[1].SlotIndex); // Existing BAG has slot capacity 1.
        Assert.Single(await fixture.DbContext.PlayerStateSnapshots.AsNoTracking()
            .Where(receipt => receipt.SnapshotId == MorgrasOperation).ToListAsync());
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("forged origin")]
    [InlineData("0123456789012345678901234567890")]
    public async Task SaveAsync_MorgrasScriptureInvalidOriginCannotLeaveInventoryOrReceipt(string? invalidOrigin)
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var (bag, original) = await SeedFullMorgrasBagAsync(fixture);
        var repo = new PlayerStateSnapshotRepository(fixture.DbContext);
        var invalid = await repo.SaveAsync(MorgrasDropRequest(fixture, bag, original, invalidOrigin));
        Assert.Equal(PlayerStateSnapshotSaveFailure.Conflict, invalid.Failure);
        await AssertMorgrasDropNotWrittenAsync(fixture, bag, original);

        var corrected = await repo.SaveAsync(MorgrasDropRequest(fixture, bag, original, "morgras"));
        Assert.True(corrected.Succeeded, corrected.Detail);
    }

    [Fact]
    public async Task SaveAsync_MorgrasScriptureRollsBackBothRowsWhenALaterSectionConflicts()
    {
        await using var fixture = await SnapshotFixture.CreateAsync();
        var (bag, original) = await SeedFullMorgrasBagAsync(fixture);
        fixture.DbContext.AccountSkillTreeStates.Add(new AccountSkillTreeStateEntity
        {
            AccountSkillTreeStateId = Guid.NewGuid(), AccountId = fixture.AccountId, Version = 2,
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        await fixture.DbContext.SaveChangesAsync();
        var rejected = await new PlayerStateSnapshotRepository(fixture.DbContext)
            .SaveAsync(MorgrasDropRequest(fixture, bag, original, "morgras", extraSkillTreeConflict: true));
        Assert.Equal(PlayerStateSnapshotSaveFailure.Conflict, rejected.Failure);
        await AssertMorgrasDropNotWrittenAsync(fixture, bag, original);
    }

    private static async Task<(Guid Bag, Guid Original)> SeedFullMorgrasBagAsync(SnapshotFixture fixture)
    {
        var bag = Guid.NewGuid();
        var original = Guid.NewGuid();
        fixture.DbContext.Inventories.Add(new InventoryEntity
        {
            InventoryId = bag, AccountId = fixture.AccountId, InventoryType = "BAG",
            InventoryProfile = "GAME", SlotCapacity = 1, IsEnabled = true,
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        fixture.DbContext.InventoryEntries.Add(new InventoryEntryEntity
        {
            InventoryEntryId = original, InventoryId = bag, SlotIndex = 1, Quantity = 64,
            ItemCategory = "MATERIAL", ItemId = "ore",
            CreatedAt = fixture.BaseTime, UpdatedAt = fixture.BaseTime,
            CreatedBy = fixture.AccountId, UpdatedBy = fixture.AccountId,
        });
        await fixture.DbContext.SaveChangesAsync();
        fixture.DbContext.ChangeTracker.Clear();
        return (bag, original);
    }

    private static PlayerStateSnapshotSaveRequest MorgrasDropRequest(
        SnapshotFixture fixture, Guid bag, Guid original, string? origin, bool extraSkillTreeConflict = false) => new()
    {
        SnapshotId = MorgrasOperation, AccountId = fixture.AccountId, UpdatedBy = fixture.AccountId,
        Inventories = [new PlayerStateInventorySnapshot
        {
            InventoryId = bag, ExpectedUpdatedAt = fixture.BaseTime, MetadataDirty = true,
            ExpectedEntries = [new PlayerStateExpectedInventoryEntry
            {
                InventoryEntryId = original, UpdatedAt = fixture.BaseTime,
            }],
            Entries =
            [
                new PlayerStateInventoryEntrySnapshot
                {
                    InventoryEntryId = original, ExpectedUpdatedAt = fixture.BaseTime,
                    ItemCategory = "material", ItemId = "ore", SlotIndex = 1, Quantity = 64,
                },
                new PlayerStateInventoryEntrySnapshot
                {
                    InventoryEntryId = ScriptureEntry, ItemCategory = "equipment", ItemId = ScriptureItemId,
                    InstanceType = "EQUIPMENT", InstanceId = ScriptureInstance, SlotIndex = 2, Quantity = 1,
                },
            ],
        }],
        Equipment = [new PlayerStateEquipmentSnapshot
        {
            EquipmentInstanceId = ScriptureInstance, IsNew = true, ItemId = ScriptureItemId, NexusOrigin = origin,
            IsProtected = false, DurabilityMax = null, DurabilityValue = null,
        }],
        SkillTree = extraSkillTreeConflict ? Section(new PlayerStateSkillTreeSection
        {
            AccountId = fixture.AccountId, ClientRevision = 1, ExpectedVersion = 1, TargetVersion = 2,
        }) : null,
    };

    private static async Task AssertMorgrasDropNotWrittenAsync(SnapshotFixture fixture, Guid bag, Guid original)
    {
        fixture.DbContext.ChangeTracker.Clear();
        Assert.Empty(await fixture.DbContext.EquipmentInstances.AsNoTracking()
            .Where(gear => gear.AccountId == fixture.AccountId).ToListAsync());
        Assert.Empty(await fixture.DbContext.PlayerStateSnapshots.AsNoTracking()
            .Where(receipt => receipt.SnapshotId == MorgrasOperation).ToListAsync());
        var entry = Assert.Single(await fixture.DbContext.InventoryEntries.AsNoTracking()
            .Where(row => row.InventoryId == bag).ToListAsync());
        Assert.Equal(original, entry.InventoryEntryId);
        Assert.Equal(64L, entry.Quantity);
        Assert.Equal(fixture.BaseTime, entry.UpdatedAt);
        Assert.Equal(fixture.BaseTime, (await fixture.DbContext.Inventories.AsNoTracking()
            .SingleAsync(parent => parent.InventoryId == bag)).UpdatedAt);
    }
}
