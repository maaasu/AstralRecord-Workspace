using AstralRecordApi.Models;

namespace AstralRecordApi.Services;

public static class NetworkAccessPolicy
{
    public const int BuilderPermission = 10;
    public const int AdminPermission = 99;

    public static IReadOnlyList<string> ResolveAllowedRoles(ManagedNetworkChannel channel, ManagedNetworkSettings? settings = null)
        => channel.AllowedRoles is not null
            ? NetworkJoinRoles.Normalize(channel.AllowedRoles)
            : NetworkJoinRoles.ResolveFromLegacy(settings?.LegacyWhitelistEnabled == true, channel.LegacyDonorOnly);

    public static NetworkChannelAccessResponse Evaluate(Guid userUuid, string serverId, ManagedNetworkSettings? settings, int storedPermission, AccountBenefitsResponse? benefits = null)
    {
        var webAdmin = settings?.AuthorityUsers.Contains(userUuid) == true;
        var gameAdmin = !webAdmin && settings?.GameAdminUsers.Contains(userUuid) == true;
        var builder = !webAdmin && !gameAdmin && settings?.BuilderUsers.Contains(userUuid) == true;
        var legacyAdmin = !webAdmin && !gameAdmin && !builder && storedPermission == AdminPermission;
        var isAdmin = webAdmin || gameAdmin;
        var effectiveGameAdmin = gameAdmin || legacyAdmin;
        var permission = isAdmin || legacyAdmin ? AdminPermission : builder ? BuilderPermission : 0;
        var vip = benefits?.VipTier is "DONER" or "ASTRALDER";
        var channel = settings?.Channels.FirstOrDefault(channel => string.Equals(channel.ServerId, serverId, StringComparison.OrdinalIgnoreCase));
        var whitelist = settings?.WhitelistUsers.Contains(userUuid) == true;
        var allowedRoles = channel is null ? [] : ResolveAllowedRoles(channel, settings);
        var isGeneralPlayer = !webAdmin && !effectiveGameAdmin && !builder && !whitelist && !vip;
        var allowed = channel is not null && (
            (webAdmin && allowedRoles.Contains(NetworkJoinRoles.WebAdmin, StringComparer.OrdinalIgnoreCase))
            || (effectiveGameAdmin && allowedRoles.Contains(NetworkJoinRoles.GameAdmin, StringComparer.OrdinalIgnoreCase))
            || (builder && allowedRoles.Contains(NetworkJoinRoles.Builder, StringComparer.OrdinalIgnoreCase))
            || (whitelist && allowedRoles.Contains(NetworkJoinRoles.Whitelist, StringComparer.OrdinalIgnoreCase))
            || (vip && allowedRoles.Contains(NetworkJoinRoles.Vip, StringComparer.OrdinalIgnoreCase))
            || (isGeneralPlayer && allowedRoles.Contains(NetworkJoinRoles.Player, StringComparer.OrdinalIgnoreCase)));
        return new(userUuid, serverId, channel is not null, isAdmin, false, whitelist, allowed, permission,
            vip, benefits?.VipTier ?? "NONE", benefits?.VipExpiresAt, builder, webAdmin, allowedRoles);
    }
}
