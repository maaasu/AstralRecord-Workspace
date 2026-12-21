using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class ItemRetentionRepositoryTests
{
    private static readonly DateTime Now = new(2026, 12, 2, 0, 0, 0, DateTimeKind.Utc);
    private static readonly DateTime Cutoff = Now.AddDays(-30);
    private static readonly DateTime Old = Cutoff.AddDays(-1);

    [Fact]
    public async Task SweepDeletesOnlyExpiredRowsWithNoGameplayOrForeignKeyReferences()
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync(CancellationToken.None);
        await using var db = await CreateContextAsync(connection);
        var owner = AddAccount(db);
        var oldEquipment = Equipment(owner, Old);
        var equippedInLoadout = Equipment(owner, Old);
        var inStorage = Equipment(owner, Old);
        var pendingReturn = Equipment(owner, Old);
        var unknownAge = Equipment(owner, null);
        var stillRetained = Equipment(owner, Now.AddDays(-29));
        db.EquipmentInstances.AddRange(oldEquipment, equippedInLoadout, inStorage, pendingReturn, unknownAge, stillRetained);

        var obsoleteSlot = Slot(oldEquipment.EquipmentInstanceId, Old);
        var activeSlot = Slot(equippedInLoadout.EquipmentInstanceId, null);
        activeSlot.IsDeleted = false;
        db.EquipmentLoadoutSlots.AddRange(obsoleteSlot, activeSlot);

        var storage = InventoryRow(null);
        storage.InstanceId = inStorage.EquipmentInstanceId;
        storage.InstanceType = " equipment ";
        storage.IsDeleted = false;
        var historySource = InventoryRow(Old);
        var multiSlotSource = InventoryRow(Old);
        var ordinaryDeletedEntry = InventoryRow(Old);
        db.InventoryEntries.AddRange(storage, historySource, multiSlotSource, ordinaryDeletedEntry);

        var listing = new MarketListingEntity
        {
            ListingId = Guid.NewGuid(), SellerAccountId = owner, SourceInventoryEntryId = historySource.InventoryEntryId,
            Status = "EXPIRED", StatusReason = "EXPIRED_RETURN_PENDING", RemainingQuantity = 1,
            InstanceType = "EQUIPMENT", InstanceId = pendingReturn.EquipmentInstanceId,
        };
        db.MarketListings.Add(listing);
        db.MarketListingSources.Add(new MarketListingSourceEntity
        {
            ListingId = listing.ListingId, InventoryEntryId = multiSlotSource.InventoryEntryId, Quantity = 1,
        });

        var unreferencedPet = Pet(owner, Old);
        var parentPet = Pet(owner, Old);
        var selectedPet = Pet(owner, Old);
        var child = Pet(owner, null);
        child.IsDeleted = false;
        child.FemaleParentId = parentPet.InstanceId;
        db.PetInstances.AddRange(unreferencedPet, parentPet, selectedPet, child);
        db.AccountPetStates.Add(new AccountPetStateEntity { AccountId = owner, EquippedPetId = selectedPet.InstanceId });

        var staleChallenge = Challenge(Old);
        var activeChallenge = Challenge(Now.AddMinutes(1));
        await using var managementConnection = new SqliteConnection("Data Source=:memory:");
        await managementConnection.OpenAsync();
        await using var management = new ManagementDbContext(new DbContextOptionsBuilder<ManagementDbContext>()
            .UseSqlite(managementConnection).Options);
        await management.Database.EnsureCreatedAsync();
        management.WebLoginChallenges.AddRange(staleChallenge, activeChallenge);
        await management.SaveChangesAsync();
        await db.SaveChangesAsync(CancellationToken.None);

        var result = await SweepAsync(db, management: management);
        Assert.Equal(1, result.Equipment);
        Assert.Equal(1, result.Pets);
        Assert.Equal(1, result.InventoryEntries);
        Assert.Equal(1, result.LoadoutSlots);
        Assert.Equal(1, result.LoginChallenges);
        Assert.False(result.HasMore);

        Assert.Equal(5, await db.EquipmentInstances.CountAsync(CancellationToken.None));
        Assert.Equal(3, await db.PetInstances.CountAsync(CancellationToken.None));
        Assert.Equal(3, await db.InventoryEntries.CountAsync(CancellationToken.None));
        Assert.Equal(activeSlot.EquipmentLoadoutSlotId,
            await db.EquipmentLoadoutSlots.Select(slot => slot.EquipmentLoadoutSlotId)
                .SingleAsync(CancellationToken.None));
        Assert.Equal(activeChallenge.ChallengeId, await management.WebLoginChallenges
            .Select(challenge => challenge.ChallengeId).SingleAsync(CancellationToken.None));
    }

    [Fact]
    public async Task SweepAdvancesPastMailReferencesAndUnreadableDeliveries()
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync(CancellationToken.None);
        await using var db = await CreateContextAsync(connection);
        var deliveryOwner = AddAccount(db);
        var unreadableDeliveryOwner = AddAccount(db);
        var deletedOwner = AddAccount(db, isDeleted: true);
        var equipmentForMail = Equipment(deliveryOwner, Old.AddDays(-3));
        var equipmentWithUnknownReference = Equipment(unreadableDeliveryOwner, Old.AddDays(-2));
        var equipmentWithExpiredMail = Equipment(deliveryOwner, Old.AddDays(-1));
        var equipmentForDeletedAccount = Equipment(deletedOwner, Old);
        db.EquipmentInstances.AddRange(equipmentForMail, equipmentWithUnknownReference,
            equipmentWithExpiredMail, equipmentForDeletedAccount);
        db.PlayerMailDeliveries.AddRange(
            Delivery(deliveryOwner, "pending", MailPayload("pending", equipmentForMail.EquipmentInstanceId, null)),
            Delivery(unreadableDeliveryOwner, "invalid", """{"title":"no reward information"}"""),
            Delivery(deliveryOwner, "expired", MailPayload("expired", equipmentWithExpiredMail.EquipmentInstanceId, Old)),
            Delivery(deletedOwner, "deleted-owner", MailPayload("deleted-owner", equipmentForDeletedAccount.EquipmentInstanceId, null)));
        await db.SaveChangesAsync(CancellationToken.None);

        var first = await SweepAsync(db, batchSize: 2);
        Assert.Equal(0, first.Equipment);
        Assert.True(first.HasMore);
        Assert.Equal(2, first.Cursor.EquipmentOffset);

        var second = await SweepAsync(db, batchSize: 2, cursor: first.Cursor);
        Assert.Equal(2, second.Equipment);
        Assert.Equal(2, await db.EquipmentInstances.CountAsync(CancellationToken.None));
        var third = await SweepAsync(db, batchSize: 2, cursor: second.Cursor);
        Assert.Equal(default, third.Cursor);
        Assert.False(third.HasMore);
    }

    [Fact]
    public async Task SweepKeepsExpiredEquipmentUntilTheLoadoutSlotFinishesItsOwnRetention()
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        await using var db = await CreateContextAsync(connection);
        var owner = AddAccount(db);
        var equipment = Equipment(owner, Old);
        var recentlyDeletedSlot = Slot(equipment.EquipmentInstanceId, Now.AddDays(-29));
        db.EquipmentInstances.Add(equipment);
        db.EquipmentLoadoutSlots.Add(recentlyDeletedSlot);
        await db.SaveChangesAsync();

        var initialSweep = await SweepAsync(db);
        Assert.Equal(0, initialSweep.LoadoutSlots);
        Assert.Equal(0, initialSweep.Equipment);
        Assert.Equal(1, await db.EquipmentLoadoutSlots.CountAsync());
        Assert.Equal(1, await db.EquipmentInstances.CountAsync());

        var laterSweep = await SweepAsync(db, now: Now.AddDays(1));
        Assert.Equal(1, laterSweep.LoadoutSlots);
        Assert.Equal(1, laterSweep.Equipment);
        Assert.Equal(0, await db.EquipmentLoadoutSlots.CountAsync());
        Assert.Equal(0, await db.EquipmentInstances.CountAsync());
    }

    private static async Task<AstralRecordDbContext> CreateContextAsync(SqliteConnection connection)
    {
        var db = new AstralRecordDbContext(new DbContextOptionsBuilder<AstralRecordDbContext>()
            .UseSqlite(connection).Options);
        await db.Database.EnsureCreatedAsync(CancellationToken.None);
        return db;
    }

    private static Task<ItemRetentionSweepResult> SweepAsync(
        AstralRecordDbContext db,
        int batchSize = 200,
        ItemRetentionSweepCursor cursor = default,
        DateTime? now = null, ManagementDbContext? management = null)
        => new ItemRetentionRepository(db, management).SweepAsync(now ?? Now, (now ?? Now).AddDays(-30), batchSize, cursor,
            CancellationToken.None);

    private static Guid AddAccount(AstralRecordDbContext db, bool isDeleted = false)
    {
        var id = Guid.NewGuid();
        var userId = Guid.NewGuid();
        db.Users.Add(new UserEntity { Uuid = userId, Mcid = userId.ToString("N") });
        db.Accounts.Add(new AccountEntity { Uuid = id, UserId = userId, AccountName = "retention", IsDeleted = isDeleted });
        return id;
    }

    private static EquipmentInstanceEntity Equipment(Guid owner, DateTime? deletion)
        => new()
        {
            EquipmentInstanceId = Guid.NewGuid(),
            AccountId = owner,
            ItemId = "equipment",
            IsDeleted = true,
            DeletedAt = deletion,
        };

    private static EquipmentLoadoutSlotEntity Slot(Guid instance, DateTime? deletion)
        => new()
        {
            EquipmentLoadoutSlotId = Guid.NewGuid(),
            EquipmentLoadoutId = Guid.NewGuid(),
            EquipmentInstanceId = instance,
            SlotType = "armor",
            IsDeleted = true,
            DeletedAt = deletion,
        };

    private static InventoryEntryEntity InventoryRow(DateTime? deletion)
        => new()
        {
            InventoryEntryId = Guid.NewGuid(),
            InventoryId = Guid.NewGuid(),
            ItemId = "item",
            ItemCategory = "material",
            Quantity = 1,
            IsDeleted = true,
            DeletedAt = deletion,
        };

    private static PetInstanceEntity Pet(Guid owner, DateTime? deletion)
        => new()
        {
            InstanceId = Guid.NewGuid(),
            AccountId = owner,
            SpeciesId = "test_pet",
            ItemId = "test_pet",
            IsDeleted = true,
            DeletedAt = deletion,
        };

    private static WebLoginChallengeEntity Challenge(DateTime expires)
        => new()
        {
            ChallengeId = Guid.NewGuid(),
            LoginCodeHash = Guid.NewGuid().ToString("N"),
            IssuedAt = expires.AddMinutes(-1),
            ExpiresAt = expires,
        };

    private static PlayerMailDeliveryEntity Delivery(Guid owner, string key, string payload)
        => new()
        {
            AccountId = owner,
            PlayerMailDeliveryId = Guid.NewGuid(),
            MailId = key,
            PayloadJson = payload,
        };

    private static string MailPayload(string id, Guid item, DateTime? publishTo)
        => JsonSerializer.Serialize(new MailResponse
        {
            SchemaVersion = 1,
            Id = id,
            Icon = "book",
            Title = id,
            Body = id,
            PublishFrom = Old.AddDays(-1),
            PublishTo = publishTo,
            Rewards = [new MailRewardResponse { ItemId = "equipment", Category = "equipment", Amount = 1, InstanceId = item }],
        });
}
