using System.Data;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using Microsoft.Data.SqlClient;
using Microsoft.EntityFrameworkCore;
using AstralRecordApi.Utilities;

namespace AstralRecordApi.Repositories;

public class InventoryRepository(AstralRecordDbContext dbContext) : IInventoryRepository
{
    private const int PetEquipSlotIndex = 7;
    public async Task<IReadOnlyList<InventoryResponse>> GetByAccountIdAsync(Guid accountId)
    {
        var inventories = await dbContext.Inventories
            .AsNoTracking()
            .Where(x => x.AccountId == accountId && !x.IsDeleted)
            .OrderBy(x => x.InventoryType)
            .ToListAsync();

        return inventories.Select(MapInventory).ToList();
    }

    public async Task<InventoryResponse?> GetByIdAsync(Guid inventoryId)
    {
        var inventory = await dbContext.Inventories
            .AsNoTracking()
            .FirstOrDefaultAsync(x => x.InventoryId == inventoryId && !x.IsDeleted);

        return inventory is null ? null : MapInventory(inventory);
    }

    public async Task<InventoryResponse> CreateAsync(InventoryCreateRequest request)
    {
        return await GuardedWriteAsync(request.AccountId, () => CreateCoreAsync(request));
    }

    private async Task<InventoryResponse> CreateCoreAsync(InventoryCreateRequest request)
    {
        var existing = await FindExistingInventoryAsync(request);
        if (existing is not null)
            return MapInventory(existing);

        var now = DateTime.UtcNow;
        var entity = new InventoryEntity
        {
            InventoryId = Guid.NewGuid(),
            AccountId = request.AccountId,
            InventoryType = request.InventoryType,
            InventoryProfile = request.InventoryProfile,
            SlotCapacity = request.SlotCapacity,
            IsEnabled = request.IsEnabled ?? true,
            MetadataJson = request.MetadataJson,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = request.CreatedBy,
            UpdatedBy = request.CreatedBy,
            IsDeleted = false,
        };

        await dbContext.Inventories.AddAsync(entity);
        try
        {
            await dbContext.SaveChangesAsync();
        }
        catch (DbUpdateException)
        {
            dbContext.Entry(entity).State = EntityState.Detached;
            existing = await FindExistingInventoryAsync(request);
            if (existing is not null)
                return MapInventory(existing);

            throw;
        }

        return MapInventory(entity);
    }

    private async Task<InventoryEntity?> FindExistingInventoryAsync(InventoryCreateRequest request)
    {
        return await dbContext.Inventories
            .AsNoTracking()
            .FirstOrDefaultAsync(x =>
                x.AccountId == request.AccountId
                && x.InventoryType == request.InventoryType
                && x.InventoryProfile == request.InventoryProfile
                && !x.IsDeleted);
    }

    public async Task<InventoryResponse?> UpdateAsync(Guid inventoryId, InventoryUpdateRequest request)
    {
        var owner = await FindInventoryAccountIdAsync(inventoryId);
        return owner.HasValue
            ? await GuardedWriteAsync(owner.Value, () => UpdateCoreAsync(inventoryId, request))
            : null;
    }

    private async Task<InventoryResponse?> UpdateCoreAsync(Guid inventoryId, InventoryUpdateRequest request)
    {
        var entity = await dbContext.Inventories
            .FirstOrDefaultAsync(x => x.InventoryId == inventoryId && !x.IsDeleted);

        if (entity is null)
            return null;

        var containsSelectedPet = await ContainsSelectedPetEquipmentEntryAsync(entity);
        if (containsSelectedPet && (request.IsEnabled == false
            || !string.IsNullOrWhiteSpace(request.InventoryProfile) && request.InventoryProfile != "GAME"
            || (request.SlotCapacity ?? entity.SlotCapacity) is null or < PetEquipSlotIndex))
            return null;

        // A metadata-only update omits slotCapacity; keep slot 7 while its selected PET occupies it.
        entity.SlotCapacity = containsSelectedPet ? request.SlotCapacity ?? entity.SlotCapacity : request.SlotCapacity;

        if (request.IsEnabled.HasValue)
            entity.IsEnabled = request.IsEnabled.Value;

        if (!string.IsNullOrWhiteSpace(request.InventoryProfile))
            entity.InventoryProfile = request.InventoryProfile;

        entity.MetadataJson = request.MetadataJson;
        entity.UpdatedAt = AdvanceUpdatedAt(entity.UpdatedAt, DateTime.UtcNow);
        entity.UpdatedBy = request.UpdatedBy;

        await dbContext.SaveChangesAsync();

        return MapInventory(entity);
    }

