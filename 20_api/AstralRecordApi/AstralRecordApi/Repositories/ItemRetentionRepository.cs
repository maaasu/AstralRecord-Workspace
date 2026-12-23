using System.Data;
using AstralRecordApi.Data;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Storage;

namespace AstralRecordApi.Repositories;

public sealed class ItemRetentionRepository(AstralRecordDbContext dbContext, ManagementDbContext? management = null, OperationsScope? operations = null) : IItemRetentionRepository
{
    public async Task<ItemRetentionSweepResult> SweepAsync(
        DateTime utcNow, DateTime cutoffUtc, int batchSize, ItemRetentionSweepCursor cursor,
        CancellationToken operationCancellation)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async cancellationToken =>
        {
            await using var transaction = await dbContext.Database.BeginTransactionAsync(
                IsolationLevel.Serializable, cancellationToken);
            if (dbContext.Database.IsSqlServer()
                && !await TryAcquireSweepLockAsync(transaction, cancellationToken))
                return new ItemRetentionSweepResult(0, 0, 0, 0, 0, cursor, HasMore: false);

            var inventoryIds = await dbContext.InventoryEntries
                .Where(entry => entry.IsDeleted && entry.DeletedAt <= cutoffUtc
                    && !dbContext.MarketListings.Any(listing => listing.SourceInventoryEntryId == entry.InventoryEntryId)
                    && !dbContext.MarketListingSources.Any(source => source.InventoryEntryId == entry.InventoryEntryId))
                .OrderBy(entry => entry.DeletedAt).ThenBy(entry => entry.InventoryEntryId)
                .Select(entry => entry.InventoryEntryId)
                .Take(batchSize).ToArrayAsync(cancellationToken);
            var inventoryCount = inventoryIds.Length == 0 ? 0 : await dbContext.InventoryEntries
                .Where(entry => inventoryIds.Contains(entry.InventoryEntryId))
                .ExecuteDeleteAsync(cancellationToken);

            var loadoutSlotIds = await dbContext.EquipmentLoadoutSlots
                .Where(slot => slot.IsDeleted && slot.DeletedAt <= cutoffUtc)
                .OrderBy(slot => slot.DeletedAt).ThenBy(slot => slot.EquipmentLoadoutSlotId)
                .Select(slot => slot.EquipmentLoadoutSlotId)
                .Take(batchSize).ToArrayAsync(cancellationToken);
            var loadoutCount = loadoutSlotIds.Length == 0 ? 0 : await dbContext.EquipmentLoadoutSlots
                .Where(slot => loadoutSlotIds.Contains(slot.EquipmentLoadoutSlotId))
                .ExecuteDeleteAsync(cancellationToken);

            var equipmentReferences = ItemInstanceReferences.QueryRelationalReferenceIds(dbContext, isEquipment: true);
            var equipmentCandidates = await dbContext.EquipmentInstances
                .Where(equipment => equipment.IsDeleted && equipment.DeletedAt <= cutoffUtc
                    && !equipmentReferences.Contains(equipment.EquipmentInstanceId)
                    && !dbContext.EquipmentLoadoutSlots.Any(slot => slot.EquipmentInstanceId == equipment.EquipmentInstanceId))
                .OrderBy(equipment => equipment.DeletedAt).ThenBy(equipment => equipment.EquipmentInstanceId)
                .Select(equipment => new Candidate(equipment.AccountId, equipment.EquipmentInstanceId))
                .Skip(cursor.EquipmentOffset).Take(batchSize).ToArrayAsync(cancellationToken);
            var equipmentIds = await FilterMailReferencesAsync(equipmentCandidates, utcNow, cancellationToken);
            // 装備枠の外部キーは NO ACTION なので、各枠の保持期間が過ぎて消えるまでは待つ。
            // 能力値、エンチャント、ルーンは SQL Server の外部キーで連鎖削除される。
            var equipmentCount = equipmentIds.Length == 0 ? 0 : await dbContext.EquipmentInstances
                .Where(equipment => equipmentIds.Contains(equipment.EquipmentInstanceId))
                .ExecuteDeleteAsync(cancellationToken);

            var petReferences = ItemInstanceReferences.QueryRelationalReferenceIds(dbContext, isEquipment: false);
            var petCandidates = await dbContext.PetInstances
                .Where(pet => pet.IsDeleted && pet.DeletedAt <= cutoffUtc
                    && !petReferences.Contains(pet.InstanceId)
                    && !dbContext.PetInstances.Any(child => !child.IsDeleted
                        && (child.MaleParentId == pet.InstanceId || child.FemaleParentId == pet.InstanceId)))
                .OrderBy(pet => pet.DeletedAt).ThenBy(pet => pet.InstanceId)
                .Select(pet => new Candidate(pet.AccountId, pet.InstanceId))
                .Skip(cursor.PetOffset).Take(batchSize).ToArrayAsync(cancellationToken);
            var petIds = await FilterMailReferencesAsync(petCandidates, utcNow, cancellationToken);
            var petCount = petIds.Length == 0 ? 0 : await dbContext.PetInstances
                .Where(pet => petIds.Contains(pet.InstanceId))
                .ExecuteDeleteAsync(cancellationToken);

            var stellaReferences = ItemInstanceReferences.QueryStellaItemReferenceIds(dbContext);
            var stellaCandidates = await dbContext.StellaItemInstances
                .Where(item => item.IsDeleted && item.DeletedAt <= cutoffUtc
                    && !stellaReferences.Contains(item.InstanceId))
                .OrderBy(item => item.DeletedAt).ThenBy(item => item.InstanceId)
                .Select(item => new Candidate(item.AccountId, item.InstanceId))
                .Skip(cursor.StellaItemOffset).Take(batchSize).ToArrayAsync(cancellationToken);
            var stellaIds = await FilterMailReferencesAsync(stellaCandidates, utcNow, cancellationToken);
            var stellaCount = stellaIds.Length == 0 ? 0 : await dbContext.StellaItemInstances
                .Where(item => stellaIds.Contains(item.InstanceId))
                .ExecuteDeleteAsync(cancellationToken);

            var challengeIds = management is null || operations?.IsDev == true ? Array.Empty<Guid>() : await management.WebLoginChallenges
                .Where(challenge => challenge.ExpiresAt <= cutoffUtc)
                .OrderBy(challenge => challenge.ExpiresAt).ThenBy(challenge => challenge.ChallengeId)
                .Select(challenge => challenge.ChallengeId)
                .Take(batchSize).ToArrayAsync(cancellationToken);
            var challengeCount = challengeIds.Length == 0 ? 0 : await management!.WebLoginChallenges
                .Where(challenge => challengeIds.Contains(challenge.ChallengeId))
                .ExecuteDeleteAsync(cancellationToken);

            await transaction.CommitAsync(cancellationToken);
            var nextCursor = new ItemRetentionSweepCursor(
                NextOffset(cursor.EquipmentOffset, equipmentCandidates.Length, equipmentCount, batchSize),
                NextOffset(cursor.PetOffset, petCandidates.Length, petCount, batchSize),
                NextOffset(cursor.StellaItemOffset, stellaCandidates.Length, stellaCount, batchSize));
            return new ItemRetentionSweepResult(equipmentCount, petCount, inventoryCount, loadoutCount,
                challengeCount, nextCursor, HasMore: equipmentCandidates.Length == batchSize
                    || petCandidates.Length == batchSize || stellaCandidates.Length == batchSize
                    || inventoryIds.Length == batchSize
                    || loadoutSlotIds.Length == batchSize || challengeIds.Length == batchSize,
                StellaItems: stellaCount);
        }, operationCancellation);
    }

    // メールにより残った行を次回は飛び越える。終端まで読んだら次の周回へ進む。
    private static int NextOffset(int offset, int scanned, int removed, int batchSize)
        => scanned < batchSize ? 0 : offset + scanned - removed;

    private async Task<Guid[]> FilterMailReferencesAsync(
        Candidate[] candidates, DateTime utcNow, CancellationToken cancellationToken)
    {
        var byAccount = candidates.GroupBy(candidate => candidate.AccountId)
            .ToDictionary(group => group.Key, group => group.Select(candidate => candidate.InstanceId).ToHashSet());
        var protectedIds = await ItemInstanceReferences.FindMailReferencedIdsAsync(
            dbContext, byAccount, utcNow, cancellationToken);
        return candidates.Select(candidate => candidate.InstanceId).Where(id => !protectedIds.Contains(id)).ToArray();
    }

    private async Task<bool> TryAcquireSweepLockAsync(
        IDbContextTransaction transaction, CancellationToken cancellationToken)
    {
        await using var command = dbContext.Database.GetDbConnection().CreateCommand();
        command.Transaction = transaction.GetDbTransaction();
        command.CommandText = """
            DECLARE @result int;
            EXEC @result = sys.sp_getapplock
                @Resource = N'AstralRecord.ItemRetention',
                @LockMode = N'Exclusive',
                @LockOwner = N'Transaction',
                @LockTimeout = 0;
            SELECT @result;
            """;

        var result = await command.ExecuteScalarAsync(cancellationToken);
        return result switch
        {
            int code when code >= 0 => true,
            -1 => false,
            _ => throw new InvalidOperationException($"Retention lock returned unexpected status {result}."),
        };
    }

    private sealed record Candidate(Guid AccountId, Guid InstanceId);
}
