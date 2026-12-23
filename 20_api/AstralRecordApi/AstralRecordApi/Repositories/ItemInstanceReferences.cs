using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>プレイ上で移動、返却、受取が可能な個体を保護します。</summary>
internal static class ItemInstanceReferences
{
    /// <summary>呼び出し元のトランザクション内で、現在どこかに必要とされている個体IDを返します。</summary>
    internal static async Task<HashSet<Guid>> FindReferencedIdsAsync(
        AstralRecordDbContext dbContext,
        Guid accountId,
        bool isEquipment,
        IReadOnlyCollection<Guid> instanceIds,
        DateTime utcNow,
        CancellationToken cancellationToken = default)
    {
        if (instanceIds.Count == 0)
            return [];

        var ids = instanceIds.ToArray();
        var references = (await QueryRelationalReferenceIds(dbContext, isEquipment)
            .Where(id => ids.Contains(id))
            .Distinct()
            .ToListAsync(cancellationToken)).ToHashSet();
        var pending = ids.Where(id => !references.Contains(id)).ToHashSet();
        if (pending.Count > 0)
        {
            references.UnionWith(await FindMailReferencedIdsAsync(
                dbContext, new Dictionary<Guid, HashSet<Guid>> { [accountId] = pending }, utcNow, cancellationToken));
        }

        return references;
    }

    internal static async Task<HashSet<Guid>> FindMailReferencedIdsAsync(
        AstralRecordDbContext dbContext,
        IReadOnlyDictionary<Guid, HashSet<Guid>> candidateIdsByAccount,
        DateTime utcNow,
        CancellationToken cancellationToken)
    {
        var references = new HashSet<Guid>();
        if (candidateIdsByAccount.Count == 0)
            return references;

        // 個体ID付きの動的メールは配送先と個体の所有者が一致する。
        // マーケット購入の配送はプレイヤーによる受取・削除・掲載終了まで有効。
        var accountIds = candidateIdsByAccount.Keys.ToArray();
        var deliveries = dbContext.PlayerMailDeliveries.AsNoTracking()
            .Where(delivery => accountIds.Contains(delivery.AccountId) && !delivery.IsDeleted
                && dbContext.Accounts.Any(account => account.Uuid == delivery.AccountId && !account.IsDeleted
                    && dbContext.Users.Any(user => user.Uuid == account.UserId && !user.IsDeleted))
                && !dbContext.PlayerMailStates.Any(state => state.AccountId == delivery.AccountId
                    && state.MailId == delivery.MailId && (state.IsRead || state.IsDeleted)))
            .Select(delivery => new { delivery.AccountId, delivery.PayloadJson });

        await foreach (var delivery in deliveries.AsAsyncEnumerable().WithCancellation(cancellationToken))
        {
            var candidates = candidateIdsByAccount[delivery.AccountId];
            if (candidates.IsSubsetOf(references))
                continue;

            MailResponse? mail;
            try
            {
                mail = MasterDataPayloadJson.Deserialize<MailResponse>(delivery.PayloadJson);
            }
            catch (JsonException)
            {
                // 読み取れない配送に添付されている可能性があるため、当該アカウントの個体を保護する。
                references.UnionWith(candidates);
                continue;
            }

            if (mail is null || mail.Rewards is null || mail.Rewards.Any(reward => reward is null))
            {
                references.UnionWith(candidates);
                continue;
            }

            if (mail.IsDeleted || mail.PublishTo is { } publishTo && publishTo < utcNow)
                continue;

            foreach (var reward in mail.Rewards)
            {
                if (reward.InstanceId is { } id && candidates.Contains(id))
                    references.Add(id);
            }
        }

        return references;
    }

    // 親の廃棄確定は、古い削除済みスロットの保持期間を数え始められる時点。
    internal static async Task StampDeletedLoadoutSlotsAsync(
        AstralRecordDbContext dbContext, IReadOnlyCollection<Guid> instanceIds, DateTime utcNow)
    {
        if (instanceIds.Count == 0)
            return;
        await dbContext.EquipmentLoadoutSlots
            .Where(slot => slot.IsDeleted && slot.DeletedAt == null && instanceIds.Contains(slot.EquipmentInstanceId))
            .ExecuteUpdateAsync(setters => setters.SetProperty(slot => slot.DeletedAt, utcNow));
    }

