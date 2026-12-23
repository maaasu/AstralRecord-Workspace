using System.Text.Json.Serialization;

namespace AstralRecordApi.Models;

/// <summary>各サーバーの参加可能役職として設定できるロール識別子。</summary>
public static class NetworkJoinRoles
{
    public const string WebAdmin = "web_admin";
    public const string GameAdmin = "game_admin";
    public const string Builder = "builder";
    public const string Whitelist = "whitelist";
    public const string Vip = "vip";
    public const string Player = "player";

    public static readonly IReadOnlyList<string> All =
        [WebAdmin, GameAdmin, Builder, Whitelist, Vip, Player];

    public static IReadOnlyList<string> Normalize(IEnumerable<string>? roles)
    {
        if (roles is null) return All;
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var role in roles)
        {
            var trimmed = role?.Trim();
            if (string.IsNullOrEmpty(trimmed)) continue;
            var canonical = All.FirstOrDefault(x => string.Equals(x, trimmed, StringComparison.OrdinalIgnoreCase))
                ?? throw new ArgumentException($"不正な参加可能役職が指定されています: {trimmed}");
            set.Add(canonical);
        }
        return All.Where(set.Contains).ToArray();
    }

    /// <summary>旧形式（ネットワーク全体のホワイトリスト / VIP限定）の保存済み JSON から参加可能役職を引き継ぐ。</summary>
    public static IReadOnlyList<string> ResolveFromLegacy(bool legacyWhitelistEnabled, bool legacyDonorOnly)
    {
        if (legacyWhitelistEnabled) return [WebAdmin, GameAdmin, Builder, Whitelist];
        if (legacyDonorOnly) return [WebAdmin, GameAdmin, Builder, Whitelist, Vip];
        return All;
    }
}

public sealed class ManagedNetworkSettings
{
    public int Revision { get; init; }
    public string LobbyServerId { get; init; } = "lobby";
    public int TransferCooldownSeconds { get; init; } = 30;
    public int TabRefreshSeconds { get; init; } = 2;
    public int PresenceHeartbeatSeconds { get; init; } = 10;
    /// <summary>旧形式 JSON からの移行読込専用。保存時は出力しない。</summary>
    [JsonPropertyName("whitelistEnabled")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingDefault)]
    public bool LegacyWhitelistEnabled { get; init; }
    public IReadOnlyList<Guid> WhitelistUsers { get; init; } = [];
    /// <summary>Web 有効管理者（Web 管理画面とゲーム内管理コマンドの両方を利用可能）。</summary>
    public IReadOnlyList<Guid> AuthorityUsers { get; init; } = [];
    /// <summary>Web 無効管理者（ゲーム内管理コマンドのみ利用可能、Web 管理画面は利用不可）。</summary>
    public IReadOnlyList<Guid> GameAdminUsers { get; init; } = [];
    /// <summary>ビルダー（ゲーム内建築系コマンドのみ利用可能、Web 管理画面は利用不可）。</summary>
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
    /// <summary>このサーバーへ参加可能な役職（<see cref="NetworkJoinRoles"/>）。未設定時は旧形式または全役職許可へ解決される。</summary>
    public IReadOnlyList<string>? AllowedRoles { get; init; }
    /// <summary>旧形式 JSON からの移行読込専用。保存時は出力しない。</summary>
    [JsonPropertyName("donorOnly")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingDefault)]
    public bool LegacyDonorOnly { get; init; }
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
    /// <summary>ゲームDB・管理DBに未登録のオンラインプレイヤーを新規BANするときに保持するMCID。</summary>
    public string? Mcid { get; init; }
}

public sealed record NetworkChannelAccessResponse(
    Guid UserUuid, string ServerId, bool ChannelKnown, bool IsAuthority,
    bool DebugUser, bool Whitelisted, bool Allowed, int Permission, bool IsVip = false,
    string VipTier = "NONE", DateTime? VipExpiresAt = null, bool Builder = false, bool WebAdmin = false,
    IReadOnlyList<string>? AllowedRoles = null);
