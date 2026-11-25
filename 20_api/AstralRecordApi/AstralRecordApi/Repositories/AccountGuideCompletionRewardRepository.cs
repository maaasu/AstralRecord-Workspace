using System.Data;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

public sealed class AccountGuideCompletionRewardRepository(
    AstralRecordDbContext dbContext,
    IGuideRepository guideRepository,
    IItemRepository itemRepository) : IAccountGuideCompletionRewardRepository
{
    public async Task<AccountGuideCompletionRewardResponse> GetAsync(Guid accountId, string guideId)
    {
        await EnsureAccountExistsAsync(accountId);
        var receipt = await FindReceiptAsync(accountId, guideId);
        var guide = guideRepository.GetById(guideId);
        var configured = TryGetRewards(guide, out _);
        var completed = await AreGuideStepsCompleteAsync(accountId, guide);
        return CreateResponse(accountId, guideId, configured, completed, receipt);
    }

    public async Task<AccountGuideCompletionRewardResponse> ClaimAsync(
        Guid accountId, string guideId, Guid updatedBy, GuideRewardsResponse? expectedRewards = null)
    {
        if (updatedBy == Guid.Empty)
            throw new AccountGuideCompletionRewardUnavailableException("updatedBy is required.");

        // Read the master data before locking the account in the game DB.
        var guide = guideRepository.GetById(guideId);
        var configured = TryGetRewards(guide, out var rewards);
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            return await ClaimInTransactionAsync(accountId, guideId, updatedBy, guide, configured, rewards, expectedRewards);
        });
    }

    private async Task<AccountGuideCompletionRewardResponse> ClaimInTransactionAsync(
        Guid accountId, string guideId, Guid updatedBy, GuideResponse? guide,
        bool configured, IReadOnlyList<MailRewardResponse> rewards, GuideRewardsResponse? expectedRewards)
    {
        await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);
        await EnsureAccountExistsAsync(accountId, lockForClaim: true);
        var receipt = await FindReceiptAsync(accountId, guideId);
        var completed = await AreGuideStepsCompleteAsync(accountId, guide);
        if (receipt is not null)
            return CreateResponse(accountId, guideId, configured, completed, receipt);

        if (expectedRewards is not null && !RewardsMatch(guide?.Rewards, expectedRewards))
            throw new AccountGuideCompletionRewardUnavailableException("Guide completion rewards have changed.");
        if (!configured)
            throw new AccountGuideCompletionRewardUnavailableException("Guide completion reward is not configured.");
        if (!completed)
            throw new AccountGuideCompletionRewardUnavailableException("All guide steps must be complete.");

        var now = DateTime.UtcNow;
        var mailId = MailIdFor(accountId, guideId);
        var guideTitle = guide!.Title;
        var chapterOne = guideId == GuideRepository.ChapterOneId;
        var mail = new MailResponse
        {
            SchemaVersion = 1,
            Id = mailId,
            Icon = "WRITABLE_BOOK",
            Title = chapterOne ? "第1章 達成報酬" : $"「{guideTitle}」達成報酬",
            Body = $"{(chapterOne ? "第1章" : string.Empty)}「{guideTitle}」を達成しました。添付された報酬を受け取ってください。",
            PublishFrom = now,
            ReceiveOnRead = true,
            Rewards = rewards,
        };
        dbContext.PlayerMailDeliveries.Add(new PlayerMailDeliveryEntity
        {
            PlayerMailDeliveryId = Guid.NewGuid(),
            AccountId = accountId,
            MailId = mailId,
            PayloadJson = JsonSerializer.Serialize(mail, MasterDataPayloadJson.Options),
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = updatedBy,
            UpdatedBy = updatedBy,
        });
        var newReceipt = new AccountGuideCompletionRewardEntity
        {
            AccountId = accountId,
            GuideId = guideId,
            MailId = mailId,
            ClaimedAt = now,
            ClaimedBy = updatedBy,
        };
        dbContext.AccountGuideCompletionRewards.Add(newReceipt);
        await dbContext.SaveChangesAsync();
        await transaction.CommitAsync();
        return CreateResponse(accountId, guideId, true, true, newReceipt);
    }

    private Task<AccountGuideCompletionRewardEntity?> FindReceiptAsync(Guid accountId, string guideId) =>
        dbContext.AccountGuideCompletionRewards.AsNoTracking()
            .SingleOrDefaultAsync(reward => reward.AccountId == accountId && reward.GuideId == guideId);

    private async Task EnsureAccountExistsAsync(Guid accountId, bool lockForClaim = false)
    {
        bool exists;
        if (lockForClaim && dbContext.Database.IsSqlServer())
        {
            // Serializes claims for the same account before either can observe a missing receipt.
            exists = await dbContext.Database.SqlQuery<Guid>($"SELECT [uuid] AS [Value] FROM [dbo].[account] WITH (UPDLOCK, HOLDLOCK) WHERE [uuid] = {accountId} AND [is_deleted] = 0")
                .AnyAsync();
        }
        else
        {
            exists = await dbContext.Accounts.AsNoTracking()
                .AnyAsync(account => account.Uuid == accountId && !account.IsDeleted);
        }
        if (!exists)
            throw new KeyNotFoundException($"Account not found: {accountId}");
    }

    private async Task<bool> AreGuideStepsCompleteAsync(Guid accountId, GuideResponse? guide)
    {
        if (guide is null || guide.Steps.Count == 0)
            return false;
        var completed = await dbContext.AccountGuideStepProgresses.AsNoTracking()
            .Where(progress => progress.AccountId == accountId && progress.GuideId == guide.Id)
            .Select(progress => new { progress.GuideId, progress.StepId })
            .ToListAsync();
        var completedKeys = completed.Select(progress => (progress.GuideId, progress.StepId)).ToHashSet();
        return guide.Steps.All(step => completedKeys.Contains((guide.Id, step.Id)));
    }

    private bool TryGetRewards(GuideResponse? guide, out IReadOnlyList<MailRewardResponse> rewards)
    {
        rewards = [];
        if (guide?.Rewards is not { Gold: >= 0, Items: not null } settings
            || settings.Gold == 0 && settings.Items.Count == 0)
            return false;

        var attachments = new List<MailRewardResponse>();
        if (settings.Gold > 0)
        {
            attachments.Add(new MailRewardResponse
            {
                ItemId = GoldCurrencyBalanceSupport.BaseGoldItemId,
                Category = "currency",
                Amount = settings.Gold,
            });
        }

        if (settings.Items.Count > 0)
        {
            var activeItems = itemRepository.GetAllSummaries()
                .ToDictionary(item => item.Id, StringComparer.OrdinalIgnoreCase);
            foreach (var reward in settings.Items)
            {
                // Pets and eggs need an existing owned instance before a mail delivery can grant them.
                if (reward is null || reward.Amount <= 0
                    || !activeItems.TryGetValue(reward.ItemId, out var item)
                    || !string.Equals(item.Category, reward.Category, StringComparison.OrdinalIgnoreCase)
                    || string.Equals(item.Category, "pet", StringComparison.OrdinalIgnoreCase)
                    || string.Equals(item.Category, "pet_egg", StringComparison.OrdinalIgnoreCase))
                    return false;

                attachments.Add(new MailRewardResponse
                {
                    ItemId = item.Id,
                    Category = item.Category,
                    Amount = reward.Amount,
                });
            }
        }

        rewards = attachments;
        return true;
    }

    private static bool RewardsMatch(GuideRewardsResponse? current, GuideRewardsResponse expected) =>
        current is not null && current.Gold == expected.Gold
        && current.Items is not null && expected.Items is not null
        && current.Items.Select(item => (item?.ItemId, item?.Category, item?.Amount))
            .SequenceEqual(expected.Items.Select(item => (item?.ItemId, item?.Category, item?.Amount)));

    private static AccountGuideCompletionRewardResponse CreateResponse(
        Guid accountId, string guideId, bool configured, bool allCompleted, AccountGuideCompletionRewardEntity? receipt) =>
        new(accountId, guideId, configured, allCompleted, receipt is not null,
            configured && allCompleted && receipt is null, receipt?.MailId);

    private static string MailIdFor(Guid accountId, string guideId)
    {
        var prefix = $"guide-completion-{accountId:N}";
        if (guideId == GuideRepository.ChapterOneId) return prefix;

        var guideHash = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(guideId)));
        return $"{prefix}-{guideHash}";
    }
}