    public async Task<IReadOnlyList<InventoryEntryResponse>> GetEntriesByInventoryIdAsync(Guid inventoryId)
    {
        var entries = await dbContext.InventoryEntries
            .AsNoTracking()
            .Where(x => x.InventoryId == inventoryId && !x.IsDeleted)
            .OrderBy(x => x.SlotIndex.HasValue ? 0 : 1)
            .ThenBy(x => x.SlotIndex)
            .ThenBy(x => x.ItemId)
            .ToListAsync();

        return entries.Select(MapEntry).ToList();
    }

    public async Task<InventoryEntryResponse?> GetEntryByIdAsync(Guid inventoryEntryId)
    {
        var entry = await dbContext.InventoryEntries
            .AsNoTracking()
            .FirstOrDefaultAsync(x => x.InventoryEntryId == inventoryEntryId && !x.IsDeleted);

        return entry is null ? null : MapEntry(entry);
    }

    public async Task<InventoryEntryResponse?> CreateEntryAsync(Guid inventoryId, InventoryEntryCreateRequest request)
    {
        if (PetInstanceAccess.IsPetType(request.InstanceType))
            return await ExecutePetEntryWriteAsync(inventoryId, null, () => CreateEntryCoreAsync(inventoryId, request));
        var owner = await FindInventoryAccountIdAsync(inventoryId);
        return owner.HasValue
            ? await GuardedWriteAsync(owner.Value, () => CreateEntryCoreAsync(inventoryId, request))
            : null;
    }

    private async Task<InventoryEntryResponse?> CreateEntryCoreAsync(Guid inventoryId, InventoryEntryCreateRequest request)
    {
        var inventory = await dbContext.Inventories
            .FirstOrDefaultAsync(x => x.InventoryId == inventoryId && !x.IsDeleted);

        if (inventory is null)
            return null;

        var itemId = await ResolveEntryItemIdAsync(
            request.ItemId,
            request.InstanceType,
            request.InstanceId,
            inventory.AccountId, request.ItemCategory, request.Quantity);
        if (itemId is null)
            return null;

        var now = DateTime.UtcNow;
        var entity = new InventoryEntryEntity
        {
            InventoryEntryId = Guid.NewGuid(),
            InventoryId = inventoryId,
            SlotIndex = request.SlotIndex,
            ItemCategory = request.ItemCategory,
            ItemId = itemId,
            InstanceType = request.InstanceType,
            InstanceId = request.InstanceId,
            Quantity = request.Quantity,
            MetadataJson = request.MetadataJson,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = request.CreatedBy,
            UpdatedBy = request.CreatedBy,
            IsDeleted = false,
        };

        await dbContext.InventoryEntries.AddAsync(entity);
        inventory.UpdatedAt = AdvanceUpdatedAt(inventory.UpdatedAt, now);
        inventory.UpdatedBy = request.CreatedBy;
        await dbContext.SaveChangesAsync();
        // DB の日時精度で確定した版を返し、次回の expectedUpdatedAt と一致させる。
        await dbContext.Entry(entity).ReloadAsync();

        return MapEntry(entity);
    }

    public async Task<InventoryEntryResponse?> UpdateEntryAsync(Guid inventoryEntryId, InventoryEntryUpdateRequest request)
    {
        var current = await dbContext.InventoryEntries.AsNoTracking()
            .Where(e => e.InventoryEntryId == inventoryEntryId && !e.IsDeleted)
            .Select(e => new { e.InventoryId, e.InstanceType }).SingleOrDefaultAsync();
        if (current is null) return null;
        if (PetInstanceAccess.IsPetType(request.InstanceType) || PetInstanceAccess.IsPetType(current.InstanceType))
        {
            return await ExecutePetEntryWriteAsync(current.InventoryId, inventoryEntryId,
                () => UpdateEntryCoreAsync(inventoryEntryId, request));
        }
        var owner = await FindEntryAccountIdAsync(inventoryEntryId);
        return owner.HasValue
            ? await GuardedWriteAsync(owner.Value, () => UpdateEntryCoreAsync(inventoryEntryId, request))
            : null;
    }

