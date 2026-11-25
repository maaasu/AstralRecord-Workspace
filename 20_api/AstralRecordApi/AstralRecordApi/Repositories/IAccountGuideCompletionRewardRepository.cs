using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public interface IAccountGuideCompletionRewardRepository
{
    Task<AccountGuideCompletionRewardResponse> GetAsync(Guid accountId, string guideId);
    Task<AccountGuideCompletionRewardResponse> ClaimAsync(
        Guid accountId, string guideId, Guid updatedBy, GuideRewardsResponse? expectedRewards = null);
}
