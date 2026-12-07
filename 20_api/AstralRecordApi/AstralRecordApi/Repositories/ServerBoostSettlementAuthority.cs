using System.Security.Cryptography;
using System.Text;
using AstralRecordApi.Data;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>統合後のオンライン購入に必要な、現在のサーバー起動世代とアカウント所有権。</summary>
internal static class ServerBoostSettlementAuthority
{
    internal static async Task<bool> HasCurrentLeaseAsync(AstralRecordDbContext db, string canonicalId,
        AstraldShopProcessRequest request, TimeProvider clock)
    {
        var serverId = request.ServerId;
        var token = request.AccountLeaseToken;
        if (!string.Equals(serverId, canonicalId, StringComparison.OrdinalIgnoreCase)
            || request.ServerSessionId is not Guid boot || boot == Guid.Empty
            || request.AccountSessionId is not Guid lease || lease == Guid.Empty
            || token is null || token.Length != 64
            || token.Any(c => c is not (>= '0' and <= '9' or >= 'a' and <= 'f')))
            return false;

        // This row remains locked for reads until the enclosing Serializable
        // transaction finishes, fencing a restart between proof and settlement.
        var runtime = await db.SkillTreeServerRuntimes.AsNoTracking()
            .SingleOrDefaultAsync(x => x.ServerId == serverId);
        if (runtime is null || runtime.ServerSessionId != boot) return false;

        // Caller already holds the account update lock, the same one used by
        // lease changes. Expiry is not used to infer that a player is offline.
        var session = await SkillTreeSessionReads.Query(db).AsNoTracking().SingleOrDefaultAsync(x =>
            x.AccountId == request.AccountId && x.AccountSessionId == lease && x.ServerId == serverId
            && x.ServerSessionId == boot && !x.Closed);

        // Measure once after both authoritative reads: waiting for a SQL lock can
        // consume the remaining runtime heartbeat or lease window.
        var now = clock.GetUtcNow().UtcDateTime;
        if (session is null || session.ExpiresAtUtc <= now
            || !SkillTreeOperationRepository.IsReadyAndCurrent(runtime, now)) return false;
        var suppliedHash = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(token)));
        return CryptographicOperations.FixedTimeEquals(
            Encoding.UTF8.GetBytes(session.LeaseTokenHash), Encoding.UTF8.GetBytes(suppliedHash));
    }
}