    private async Task<InventoryEntryResponse?> UpdateEntryCoreAsync(Guid inventoryEntryId, InventoryEntryUpdateRequest request)
    {
        var entity = await dbContext.InventoryEntries
            .FirstOrDefaultAsync(x => x.InventoryEntryId == inventoryEntryId && !x.IsDeleted);

        if (entity is null)
            return null;

        var inventory = await dbContext.Inventories
            .FirstOrDefaultAsync(inventory => inventory.InventoryId == entity.InventoryId && !inventory.IsDeleted);
        if (inventory is null)
            return null;

        var itemId = await ResolveEntryItemIdAsync(
            request.ItemId,
            request.InstanceType,
            request.InstanceId,
            inventory.AccountId, request.ItemCategory, request.Quantity);
        if (itemId is null)
            return null;
        if (await IsSelectedPetEquipmentEntryAsync(entity, inventory)
            && !PreservesSelectedPetEntry(entity, request.SlotIndex, request.ItemCategory, itemId,
                request.InstanceType, request.InstanceId, request.Quantity))
            return null;

        entity.SlotIndex = request.SlotIndex;
        entity.ItemCategory = request.ItemCategory;
        entity.ItemId = itemId;
        entity.InstanceType = request.InstanceType;
        entity.InstanceId = request.InstanceId;
        entity.Quantity = request.Quantity;
        entity.MetadataJson = request.MetadataJson;
        var now = DateTime.UtcNow;
        entity.UpdatedAt = AdvanceUpdatedAt(entity.UpdatedAt, now);
        entity.UpdatedBy = request.UpdatedBy;
        inventory.UpdatedAt = AdvanceUpdatedAt(inventory.UpdatedAt, now);
        inventory.UpdatedBy = request.UpdatedBy;

        await dbContext.SaveChangesAsync();
        await dbContext.Entry(entity).ReloadAsync();

        return MapEntry(entity);
    }

    public async Task<IReadOnlyList<InventoryEntryResponse>?> ReplaceEntriesAsync(
        Guid inventoryId,
        InventoryEntryReplaceRequest request
    )
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            var inventoryAccountId = await FindInventoryAccountIdAsync(inventoryId);
            if (!inventoryAccountId.HasValue)
                return null;

            await using var transaction = await dbContext.Database
                .BeginTransactionAsync(dbContext.Database.IsSqlServer()
                    ? IsolationLevel.ReadCommitted
                    : IsolationLevel.Serializable);

            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [inventoryAccountId.Value]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");

            if (!await LockAccountForInventoryUpdateAsync(inventoryAccountId.Value))
                return null;

            var inventory = await FindInventoryAndLockAccountInventoriesAsync(inventoryId, inventoryAccountId.Value);

            if (inventory is null)
                return null;

            var resolvedItemIds = new List<string?>(request.Entries.Count);
            foreach (var requested in request.Entries) {
                var itemId = await ResolveEntryItemIdAsync(
                    requested.ItemId,
                    requested.InstanceType,
                    requested.InstanceId,
                    inventory.AccountId, requested.ItemCategory, requested.Quantity);
                if (itemId is null)
                    return null;
                resolvedItemIds.Add(itemId);
            }

            var requestedIds = request.Entries
                .Where(entry => entry.InventoryEntryId.HasValue)
                .Select(entry => entry.InventoryEntryId!.Value)
                .ToArray();
            if (requestedIds.Distinct().Count() != requestedIds.Length)
                return null;

            var now = RoundToMilliseconds(DateTime.UtcNow);
            var currentEntries = await FindCurrentEntriesForUpdateAsync(inventoryId);
            var knownEntries = requestedIds.Length == 0
                ? new Dictionary<Guid, InventoryEntryEntity>()
                : await FindEntriesForUpdateAsync(requestedIds);

