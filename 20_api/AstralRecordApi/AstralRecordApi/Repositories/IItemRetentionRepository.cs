namespace AstralRecordApi.Repositories;

public interface IItemRetentionRepository
{
    Task<ItemRetentionSweepResult> SweepAsync(
        DateTime utcNow, DateTime cutoffUtc, int batchSize, ItemRetentionSweepCursor cursor,
        CancellationToken cancellationToken);
}

public readonly record struct ItemRetentionSweepCursor(int EquipmentOffset, int PetOffset);

public readonly record struct ItemRetentionSweepResult(
    int Equipment, int Pets, int InventoryEntries, int LoadoutSlots, int LoginChallenges,
    ItemRetentionSweepCursor Cursor, bool HasMore)
{
    public int Total => Equipment + Pets + InventoryEntries + LoadoutSlots + LoginChallenges;
}
