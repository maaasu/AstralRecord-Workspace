namespace AstralRecordApi.Repositories;

public interface IItemRetentionRepository
{
    Task<ItemRetentionSweepResult> SweepAsync(
        DateTime utcNow, DateTime cutoffUtc, int batchSize, ItemRetentionSweepCursor cursor,
        CancellationToken cancellationToken);
}

public readonly record struct ItemRetentionSweepCursor(int EquipmentOffset, int PetOffset, int StellaItemOffset = 0);

public readonly record struct ItemRetentionSweepResult(
    int Equipment, int Pets, int InventoryEntries, int LoadoutSlots, int LoginChallenges,
    ItemRetentionSweepCursor Cursor, bool HasMore, int StellaItems = 0)
{
    public int Total => Equipment + Pets + StellaItems + InventoryEntries + LoadoutSlots + LoginChallenges;
}