            // 一度消費・削除されたentry UUIDはクライアントの古いスナップショットから復活させない。
            if (knownEntries.Values.Any(entry => entry.IsDeleted))
                return null;
            foreach (var requested in request.Entries.Where(entry => entry.InventoryEntryId.HasValue))
            {
                if (knownEntries.TryGetValue(requested.InventoryEntryId!.Value, out var known)
                    && (!requested.ExpectedUpdatedAt.HasValue
                        || known.UpdatedAt != requested.ExpectedUpdatedAt.Value))
                    return null;
            }

            if (knownEntries.Count > 0)
            {
                var knownInventoryIds = knownEntries.Values
                    .Select(entry => entry.InventoryId)
                    .Distinct()
                    .ToArray();
                var knownOwners = await dbContext.Inventories.AsNoTracking()
                    .Where(owner => knownInventoryIds.Contains(owner.InventoryId))
                    .Select(owner => new { owner.InventoryId, owner.AccountId, owner.IsDeleted })
                    .ToArrayAsync();
                if (knownOwners.Length != knownInventoryIds.Length
                    || knownOwners.Any(owner => owner.AccountId != inventory.AccountId || owner.IsDeleted))
                    return null;
            }
            var affectedInventoryIds = knownEntries.Values
                .Select(entry => entry.InventoryId)
                .Append(inventoryId)
                .Distinct()
                .ToArray();
            var affectedInventories = await dbContext.Inventories
                .Where(parent => affectedInventoryIds.Contains(parent.InventoryId)
                    && parent.AccountId == inventory.AccountId && !parent.IsDeleted)
                .ToListAsync();
            if (affectedInventories.Count != affectedInventoryIds.Length)
                return null;

            var selectedPetId = await dbContext.AccountPetStates.AsNoTracking()
                .Where(state => state.AccountId == inventory.AccountId)
                .Select(state => state.EquippedPetId).SingleOrDefaultAsync();
            if (selectedPetId.HasValue)
            {
                var affectedById = affectedInventories.ToDictionary(parent => parent.InventoryId);
                foreach (var current in currentEntries.Concat(knownEntries.Values).DistinctBy(entry => entry.InventoryEntryId))
                {
                    if (current.InstanceId != selectedPetId || current.InstanceType != "PET"
                        || current.SlotIndex != PetEquipSlotIndex
                        || !affectedById.TryGetValue(current.InventoryId, out var parent)
                        || parent.InventoryType != "EQUIP_SLOT" || parent.InventoryProfile != "GAME") continue;
                    var requestedIndex = request.Entries.FindIndex(entry => entry.InventoryEntryId == current.InventoryEntryId);
                    if (requestedIndex < 0 || inventoryId != current.InventoryId
                        || !PreservesSelectedPetEntry(current, request.Entries[requestedIndex].SlotIndex,
                            request.Entries[requestedIndex].ItemCategory, resolvedItemIds[requestedIndex],
                            request.Entries[requestedIndex].InstanceType, request.Entries[requestedIndex].InstanceId,
                            request.Entries[requestedIndex].Quantity)) return null;
                }
            }

            // 部分一意インデックスへ途中配置が衝突しないよう、移動対象と現在配置を一度無効化する。
            var entriesToDisable = currentEntries
                .Concat(knownEntries.Values)
                .DistinctBy(entry => entry.InventoryEntryId)
                .ToArray();
            foreach (var entity in entriesToDisable)
            {
                entity.IsDeleted = true;
                entity.DeletedAt ??= now;
                entity.UpdatedAt = AdvanceUpdatedAt(entity.UpdatedAt, now);
                entity.UpdatedBy = request.UpdatedBy;
            }
            if (entriesToDisable.Length > 0)
                await dbContext.SaveChangesAsync();

