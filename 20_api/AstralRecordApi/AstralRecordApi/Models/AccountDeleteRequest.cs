using System.Text.Json.Serialization;

namespace AstralRecordApi.Models;

/// <summary>アカウント削除を実行した主体を表します。</summary>
public class AccountDeleteRequest
{
    /// <summary>実行者UUID。ゲームサーバーのコンソールは nil UUID を明示します。</summary>
    [JsonRequired]
    public Guid DeletedBy { get; set; }
}
