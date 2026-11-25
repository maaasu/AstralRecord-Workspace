namespace AstralRecordApi.Models;

public class AccountGuideCompletionRewardClaimRequest
{
    public Guid UpdatedBy { get; set; }
}

public sealed class GuideCompletionRewardClaimRequest : AccountGuideCompletionRewardClaimRequest
{
    /// <summary>画面で案内した報酬です。指定時は現在のガイド定義と一致する場合だけ発行します。</summary>
    public GuideRewardsResponse? ExpectedRewards { get; init; }
}

public sealed record AccountGuideCompletionRewardResponse(
    Guid AccountId,
    string GuideId,
    bool Configured,
    bool AllCompleted,
    bool Claimed,
    bool CanClaim,
    string? MailId);

public sealed class AccountGuideCompletionRewardUnavailableException(string reason) : Exception(reason);