    internal static IQueryable<Guid> QueryRelationalReferenceIds(AstralRecordDbContext dbContext, bool isEquipment)
    {
        string[] instanceTypes = isEquipment ? ["EQUIPMENT"] : ["PET", "PET_EGG"];
        var inventory = dbContext.InventoryEntries
            .Where(entry => !entry.IsDeleted && entry.InstanceId.HasValue && entry.InstanceType != null
                && instanceTypes.Contains(entry.InstanceType.Trim().ToUpper()))
            .Select(entry => entry.InstanceId!.Value);
        var market = dbContext.MarketListings
            .Where(listing => !listing.IsDeleted && listing.InstanceId.HasValue && listing.InstanceType != null
                && instanceTypes.Contains(listing.InstanceType.Trim().ToUpper())
                && dbContext.Accounts.Any(account => account.Uuid == listing.SellerAccountId && !account.IsDeleted)
                && (listing.Status == "ACTIVE" || listing.Status == "SUSPENDED"
                    || (listing.Status == "EXPIRED" && listing.RemainingQuantity > 0)))
            .Select(listing => listing.InstanceId!.Value);
        var references = inventory.Concat(market);

        return isEquipment
            ? references.Concat(dbContext.EquipmentLoadoutSlots
                .Where(slot => !slot.IsDeleted).Select(slot => slot.EquipmentInstanceId))
                .Concat(dbContext.EquipmentNexusRegistrations.Select(row => row.BookInstanceId))
                .Concat(dbContext.EquipmentNexusRegistrations.Select(row => row.NexusInstanceId))
            : references.Concat(dbContext.AccountPetStates
                .Where(state => state.EquippedPetId.HasValue).Select(state => state.EquippedPetId!.Value));
    }

    internal static IQueryable<Guid> QueryStellaItemReferenceIds(AstralRecordDbContext dbContext)
    {
        var inventory = dbContext.InventoryEntries
            .Where(entry => !entry.IsDeleted && entry.InstanceId.HasValue && entry.InstanceType != null
                && entry.InstanceType.Trim().ToUpper() == "STELLA_ITEM")
            .Select(entry => entry.InstanceId!.Value);
        var market = dbContext.MarketListings
            .Where(listing => !listing.IsDeleted && listing.InstanceId.HasValue && listing.InstanceType != null
                && listing.InstanceType.Trim().ToUpper() == "STELLA_ITEM"
                && dbContext.Accounts.Any(account => account.Uuid == listing.SellerAccountId && !account.IsDeleted)
                && (listing.Status == "ACTIVE" || listing.Status == "SUSPENDED"
                    || (listing.Status == "EXPIRED" && listing.RemainingQuantity > 0)))
            .Select(listing => listing.InstanceId!.Value);
        return inventory.Concat(market);
    }

    internal static async Task<HashSet<Guid>> FindStellaItemReferencedIdsAsync(
        AstralRecordDbContext dbContext,
        Guid accountId,
        IReadOnlyCollection<Guid> instanceIds,
        DateTime utcNow,
        CancellationToken cancellationToken = default)
    {
        if (instanceIds.Count == 0)
            return [];

        var ids = instanceIds.ToArray();
        var references = (await QueryStellaItemReferenceIds(dbContext)
            .Where(id => ids.Contains(id))
            .Distinct()
            .ToListAsync(cancellationToken)).ToHashSet();
        var pending = ids.Where(id => !references.Contains(id)).ToHashSet();
        if (pending.Count > 0)
        {
            references.UnionWith(await FindMailReferencedIdsAsync(
                dbContext, new Dictionary<Guid, HashSet<Guid>> { [accountId] = pending }, utcNow, cancellationToken));
        }

        return references;
    }
}
