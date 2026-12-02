using System.Data;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Utilities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public class AccountLearnedSkillRepository(
    AstralRecordDbContext dbContext,
    MasterDataDbContext masterDataDbContext) : IAccountLearnedSkillRepository
{
    private const string SkillMasterType = "skill";
    private const string ItemMasterType = "item";
    private const string SigilCategory = "sigil";
    private const string OrbCategory = "orb";
    private const string SigilAttachOrbEffectType = "SIGIL_ATTACH";
    private const string SigilDetachOrbEffectType = "SIGIL_DETACH";
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    public async Task<IReadOnlyList<AccountLearnedSkillResponse>> GetByAccountIdAsync(Guid accountId)
    {
        var accountExists = await dbContext.Accounts
            .AsNoTracking()
            .AnyAsync(candidate => candidate.Uuid == accountId && !candidate.IsDeleted);
        if (!accountExists)
            throw new KeyNotFoundException($"Account not found: {accountId}");

        var skills = await GetSkillMastersAsync();
        var sigils = await GetSigilMastersAsync();
        await ReconcileAsync(accountId, skills, sigils);

        return (await dbContext.AccountLearnedSkills
                .AsNoTracking()
                .Include(skill => skill.Sigils.Where(sigil => !sigil.IsDeleted))
                .Where(skill => skill.AccountId == accountId && !skill.IsDeleted)
                .OrderBy(skill => skill.CreatedAt)
                .ThenBy(skill => skill.LearnedSkillId)
                .ToListAsync())
            .Select(Map)
            .ToArray();
    }

    public async Task<AccountLearnedSkillMutationResult> LearnAsync(
        Guid accountId,
        AccountLearnedSkillLearnRequest request)
    {
        var skillId = NormalizeId(request.SkillId);
        var operationId = NormalizeOperationId(request.OperationId);
        return await ExecuteIdempotentAsync(
            accountId,
            operationId,
            "LEARN",
            ComputeRequestHash(
                operationId,
                accountId,
                "LEARN",
                skillId,
                 request.UpdatedBy.ToString("D")),
             async () =>
        {
            var skill = await GetSkillAsync(skillId);
            if (skill is null)
                return Failure(AccountLearnedSkillMutationFailure.SkillNotFound);
            if (!await AccountExistsAsync(accountId))
                return Failure(AccountLearnedSkillMutationFailure.AccountNotFound);

            var materials = await FindAndValidateRequiredMaterialsAsync(accountId, skill.LearnRequiredItems);
            if (materials is null)
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);

            var now = DateTime.UtcNow;
            var entity = new AccountLearnedSkillEntity
            {
                LearnedSkillId = Guid.NewGuid(),
                AccountId = accountId,
                SkillId = skill.Id,
                Level = 1,
                Version = 1,
                CreatedAt = now,
                UpdatedAt = now,
                CreatedBy = request.UpdatedBy,
                UpdatedBy = request.UpdatedBy,
                IsDeleted = false,
            };
            await dbContext.AccountLearnedSkills.AddAsync(entity);
            ConsumeMaterials(materials, request.UpdatedBy, now);
            await dbContext.SaveChangesAsync();
            return Success(Map(entity), consumedMaterials: MapConsumedMaterials(materials));
        }, result => ReadInventorySnapshotAsync(
            accountId,
            result.ConsumedMaterials?.Select(material => material.InventoryEntryId) ?? []));
    }

    public async Task<AccountLearnedSkillMutationResult> LevelUpAsync(
        Guid accountId,
        Guid learnedSkillId,
        AccountLearnedSkillLevelUpRequest request)
    {
        var operationId = NormalizeOperationId(request.OperationId);
        return await ExecuteIdempotentAsync(
            accountId,
            operationId,
            "LEVEL_UP",
            ComputeRequestHash(
                operationId,
                accountId,
                "LEVEL_UP",
                learnedSkillId.ToString("D"),
                request.UpdatedBy.ToString("D"),
                request.ExpectedLevel,
                request.TargetLevel,
                request.ExpectedVersion,
                request.TargetVersion,
                JsonSerializer.Serialize(request.MaterialPayments, JsonOptions)),
            async () =>
        {
            var entity = await FindLearnedSkillAsync(accountId, learnedSkillId);
            if (entity is null)
                return Failure(AccountLearnedSkillMutationFailure.LearnedSkillNotFound);
            var skill = await GetSkillAsync(entity.SkillId);
            if (skill is null)
                return Failure(AccountLearnedSkillMutationFailure.SkillNotFound);
            if (request.ExpectedLevel.HasValue && entity.Level != request.ExpectedLevel.Value
                || request.TargetLevel.HasValue && request.TargetLevel.Value != entity.Level + 1)
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);
            if (request.ExpectedVersion.HasValue && entity.Version != request.ExpectedVersion.Value
                || request.TargetVersion.HasValue && request.TargetVersion.Value != entity.Version + 1)
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);
            if (entity.Level >= Math.Max(1, skill.MaxLevel))
                return Failure(AccountLearnedSkillMutationFailure.MaxLevelReached);

            var materials = request.MaterialPayments.Count == 0
                ? await FindAndValidateRequiredMaterialsAsync(accountId, skill.LevelUpRequiredItems)
                : await FindAndValidateRequestedMaterialsAsync(
                    accountId, skill.LevelUpRequiredItems, request.MaterialPayments);
            if (materials is null)
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);

            var now = DateTime.UtcNow;
            entity.Level = request.TargetLevel ?? entity.Level + 1;
            entity.Version = request.TargetVersion ?? entity.Version + 1;
            entity.UpdatedAt = now;
            entity.UpdatedBy = request.UpdatedBy;
            ConsumeMaterials(materials, request.UpdatedBy, now);
            await dbContext.SaveChangesAsync();
            return Success(Map(entity), consumedMaterials: MapConsumedMaterials(materials));
        }, result => ReadInventorySnapshotAsync(
            accountId,
            result.ConsumedMaterials?.Select(material => material.InventoryEntryId) ?? []));
    }

    public async Task<AccountLearnedSkillMutationResult> AttachSigilAsync(
        Guid accountId,
        Guid learnedSkillId,
        AccountLearnedSkillAttachSigilRequest request)
    {
        var requestedSigilId = NormalizeId(request.SigilId);
        var operationId = NormalizeOperationId(request.OperationId);
        return await ExecuteIdempotentAsync(
            accountId,
            operationId,
            "SIGIL_ATTACH",
            ComputeRequestHash(
                operationId,
                accountId,
                "SIGIL_ATTACH",
                learnedSkillId.ToString("D"),
                requestedSigilId,
                request.SigilInventoryEntryId.ToString("D"),
                request.OrbInventoryEntryId.ToString("D"),
                 request.UpdatedBy.ToString("D")),
             async () =>
        {
            var sigil = await GetSigilAsync(requestedSigilId);
            if (sigil is null)
                return Failure(AccountLearnedSkillMutationFailure.SigilNotFound);

            var entity = await FindLearnedSkillAsync(accountId, learnedSkillId);
            if (entity is null)
                return Failure(AccountLearnedSkillMutationFailure.LearnedSkillNotFound);
            var skill = await GetSkillAsync(entity.SkillId);
            if (skill is null)
                return Failure(AccountLearnedSkillMutationFailure.SkillNotFound);
            if (!skill.AllowedSigilIds.Any(id => IdEquals(id, requestedSigilId)))
                return Failure(AccountLearnedSkillMutationFailure.SigilNotAllowed);

            var activeSigils = entity.Sigils.Where(attached => !attached.IsDeleted).ToArray();
            if (activeSigils.Any(attached => IdEquals(attached.EquipGroupId, sigil.EquipGroupId)))
                return Failure(AccountLearnedSkillMutationFailure.DuplicateSigilGroup);
            var slotCount = ResolveSigilSlotCount(skill, entity.Level);
            if (activeSigils.Length >= slotCount)
                return Failure(AccountLearnedSkillMutationFailure.NoSigilSlot);

            var material = await FindOwnedMaterialAsync(accountId, request.SigilInventoryEntryId);
            if (!IsExpectedMaterial(material, SigilCategory, requestedSigilId))
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);
            var orb = await FindOwnedMaterialAsync(accountId, request.OrbInventoryEntryId);
            var orbItem = await GetOrbItemAsync(orb?.ItemId);
            if (!IsExpectedOrb(orb, orbItem, SigilAttachOrbEffectType))
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);

            var occupiedSlots = activeSigils.Select(attached => attached.SlotIndex).ToHashSet();
            var slotIndex = Enumerable.Range(0, slotCount).First(index => !occupiedSlots.Contains(index));
            var now = DateTime.UtcNow;
            var attachedSigil = new AccountLearnedSkillSigilEntity
            {
                LearnedSkillSigilId = Guid.NewGuid(),
                LearnedSkillId = entity.LearnedSkillId,
                SigilId = requestedSigilId,
                EquipGroupId = sigil.EquipGroupId,
                SlotIndex = slotIndex,
                CreatedAt = now,
                UpdatedAt = now,
                CreatedBy = request.UpdatedBy,
                UpdatedBy = request.UpdatedBy,
                IsDeleted = false,
            };
            entity.Sigils.Add(attachedSigil);
            dbContext.Entry(attachedSigil).State = EntityState.Added;
            entity.Version += 1;
            entity.UpdatedAt = now;
            entity.UpdatedBy = request.UpdatedBy;
            ConsumeMaterial(material!, request.UpdatedBy, now);
            ConsumeMaterial(orb!, request.UpdatedBy, now);
            await dbContext.SaveChangesAsync();
            return Success(Map(entity));
        }, _ => ReadInventorySnapshotAsync(
            accountId,
            [request.SigilInventoryEntryId, request.OrbInventoryEntryId]));
    }

    public async Task<AccountLearnedSkillMutationResult> DetachSigilAsync(
        Guid accountId,
        Guid learnedSkillId,
        Guid learnedSkillSigilId,
        AccountLearnedSkillDetachSigilRequest request)
    {
        var operationId = NormalizeOperationId(request.OperationId);
        return await ExecuteIdempotentAsync(
            accountId,
            operationId,
            "SIGIL_DETACH",
            ComputeRequestHash(
                operationId,
                accountId,
                "SIGIL_DETACH",
                learnedSkillId.ToString("D"),
                learnedSkillSigilId.ToString("D"),
                request.OrbInventoryEntryId.ToString("D"),
                request.UpdatedBy.ToString("D")),
            async () =>
        {
            var entity = await FindLearnedSkillAsync(accountId, learnedSkillId);
            if (entity is null)
                return Failure(AccountLearnedSkillMutationFailure.LearnedSkillNotFound);

            var attached = entity.Sigils.FirstOrDefault(candidate =>
                candidate.LearnedSkillSigilId == learnedSkillSigilId && !candidate.IsDeleted);
            if (attached is null)
                return Failure(AccountLearnedSkillMutationFailure.SigilAttachmentNotFound);

            var sigilItem = await GetSigilItemAsync(attached.SigilId);
            if (sigilItem?.Sigil is null)
                return Failure(AccountLearnedSkillMutationFailure.SigilNotFound);
            var orb = await FindOwnedMaterialAsync(accountId, request.OrbInventoryEntryId);
            var orbItem = await GetOrbItemAsync(orb?.ItemId);
            if (!IsExpectedOrb(orb, orbItem, SigilDetachOrbEffectType))
                return Failure(AccountLearnedSkillMutationFailure.InvalidMaterial);

            var bag = await dbContext.Inventories.FirstOrDefaultAsync(inventory =>
                inventory.AccountId == accountId
                && !inventory.IsDeleted
                && inventory.IsEnabled
                && inventory.InventoryProfile == "GAME"
                && inventory.InventoryType == "BAG");
            if (bag is null)
                return Failure(AccountLearnedSkillMutationFailure.InventoryNotFound);

            var now = DateTime.UtcNow;
            var maxStack = Math.Max(1, sigilItem.MaxStack);
            var bagEntries = await dbContext.InventoryEntries
                .Where(entry => entry.InventoryId == bag.InventoryId
                    && !entry.IsDeleted
                    && entry.InstanceId == null
                    && (entry.InstanceType == null || entry.InstanceType == string.Empty))
                .OrderBy(entry => entry.SlotIndex ?? int.MaxValue)
                .ThenBy(entry => entry.CreatedAt)
                .ToArrayAsync();
            // slot 未指定の通常 entry は DB の (inventory_id, item_id) 一意キーで集約する。
            // item_category は同キーに含まれないため、既存行の選択条件に使用しない。
            var returnedEntry = bagEntries.FirstOrDefault(entry =>
                    entry.SlotIndex is null
                    && IdEquals(entry.ItemId, attached.SigilId))
                ?? bagEntries.FirstOrDefault(entry =>
                    entry.SlotIndex.HasValue
                    && entry.Quantity < maxStack
                    && IdEquals(entry.ItemId, attached.SigilId));
            if (returnedEntry?.Quantity == long.MaxValue)
                return Failure(AccountLearnedSkillMutationFailure.InventoryQuantityOverflow);
            if (returnedEntry is null)
            {
                returnedEntry = new InventoryEntryEntity
                {
                    InventoryEntryId = Guid.NewGuid(),
                    InventoryId = bag.InventoryId,
                    SlotIndex = null,
                    ItemCategory = SigilCategory,
                    ItemId = NormalizeId(attached.SigilId),
                    Quantity = 1,
                    CreatedAt = now,
                    UpdatedAt = now,
                    CreatedBy = request.UpdatedBy,
                    UpdatedBy = request.UpdatedBy,
                    IsDeleted = false,
                };
                await dbContext.InventoryEntries.AddAsync(returnedEntry);
            }
            else
            {
                returnedEntry.Quantity = checked(returnedEntry.Quantity + 1);
                returnedEntry.UpdatedAt = now;
                returnedEntry.UpdatedBy = request.UpdatedBy;
            }

            attached.IsDeleted = true;
            attached.UpdatedAt = now;
            attached.UpdatedBy = request.UpdatedBy;
            entity.Version += 1;
            entity.UpdatedAt = now;
            entity.UpdatedBy = request.UpdatedBy;
            ConsumeMaterial(orb!, request.UpdatedBy, now);
            await dbContext.SaveChangesAsync();
            return Success(Map(entity), returnedEntry.InventoryEntryId);
        }, result => ReadInventorySnapshotAsync(
            accountId,
            result.ReturnedInventoryEntryId.HasValue
                ? [request.OrbInventoryEntryId, result.ReturnedInventoryEntryId.Value]
                : [request.OrbInventoryEntryId]));
    }

    public async Task<AccountLearnedSkillMutationResult> ForgetAsync(
        Guid accountId,
        Guid learnedSkillId,
        AccountLearnedSkillForgetRequest request)
    {
        var operationId = NormalizeOperationId(request.OperationId);
        return await ExecuteIdempotentAsync(
            accountId,
            operationId,
            "FORGET",
            ComputeRequestHash(
                operationId,
                accountId,
                "FORGET",
                learnedSkillId.ToString("D"),
                request.UpdatedBy.ToString("D")),
            async () =>
            {
                var entity = await FindLearnedSkillAsync(accountId, learnedSkillId);
                if (entity is null)
                    return Failure(AccountLearnedSkillMutationFailure.LearnedSkillNotFound);

                var now = DateTime.UtcNow;
                var result = Success(Map(entity));
                entity.IsDeleted = true;
                entity.Version += 1;
                entity.UpdatedAt = now;
                entity.UpdatedBy = request.UpdatedBy;
                foreach (var sigil in entity.Sigils.Where(sigil => !sigil.IsDeleted))
                {
                    sigil.IsDeleted = true;
                    sigil.UpdatedAt = now;
                    sigil.UpdatedBy = request.UpdatedBy;
                }

                await dbContext.SaveChangesAsync();
                return result;
            });
    }

    private async Task<AccountLearnedSkillMutationResult> ExecuteSerializableAsync(
        Func<Task<AccountLearnedSkillMutationResult>> operation)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database
                .BeginTransactionAsync(IsolationLevel.Serializable);
            var result = await operation();
            if (result.Succeeded)
                await transaction.CommitAsync();
            return result;
        });
    }

    private async Task<AccountLearnedSkillMutationResult> ExecuteIdempotentAsync(
        Guid accountId,
        Guid? operationId,
        string operationType,
        string requestHash,
        Func<Task<AccountLearnedSkillMutationResult>> operation,
        Func<AccountLearnedSkillMutationResult, Task<InventoryOperationSnapshotResponse>>? snapshotReader = null)
    {
        if (!operationId.HasValue)
            return await ExecuteSerializableAsync(async () =>
            {
                var result = await operation();
                return await WithCurrentSnapshotAsync(result, snapshotReader);
            });

        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database
                .BeginTransactionAsync(IsolationLevel.Serializable);
            var existing = await FindOperationForUpdateAsync(operationId.Value);
            if (existing is not null)
            {
                if (existing.AccountId != accountId
                    || !string.Equals(existing.OperationType, operationType, StringComparison.Ordinal)
                    || !string.Equals(existing.RequestHash, requestHash, StringComparison.Ordinal))
                {
                    await transaction.CommitAsync();
                    return Failure(AccountLearnedSkillMutationFailure.IdempotencyConflict);
                }

                var replay = await WithCurrentSnapshotAsync(
                    DeserializeMutationResult(existing.ResultPayloadJson), snapshotReader);
                await transaction.CommitAsync();
                return replay;
            }

            var result = await operation();
            var now = DateTime.UtcNow;
            dbContext.AccountLearnedSkillOperations.Add(new AccountLearnedSkillOperationEntity
            {
                OperationId = operationId.Value,
                AccountId = accountId,
                OperationType = operationType,
                RequestHash = requestHash,
                ResultPayloadJson = JsonSerializer.Serialize(result, JsonOptions),
                CreatedAt = now,
                CompletedAt = now,
                CreatedBy = accountId,
            });
            await dbContext.SaveChangesAsync();
            result = await WithCurrentSnapshotAsync(result, snapshotReader);
            await transaction.CommitAsync();
            return result;
        });
    }

    /// <summary>成功済みmutationの現在の所有entry状態を、同じtransaction内で応答へだけ付加します。</summary>
    private async Task<AccountLearnedSkillMutationResult> WithCurrentSnapshotAsync(
        AccountLearnedSkillMutationResult result,
        Func<AccountLearnedSkillMutationResult, Task<InventoryOperationSnapshotResponse>>? snapshotReader)
    {
        if (!result.Succeeded || snapshotReader is null)
            return result;
        return result with { InventorySnapshot = await snapshotReader(result) };
    }

    /// <summary>指定したmutation対象entryの現在の所有者限定正本を取得します。</summary>
    private Task<InventoryOperationSnapshotResponse> ReadInventorySnapshotAsync(
        Guid accountId,
        IEnumerable<Guid> entryIds)
        => InventoryOperationSnapshotReader.ReadAsync(dbContext, accountId, entryIds);

    private async Task<AccountLearnedSkillOperationEntity?> FindOperationForUpdateAsync(Guid operationId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.AccountLearnedSkillOperations
                .FromSqlInterpolated($"""
                    SELECT * FROM [dbo].[account_learned_skill_operation] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [operation_id] = {operationId}
                    """)
                .SingleOrDefaultAsync();
        }
        return await dbContext.AccountLearnedSkillOperations
            .SingleOrDefaultAsync(operation => operation.OperationId == operationId);
    }

    private async Task<bool> AccountExistsAsync(Guid accountId)
        => await dbContext.Accounts.AsNoTracking().AnyAsync(account => account.Uuid == accountId && !account.IsDeleted);

    private async Task<AccountLearnedSkillEntity?> FindLearnedSkillAsync(Guid accountId, Guid learnedSkillId)
        => await dbContext.AccountLearnedSkills
            .Include(skill => skill.Sigils)
            .FirstOrDefaultAsync(skill => skill.LearnedSkillId == learnedSkillId
                && skill.AccountId == accountId
                && !skill.IsDeleted);

    private async Task<InventoryEntryEntity?> FindOwnedMaterialAsync(Guid accountId, Guid inventoryEntryId)
        => await (from entry in dbContext.InventoryEntries
                  join inventory in dbContext.Inventories on entry.InventoryId equals inventory.InventoryId
                  where entry.InventoryEntryId == inventoryEntryId
                        && !entry.IsDeleted
                        && entry.Quantity > 0
                        && !inventory.IsDeleted
                        && inventory.IsEnabled
                        && inventory.InventoryProfile == "GAME"
                        && inventory.AccountId == accountId
                  select entry).FirstOrDefaultAsync();

    private async Task<InventoryEntryEntity?> FindOwnedNormalMaterialAsync(Guid accountId, Guid inventoryEntryId)
        => await (from entry in dbContext.InventoryEntries
                  join inventory in dbContext.Inventories on entry.InventoryId equals inventory.InventoryId
                  where entry.InventoryEntryId == inventoryEntryId
                        && !entry.IsDeleted
                        && entry.Quantity > 0
                        && !inventory.IsDeleted
                        && inventory.IsEnabled
                        && inventory.InventoryProfile == "GAME"
                        && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR")
                        && inventory.AccountId == accountId
                  select entry).FirstOrDefaultAsync();

    private static bool IsExpectedMaterial(InventoryEntryEntity? entry, string category, string itemId)
        => entry is not null
            && IdEquals(entry.ItemCategory, category)
            && IdEquals(entry.ItemId, itemId)
            && entry.Quantity > 0
            ;

    private static bool IsExpectedOrb(
        InventoryEntryEntity? entry,
        ItemResponse? item,
        string expectedEffectType)
        => entry is not null
            && item?.Orb?.Effect is not null
            && IdEquals(entry.ItemCategory, OrbCategory)
            && entry.Quantity > 0
            && entry.InstanceId is null
            && string.IsNullOrWhiteSpace(entry.InstanceType)
            && string.Equals(item.Orb.Effect.Type, expectedEffectType, StringComparison.OrdinalIgnoreCase);

    private static void ConsumeMaterial(InventoryEntryEntity entry, Guid updatedBy, DateTime now)
    {
        if (entry.Quantity > 1)
            entry.Quantity -= 1;
        else
        {
            entry.IsDeleted = true;
            entry.DeletedAt = now;
        }
        entry.UpdatedAt = now;
        entry.UpdatedBy = updatedBy;
    }

    /// <summary>同一 itemId が複数スタックへ分かれていても、要求個数を原子的に検証して消費します。</summary>
    private async Task<IReadOnlyList<(InventoryEntryEntity Entry, long Amount)>?> FindAndValidateRequiredMaterialsAsync(
        Guid accountId,
        IReadOnlyList<SkillRequiredItemResponse> requirements)
    {
        var normalized = requirements
            .Where(requirement => !string.IsNullOrWhiteSpace(requirement.ItemId) && requirement.Amount > 0)
            .GroupBy(requirement => NormalizeId(requirement.ItemId), StringComparer.OrdinalIgnoreCase)
            .Select(group => new { ItemId = group.Key, Amount = group.Sum(requirement => requirement.Amount) })
            .ToArray();
        if (normalized.Length != requirements.Count || normalized.Any(requirement => string.IsNullOrWhiteSpace(requirement.ItemId)))
            return null;
        if (normalized.Length == 0)
            return [];

        var inventories = await dbContext.Inventories
            .Where(inventory => inventory.AccountId == accountId
                && !inventory.IsDeleted
                && inventory.IsEnabled
                && inventory.InventoryProfile == "GAME"
                && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR"))
            .Select(inventory => new { inventory.InventoryId, inventory.InventoryType })
            .ToArrayAsync();
        var inventoryIds = inventories.Select(inventory => inventory.InventoryId).ToArray();
        var inventoryTypeById = inventories.ToDictionary(
            inventory => inventory.InventoryId,
            inventory => inventory.InventoryType);

        var result = new List<(InventoryEntryEntity Entry, long Amount)>();
        foreach (var requirement in normalized)
        {
            var entries = await dbContext.InventoryEntries
                .Where(entry => inventoryIds.Contains(entry.InventoryId)
                    && !entry.IsDeleted
                    && entry.Quantity > 0
                    && entry.InstanceId == null
                    && (entry.InstanceType == null || entry.InstanceType == string.Empty)
                    && entry.ItemId == requirement.ItemId)
                .ToArrayAsync();
            long remaining = requirement.Amount;
            foreach (var entry in InventoryEntryConsumptionOrder.OrderNormalEntries(entries, inventoryTypeById))
            {
                var amount = Math.Min(remaining, entry.Quantity);
                if (amount > 0) result.Add((entry, amount));
                remaining -= amount;
                if (remaining == 0) break;
            }
            if (remaining > 0) return null;
        }
        return result;
    }

    /// <summary>Pluginが選択したentryを、masterの必要数量と照合して原子的に使用します。</summary>
    private async Task<IReadOnlyList<(InventoryEntryEntity Entry, long Amount)>?>
        FindAndValidateRequestedMaterialsAsync(
            Guid accountId,
            IReadOnlyList<SkillRequiredItemResponse> requirements,
            IReadOnlyList<AccountLearnedSkillMaterialPaymentRequest> requested)
    {
        var requiredByItem = requirements
            .Where(requirement => !string.IsNullOrWhiteSpace(requirement.ItemId) && requirement.Amount > 0)
            .GroupBy(requirement => NormalizeId(requirement.ItemId), StringComparer.OrdinalIgnoreCase)
            .ToDictionary(group => group.Key, group => group.Sum(requirement => requirement.Amount),
                StringComparer.OrdinalIgnoreCase);
        if (requiredByItem.Count != requirements.Count
            || requested.Any(payment => payment.InventoryEntryId == Guid.Empty || payment.Amount <= 0))
            return null;

        var result = new List<(InventoryEntryEntity Entry, long Amount)>();
        var seen = new HashSet<Guid>();
        var actualByItem = new Dictionary<string, long>(StringComparer.OrdinalIgnoreCase);
        foreach (var payment in requested)
        {
            if (!seen.Add(payment.InventoryEntryId))
                return null;
            var entry = await FindOwnedNormalMaterialAsync(accountId, payment.InventoryEntryId);
            var itemId = NormalizeId(entry?.ItemId);
            if (entry is null
                || entry.InstanceId is not null
                || !string.IsNullOrWhiteSpace(entry.InstanceType)
                || !requiredByItem.ContainsKey(itemId)
                || payment.Amount > entry.Quantity)
                return null;
            actualByItem[itemId] = actualByItem.GetValueOrDefault(itemId) + payment.Amount;
            result.Add((entry, payment.Amount));
        }
        return actualByItem.Count == requiredByItem.Count
            && requiredByItem.All(requirement =>
                actualByItem.GetValueOrDefault(requirement.Key) == requirement.Value)
            ? result
            : null;
    }

    private static void ConsumeMaterials(
        IReadOnlyList<(InventoryEntryEntity Entry, long Amount)> materials,
        Guid updatedBy,
        DateTime now)
    {
        foreach (var (entry, amount) in materials)
        {
            entry.Quantity -= amount;
            entry.IsDeleted = entry.Quantity <= 0;
            entry.DeletedAt = entry.IsDeleted ? now : null;
            entry.UpdatedAt = now;
            entry.UpdatedBy = updatedBy;
        }
    }

    private static IReadOnlyList<AccountLearnedSkillConsumedMaterialResponse> MapConsumedMaterials(
        IReadOnlyList<(InventoryEntryEntity Entry, long Amount)> materials)
        => materials
            .Select(material => new AccountLearnedSkillConsumedMaterialResponse
            {
                InventoryEntryId = material.Entry.InventoryEntryId,
                ConsumedAmount = material.Amount,
            })
            .ToArray();

    private async Task<SkillResponse?> GetSkillAsync(string skillId)
    {
        var payload = await masterDataDbContext.Entries.AsNoTracking()
            .Where(entry => !entry.IsDeleted
                && entry.MasterType == SkillMasterType
                && entry.MasterId == skillId)
            .Select(entry => entry.PayloadJson)
            .FirstOrDefaultAsync();
        return payload is null ? null : MasterDataPayloadJson.Deserialize<SkillResponse>(payload);
    }

    private async Task<IReadOnlyDictionary<string, SkillResponse>> GetSkillMastersAsync()
    {
        var entries = await masterDataDbContext.Entries.AsNoTracking()
            .Where(entry => !entry.IsDeleted && entry.MasterType == SkillMasterType)
            .Select(entry => new { entry.MasterId, entry.PayloadJson })
            .ToArrayAsync();
        return entries
            .Select(entry => new
            {
                Id = NormalizeId(entry.MasterId),
                Skill = MasterDataPayloadJson.Deserialize<SkillResponse>(entry.PayloadJson),
            })
            .Where(entry => entry.Skill is not null && !string.IsNullOrWhiteSpace(entry.Id))
            .ToDictionary(entry => entry.Id, entry => entry.Skill!, StringComparer.OrdinalIgnoreCase);
    }

    private async Task<IReadOnlyDictionary<string, ItemSigilResponse>> GetSigilMastersAsync()
    {
        var entries = await masterDataDbContext.Entries.AsNoTracking()
            .Where(entry => !entry.IsDeleted
                && entry.MasterType == ItemMasterType
                && entry.Category == SigilCategory)
            .Select(entry => new { entry.MasterId, entry.PayloadJson })
            .ToArrayAsync();
        return entries
            .Select(entry => new
            {
                Id = NormalizeId(entry.MasterId),
                Sigil = DeserializeSigil(entry.PayloadJson),
            })
            .Where(entry => entry.Sigil is not null && !string.IsNullOrWhiteSpace(entry.Id))
            .ToDictionary(entry => entry.Id, entry => entry.Sigil!, StringComparer.OrdinalIgnoreCase);
    }

    private async Task<ItemSigilResponse?> GetSigilAsync(string sigilId)
    {
        return (await GetSigilItemAsync(sigilId))?.Sigil;
    }

    private async Task<ItemResponse?> GetSigilItemAsync(string sigilId)
    {
        var entry = await masterDataDbContext.Entries.AsNoTracking()
            .Where(candidate => !candidate.IsDeleted
                && candidate.MasterType == ItemMasterType
                && candidate.Category == SigilCategory
                && candidate.MasterId == sigilId)
            .Select(candidate => candidate.PayloadJson)
            .FirstOrDefaultAsync();
        if (entry is null)
            return null;
        var node = JsonNode.Parse(entry)?.AsObject();
        if (node is null)
            return null;
        node["category"] = SigilCategory;
        return MasterDataPayloadJson.Deserialize<ItemResponse>(node.ToJsonString());
    }

    private async Task<ItemResponse?> GetOrbItemAsync(string? orbId)
    {
        var normalizedOrbId = NormalizeId(orbId);
        if (string.IsNullOrWhiteSpace(normalizedOrbId))
            return null;
        var entry = await masterDataDbContext.Entries.AsNoTracking()
            .Where(candidate => !candidate.IsDeleted
                && candidate.MasterType == ItemMasterType
                && candidate.Category == OrbCategory
                && candidate.MasterId == normalizedOrbId)
            .Select(candidate => candidate.PayloadJson)
            .FirstOrDefaultAsync();
        if (entry is null)
            return null;
        var node = JsonNode.Parse(entry)?.AsObject();
        if (node is null)
            return null;
        node["category"] = OrbCategory;
        return MasterDataPayloadJson.Deserialize<ItemResponse>(node.ToJsonString());
    }

    private async Task ReconcileAsync(
        Guid accountId,
        IReadOnlyDictionary<string, SkillResponse> skills,
        IReadOnlyDictionary<string, ItemSigilResponse> sigils)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            await ReconcileInTransactionAsync(accountId, skills, sigils);
            await transaction.CommitAsync();
        });
    }

    private async Task ReconcileInTransactionAsync(
        Guid accountId,
        IReadOnlyDictionary<string, SkillResponse> skills,
        IReadOnlyDictionary<string, ItemSigilResponse> sigils)
    {
        var learnedSkills = await dbContext.AccountLearnedSkills
            .Include(skill => skill.Sigils)
            .Where(skill => skill.AccountId == accountId && !skill.IsDeleted)
            .OrderBy(skill => skill.CreatedAt)
            .ThenBy(skill => skill.LearnedSkillId)
            .ToArrayAsync();

        var now = DateTime.UtcNow;
        var actor = accountId;
        var removedLearnedSkillIds = new HashSet<Guid>();
        var compensatedSigilIds = new List<string>();

        foreach (var learnedSkill in learnedSkills)
        {
            if (!skills.TryGetValue(NormalizeId(learnedSkill.SkillId), out var skillMaster))
            {
                learnedSkill.IsDeleted = true;
                learnedSkill.Version += 1;
                learnedSkill.UpdatedAt = now;
                learnedSkill.UpdatedBy = actor;
                removedLearnedSkillIds.Add(learnedSkill.LearnedSkillId);
                foreach (var attached in learnedSkill.Sigils.Where(attached => !attached.IsDeleted))
                    RemoveSigil(attached, compensatedSigilIds, actor, now);
                continue;
            }

            var changed = false;
            var normalizedLevel = Math.Clamp(learnedSkill.Level, 1, Math.Max(1, skillMaster.MaxLevel));
            if (learnedSkill.Level != normalizedLevel)
            {
                learnedSkill.Level = normalizedLevel;
                changed = true;
            }

            var slotCount = ResolveSigilSlotCount(skillMaster, learnedSkill.Level);
            var occupiedGroups = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var occupiedSlots = new HashSet<int>();
            foreach (var attached in learnedSkill.Sigils
                         .Where(attached => !attached.IsDeleted)
                         .OrderBy(attached => attached.SlotIndex)
                         .ThenBy(attached => attached.CreatedAt))
            {
                var sigilId = NormalizeId(attached.SigilId);
                var valid = sigils.TryGetValue(sigilId, out var sigilMaster)
                    && skillMaster.AllowedSigilIds.Any(allowed => IdEquals(allowed, sigilId))
                    && attached.SlotIndex >= 0
                    && attached.SlotIndex < slotCount
                    && occupiedSlots.Add(attached.SlotIndex)
                    && IdEquals(attached.EquipGroupId, sigilMaster!.EquipGroupId)
                    && occupiedGroups.Add(sigilMaster.EquipGroupId);
                if (valid)
                    continue;

                RemoveSigil(attached, compensatedSigilIds, actor, now);
                changed = true;
            }

            if (changed)
            {
                learnedSkill.Version += 1;
                learnedSkill.UpdatedAt = now;
                learnedSkill.UpdatedBy = actor;
            }
        }

        if (removedLearnedSkillIds.Count > 0)
            await RemoveDeletedBindingsAsync(accountId, removedLearnedSkillIds, actor, now);

        if (compensatedSigilIds.Count > 0)
            await AddSigilCompensationMailAsync(accountId, compensatedSigilIds, actor, now);

        await dbContext.SaveChangesAsync();
    }

    private async Task RemoveDeletedBindingsAsync(
        Guid accountId,
        IReadOnlySet<Guid> removedIds,
        Guid actor,
        DateTime now)
    {
        var presets = await dbContext.SkillBindPresets
            .Where(preset => preset.AccountId == accountId && !preset.IsDeleted)
            .ToArrayAsync();
        foreach (var preset in presets)
        {
            var active = DeserializeBindingSlots(preset.ActiveSkillSlotsJson);
            var passive = DeserializeBindingSlots(preset.PassiveSkillSlotsJson);
            var changed = ClearRemovedBindings(active, removedIds)
                | ClearRemovedBindings(passive, removedIds);
            if (TryParseRemovedBinding(preset.LeftClickSkillId, removedIds))
            {
                preset.LeftClickSkillId = SkillBindPresetRepository.WeaponNormalAttackBindingId;
                changed = true;
            }
            if (!changed)
                continue;

            preset.ActiveSkillSlotsJson = JsonSerializer.Serialize(active);
            preset.PassiveSkillSlotsJson = JsonSerializer.Serialize(passive);
            preset.Version += 1;
            preset.UpdatedAt = now;
            preset.UpdatedBy = actor;
        }
    }

    private async Task AddSigilCompensationMailAsync(
        Guid accountId,
        IReadOnlyCollection<string> sigilIds,
        Guid actor,
        DateTime now)
    {
        var mailId = $"skill-sigil-compensation-{Guid.NewGuid():N}";
        var rewards = sigilIds
            .GroupBy(NormalizeId, StringComparer.OrdinalIgnoreCase)
            .Where(group => !string.IsNullOrWhiteSpace(group.Key))
            .Select(group => new MailRewardResponse
            {
                ItemId = group.Key,
                Category = SigilCategory,
                Amount = group.Count(),
            })
            .ToArray();
        if (rewards.Length == 0)
            return;

        var mail = new MailResponse
        {
            SchemaVersion = 1,
            Id = mailId,
            Icon = "WRITABLE_BOOK",
            Title = "シジル設定変更のお詫び",
            Body = "マスタデータとの不整合により、装着済みシジルをスキルから取り外しました。対象のシジルを返却します。",
            PublishFrom = now,
            PublishTo = null,
            ReceiveOnRead = true,
            Rewards = rewards,
        };
        await dbContext.PlayerMailDeliveries.AddAsync(new PlayerMailDeliveryEntity
        {
            PlayerMailDeliveryId = Guid.NewGuid(),
            AccountId = accountId,
            MailId = mailId,
            PayloadJson = JsonSerializer.Serialize(mail, MasterDataPayloadJson.Options),
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = actor,
            UpdatedBy = actor,
            IsDeleted = false,
        });
    }

    private static ItemSigilResponse? DeserializeSigil(string payloadJson)
    {
        var node = JsonNode.Parse(payloadJson)?.AsObject();
        if (node is null)
            return null;
        node["category"] = SigilCategory;
        return MasterDataPayloadJson.Deserialize<ItemResponse>(node.ToJsonString())?.Sigil;
    }

    private static void RemoveSigil(
        AccountLearnedSkillSigilEntity attached,
        ICollection<string> compensatedSigilIds,
        Guid actor,
        DateTime now)
    {
        attached.IsDeleted = true;
        attached.UpdatedAt = now;
        attached.UpdatedBy = actor;
        compensatedSigilIds.Add(attached.SigilId);
    }

    private static List<string?> DeserializeBindingSlots(string? json)
    {
        try
        {
            return JsonSerializer.Deserialize<List<string?>>(json ?? "[]") ?? [];
        }
        catch (JsonException)
        {
            return [];
        }
    }

    private static bool ClearRemovedBindings(IList<string?> slots, IReadOnlySet<Guid> removedIds)
    {
        var changed = false;
        for (var index = 0; index < slots.Count; index++)
        {
            if (!TryParseRemovedBinding(slots[index], removedIds))
                continue;
            slots[index] = null;
            changed = true;
        }
        return changed;
    }

    private static bool TryParseRemovedBinding(string? value, IReadOnlySet<Guid> removedIds)
        => Guid.TryParse(value, out var learnedSkillId) && removedIds.Contains(learnedSkillId);

    private static int ResolveSigilSlotCount(SkillResponse skill, int level)
        => Math.Max(0, skill.SigilSlotsByLevel
            .Where(entry => entry.Level <= level)
            .OrderByDescending(entry => entry.Level)
            .Select(entry => entry.Slots)
            .FirstOrDefault());

    private static AccountLearnedSkillResponse Map(AccountLearnedSkillEntity entity) => new()
    {
        LearnedSkillId = entity.LearnedSkillId,
        AccountId = entity.AccountId,
        SkillId = entity.SkillId,
        Level = entity.Level,
        Sigils = entity.Sigils
            .Where(sigil => !sigil.IsDeleted)
            .OrderBy(sigil => sigil.SlotIndex)
            .Select(sigil => new AccountLearnedSkillSigilResponse
            {
                LearnedSkillSigilId = sigil.LearnedSkillSigilId,
                SigilId = sigil.SigilId,
                EquipGroupId = sigil.EquipGroupId,
                SlotIndex = sigil.SlotIndex,
            })
            .ToArray(),
        Version = entity.Version,
        CreatedAt = entity.CreatedAt,
        UpdatedAt = entity.UpdatedAt,
    };

    private static string NormalizeId(string? value) => value?.Trim().ToLowerInvariant() ?? string.Empty;
    private static Guid? NormalizeOperationId(Guid? operationId)
        => operationId.HasValue && operationId.Value != Guid.Empty ? operationId : null;

    private static string ComputeRequestHash(params object?[] values)
        => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(string.Join(
            '|',
            values.Select(value => value switch
            {
                Guid guid => guid.ToString("D"),
                null => string.Empty,
                _ => value.ToString() ?? string.Empty,
            }))
        )));

    private static AccountLearnedSkillMutationResult DeserializeMutationResult(string payload)
        => JsonSerializer.Deserialize<AccountLearnedSkillMutationResult>(payload, JsonOptions)
            ?? throw new InvalidOperationException("Stored learned skill operation payload is invalid.");

    private static bool IdEquals(string? left, string? right)
        => string.Equals(left?.Trim(), right?.Trim(), StringComparison.OrdinalIgnoreCase);
    private static AccountLearnedSkillMutationResult Success(
        AccountLearnedSkillResponse skill,
        Guid? returnedInventoryEntryId = null,
        IReadOnlyList<AccountLearnedSkillConsumedMaterialResponse>? consumedMaterials = null)
        => new(skill, AccountLearnedSkillMutationFailure.None, returnedInventoryEntryId, consumedMaterials);
    private static AccountLearnedSkillMutationResult Failure(AccountLearnedSkillMutationFailure failure)
        => new(null, failure);
}
