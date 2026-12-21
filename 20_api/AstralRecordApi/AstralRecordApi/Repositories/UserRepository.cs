using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public class UserRepository(
    AstralRecordDbContext dbContext,
    HistoryDbContext historyDbContext, INetworkManagementRepository? network = null) : IUserRepository
{
    public async Task<UserResponse?> GetByUuidAsync(Guid uuid)
    {
        var user = await dbContext.Users
            .AsNoTracking()
            .FirstOrDefaultAsync(x => x.Uuid == uuid && !x.IsDeleted);

        return user is null ? null : await MapToResponseAsync(user);
    }

    public async Task<UserResponse?> GetByMcidAsync(string mcid)
    {
        var normalizedMcid = mcid.Trim();
        if (normalizedMcid.Length == 0)
            return null;

        var user = await dbContext.Users
            .AsNoTracking()
            .FirstOrDefaultAsync(x => x.Mcid == normalizedMcid && !x.IsDeleted);

        return user is null ? null : await MapToResponseAsync(user);
    }

    public async Task<IReadOnlyList<string>> GetMcidsAsync(string? prefix)
    {
        var normalizedPrefix = prefix?.Trim() ?? string.Empty;
        var query = dbContext.Users
            .AsNoTracking()
            .Where(x => !x.IsDeleted);

        if (normalizedPrefix.Length > 0)
            query = query.Where(x => x.Mcid.StartsWith(normalizedPrefix));

        return await query
            .OrderBy(x => x.Mcid)
            .Select(x => x.Mcid)
            .ToListAsync();
    }

    public async Task<bool> HasOtherByGlobalIpAsync(string globalIp, Guid excludingUuid)
    {
        var normalizedIp = globalIp.Trim();
        if (normalizedIp.Length == 0)
            return false;

        return await dbContext.Users
            .AsNoTracking()
            .AnyAsync(x => !x.IsDeleted && x.Uuid != excludingUuid && x.GlobalIp == normalizedIp);
    }

    public async Task<UserResponse> CreateAsync(UserCreateRequest request)
    {
        var now = DateTime.UtcNow;
        var user = new UserEntity
        {
            Uuid = request.Uuid,
            Mcid = request.Mcid,
            JoinDate = request.JoinDate,
            LastJoinDate = request.LastJoinDate,
            GlobalIp = request.GlobalIp,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = request.CreatedBy,
            UpdatedBy = request.CreatedBy,
        };

        await dbContext.Users.AddAsync(user);
        await dbContext.SaveChangesAsync();

        return await MapToResponseAsync(user);
    }

    public async Task<UserResponse?> UpdateAsync(Guid uuid, UserUpdateRequest request)
    {
        var user = await dbContext.Users
            .FirstOrDefaultAsync(x => x.Uuid == uuid && !x.IsDeleted);

        if (user is null)
            return null;

        if (request.Mcid is not null)
            user.Mcid = request.Mcid;

        if (request.LastJoinDate.HasValue)
            user.LastJoinDate = request.LastJoinDate.Value;

        if (request.GlobalIp is not null)
            user.GlobalIp = request.GlobalIp;

        if (request.AccountId.HasValue)
            user.AccountId = request.AccountId.Value;


        if (request.KickIp.HasValue)
            user.KickIp = request.KickIp.Value;


        user.UpdatedAt = DateTime.UtcNow;
        user.UpdatedBy = request.UpdatedBy;

        await dbContext.SaveChangesAsync();

        return await MapToResponseAsync(user);
    }

    public async Task<UserHistoryResponse> CreateHistoryAsync(UserHistoryCreateRequest request)
    {
        var now = DateTime.UtcNow;
        var history = new UserHistoryEntity
        {
            UserUuid = request.UserUuid,
            EventTime = request.EventTime,
            EventType = request.EventType,
            Source = string.IsNullOrWhiteSpace(request.Source) ? "PLUGIN" : request.Source,
            Message = request.Message,
            PayloadJson = request.PayloadJson,
            CreatedAt = now,
        };

        await historyDbContext.UserHistories.AddAsync(history);
        await historyDbContext.SaveChangesAsync();

        return MapToHistoryResponse(history);
    }

    private async Task<UserResponse> MapToResponseAsync(UserEntity user)
    {
        var ban = network is null ? null : await network.GetBanAsync(user.Uuid);
        var settings = network is null ? null : await network.GetSettingsAsync();
        return new UserResponse
        {
            Uuid = user.Uuid,
            Mcid = user.Mcid,
            JoinDate = user.JoinDate,
            LastJoinDate = user.LastJoinDate,
            GlobalIp = user.GlobalIp,
            AccountId = user.AccountId,
            BanIndefinite = ban?.IsIndefinite == true,
            BanDate = ban?.ExpiresAtUtc?.LocalDateTime,
            KickIp = user.KickIp,
            Permission = Services.NetworkAccessPolicy.Evaluate(user.Uuid, "", settings).Permission,
            CreatedAt = user.CreatedAt,
            UpdatedAt = user.UpdatedAt,
            CreatedBy = user.CreatedBy,
            UpdatedBy = user.UpdatedBy,
            IsDeleted = user.IsDeleted,
        };
    }

    private static UserHistoryResponse MapToHistoryResponse(UserHistoryEntity history) => new()
    {
        HistoryId = history.HistoryId,
        UserUuid = history.UserUuid,
        EventTime = history.EventTime,
        EventType = history.EventType,
        Source = history.Source,
        Message = history.Message,
        PayloadJson = history.PayloadJson,
        CreatedAt = history.CreatedAt,
    };
}
