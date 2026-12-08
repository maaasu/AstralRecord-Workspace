using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>両方の消費経路で同じロック、効果の選び方、マスターの制約を使う。</summary>
internal static class ChannelBoostState
{
    private const int DurationSeconds = 3600;
    // ServerBoostScope allows 64 legacy sources plus the canonical source.
    private const int MaxWindowSources = 65;

    internal sealed record Terms(string Kind, double Multiplier, int DurationSeconds)
    {
        internal bool Exp => Kind is "EXP" or "SPECIAL";
        internal bool Drop => Kind is "DROP" or "SPECIAL";
    }

    internal static string? Kind(string? type) => type switch
    {
        "CHANNEL_EXP_BOOST" => "EXP", "CHANNEL_DROP_BOOST" => "DROP",
        "CHANNEL_SPECIAL_BOOST" => "SPECIAL", _ => null,
    };

    internal static Terms? ReadTerms(string effectType, double? multiplier, int? durationSeconds)
    {
        var kind = Kind(effectType);
        return kind is null || durationSeconds != DurationSeconds || multiplier is not double value
            || !double.IsFinite(value) || value < 1.1 || value > 2.0 || kind == "SPECIAL" && value != 2.0
                ? null : new(kind, value, DurationSeconds);
    }

    /// <summary>Serializable トランザクション内で、共通の書込先行（未作成ならそのキー範囲）を確保する。</summary>
    internal static Task<ChannelBoostEntity?> LockAsync(AstralRecordDbContext db, string target) =>
        db.Database.IsSqlServer()
            ? db.ChannelBoosts.FromSqlInterpolated(
                $"SELECT * FROM [dbo].[channel_boost] WITH (UPDLOCK,HOLDLOCK) WHERE [channel_id] = {target}").SingleOrDefaultAsync()
            : db.ChannelBoosts.SingleOrDefaultAsync(x => x.ChannelId == target);

    internal static async Task<ChannelBoostResponse> EffectiveAsync(AstralRecordDbContext db, ServerBoostScope scope,
        ChannelBoostEntity target, DateTime now)
    {
        if (scope.CanonicalId != target.ChannelId) return Describe(target, now);
        if (scope.LegacyIds.Length == 0) return Effective(target.ChannelId, [target], now);
        var ids = scope.LegacyIds;
        var legacy = await db.ChannelBoosts.AsNoTracking().Where(x => ids.Contains(x.ChannelId)).ToArrayAsync();
        return Effective(target.ChannelId, [target, .. legacy], now);
    }

    internal static ChannelBoostResponse Effective(string canonicalId, IEnumerable<ChannelBoostEntity> rows, DateTime now)
    {
        var exp = new List<ChannelBoostEffectResponse>();
        var drop = new List<ChannelBoostEffectResponse>();
        int count = 0;
        foreach (var row in rows)
        {
            if (++count > MaxWindowSources) throw new ArgumentException("Too many canonical boost sources.", nameof(rows));
            var current = Describe(row, now, validateMultiplier: true);
            if (current.Exp is not null) exp.Add(current.Exp);
            if (current.Drop is not null) drop.Add(current.Drop);
        }
        var expWindows = Windows(exp);
        var dropWindows = Windows(drop);
        return new(canonicalId, expWindows.FirstOrDefault(), dropWindows.FirstOrDefault(),
            ExpWindows: expWindows, DropWindows: dropWindows);
    }

    // Stronger entries are selected first; only retain weaker entries that outlast all stronger ones.
    // Duration, multiplier, and original operation IDs remain unchanged; effects are never added together.
    private static ChannelBoostEffectResponse[] Windows(List<ChannelBoostEffectResponse> candidates)
    {
        var operations = new HashSet<Guid>();
        var windows = new List<ChannelBoostEffectResponse>();
        var previousExpiry = DateTime.MinValue;
        foreach (var effect in candidates.OrderByDescending(x => x.Multiplier).ThenByDescending(x => x.ExpiresAt)
                     .ThenBy(x => x.OperationId).ThenBy(x => x.ActivatorAccountName, StringComparer.Ordinal))
        {
            if (!operations.Add(effect.OperationId) || effect.ExpiresAt <= previousExpiry) continue;
            windows.Add(effect);
            previousExpiry = effect.ExpiresAt;
        }
        return windows.ToArray();
    }

    internal static bool Occupied(ServerBoostScope scope, ChannelBoostEntity row,
        ChannelBoostResponse effective, Terms terms, DateTime now) =>
        scope.CanonicalId == row.ChannelId
            ? terms.Exp && effective.Exp is not null || terms.Drop && effective.Drop is not null
            : terms.Exp && row.ExpExpiresAt > now || terms.Drop && row.DropExpiresAt > now;

    internal static ChannelBoostResponse Describe(ChannelBoostEntity row, DateTime now, bool validateMultiplier = false) =>
        new(row.ChannelId, Effect(row.ExpMultiplier, row.ExpExpiresAt, row.ExpActivatorName, row.ExpOperationId, now, validateMultiplier),
            Effect(row.DropMultiplier, row.DropExpiresAt, row.DropActivatorName, row.DropOperationId, now, validateMultiplier));

    private static ChannelBoostEffectResponse? Effect(double? multiplier, DateTime? expires, string? name, Guid? operation,
        DateTime now, bool validateMultiplier) =>
        multiplier is double value && expires > now && operation is Guid id
        && (!validateMultiplier || double.IsFinite(value) && value >= 1.1 && value <= 2.0 && id != Guid.Empty)
            ? new(value, DateTime.SpecifyKind(expires.Value, DateTimeKind.Utc), name ?? "", id) : null;

}
