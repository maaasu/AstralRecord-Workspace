using System.Data;
using System.Security.Cryptography;
using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Services;
using AstralRecordApi.Utilities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public sealed class EquipmentNexusOperationRepository(
    AstralRecordDbContext dbContext,
    IItemRepository itemRepository,
    IEquipmentRepository equipmentRepository) : IEquipmentNexusOperationRepository
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    public Task<EquipmentNexusOperationResponse> ExecuteAsync(EquipmentNexusOperationRequest request)
    {
        var requestHash = Convert.ToHexString(SHA256.HashData(JsonSerializer.SerializeToUtf8Bytes(request)));
        return dbContext.Database.CreateExecutionStrategy().ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            var blocked = await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [request.AccountId]);
            var account = blocked ? null : await LockAccountAsync(request.AccountId);
            var receipt = await FindReceiptForUpdateAsync(request.OperationId);
            if (receipt is not null)
            {
                if (receipt.AccountId != request.AccountId || receipt.RequestHash != requestHash)
                    return Result(request, "OPERATION_CONFLICT");
                var replay = await ReadResultAsync(receipt);
                await transaction.CommitAsync();
                return replay;
            }
            if (blocked)
                return Result(request, "OPERATION_CONFLICT");
            if (account is null || account.IsDeleted)
                return Result(request, "NOT_ELIGIBLE");

            var now = DateTime.UtcNow;
            var result = await ApplyAsync(request, now);
            receipt = new EquipmentNexusOperationEntity
            {
                OperationId = request.OperationId,
                AccountId = request.AccountId,
                EquipmentInstanceId = request.EquipmentInstanceId,
                RequestHash = requestHash,
                ResultPayloadJson = JsonSerializer.Serialize(result, JsonOptions),
                CreatedAt = now,
            };
            dbContext.EquipmentNexusOperations.Add(receipt);
            await dbContext.SaveChangesAsync();
            var response = await ReadResultAsync(receipt);
            await transaction.CommitAsync();
            return response;
        });
    }

    public Task<EquipmentNexusOperationResponse?> FindAsync(Guid operationId, Guid accountId) =>
        dbContext.Database.CreateExecutionStrategy().ExecuteAsync(async () =>
        {
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            var receipt = await dbContext.EquipmentNexusOperations.AsNoTracking()
                .SingleOrDefaultAsync(row => row.OperationId == operationId && row.AccountId == accountId);
            var response = receipt is null ? null : await ReadResultAsync(receipt);
            await transaction.CommitAsync();
            return response;
        });

    private async Task<EquipmentNexusOperationResponse> ApplyAsync(EquipmentNexusOperationRequest request, DateTime now)
    {
        var ids = new[] { request.EquipmentInstanceId, request.BookInstanceId };
        var instances = await PlayerStateUpdateLocks.EquipmentAsync(dbContext, ids, ids);
        if (instances is null
            || !instances.TryGetValue(request.EquipmentInstanceId, out var target)
            || !instances.TryGetValue(request.BookInstanceId, out var book)
            || target.IsDeleted || book.IsDeleted
            || target.AccountId != request.AccountId || book.AccountId != request.AccountId
            || !NexusScripture.IsScripture(target.ItemId))
            return Result(request, "NOT_ELIGIBLE");

        var inventories = await QueryNormalInventories(request.AccountId).ToListAsync();
        var types = inventories.ToDictionary(inventory => inventory.InventoryId, inventory => inventory.InventoryType);
        var inventoryIds = types.Keys.ToArray();
        var entries = InventoryEntryConsumptionOrder.OrderNormalEntries(
            await dbContext.InventoryEntries.Where(entry => inventoryIds.Contains(entry.InventoryId) && !entry.IsDeleted)
                .ToListAsync(), types);
        var targetEntry = FindEquipmentEntry(entries, target.EquipmentInstanceId);
        var bookEntry = FindEquipmentEntry(entries, book.EquipmentInstanceId);
        if (targetEntry is null || await IsInLoadoutAsync(target.EquipmentInstanceId)
            || (request.OperationType != "UNREGISTER"
                && (bookEntry is null || await IsInLoadoutAsync(book.EquipmentInstanceId))))
            return Result(request, "NOT_ELIGIBLE");

        var origins = NexusScripture.ReadOrigins(target.NexusOriginsJson);
        if (origins.Length is < 1 or > NexusScripture.MaximumOrigins)
            return Result(request, "NOT_ELIGIBLE");
        var registration = await dbContext.EquipmentNexusRegistrations
            .Where(row => row.NexusInstanceId == target.EquipmentInstanceId)
            .OrderBy(row => row.Position)
            .ToListAsync();

        var result = request.OperationType switch
        {
            "REGISTER" => await RegisterAsync(request, book, bookEntry!, registration, origins.Length, now),
            "UNREGISTER" => Unregister(request, book, registration, inventories, entries, now),
            "FUSE" => await FuseAsync(request, target, book, bookEntry!, registration, origins, entries, now),
            _ => Result(request, "NOT_ELIGIBLE"),
        };
        if (result.Result == "SUCCESS")
            Touch(target, request.AccountId, now);
        return result;
    }

    private async Task<EquipmentNexusOperationResponse> RegisterAsync(
        EquipmentNexusOperationRequest request, EquipmentInstanceEntity book, InventoryEntryEntity bookEntry,
        IReadOnlyList<EquipmentNexusRegistrationEntity> registration, int capacity, DateTime now)
    {
        var skill = ResolveSkill(book.ItemId);
        if (skill is null || await dbContext.EquipmentNexusRegistrations.AnyAsync(row =>
                row.BookInstanceId == book.EquipmentInstanceId))
            return Result(request, "NOT_ELIGIBLE");
        if (registration.Count >= capacity)
            return Result(request, "CAPACITY_FULL");
        var currentSkills = await ResolveRegisteredSkillsAsync(registration);
        if (currentSkills.Contains(skill))
            return Result(request, "DUPLICATE_SKILL");

        dbContext.EquipmentNexusRegistrations.Add(new EquipmentNexusRegistrationEntity
        {
            NexusInstanceId = request.EquipmentInstanceId,
            BookInstanceId = book.EquipmentInstanceId,
            Position = Enumerable.Range(0, capacity).First(position => registration.All(row => row.Position != position)),
        });
        DecrementEntry(bookEntry, request.AccountId, now);
        return Result(request, "SUCCESS", [bookEntry.InventoryEntryId]);
    }

    private EquipmentNexusOperationResponse Unregister(
        EquipmentNexusOperationRequest request, EquipmentInstanceEntity book,
        IReadOnlyList<EquipmentNexusRegistrationEntity> registration, IReadOnlyList<InventoryEntity> inventories,
        IReadOnlyList<InventoryEntryEntity> entries, DateTime now)
    {
        var row = registration.SingleOrDefault(candidate => candidate.BookInstanceId == book.EquipmentInstanceId);
        if (row is null)
            return Result(request, "NOT_ELIGIBLE");
        // BAG の実効容量はゲーム内ステータスに依存する。Plugin が予約した論理枠を使う。
        var inventory = inventories.SingleOrDefault(candidate =>
            candidate.InventoryId == request.ReturnInventoryId && candidate.InventoryType == "BAG");
        if (inventory is null || request.ReturnSlotIndex is not int slot || slot < 1
            || (inventory.SlotCapacity.HasValue && slot > inventory.SlotCapacity.Value)
            || entries.Any(entry => entry.InventoryId == inventory.InventoryId && entry.SlotIndex == slot))
            return Result(request, "INVENTORY_FULL");

        var entryId = Guid.NewGuid();
        dbContext.InventoryEntries.Add(new InventoryEntryEntity
        {
            InventoryEntryId = entryId, InventoryId = inventory.InventoryId, SlotIndex = slot,
            ItemCategory = "equipment", ItemId = book.ItemId, InstanceType = "EQUIPMENT",
            InstanceId = book.EquipmentInstanceId, Quantity = 1,
            CreatedAt = now, UpdatedAt = now, CreatedBy = request.AccountId, UpdatedBy = request.AccountId,
        });
        dbContext.EquipmentNexusRegistrations.Remove(row);
        return Result(request, "SUCCESS", [entryId]);
    }

    private async Task<EquipmentNexusOperationResponse> FuseAsync(
        EquipmentNexusOperationRequest request, EquipmentInstanceEntity target, EquipmentInstanceEntity book,
        InventoryEntryEntity bookEntry, IReadOnlyList<EquipmentNexusRegistrationEntity> registration,
        string[] origins, IReadOnlyList<InventoryEntryEntity> entries, DateTime now)
    {
        var materialOrigins = NexusScripture.ReadOrigins(book.NexusOriginsJson);
        if (!NexusScripture.IsScripture(book.ItemId) || book.IsProtected || materialOrigins.Length == 0)
            return Result(request, "NOT_ELIGIBLE");
        if (origins.Intersect(materialOrigins, StringComparer.Ordinal).Any())
            return Result(request, "DUPLICATE_ORIGIN");
        var combined = origins.Concat(materialOrigins).ToArray();
        var combinedJson = JsonSerializer.Serialize(combined);
        if (combined.Length > NexusScripture.MaximumOrigins || combinedJson.Length > NexusScripture.MaxOriginsJsonLength)
            return Result(request, "CAPACITY_FULL");

        var incoming = await dbContext.EquipmentNexusRegistrations
            .Where(row => row.NexusInstanceId == book.EquipmentInstanceId)
            .OrderBy(row => row.Position).ToListAsync();
        if (registration.Count + incoming.Count > combined.Length)
            return Result(request, "CAPACITY_FULL");
        var occupiedSkills = await ResolveRegisteredSkillsAsync(registration);
        if (occupiedSkills.Overlaps(await ResolveRegisteredSkillsAsync(incoming)))
            return Result(request, "DUPLICATE_SKILL");

        var orb = entries.FirstOrDefault(IsNexusOrb) ?? await FindStoredNexusOrbAsync(request.AccountId);
        if (orb is null)
            return Result(request, "PAYMENT_UNAVAILABLE");

        var freePositions = Enumerable.Range(0, combined.Length)
            .Where(position => registration.All(row => row.Position != position)).ToArray();
        for (var index = 0; index < incoming.Count; index++)
        {
            incoming[index].NexusInstanceId = target.EquipmentInstanceId;
            incoming[index].Position = freePositions[index];
        }
        target.NexusOriginsJson = combinedJson;
        DecrementEntry(bookEntry, request.AccountId, now);
        DecrementEntry(orb, request.AccountId, now);
        book.IsDeleted = true;
        book.DeletedAt = now;
        Touch(book, request.AccountId, now);
        await ItemInstanceReferences.StampDeletedLoadoutSlotsAsync(dbContext, [book.EquipmentInstanceId], now);
        return Result(request, "SUCCESS", [bookEntry.InventoryEntryId, orb.InventoryEntryId], paymentConsumed: true);
    }

    private async Task<HashSet<string>> ResolveRegisteredSkillsAsync(
        IReadOnlyList<EquipmentNexusRegistrationEntity> registration)
    {
        if (registration.Count == 0)
            return new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        var ids = registration.Select(row => row.BookInstanceId).ToArray();
        var itemIds = await dbContext.EquipmentInstances.Where(instance => ids.Contains(instance.EquipmentInstanceId))
            .Select(instance => instance.ItemId).ToListAsync();
        return itemIds.Select(ResolveSkill).OfType<string>().ToHashSet(StringComparer.OrdinalIgnoreCase);
    }

    private string? ResolveSkill(string itemId)
    {
        if (NexusScripture.IsScripture(itemId))
            return null;
        var equipment = itemRepository.GetById(itemId)?.Equipment;
        if (equipment is null || !HasId(equipment.Slot, "SKILLBOOK") || equipment.UsableSkills.Count != 1)
            return null;
        const string prefix = "skill:";
        var skill = equipment.UsableSkills[0]?.Trim();
        return skill?.StartsWith(prefix, StringComparison.OrdinalIgnoreCase) == true && skill.Length > prefix.Length
            ? skill[prefix.Length..]
            : null;
    }

    private async Task<InventoryEntryEntity?> FindStoredNexusOrbAsync(Guid accountId)
    {
        if (!await new OrbStorageDestination(dbContext).HasRemoteAccessAsync(accountId))
            return null;

        var storedOrbs = await (from entry in dbContext.InventoryEntries
                                join inventory in dbContext.Inventories on entry.InventoryId equals inventory.InventoryId
                                where inventory.AccountId == accountId && inventory.InventoryProfile == "GAME"
                                    && inventory.InventoryType == "STORAGE" && inventory.IsEnabled && !inventory.IsDeleted
                                    && !entry.IsDeleted && entry.ItemId == NexusScripture.OrbItemId && entry.InstanceId == null
                                orderby entry.SlotIndex descending, entry.InventoryEntryId
                                select entry).ToListAsync();
        return storedOrbs.FirstOrDefault(IsNexusOrb);
    }

    private static bool IsNexusOrb(InventoryEntryEntity entry) =>
        entry.Quantity > 0 && entry.InstanceId is null && string.IsNullOrWhiteSpace(entry.InstanceType)
        && HasId(entry.ItemCategory, "ORB") && HasId(entry.ItemId, NexusScripture.OrbItemId);

    private Task<bool> IsInLoadoutAsync(Guid instanceId) =>
        dbContext.EquipmentLoadoutSlots.AnyAsync(slot => slot.EquipmentInstanceId == instanceId && !slot.IsDeleted);

    private async Task<EquipmentNexusOperationResponse> ReadResultAsync(EquipmentNexusOperationEntity receipt)
    {
        var stored = JsonSerializer.Deserialize<EquipmentNexusOperationResponse>(receipt.ResultPayloadJson, JsonOptions)!;
        var current = await dbContext.EquipmentInstances.AsNoTracking().SingleOrDefaultAsync(instance =>
            instance.EquipmentInstanceId == receipt.EquipmentInstanceId
            && instance.AccountId == receipt.AccountId && !instance.IsDeleted);
        var instanceId = receipt.EquipmentInstanceId;
        var available = current is not null
            && (await QueryNormalInventories(receipt.AccountId).AnyAsync(inventory =>
                    dbContext.InventoryEntries.Any(entry => entry.InventoryId == inventory.InventoryId
                        && entry.InstanceId == instanceId && !entry.IsDeleted))
                || await dbContext.EquipmentLoadoutSlots.AnyAsync(slot => slot.EquipmentInstanceId == instanceId
                    && !slot.IsDeleted && dbContext.EquipmentLoadouts.Any(loadout =>
                        loadout.EquipmentLoadoutId == slot.EquipmentLoadoutId && loadout.AccountId == receipt.AccountId
                        && loadout.LoadoutProfile == "GAME" && loadout.IsActive && !loadout.IsDeleted)));
        var snapshot = await InventoryOperationSnapshotReader.ReadAsync(
            dbContext, receipt.AccountId, stored.AffectedInventoryEntryIds);
        return new EquipmentNexusOperationResponse
        {
            OperationId = stored.OperationId, OperationType = stored.OperationType, Result = stored.Result,
            Equipment = available ? await ReadEquipmentResponseAsync(current!) : null,
            TargetAvailable = available, AffectedInventoryEntryIds = stored.AffectedInventoryEntryIds,
            InventorySnapshot = snapshot, PaymentConsumed = stored.PaymentConsumed,
        };
    }

    private async Task<EquipmentInstanceResponse> ReadEquipmentResponseAsync(EquipmentInstanceEntity instance)
    {
        var stats = await equipmentRepository.FindStatRollsAsync(instance.EquipmentInstanceId);
        var enchants = await equipmentRepository.FindEnchantsAsync(instance.EquipmentInstanceId);
        var runes = await equipmentRepository.FindRunesAsync(instance.EquipmentInstanceId);
        var registeredBooks = await equipmentRepository.FindNexusRegisteredBooksAsync(instance);
        return EquipmentService.MapToResponse(instance, stats, enchants, runes, registeredBooks);
    }

    private IQueryable<InventoryEntity> QueryNormalInventories(Guid accountId) =>
        dbContext.Inventories.Where(inventory => inventory.AccountId == accountId && inventory.IsEnabled
            && !inventory.IsDeleted && inventory.InventoryProfile == "GAME"
            && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR"));

    private Task<AccountEntity?> LockAccountAsync(Guid accountId) =>
        dbContext.Database.IsSqlServer()
            ? dbContext.Accounts.FromSqlInterpolated($"""
                SELECT * FROM [dbo].[account] WITH (UPDLOCK, HOLDLOCK) WHERE [uuid] = {accountId}
                """).SingleOrDefaultAsync()
            : dbContext.Accounts.SingleOrDefaultAsync(account => account.Uuid == accountId);

    private Task<EquipmentNexusOperationEntity?> FindReceiptForUpdateAsync(Guid operationId) =>
        dbContext.Database.IsSqlServer()
            ? dbContext.EquipmentNexusOperations.FromSqlInterpolated($"""
                SELECT * FROM [dbo].[equipment_nexus_operation] WITH (UPDLOCK, HOLDLOCK)
                WHERE [operation_id] = {operationId}
                """).SingleOrDefaultAsync()
            : dbContext.EquipmentNexusOperations.SingleOrDefaultAsync(receipt => receipt.OperationId == operationId);

    private static InventoryEntryEntity? FindEquipmentEntry(IEnumerable<InventoryEntryEntity> entries, Guid instanceId) =>
        entries.FirstOrDefault(entry => entry.InstanceId == instanceId && entry.Quantity == 1
            && HasId(entry.InstanceType, "EQUIPMENT") && HasId(entry.ItemCategory, "EQUIPMENT"));

    private static void DecrementEntry(InventoryEntryEntity entry, Guid accountId, DateTime now)
    {
        if (entry.Quantity == 1)
        {
            entry.IsDeleted = true;
            entry.DeletedAt = now;
        }
        else
            entry.Quantity--;
        entry.UpdatedAt = EquipmentRepository.AdvanceParentUpdatedAt(entry.UpdatedAt, now);
        entry.UpdatedBy = accountId;
    }

    private static void Touch(EquipmentInstanceEntity instance, Guid accountId, DateTime now)
    {
        instance.UpdatedAt = EquipmentRepository.AdvanceParentUpdatedAt(instance.UpdatedAt, now);
        instance.UpdatedBy = accountId;
    }

    private static bool HasId(string? value, string expected) =>
        string.Equals(value?.Trim(), expected, StringComparison.OrdinalIgnoreCase);

    private static EquipmentNexusOperationResponse Result(
        EquipmentNexusOperationRequest request, string result, IReadOnlyList<Guid>? affected = null,
        bool paymentConsumed = false) => new()
    {
        OperationId = request.OperationId, OperationType = request.OperationType, Result = result,
        AffectedInventoryEntryIds = affected ?? [], PaymentConsumed = paymentConsumed,
    };
}
