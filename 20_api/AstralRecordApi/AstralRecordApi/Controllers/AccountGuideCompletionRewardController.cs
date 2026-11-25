using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Mvc;

namespace AstralRecordApi.Controllers;

[ApiController]
[Route("api/account-guide/{accountId:guid}")]
[ProducesResponseType(typeof(AccountGuideCompletionRewardResponse), StatusCodes.Status200OK)]
[ProducesResponseType(StatusCodes.Status404NotFound)]
public sealed class AccountGuideCompletionRewardController(IAccountGuideCompletionRewardRepository repository) : ControllerBase
{
    /// <summary>第1章の達成報酬を請求できるか確認します。</summary>
    [HttpGet("completion-reward")]
    public Task<IActionResult> GetChapterOne(Guid accountId) => Get(accountId, GuideRepository.ChapterOneId);

    /// <summary>ガイドの達成報酬を請求できるか確認します。</summary>
    [HttpGet("guides/{guideId}/completion-reward")]
    public async Task<IActionResult> Get(Guid accountId, string guideId)
    {
        try { return Ok(await repository.GetAsync(accountId, guideId)); }
        catch (KeyNotFoundException) { return NotFound(); }
    }

    /// <summary>第1章の達成報酬を請求して、メールで受け取ります。</summary>
    [HttpPost("completion-reward/claim")]
    [ProducesResponseType(StatusCodes.Status409Conflict)]
    public Task<IActionResult> ClaimChapterOne(Guid accountId, [FromBody] AccountGuideCompletionRewardClaimRequest request) =>
        ClaimReward(accountId, GuideRepository.ChapterOneId, request.UpdatedBy, null);

    /// <summary>ガイドの達成報酬を請求します。画面で案内した報酬を指定すると、発行前に現在の定義と照合します。</summary>
    [HttpPost("guides/{guideId}/completion-reward/claim")]
    [ProducesResponseType(StatusCodes.Status409Conflict)]
    public Task<IActionResult> Claim(Guid accountId, string guideId, [FromBody] GuideCompletionRewardClaimRequest request) =>
        ClaimReward(accountId, guideId, request.UpdatedBy, request.ExpectedRewards);

    private async Task<IActionResult> ClaimReward(
        Guid accountId, string guideId, Guid updatedBy, GuideRewardsResponse? expectedRewards)
    {
        try { return Ok(await repository.ClaimAsync(accountId, guideId, updatedBy, expectedRewards)); }
        catch (AccountGuideCompletionRewardUnavailableException exception) { return Conflict(exception.Message); }
        catch (KeyNotFoundException) { return NotFound(); }
    }
}
