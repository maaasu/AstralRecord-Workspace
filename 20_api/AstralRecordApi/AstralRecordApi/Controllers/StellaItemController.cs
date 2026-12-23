using AstralRecordApi.Data;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Controllers;

[ApiController]
[Route("api/stella-items")]
[Authorize]
public sealed class StellaItemController(AstralRecordDbContext dbContext) : ControllerBase
{
    [HttpGet]
    public async Task<IActionResult> ListAsync([FromQuery(Name = "account_id")] Guid accountId, CancellationToken cancellationToken)
    {
        if (accountId == Guid.Empty)
            return BadRequest(new { message = "account_id is required." });

        var items = await dbContext.StellaItemInstances.AsNoTracking()
            .Where(row => row.AccountId == accountId && !row.IsDeleted)
            .OrderBy(row => row.CreatedAt)
            .Select(row => new
            {
                instanceId = row.InstanceId,
                accountId = row.AccountId,
                itemId = row.ItemId,
                itemKind = row.ItemKind,
                growthLevel = row.GrowthLevel,
                sourceType = row.SourceType,
                detailsJson = row.DetailsJson,
                version = row.Version,
                createdAt = row.CreatedAt,
                updatedAt = row.UpdatedAt,
            })
            .ToListAsync(cancellationToken);

        return Ok(items);
    }
}