            for (var entryIndex = 0; entryIndex < request.Entries.Count; entryIndex++)
            {
                var entry = request.Entries[entryIndex];
                InventoryEntryEntity entity;
                if (entry.InventoryEntryId.HasValue
                    && knownEntries.TryGetValue(entry.InventoryEntryId.Value, out var known))
                {
                    entity = known;
                }
                else
                {
                    entity = new InventoryEntryEntity
                    {
                        InventoryEntryId = entry.InventoryEntryId ?? Guid.NewGuid(),
                        CreatedAt = now,
                        CreatedBy = request.UpdatedBy,
                    };
                    await dbContext.InventoryEntries.AddAsync(entity);
                }

                entity.InventoryId = inventoryId;
                entity.SlotIndex = entry.SlotIndex;
                entity.ItemCategory = entry.ItemCategory;
                entity.ItemId = resolvedItemIds[entryIndex];
                entity.InstanceType = entry.InstanceType;
                entity.InstanceId = entry.InstanceId;
                entity.Quantity = entry.Quantity;
                entity.MetadataJson = entry.MetadataJson;
                entity.UpdatedAt = AdvanceUpdatedAt(entity.UpdatedAt, now);
                entity.UpdatedBy = request.UpdatedBy;
                entity.IsDeleted = false;
                entity.DeletedAt = null;
            }

            foreach (var affectedInventory in affectedInventories)
            {
                affectedInventory.UpdatedAt = AdvanceUpdatedAt(affectedInventory.UpdatedAt, now);
                affectedInventory.UpdatedBy = request.UpdatedBy;
            }
            await dbContext.SaveChangesAsync();
            // datetime2(3) への保存で丸められるため、メモリ上の DateTime.UtcNow を版として返さない。
            // ロックを保持している transaction 内で一括再取得し、この保存で確定した応答を作る。
            var persistedEntries = await GetEntriesByInventoryIdAsync(inventoryId);
            await transaction.CommitAsync();

