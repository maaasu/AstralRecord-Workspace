using AstralRecordApi.Models;

namespace AstralRecordApi.Services;

public static class NetworkAccessPolicy
{
    public const int BuilderPermission = 10;
    public const int AdminPermission = 99;

    public static NetworkChannelAccessResponse Evaluate(Guid userUuid, string serverId, ManagedNetworkSettings? settings, int storedPermission, AccountBenefitsResponse? benefits = null)
    {
        var webAdmin = settings?.AuthorityUsers.Contains(userUuid) == true;
        var gameAdmin = !webAdmin && settings?.GameAdminUsers.Contains(userUuid) == true;
        var builder = !webAdmin && !gameAdmin && settings?.BuilderUsers.Contains(userUuid) == true;
        var isAdmin = webAdmin || gameAdmin;
        var permission = isAdmin ? AdminPermission : builder ? BuilderPermission : storedPermission == AdminPermission ? AdminPermission : 0;
        var vip = benefits?.VipTier is "DONER" or "ASTRALDER";
        var channel = settings?.Channels.FirstOrDefault(channel => string.Equals(channel.ServerId, serverId, StringComparison.OrdinalIgnoreCase));
        var whitelistEnabled = settings?.WhitelistEnabled == true;
        var whitelist = settings?.WhitelistUsers.Contains(userUuid) == true;
        var allowed = channel is not null
            && (!whitelistEnabled || isAdmin || builder || whitelist)
            && (!channel.DonorOnly || permission >= AdminPermission || builder || whitelist || vip);
        return new(userUuid, serverId, channel is not null, isAdmin, false, whitelist, whitelistEnabled, allowed, permission,
            channel?.DonorOnly ?? false, vip, benefits?.VipTier ?? "NONE", benefits?.VipExpiresAt, builder, webAdmin);
    }
}
