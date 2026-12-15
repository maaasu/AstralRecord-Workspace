namespace AstralRecordWeb.Models;

/// <summary>各サーバーの参加可能役職として設定できるロール識別子。</summary>
public static class NetworkJoinRoles
{
    public const string WebAdmin = "web_admin";
    public const string GameAdmin = "game_admin";
    public const string Builder = "builder";
    public const string Whitelist = "whitelist";
    public const string Vip = "vip";
    public const string Player = "player";

    public static readonly IReadOnlyList<(string Key, string Label)> Options =
    [
        (WebAdmin, "Web有効管理者"),
        (GameAdmin, "Web無効管理者"),
        (Builder, "ビルダー"),
        (Whitelist, "ホワイトリスト"),
        (Vip, "VIP（DONER / ASTRALDER）"),
        (Player, "一般プレイヤー"),
    ];

    public static readonly IReadOnlyList<string> All =
        [WebAdmin, GameAdmin, Builder, Whitelist, Vip, Player];
}

public sealed class ManagedNetworkSettings
{
    public int Revision { get; init; }
    public string LobbyServerId { get; init; } = "lobby";
    public int TransferCooldownSeconds { get; init; } = 30;
    public int TabRefreshSeconds { get; init; } = 2;
    public int PresenceHeartbeatSeconds { get; init; } = 10;
    public IReadOnlyList<Guid> WhitelistUsers { get; init; } = [];
    public IReadOnlyList<Guid> AuthorityUsers { get; init; } = [];
    public IReadOnlyList<Guid> GameAdminUsers { get; init; } = [];
    public IReadOnlyList<Guid> BuilderUsers { get; init; } = [];
    public IReadOnlyList<ManagedNetworkChannel> Channels { get; init; } = [];
    // Response-only display metadata. UUID lists remain the persisted authority.
    public IReadOnlyList<NetworkManagedPlayer> Players { get; init; } = [];
}

public sealed class ManagedNetworkChannel
{
    public string ServerId { get; init; } = string.Empty;
    public string DisplayName { get; init; } = string.Empty;
    public bool IsGame { get; init; }
    public bool NetworkBoostEnabled { get; init; }
    public int MaxPlayers { get; init; } = 30;
    public int DonorExtraPlayers { get; init; }
    public int AdminExtraPlayers { get; init; }
    public bool DiscordEnabled { get; init; } = true;
    public IReadOnlyList<string>? AllowedRoles { get; init; }
}

public sealed record NetworkManagedPlayer(Guid UserUuid, string Mcid);

public sealed class NetworkBanStateResponse
{
    public Guid UserUuid { get; init; }
    public string Mcid { get; init; } = string.Empty;
    public int Revision { get; init; }
    public bool IsBanned { get; init; }
    public bool IsActive { get; init; }
    public bool IsIndefinite { get; init; }
    public DateTimeOffset? ExpiresAtUtc { get; init; }
    public string? Reason { get; init; }
    public DateTimeOffset ServerTimeUtc { get; init; }
}

public sealed class NetworkBanUpdateRequest
{
    public int ExpectedRevision { get; init; }
    public bool IsBanned { get; init; }
    public DateTimeOffset? ExpiresAtUtc { get; init; }
    public string? Reason { get; init; }
}

public sealed record NetworkChannelAccessResponse(
    Guid UserUuid, string ServerId, bool ChannelKnown, bool IsAuthority,
    bool DebugUser, bool Whitelisted, bool Allowed, int Permission,
    bool IsVip = false, string VipTier = "NONE", DateTime? VipExpiresAt = null,
    bool Builder = false, bool WebAdmin = false, IReadOnlyList<string>? AllowedRoles = null);