            return persistedEntries;
        });
    }

    private async Task<List<InventoryEntryEntity>> FindCurrentEntriesForUpdateAsync(Guid inventoryId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.InventoryEntries
                .FromSqlInterpolated($"""
                    SELECT *
                    FROM [dbo].[inventory_entry] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [inventory_id] = {inventoryId} AND [is_deleted] = 0
                    ORDER BY [inventory_entry_id]
                    """)
                .ToListAsync();
        }

        return await dbContext.InventoryEntries
            .Where(entry => entry.InventoryId == inventoryId && !entry.IsDeleted)
            .OrderBy(entry => entry.InventoryEntryId)
            .ToListAsync();
    }

    private async Task<Guid?> FindInventoryAccountIdAsync(Guid inventoryId) => await dbContext.Inventories
        .AsNoTracking()
        .Where(inventory => inventory.InventoryId == inventoryId && !inventory.IsDeleted)
        .Select(inventory => (Guid?)inventory.AccountId)
        .FirstOrDefaultAsync();

    private async Task<Guid?> FindEntryAccountIdAsync(Guid entryId) => await (
        from entry in dbContext.InventoryEntries.AsNoTracking()
        join inventory in dbContext.Inventories.AsNoTracking()
            on entry.InventoryId equals inventory.InventoryId
        where entry.InventoryEntryId == entryId && !entry.IsDeleted && !inventory.IsDeleted
        select (Guid?)inventory.AccountId).SingleOrDefaultAsync();

    private async Task<T> GuardedWriteAsync<T>(Guid accountId, Func<Task<T>> action)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [accountId]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            if (!await LockAccountForInventoryUpdateAsync(accountId))
                throw new PlayerAdminEditConflictException("Account is unavailable for inventory writing.");
            var result = await action();
            await transaction.CommitAsync();
            return result;
        });
    }

    private async Task<bool> LockAccountForInventoryUpdateAsync(Guid accountId)
    {
        if (!dbContext.Database.IsSqlServer())
            return true;

        var account = await dbContext.Accounts
            .FromSqlInterpolated($"""
                SELECT TOP (1) *
                FROM [dbo].[account] WITH (UPDLOCK, HOLDLOCK)
                WHERE [uuid] = {accountId} AND [is_deleted] = 0
                """)
            .AsNoTracking()
            .SingleOrDefaultAsync();
        return account is not null;
    }

    private async Task<InventoryEntity?> FindInventoryAndLockAccountInventoriesAsync(
        Guid inventoryId,
        Guid accountId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            // A valid request may move entries between inventories of the same account.
            // Lock all active parent rows in one deterministic query before locking entry
            // rows. The target's account_id is read before the transaction so this query
            // cannot acquire a target shared lock before the ordered parent update locks.
            var accountInventories = await dbContext.Inventories
                .FromSqlInterpolated($"""
                    SELECT *
                    FROM [dbo].[inventory] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [account_id] = {accountId} AND [is_deleted] = 0
                    ORDER BY [inventory_id]
                    """)
                .ToListAsync();
            return accountInventories.SingleOrDefault(inventory => inventory.InventoryId == inventoryId);
        }

        return await dbContext.Inventories
            .FirstOrDefaultAsync(x => x.InventoryId == inventoryId && !x.IsDeleted);
    }

    private async Task<Dictionary<Guid, InventoryEntryEntity>> FindEntriesForUpdateAsync(
        IReadOnlyCollection<Guid> entryIds)
    {
        var orderedIds = entryIds.OrderBy(entryId => entryId).ToArray();
        if (!dbContext.Database.IsSqlServer())
        {
            return await dbContext.InventoryEntries
                .Where(entry => orderedIds.Contains(entry.InventoryEntryId))
                .OrderBy(entry => entry.InventoryEntryId)
                .ToDictionaryAsync(entry => entry.InventoryEntryId);
        }

        var parameters = new object[orderedIds.Length];
        var placeholders = new string[orderedIds.Length];
        for (var index = 0; index < orderedIds.Length; index++)
        {
            var parameterName = $"@entryId{index}";
            placeholders[index] = parameterName;
            parameters[index] = new SqlParameter(parameterName, System.Data.SqlDbType.UniqueIdentifier)
            {
                Value = orderedIds[index],
            };
        }

        var sql = $"""
            SELECT *
            FROM [dbo].[inventory_entry] WITH (UPDLOCK, HOLDLOCK)
            WHERE [inventory_entry_id] IN ({string.Join(", ", placeholders)})
            ORDER BY [inventory_entry_id]
            """;
        return await dbContext.InventoryEntries
            .FromSqlRaw(sql, parameters)
            .ToDictionaryAsync(entry => entry.InventoryEntryId);
    }

    public async Task<bool?> DeleteEntryAsync(Guid inventoryEntryId, Guid updatedBy)
    {
        var owner = await FindEntryAccountIdAsync(inventoryEntryId);
        return owner.HasValue
            ? await GuardedWriteAsync(owner.Value, () => DeleteEntryCoreAsync(inventoryEntryId, updatedBy))
            : null;
    }

    private async Task<bool?> DeleteEntryCoreAsync(Guid inventoryEntryId, Guid updatedBy)
    {
        var entity = await dbContext.InventoryEntries
            .FirstOrDefaultAsync(x => x.InventoryEntryId == inventoryEntryId && !x.IsDeleted);

        if (entity is null)
            return null;

        var inventory = await dbContext.Inventories
            .FirstOrDefaultAsync(inventory => inventory.InventoryId == entity.InventoryId && !inventory.IsDeleted);
        if (inventory is null)
            return null;
        if (await IsSelectedPetEquipmentEntryAsync(entity, inventory))
            return null;

        var now = DateTime.UtcNow;
        entity.IsDeleted = true;
        entity.DeletedAt ??= now;
        entity.UpdatedAt = AdvanceUpdatedAt(entity.UpdatedAt, now);
        entity.UpdatedBy = updatedBy;
        inventory.UpdatedAt = AdvanceUpdatedAt(inventory.UpdatedAt, now);
        inventory.UpdatedBy = updatedBy;

        await dbContext.SaveChangesAsync();
        return true;
    }

    public async Task<int> RepairEquipmentEntryItemIdsAsync(Guid accountId)
    {
        return await GuardedWriteAsync(accountId, () => RepairEquipmentEntryItemIdsCoreAsync(accountId));
    }

    private async Task<int> RepairEquipmentEntryItemIdsCoreAsync(Guid accountId)
    {
        var candidates = await (
            from entry in dbContext.InventoryEntries
            join inventory in dbContext.Inventories on entry.InventoryId equals inventory.InventoryId
            join equipment in dbContext.EquipmentInstances on entry.InstanceId equals (Guid?)equipment.EquipmentInstanceId
            where !entry.IsDeleted
                && !inventory.IsDeleted
                && !equipment.IsDeleted
                && inventory.AccountId == accountId
                && equipment.AccountId == accountId
                && entry.ItemCategory == "equipment"
                && entry.InstanceType == "EQUIPMENT"
                && entry.Quantity == 1L
                && string.IsNullOrWhiteSpace(entry.ItemId)
                && !string.IsNullOrWhiteSpace(equipment.ItemId)
            select new { Entry = entry, EquipmentItemId = equipment.ItemId }
        ).ToListAsync();

        if (candidates.Count == 0)
            return 0;

        var now = DateTime.UtcNow;
        foreach (var candidate in candidates)
        {
            candidate.Entry.ItemId = candidate.EquipmentItemId;
            candidate.Entry.UpdatedAt = AdvanceUpdatedAt(candidate.Entry.UpdatedAt, now);
            candidate.Entry.UpdatedBy = accountId;
        }

        var inventoryIds = candidates.Select(candidate => candidate.Entry.InventoryId).Distinct().ToArray();
        var inventories = await dbContext.Inventories
            .Where(inventory => inventoryIds.Contains(inventory.InventoryId) && !inventory.IsDeleted)
            .ToListAsync();
        foreach (var inventory in inventories)
        {
            inventory.UpdatedAt = AdvanceUpdatedAt(inventory.UpdatedAt, now);
            inventory.UpdatedBy = accountId;
        }

        await dbContext.SaveChangesAsync();
        return candidates.Count;
    }

    private async Task<InventoryEntryResponse?> ExecutePetEntryWriteAsync(Guid inventoryId, Guid? entryId,
        Func<Task<InventoryEntryResponse?>> action)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            var owner = await FindInventoryAccountIdAsync(inventoryId);
            if (!owner.HasValue) return null;
            await using var transaction = await dbContext.Database.BeginTransactionAsync(dbContext.Database.IsSqlServer()
                ? IsolationLevel.ReadCommitted : IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [owner.Value]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            if (!await LockAccountForInventoryUpdateAsync(owner.Value)
                || await FindInventoryAndLockAccountInventoriesAsync(inventoryId, owner.Value) is null) return null;
            var entries = await FindCurrentEntriesForUpdateAsync(inventoryId);
            if (entryId.HasValue && entries.All(e => e.InventoryEntryId != entryId.Value)) return null;
            var result = await action();
            if (result is not null) await transaction.CommitAsync();
            return result;
        });
    }

    private async Task<string?> ResolveEntryItemIdAsync(
        string? requestedItemId,
        string? instanceType,
        Guid? instanceId,
        Guid ownerAccountId, string category, long quantity)
    {
        var isPet = PetInstanceAccess.IsPetType(instanceType);
        if (isPet)
        {
            if (!instanceId.HasValue || quantity != 1 || category != (instanceType!.Trim().ToUpperInvariant() == "PET_EGG" ? "pet_egg" : "pet")) return null;
            var pet = await dbContext.PetInstances.SingleOrDefaultAsync(p => p.InstanceId == instanceId && p.AccountId == ownerAccountId && !p.IsDeleted);
            return pet is not null && PetInstanceAccess.Matches(pet, instanceType, requestedItemId) ? pet.ItemId : null;
        }
        if (category is "pet" or "pet_egg") return null;
        if (string.IsNullOrWhiteSpace(instanceType) || !instanceId.HasValue)
            return requestedItemId;

        var normalizedInstanceType = instanceType.Trim();
        string? authoritativeItemId = normalizedInstanceType.ToUpperInvariant() switch
        {
            "EQUIPMENT" => await dbContext.EquipmentInstances
                .Where(instance => instance.EquipmentInstanceId == instanceId.Value
                    && instance.AccountId == ownerAccountId
                    && !instance.IsDeleted
                    && !dbContext.EquipmentNexusRegistrations.Any(row => row.BookInstanceId == instance.EquipmentInstanceId))
                .Select(instance => instance.ItemId)
                .FirstOrDefaultAsync(),
            "STELLA_ITEM" => quantity == 1
                ? await dbContext.StellaItemInstances
                    .Where(instance => instance.InstanceId == instanceId.Value
                        && instance.AccountId == ownerAccountId
                        && !instance.IsDeleted)
                    .Select(instance => instance.ItemId)
                    .FirstOrDefaultAsync()
                : null,
            _ => null,
        };
        if (string.IsNullOrWhiteSpace(authoritativeItemId))
            return null;

        return string.IsNullOrWhiteSpace(requestedItemId)
            || string.Equals(requestedItemId, authoritativeItemId, StringComparison.OrdinalIgnoreCase)
            ? authoritativeItemId
            : null;
    }

    private async Task<bool> IsSelectedPetEquipmentEntryAsync(InventoryEntryEntity entry, InventoryEntity inventory)
        => entry.InstanceType == "PET" && entry.SlotIndex == PetEquipSlotIndex
            && inventory.InventoryType == "EQUIP_SLOT" && inventory.InventoryProfile == "GAME"
            && await dbContext.AccountPetStates.AnyAsync(state => state.AccountId == inventory.AccountId
                && state.EquippedPetId == entry.InstanceId);

    private async Task<bool> ContainsSelectedPetEquipmentEntryAsync(InventoryEntity inventory)
    {
        if (inventory.InventoryType != "EQUIP_SLOT" || inventory.InventoryProfile != "GAME") return false;
        var selectedPetId = await dbContext.AccountPetStates.AsNoTracking()
            .Where(state => state.AccountId == inventory.AccountId)
            .Select(state => state.EquippedPetId).SingleOrDefaultAsync();
        return selectedPetId.HasValue && await dbContext.InventoryEntries.AnyAsync(entry =>
            entry.InventoryId == inventory.InventoryId && !entry.IsDeleted && entry.SlotIndex == PetEquipSlotIndex
            && entry.InstanceType == "PET" && entry.InstanceId == selectedPetId);
    }

    private static bool PreservesSelectedPetEntry(InventoryEntryEntity current, int? slotIndex,
        string category, string? itemId, string? instanceType, Guid? instanceId, long quantity)
        => slotIndex == PetEquipSlotIndex && category == "pet" && quantity == 1
            && instanceType == "PET"
            && instanceId == current.InstanceId
            && itemId == current.ItemId;

    private static InventoryResponse MapInventory(InventoryEntity entity) => new()
    {
        InventoryId = entity.InventoryId,
        AccountId = entity.AccountId,
        InventoryType = entity.InventoryType,
        InventoryProfile = entity.InventoryProfile,
        SlotCapacity = entity.SlotCapacity,
        IsEnabled = entity.IsEnabled,
        MetadataJson = entity.MetadataJson,
        CreatedAt = entity.CreatedAt,
        UpdatedAt = entity.UpdatedAt,
        CreatedBy = entity.CreatedBy,
        UpdatedBy = entity.UpdatedBy,
        IsDeleted = entity.IsDeleted,
    };

    private static InventoryEntryResponse MapEntry(InventoryEntryEntity entity) => new()
    {
        InventoryEntryId = entity.InventoryEntryId,
        InventoryId = entity.InventoryId,
        SlotIndex = entity.SlotIndex,
        ItemCategory = entity.ItemCategory,
        ItemId = entity.ItemId,
        InstanceType = entity.InstanceType,
        InstanceId = entity.InstanceId,
        Quantity = entity.Quantity,
        MetadataJson = entity.MetadataJson,
        CreatedAt = entity.CreatedAt,
        UpdatedAt = entity.UpdatedAt,
        CreatedBy = entity.CreatedBy,
        UpdatedBy = entity.UpdatedBy,
        IsDeleted = entity.IsDeleted,
    };

    private static DateTime RoundToMilliseconds(DateTime value)
        => new(value.Ticks - value.Ticks % TimeSpan.TicksPerMillisecond, DateTimeKind.Utc);

    private static DateTime AdvanceUpdatedAt(DateTime current, DateTime candidate)
    {
        candidate = RoundToMilliseconds(candidate);
        return candidate > current.AddMilliseconds(1) ? candidate : current.AddMilliseconds(1);
    }
}
