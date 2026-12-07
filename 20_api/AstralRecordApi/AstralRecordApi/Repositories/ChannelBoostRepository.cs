using System.Data;
using System.Security.Cryptography;
using System.Text;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Utilities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public sealed class ChannelBoostRepository(
    AstralRecordDbContext db, INetworkManagementRepository network,
    IItemRepository items, TimeProvider clock, ServerBoostScope? scope = null) : IChannelBoostRepository
{
    private readonly ServerBoostScope boostScope = scope ?? ServerBoostScope.Legacy;

    public async Task<ChannelBoostSnapshotResponse> GetSnapshotAsync()
    {
        var now = clock.GetUtcNow().UtcDateTime;
        var cursor = await LatestCursorAsync();
        var configured = boostScope.GameChannels(await network.GetSettingsAsync())
            .ToDictionary(c => c.ServerId.Trim().ToLowerInvariant(), StringComparer.OrdinalIgnoreCase);
        if (boostScope.CanonicalId is { } canonical)
        {
            if (!configured.TryGetValue(canonical, out var channel)) return new(cursor, []);
            var sourceIds = boostScope.SourceIds;
            var sources = await db.ChannelBoosts.AsNoTracking().Where(x => sourceIds.Contains(x.ChannelId)).ToArrayAsync();
            return new(cursor, [ChannelBoostState.Effective(canonical, sources, now) with
            {
                NetworkBoostEnabled = channel.NetworkBoostEnabled,
                DisplayName = channel.DisplayName,
            }]);
        }
        var rows = await db.ChannelBoosts.AsNoTracking().ToDictionaryAsync(x => x.ChannelId);
        var channels = configured.Keys.Concat(rows.Keys).Distinct(StringComparer.OrdinalIgnoreCase)
            .OrderBy(x => x, StringComparer.OrdinalIgnoreCase)
            .Select(x => ChannelBoostState.Describe(rows.GetValueOrDefault(x) ?? new ChannelBoostEntity { ChannelId = x }, now) with
            {
                NetworkBoostEnabled = configured.GetValueOrDefault(x)?.NetworkBoostEnabled == true,
                DisplayName = configured.GetValueOrDefault(x)?.DisplayName ?? x,
            }).ToArray();
        return new(cursor, channels);
    }

    public async Task<ChannelBoostEventsResponse> GetEventsAsync(long after)
    {
        var query = db.ChannelBoostEvents.AsNoTracking().Where(x => x.EventCursor > after);
        if (boostScope.CanonicalId is not null)
        {
            var sourceIds = boostScope.SourceIds;
            query = query.Where(x => sourceIds.Contains(x.ChannelId));
        }
        var rows = await query.OrderBy(x => x.EventCursor).Take(100).ToArrayAsync();
        // A bounded page advances only to its final event; callers poll until empty.
        var cursor = rows.Length == 0 ? after : rows[^1].EventCursor;
        return new(cursor, rows.Select(x => new ChannelBoostEventResponse(x.EventCursor, x.ChannelId,
            x.OperationId, x.AccountId, x.AccountName, x.VipTier, x.BoostKind, x.Multiplier, Utc(x.ExpiresAt))).ToArray());
    }

    public async Task<ChannelBoostActivateResponse> ActivateAsync(string channelId, ChannelBoostActivateRequest request)
    {
        channelId = channelId.Trim().ToLowerInvariant();
        if (channelId.Length is < 1 or > 64 || request.OperationId == Guid.Empty || request.AccountId == Guid.Empty
            || request.InventoryEntryId == Guid.Empty || request.ExpectedUpdatedAt == default)
            return new(request.OperationId, "REJECTED", "invalid_request", null, null);
        if (boostScope.ResolveQueuedTarget(channelId) is null)
            return new(request.OperationId, "REJECTED", "unknown_channel", null, null);
        var hash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(
            $"{request.AccountId:D}|{channelId}|{request.InventoryEntryId:D}|{request.ExpectedUpdatedAt.Ticks}")));
        return await db.Database.CreateExecutionStrategy().ExecuteAsync(async () =>
        {
            db.ChangeTracker.Clear();
            await using var transaction = await db.Database.BeginTransactionAsync(IsolationLevel.Serializable);
            var now = clock.GetUtcNow().UtcDateTime;
            now = new DateTime(now.Ticks - now.Ticks % TimeSpan.TicksPerMillisecond, DateTimeKind.Utc);
            var account = db.Database.IsSqlServer()
                ? await db.Accounts.FromSqlInterpolated($"SELECT * FROM [dbo].[account] WITH (UPDLOCK, HOLDLOCK) WHERE [uuid] = {request.AccountId}").SingleOrDefaultAsync()
                : await db.Accounts.SingleOrDefaultAsync(x => x.Uuid == request.AccountId);
            if (account is null || account.IsDeleted)
                return new ChannelBoostActivateResponse(request.OperationId, "REJECTED", "account_missing", null, null);
            var operation = db.Database.IsSqlServer()
                ? await db.ChannelBoostOperations.FromSqlInterpolated($"SELECT * FROM [dbo].[channel_boost_operation] WITH (UPDLOCK, HOLDLOCK) WHERE [operation_id] = {request.OperationId}").SingleOrDefaultAsync()
                : await db.ChannelBoostOperations.SingleOrDefaultAsync(x => x.OperationId == request.OperationId);
            if (operation is not null && operation.RequestHash != hash)
                return new ChannelBoostActivateResponse(request.OperationId, "REJECTED", "operation_conflict", null, null);
            if (operation is null && !boostScope.IsNewTarget(channelId))
                return new ChannelBoostActivateResponse(request.OperationId, "REJECTED", "unknown_channel", null, null);
            var boost = operation is null
                ? await ChannelBoostState.LockAsync(db, channelId)
                : await db.ChannelBoosts.AsNoTracking().SingleOrDefaultAsync(x => x.ChannelId == channelId);
            var newBoost = boost is null;
            boost ??= new ChannelBoostEntity { ChannelId = channelId };
            var effective = await ChannelBoostState.EffectiveAsync(db, boostScope, boost, now);
            if (operation is not null)
                return new ChannelBoostActivateResponse(request.OperationId, operation.Status, operation.Reason,
                    effective, operation.EventCursor,
                    operation.Status == "COMPLETED" && operation.InventoryEntryId is Guid id
                        ? await InventoryOperationSnapshotReader.ReadAsync(db, request.AccountId, [id]) : null);
            if (!boostScope.GameChannels(await network.GetSettingsAsync())
                    .Any(x => string.Equals(x.ServerId, channelId, StringComparison.OrdinalIgnoreCase)))
                return new ChannelBoostActivateResponse(request.OperationId, "REJECTED", "unknown_channel", effective, null);
            operation = new ChannelBoostOperationEntity
            {
                OperationId = request.OperationId, AccountId = request.AccountId, ChannelId = channelId,
                InventoryEntryId = request.InventoryEntryId, RequestHash = hash,
                Status = "REJECTED", CreatedAt = now,
            };
            db.ChannelBoostOperations.Add(operation);
            var inventoryId = await db.InventoryEntries.AsNoTracking()
                .Where(x => x.InventoryEntryId == request.InventoryEntryId).Select(x => (Guid?)x.InventoryId).SingleOrDefaultAsync();
            var inventory = inventoryId is null ? null : db.Database.IsSqlServer()
                ? await db.Inventories.FromSqlInterpolated($"SELECT * FROM [dbo].[inventory] WITH (UPDLOCK, HOLDLOCK) WHERE [inventory_id] = {inventoryId}").SingleOrDefaultAsync()
                : await db.Inventories.SingleOrDefaultAsync(x => x.InventoryId == inventoryId);
            var entry = inventory?.AccountId != request.AccountId || inventory.IsDeleted || !inventory.IsEnabled
                || inventory.InventoryProfile != "GAME" || inventory.InventoryType is not ("BAG" or "HOTBAR") ? null : db.Database.IsSqlServer()
                ? await db.InventoryEntries.FromSqlInterpolated($"SELECT * FROM [dbo].[inventory_entry] WITH (UPDLOCK, HOLDLOCK) WHERE [inventory_entry_id] = {request.InventoryEntryId}").SingleOrDefaultAsync()
                : await db.InventoryEntries.SingleOrDefaultAsync(x => x.InventoryEntryId == request.InventoryEntryId);
            var item = entry?.ItemId is { } itemId ? items.GetById(itemId) : null;
            var effect = item?.Consumable?.Effects.Count == 1 ? item.Consumable.Effects[0] : null;
            var terms = effect is null ? null : ChannelBoostState.ReadTerms(effect.Type, effect.Value, effect.DurationSeconds);
            if (entry is null || entry.IsDeleted || entry.Quantity <= 0 || entry.InstanceId is not null
                || entry.ItemCategory != "consumable" || entry.UpdatedAt != request.ExpectedUpdatedAt)
                operation.Reason = "inventory_conflict";
            else if (terms is null || item is null || !item.UnTradeable || !item.UnSellable
                || item.Consumable?.OnUse?.Amount != 1 || effect!.Rate != 100 || effect.IsPercent)
                operation.Reason = "invalid_boost_item";
            else if (ChannelBoostState.Occupied(boostScope, boost, effective, terms, now))
                operation.Reason = "boost_already_active";
            else
            {
                if (newBoost) db.ChannelBoosts.Add(boost);
                var expiry = now.AddSeconds(terms.DurationSeconds);
                if (terms.Exp)
                {
                    boost.ExpMultiplier = terms.Multiplier; boost.ExpExpiresAt = expiry;
                    boost.ExpOperationId = request.OperationId; boost.ExpActivatorName = account.AccountName;
                }
                if (terms.Drop)
                {
                    boost.DropMultiplier = terms.Multiplier; boost.DropExpiresAt = expiry;
                    boost.DropOperationId = request.OperationId; boost.DropActivatorName = account.AccountName;
                }
                entry.Quantity--;
                entry.IsDeleted = entry.Quantity == 0;
                entry.DeletedAt = entry.IsDeleted ? now : null;
                entry.UpdatedAt = now;
                entry.UpdatedBy = request.AccountId;
                operation.Status = "COMPLETED";
                operation.BoostKind = terms.Kind;
                operation.Multiplier = terms.Multiplier;
                operation.ExpiresAt = expiry;
                // A single row serializes event sequence allocation through commit.
                var sequence = db.Database.IsSqlServer()
                    ? await db.ChannelBoostCursors.FromSqlRaw(
                        "SELECT * FROM [dbo].[channel_boost_cursor] WITH (UPDLOCK, HOLDLOCK) WHERE [id] = 1")
                        .SingleAsync()
                    : await db.ChannelBoostCursors.SingleAsync(x => x.Id == 1);
                sequence.LastEventCursor++;
                var eventRow = new ChannelBoostEventEntity
                {
                    EventCursor = sequence.LastEventCursor,
                    OperationId = request.OperationId, AccountId = request.AccountId,
                    ChannelId = channelId, AccountName = account.AccountName,
                    VipTier = await db.AccountBenefits.Where(x => x.AccountId == request.AccountId)
                        .Select(x => x.AstralderExpiresAt > now ? "ASTRALDER" : x.DonerExpiresAt > now ? "DONER" : "NONE")
                        .SingleOrDefaultAsync() ?? "NONE",
                    BoostKind = terms.Kind, Multiplier = terms.Multiplier, ExpiresAt = expiry, CreatedAt = now,
                };
                db.ChannelBoostEvents.Add(eventRow);
                await db.SaveChangesAsync();
                operation.EventCursor = eventRow.EventCursor;
                effective = await ChannelBoostState.EffectiveAsync(db, boostScope, boost, now);
            }
            await db.SaveChangesAsync();
            var snapshot = operation.Status == "COMPLETED"
                ? await InventoryOperationSnapshotReader.ReadAsync(db, request.AccountId, [request.InventoryEntryId]) : null;
            await transaction.CommitAsync();
            return new ChannelBoostActivateResponse(request.OperationId, operation.Status, operation.Reason,
                effective, operation.EventCursor, snapshot);
        });
    }

    private async Task<long> LatestCursorAsync() =>
        await db.ChannelBoostCursors.AsNoTracking().Where(x => x.Id == 1)
            .Select(x => (long?)x.LastEventCursor).SingleOrDefaultAsync() ?? 0L;
    private static DateTime Utc(DateTime value) => DateTime.SpecifyKind(value, DateTimeKind.Utc);
}
