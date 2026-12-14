using System.Security.Claims;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Authorization;

namespace AstralRecordWeb.Authorization;

/// <summary>ビルダーまたは Web 管理者であることを API 照会で判定します。</summary>
public sealed class BuilderAccessAuthorizationHandler(BuildTicketApiClient buildTicketApiClient)
    : AuthorizationHandler<BuilderAccessRequirement>
{
    protected override async Task HandleRequirementAsync(
        AuthorizationHandlerContext context,
        BuilderAccessRequirement requirement)
    {
        var userUuidText = context.User.FindFirstValue(ClaimTypes.NameIdentifier);
        if (!Guid.TryParse(userUuidText, out var userUuid))
            return;

        var access = await buildTicketApiClient.GetAccessAsync(userUuid, CancellationToken.None);
        if (access.Allowed)
            context.Succeed(requirement);
    }
}

public sealed class BuilderAccessRequirement : IAuthorizationRequirement;
