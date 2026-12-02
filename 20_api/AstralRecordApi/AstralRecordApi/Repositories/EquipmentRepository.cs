using System.Data;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public class EquipmentRepository(AstralRecordDbContext dbContext) : IEquipmentRepository
{
    public async Task AddAsync(
        EquipmentInstanceEntity instance,
        IReadOnlyList<EquipmentInstanceStatRollEntity> statRolls)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [instance.AccountId]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            await dbContext.EquipmentInstances.AddAsync(instance);
            if (statRolls.Count > 0)
                await dbContext.EquipmentInstanceStatRolls.AddRangeAsync(statRolls);
            await dbContext.SaveChangesAsync();
            await transaction.CommitAsync();
        });
    }

    public async Task<EquipmentInstanceEntity?> FindInstanceAsync(Guid instanceId)
        => await dbContext.EquipmentInstances
            .AsNoTracking()
            .FirstOrDefaultAsync(x => x.EquipmentInstanceId == instanceId && !x.IsDeleted);

    public async Task<IReadOnlyList<EquipmentInstanceStatRollEntity>> FindStatRollsAsync(Guid instanceId)
        => await dbContext.EquipmentInstanceStatRolls
            .AsNoTracking()
            .Where(x => x.EquipmentInstanceId == instanceId)
            .OrderBy(x => x.SortOrder)
            .ToListAsync();

    public async Task<IReadOnlyList<EquipmentInstanceEnchantEntity>> FindEnchantsAsync(Guid instanceId)
        => await dbContext.EquipmentInstanceEnchants
            .AsNoTracking()
            .Where(x => x.EquipmentInstanceId == instanceId)
            .OrderBy(x => x.SlotIndex)
            .ToListAsync();

    public async Task<IReadOnlyList<EquipmentInstanceRuneEntity>> FindRunesAsync(Guid instanceId)
        => await dbContext.EquipmentInstanceRunes
            .AsNoTracking()
            .Where(x => x.EquipmentInstanceId == instanceId)
            .OrderBy(x => x.SlotIndex)
            .ToListAsync();

    public Task<IReadOnlyList<EquipmentNexusRegisteredBookResponse>> FindNexusRegisteredBooksAsync(
        EquipmentInstanceEntity instance) => ReadNexusRegisteredBooksAsync(dbContext, instance);

    internal static async Task<IReadOnlyList<EquipmentNexusRegisteredBookResponse>> ReadNexusRegisteredBooksAsync(
        AstralRecordDbContext dbContext, EquipmentInstanceEntity instance) =>
        await (from registration in dbContext.EquipmentNexusRegistrations.AsNoTracking()
               join book in dbContext.EquipmentInstances.AsNoTracking()
                   on registration.BookInstanceId equals book.EquipmentInstanceId
               where registration.NexusInstanceId == instance.EquipmentInstanceId
                   && !book.IsDeleted && book.AccountId == instance.AccountId
               orderby registration.Position
               select new EquipmentNexusRegisteredBookResponse(book.EquipmentInstanceId, book.ItemId))
            .ToListAsync();

    public async Task<bool> DeleteEnchantBySlotIndexAsync(Guid instanceId, int slotIndex, Guid accountId)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [accountId]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            var live = await FindInstanceForUpdateAsync(instanceId);
            if (live is null || live.IsDeleted || live.AccountId != accountId)
                return false;

            var enchants = await dbContext.EquipmentInstanceEnchants
                .Where(x => x.EquipmentInstanceId == instanceId && x.SlotIndex == slotIndex)
                .ToListAsync();
            if (enchants.Count == 0 || enchants.Any(enchant => enchant.IsLocked))
                return false;

            dbContext.EquipmentInstanceEnchants.RemoveRange(enchants);
            live.UpdatedAt = AdvanceParentUpdatedAt(live.UpdatedAt, DateTime.UtcNow);
            live.UpdatedBy = accountId;
            await dbContext.SaveChangesAsync();
            await transaction.CommitAsync();
            return true;
        });
    }

    public async Task<bool> UpsertRuneAsync(
        Guid instanceId,
        Guid accountId,
        EquipmentInstanceRuneEntity rune)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [accountId]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            var live = await FindInstanceForUpdateAsync(instanceId);
            if (live is null || live.IsDeleted || live.AccountId != accountId)
                return false;

            live.UpdatedAt = AdvanceParentUpdatedAt(live.UpdatedAt, rune.UpdatedAt);
            live.UpdatedBy = rune.UpdatedBy;
            var existing = await dbContext.EquipmentInstanceRunes
                .FirstOrDefaultAsync(x => x.EquipmentInstanceId == instanceId && x.SlotIndex == rune.SlotIndex);

            if (existing is null)
            {
                await dbContext.EquipmentInstanceRunes.AddAsync(rune);
            }
            else
            {
                existing.ItemId = rune.ItemId;
                existing.UpdatedAt = rune.UpdatedAt;
                existing.UpdatedBy = rune.UpdatedBy;
            }

            await dbContext.SaveChangesAsync();
            await transaction.CommitAsync();
            return true;
        });
    }

    public async Task<bool> DeleteRuneBySlotIndexAsync(Guid instanceId, int slotIndex, Guid accountId)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [accountId]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            var live = await FindInstanceForUpdateAsync(instanceId);
            if (live is null || live.IsDeleted || live.AccountId != accountId)
                return false;

            var rune = await dbContext.EquipmentInstanceRunes
                .FirstOrDefaultAsync(x => x.EquipmentInstanceId == instanceId && x.SlotIndex == slotIndex);
            if (rune is null)
                return false;

            dbContext.EquipmentInstanceRunes.Remove(rune);
            live.UpdatedAt = AdvanceParentUpdatedAt(live.UpdatedAt, DateTime.UtcNow);
            live.UpdatedBy = accountId;
            await dbContext.SaveChangesAsync();
            await transaction.CommitAsync();
            return true;
        });
    }

    public async Task<EquipmentInstanceEntity?> UpdateDurabilityAsync(
        Guid instanceId,
        int durabilityValue,
        Guid updatedBy)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [updatedBy]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            var live = await FindInstanceForUpdateAsync(instanceId);
            if (live is null
                || live.IsDeleted
                || live.AccountId != updatedBy
                || !live.DurabilityMax.HasValue
                || !live.DurabilityValue.HasValue)
                return null;

            live.DurabilityValue = Math.Clamp(durabilityValue, 0, live.DurabilityMax.Value);
            live.UpdatedAt = AdvanceParentUpdatedAt(live.UpdatedAt, DateTime.UtcNow);
            live.UpdatedBy = updatedBy;
            await dbContext.SaveChangesAsync();
            await dbContext.Entry(live).ReloadAsync();
            await transaction.CommitAsync();
            return live;
        });
    }

    public async Task<bool> SoftDeleteInstanceAsync(Guid instanceId)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            var owner = await dbContext.EquipmentInstances.AsNoTracking()
                .Where(x => x.EquipmentInstanceId == instanceId && !x.IsDeleted)
                .Select(x => (Guid?)x.AccountId).SingleOrDefaultAsync();
            if (!owner.HasValue) return false;
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [owner.Value]))
                throw new PlayerAdminEditConflictException("A player edit is in progress.");
            var instance = await FindInstanceForUpdateAsync(instanceId);
            if (instance is null || instance.IsDeleted || instance.AccountId != owner.Value) return false;
            var now = DateTime.UtcNow;
            var protectedIds = await ItemInstanceReferences.FindReferencedIdsAsync(dbContext, owner.Value, true, [instanceId], now);
            if (protectedIds.Contains(instanceId))
                return false;
            instance.IsDeleted = true;
            instance.DeletedAt = now;
            instance.UpdatedAt = AdvanceParentUpdatedAt(instance.UpdatedAt, now);
            await ItemInstanceReferences.StampDeletedLoadoutSlotsAsync(dbContext, [instanceId], now);
            await dbContext.SaveChangesAsync();
            await transaction.CommitAsync();
            return true;
        });
    }

    private async Task<EquipmentInstanceEntity?> FindInstanceForUpdateAsync(Guid instanceId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.EquipmentInstances
                .FromSqlInterpolated($"""
                    SELECT * FROM [dbo].[equipment_instance] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [equipment_instance_id] = {instanceId}
                    """)
                .SingleOrDefaultAsync();
        }
        return await dbContext.EquipmentInstances
            .SingleOrDefaultAsync(instance => instance.EquipmentInstanceId == instanceId);
    }

    internal static DateTime AdvanceParentUpdatedAt(DateTime current, DateTime candidate)
    {
        var roundedCandidate = new DateTime(candidate.Ticks - candidate.Ticks % TimeSpan.TicksPerMillisecond, DateTimeKind.Utc);
        var next = new DateTime(current.Ticks - current.Ticks % TimeSpan.TicksPerMillisecond, DateTimeKind.Utc).AddMilliseconds(1);
        return roundedCandidate > next ? roundedCandidate : next;
    }
}
