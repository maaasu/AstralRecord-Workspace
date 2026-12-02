using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public class EquipmentNexusOperationRepositoryTests
{
    [Fact]
    public async Task RegisterAndUnregister_ReturnsSameBookAndReplaysWithoutApplyingAgain()
    {
        await using var fixture = await Fixture.CreateAsync();
        var scripture = await fixture.AddScriptureAsync(1, "morgras");
        var book = await fixture.AddEquipmentAsync("book_a", 2);
        var register = fixture.Request("REGISTER", scripture.Id, book.Id);

        var registered = await fixture.Operations.ExecuteAsync(register);
        Assert.Equal("SUCCESS", registered.Result);
        Assert.Equal(book.Id, Assert.Single(registered.Equipment!.NexusRegisteredBooks).EquipmentInstanceId);
        Assert.Equal(book.EntryId, Assert.Single(registered.InventorySnapshot!.CoveredEntryIds));
        Assert.Empty(registered.InventorySnapshot.Entries);
        Assert.False(await new EquipmentRepository(fixture.Db).SoftDeleteInstanceAsync(book.Id));
        Assert.False(await new EquipmentRepository(fixture.Db).SoftDeleteInstanceAsync(scripture.Id));

        await fixture.AddEquipmentAsync("book_b", 2);
        var occupied = await fixture.Operations.ExecuteAsync(fixture.Request("UNREGISTER", scripture.Id, book.Id));
        Assert.Equal("INVENTORY_FULL", occupied.Result);
        Assert.Equal(book.Id, Assert.Single(occupied.Equipment!.NexusRegisteredBooks).EquipmentInstanceId);

        var unregister = fixture.Request("UNREGISTER", scripture.Id, book.Id, returnSlotIndex: 3);
        var returned = await fixture.Operations.ExecuteAsync(unregister);
        Assert.Equal("SUCCESS", returned.Result);
        Assert.Empty(returned.Equipment!.NexusRegisteredBooks);
        var returnedEntry = Assert.Single(returned.InventorySnapshot!.Entries);
        Assert.Equal(book.Id, returnedEntry.InstanceId);
        Assert.Equal(3, returnedEntry.SlotIndex);

        var replay = await fixture.Operations.ExecuteAsync(register);
        Assert.Equal("SUCCESS", replay.Result);
        Assert.Empty(replay.Equipment!.NexusRegisteredBooks);
        var retry = await fixture.Operations.FindAsync(unregister.OperationId, fixture.AccountId);
        Assert.Equal(book.Id, Assert.Single(retry!.InventorySnapshot!.Entries).InstanceId);
        Assert.Equal(1, await fixture.Db.InventoryEntries.CountAsync(entry => !entry.IsDeleted && entry.InstanceId == book.Id));

        var conflict = await fixture.Operations.ExecuteAsync(fixture.Request("UNREGISTER", scripture.Id, book.Id, register.OperationId));
        Assert.Equal("OPERATION_CONFLICT", conflict.Result);
        Assert.Equal(3, await fixture.Db.EquipmentNexusOperations.CountAsync());
    }

    [Fact]
    public async Task Fuse_CombinesDisjointOriginsAndRegisteredBooksAndConsumesOnce()
    {
        await using var fixture = await Fixture.CreateAsync();
        var scripture = await fixture.AddScriptureAsync(1, "morgras");
        var material = await fixture.AddScriptureAsync(2, "test_a", "test_b");
        var firstBook = await fixture.AddEquipmentAsync("book_a", 3);
        var secondBook = await fixture.AddEquipmentAsync("book_b", 4);
        var orbEntryId = await fixture.AddOrbAsync(4, 2, storage: true);
        var tokenEntryId = await fixture.AddOrbRemoteAccessTokenAsync();
        Assert.Equal("SUCCESS", (await fixture.Operations.ExecuteAsync(fixture.Request("REGISTER", scripture.Id, firstBook.Id))).Result);
        Assert.Equal("SUCCESS", (await fixture.Operations.ExecuteAsync(fixture.Request("REGISTER", material.Id, secondBook.Id))).Result);
        var fuse = fixture.Request("FUSE", scripture.Id, material.Id);

        var fused = await fixture.Operations.ExecuteAsync(fuse);
        Assert.Equal("SUCCESS", fused.Result);
        Assert.True(fused.PaymentConsumed);
        Assert.Equal(new[] { "morgras", "test_a", "test_b" }, fused.Equipment!.NexusOrigins);
        Assert.Equal(new[] { firstBook.Id, secondBook.Id }, fused.Equipment.NexusRegisteredBooks.Select(book => book.EquipmentInstanceId));
        Assert.Contains(material.EntryId, fused.InventorySnapshot!.CoveredEntryIds);
        Assert.Equal(orbEntryId, Assert.Single(fused.InventorySnapshot.Entries).InventoryEntryId);
        Assert.Equal(1, fused.InventorySnapshot.Entries[0].Quantity);
        Assert.True(await fixture.Db.EquipmentInstances.AnyAsync(row => row.EquipmentInstanceId == material.Id && row.IsDeleted));

        Assert.True((await fixture.Operations.ExecuteAsync(fuse)).PaymentConsumed);
        Assert.Equal(1, await fixture.Db.InventoryEntries.Where(row => row.InventoryEntryId == orbEntryId).Select(row => row.Quantity).SingleAsync());
        Assert.True(await fixture.Db.InventoryEntries.AnyAsync(row => row.InventoryEntryId == tokenEntryId
            && !row.IsDeleted && row.Quantity == 1));
    }

    [Fact]
    public async Task Fuse_RejectsStoredOrbWithoutRemoteAccessToken()
    {
        await using var fixture = await Fixture.CreateAsync();
        var target = await fixture.AddScriptureAsync(1, "morgras");
        var material = await fixture.AddScriptureAsync(2, "test_a");
        var orb = await fixture.AddOrbAsync(1, 1, storage: true);

        var result = await fixture.Operations.ExecuteAsync(fixture.Request("FUSE", target.Id, material.Id));

        Assert.Equal("PAYMENT_UNAVAILABLE", result.Result);
        Assert.False(result.PaymentConsumed);
        Assert.Equal("morgras", Assert.Single(result.Equipment!.NexusOrigins));
        Assert.Equal(2, await fixture.Db.InventoryEntries.CountAsync(entry =>
            !entry.IsDeleted && (entry.InventoryEntryId == orb || entry.InventoryEntryId == material.EntryId)));
    }

    [Theory]
    [InlineData(true, "DUPLICATE_ORIGIN")]
    [InlineData(false, "DUPLICATE_SKILL")]
    public async Task Fuse_RejectsOverlapWithoutConsumingOrMovingEitherInput(bool duplicateOrigin, string code)
    {
        await using var fixture = await Fixture.CreateAsync();
        var target = await fixture.AddScriptureAsync(1, "morgras");
        var material = await fixture.AddScriptureAsync(2, duplicateOrigin ? "morgras" : "test_a");
        var first = await fixture.AddEquipmentAsync("book_a", 3);
        var second = await fixture.AddEquipmentAsync("book_a", 4);
        var orb = await fixture.AddOrbAsync(5, 1);
        await fixture.Operations.ExecuteAsync(fixture.Request("REGISTER", target.Id, first.Id));
        await fixture.Operations.ExecuteAsync(fixture.Request("REGISTER", material.Id, second.Id));

        var result = await fixture.Operations.ExecuteAsync(fixture.Request("FUSE", target.Id, material.Id));
        Assert.Equal(code, result.Result);
        Assert.False(result.PaymentConsumed);
        Assert.Empty(result.InventorySnapshot!.CoveredEntryIds);
        Assert.Equal(first.Id, Assert.Single(result.Equipment!.NexusRegisteredBooks).EquipmentInstanceId);
        Assert.True(await fixture.Db.EquipmentNexusRegistrations.AnyAsync(row => row.NexusInstanceId == material.Id && row.BookInstanceId == second.Id));
        Assert.Equal(2, await fixture.Db.InventoryEntries.CountAsync(entry =>
            !entry.IsDeleted && (entry.InventoryEntryId == orb || entry.InventoryEntryId == material.EntryId)));
    }

    private sealed class Fixture(SqliteConnection connection, AstralRecordDbContext db, Guid accountId, Guid bagId)
        : IAsyncDisposable
    {
        private static readonly DateTime Now = DateTime.UtcNow;
        public AstralRecordDbContext Db { get; } = db;
        public Guid AccountId { get; } = accountId;
        public EquipmentNexusOperationRepository Operations { get; } =
            new(db, new BookMasters(), new EquipmentRepository(db));

        public static async Task<Fixture> CreateAsync()
        {
            var connection = new SqliteConnection("Data Source=:memory:");
            await connection.OpenAsync();
            var db = new AstralRecordDbContext(new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(connection).Options);
            await db.Database.EnsureCreatedAsync();
            var account = Guid.NewGuid();
            var bag = Guid.NewGuid();
            var user = Guid.NewGuid();
            db.Users.Add(new UserEntity { Uuid = user, Mcid = "fixture", CreatedAt = Now, UpdatedAt = Now });
            db.Accounts.Add(new AccountEntity { Uuid = account, UserId = user, AccountName = "fixture", CreatedAt = Now, UpdatedAt = Now });
            db.Inventories.Add(new InventoryEntity
            {
                InventoryId = bag, AccountId = account, InventoryType = "BAG", IsEnabled = true,
                CreatedAt = Now, UpdatedAt = Now, CreatedBy = account, UpdatedBy = account,
            });
            await db.SaveChangesAsync();
            return new Fixture(connection, db, account, bag);
        }

        public EquipmentNexusOperationRequest Request(
            string operation, Guid target, Guid book, Guid? operationId = null, int returnSlotIndex = 2) => new()
        {
            OperationId = operationId ?? Guid.NewGuid(), OperationType = operation, AccountId = AccountId,
            EquipmentInstanceId = target, BookInstanceId = book,
            ReturnInventoryId = operation == "UNREGISTER" ? bagId : null,
            ReturnSlotIndex = operation == "UNREGISTER" ? returnSlotIndex : null,
        };

        public Task<(Guid Id, Guid EntryId)> AddScriptureAsync(int slot, params string[] origins) =>
            AddEquipmentAsync("20a00474", slot, JsonSerializer.Serialize(origins));

        public async Task<(Guid Id, Guid EntryId)> AddEquipmentAsync(string itemId, int slot, string? origins = null)
        {
            var id = Guid.NewGuid();
            Db.EquipmentInstances.Add(new EquipmentInstanceEntity
            {
                EquipmentInstanceId = id, AccountId = AccountId, ItemId = itemId, NexusOriginsJson = origins,
                CreatedAt = Now, UpdatedAt = Now, CreatedBy = AccountId, UpdatedBy = AccountId,
            });
            var entry = AddEntry(itemId, "equipment", slot, 1, id);
            await Db.SaveChangesAsync();
            return (id, entry.InventoryEntryId);
        }

        public async Task<Guid> AddOrbAsync(int slot, long quantity, bool storage = false)
        {
            Guid? inventoryId = null;
            if (storage)
            {
                inventoryId = Guid.NewGuid();
                Db.Inventories.Add(new InventoryEntity
                {
                    InventoryId = inventoryId.Value, AccountId = AccountId, InventoryType = "STORAGE", IsEnabled = true,
                    CreatedAt = Now, UpdatedAt = Now, CreatedBy = AccountId, UpdatedBy = AccountId,
                });
            }
            var entry = AddEntry("40a00044", "orb", slot, quantity, inventoryId: inventoryId);
            await Db.SaveChangesAsync();
            return entry.InventoryEntryId;
        }

        public async Task<Guid> AddOrbRemoteAccessTokenAsync()
        {
            var currency = Guid.NewGuid();
            Db.Inventories.Add(new InventoryEntity
            {
                InventoryId = currency, AccountId = AccountId, InventoryType = "CURRENCY", IsEnabled = true,
                CreatedAt = Now, UpdatedAt = Now, CreatedBy = AccountId, UpdatedBy = AccountId,
            });
            var entry = AddEntry("99a00023", "currency", null, 1, inventoryId: currency);
            await Db.SaveChangesAsync();
            return entry.InventoryEntryId;
        }

        private InventoryEntryEntity AddEntry(string itemId, string category, int? slot, long quantity,
            Guid? instanceId = null, Guid? inventoryId = null)
        {
            var entry = new InventoryEntryEntity
            {
                InventoryEntryId = Guid.NewGuid(), InventoryId = inventoryId ?? bagId, SlotIndex = slot, ItemId = itemId,
                ItemCategory = category, Quantity = quantity, InstanceId = instanceId,
                InstanceType = instanceId.HasValue ? "EQUIPMENT" : null,
                CreatedAt = Now, UpdatedAt = Now, CreatedBy = AccountId, UpdatedBy = AccountId,
            };
            Db.InventoryEntries.Add(entry);
            return entry;
        }

        public async ValueTask DisposeAsync()
        {
            await Db.DisposeAsync();
            await connection.DisposeAsync();
        }
    }

    private sealed class BookMasters : IItemRepository
    {
        public IReadOnlyList<ItemSummaryResponse> GetAllSummaries() => [];
        public ItemResponse? GetById(string itemId) => itemId is "book_a" or "book_b"
            ? new ItemResponse
            {
                SchemaVersion = 1, Id = itemId, Category = "equipment", Name = itemId,
                Icon = "BOOK", Rarity = "COMMON",
                Equipment = new ItemEquipmentResponse { Slot = "SKILLBOOK", UsableSkills = [$"skill:{itemId}"] },
            }
            : null;
    }
}
