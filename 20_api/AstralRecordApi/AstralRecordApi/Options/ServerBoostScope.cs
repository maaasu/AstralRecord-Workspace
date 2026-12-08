using System.Text.RegularExpressions;
using AstralRecordApi.Models;

namespace AstralRecordApi.Options;

/// <summary>サーバー統合時だけ有効にする環境別のブースト適用範囲。API の識別子や履歴は移行しない。</summary>
public sealed class ServerBoostScope
{
    private static readonly Regex ServerIdPattern = new(@"\A[A-Za-z0-9][A-Za-z0-9_.-]{0,63}\z", RegexOptions.CultureInvariant);
    public static ServerBoostScope Legacy { get; } = new(null, []);
    internal string? CanonicalId { get; }
    internal string[] LegacyIds { get; }
    internal string[] SourceIds { get; }
    internal bool RestrictNewWebOffersToBoosts { get; }
    internal bool PauseNewWebServerBoostPurchases { get; }

    public ServerBoostScope(string? canonicalGameServerId, IEnumerable<string> legacyChannelIds,
        bool restrictNewWebOffersToBoosts = false, bool pauseNewWebServerBoostPurchases = false)
    {
        CanonicalId = canonicalGameServerId is null or "" ? null : Normalize(canonicalGameServerId);
        LegacyIds = legacyChannelIds.Select(Normalize).ToArray();
        if (LegacyIds.Length > 64 || LegacyIds.Distinct(StringComparer.Ordinal).Count() != LegacyIds.Length
            || CanonicalId is null && LegacyIds.Length != 0 || CanonicalId is not null && LegacyIds.Contains(CanonicalId, StringComparer.Ordinal))
            throw new ArgumentException("Invalid ServerBoost:LegacyChannelIds");
        if (restrictNewWebOffersToBoosts && CanonicalId is null)
            throw new ArgumentException("ServerBoost:RestrictNewWebOffersToBoosts requires CanonicalGameServerId");
        if (pauseNewWebServerBoostPurchases && CanonicalId is null)
            throw new ArgumentException("ServerBoost:PauseNewWebServerBoostPurchases requires CanonicalGameServerId");
        RestrictNewWebOffersToBoosts = restrictNewWebOffersToBoosts;
        PauseNewWebServerBoostPurchases = pauseNewWebServerBoostPurchases;
        SourceIds = CanonicalId is null ? [] : [CanonicalId, .. LegacyIds];
    }

    internal bool IsNewTarget(string channelId) => CanonicalId is null || channelId == CanonicalId;

    internal string? ResolveQueuedTarget(string originalChannelId) =>
        CanonicalId is null || originalChannelId == CanonicalId ? originalChannelId
        : LegacyIds.Contains(originalChannelId, StringComparer.Ordinal) ? CanonicalId : null;

    internal IEnumerable<ManagedNetworkChannel> GameChannels(ManagedNetworkSettings? settings) =>
        (settings?.Channels ?? []).Where(channel => channel.IsGame
            && (CanonicalId is null || string.Equals(channel.ServerId, CanonicalId, StringComparison.OrdinalIgnoreCase)));

    private static string Normalize(string id)
    {
        if (id is null || !ServerIdPattern.IsMatch(id))
            throw new ArgumentException("Invalid ServerBoost server ID: expected a configured, unpadded server ID");
        return id.ToLowerInvariant();
    }
}
