using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class AccountGuideCompletionRewardRepositoryTests
{
    private const string ChapterOneId = "beginner_onboarding";
    private const string ChapterTwoId = "beginner_grassboar_hunt";

    [Fact]
    public async Task UnconfiguredRewardDoesNotConsumeClaim()
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        await using var context = fixture.NewContext();
        var repository = NewRepository(context, [Guide(ChapterOneId, "step-a")], configured: false);

        var status = await repository.GetAsync(fixture.AccountId, ChapterOneId);
        Assert.True(status.AllCompleted);
        Assert.False(status.Configured);
        Assert.False(status.CanClaim);
        await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
            () => repository.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId));
        Assert.Empty(await context.AccountGuideCompletionRewards.ToListAsync());
        Assert.Empty(await context.PlayerMailDeliveries.ToListAsync());
    }

    [Theory]
    [InlineData("unknown-item", "MATERIAL", "1")]
    [InlineData("99a00001", "ORB", "3000")]
    [InlineData("99a99999", "CURRENCY", "3000")]
    [InlineData("reward-item", "ORB", "1")]
    [InlineData("reward-item", "MATERIAL", "0")]
    [InlineData("reward-pet", "PET", "1")]
    [InlineData("reward-egg", "PET_EGG", "1")]
    public async Task InvalidRewardConfigurationDoesNotConsumeClaim(
        string itemId, string category, string amount)
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        await using var context = fixture.NewContext();
        var repository = NewRepository(context, [Guide(ChapterOneId, "step-a")],
            itemId: itemId, category: category, amount: int.Parse(amount));

        Assert.False((await repository.GetAsync(fixture.AccountId, ChapterOneId)).Configured);
        await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
            () => repository.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId));
        Assert.Empty(await context.AccountGuideCompletionRewards.ToListAsync());
        Assert.Empty(await context.PlayerMailDeliveries.ToListAsync());
    }

    [Fact]
    public async Task ClaimRequiresEveryChapterOneStepAndNonEmptyChapterOneMaster()
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        await fixture.CompleteAsync(ChapterTwoId, "step-b");
        await using var context = fixture.NewContext();
        var chapterTwo = Guide(ChapterTwoId, "step-b");
        var repository = NewRepository(context, [Guide(ChapterOneId, "step-a", "step-b"), chapterTwo]);

        Assert.False((await repository.GetAsync(fixture.AccountId, ChapterOneId)).AllCompleted);
        await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
            () => repository.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId));
        Assert.False((await NewRepository(context, [chapterTwo])
            .GetAsync(fixture.AccountId, ChapterOneId)).AllCompleted);
        Assert.False((await NewRepository(context, [Guide(ChapterOneId)])
            .GetAsync(fixture.AccountId, ChapterOneId)).AllCompleted);

        await fixture.CompleteAsync(ChapterOneId, "step-b");
        Assert.True((await repository.GetAsync(fixture.AccountId, ChapterOneId)).CanClaim);
    }

    [Fact]
    public async Task ClaimPersistsMailAndReceiptTogetherAndRetryDoesNotDuplicate()
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        await using (var firstContext = fixture.NewContext())
        {
            var first = await NewRepository(firstContext, [Guide(ChapterOneId, "step-a")])
                .ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId);
            Assert.True(first.Claimed);
            Assert.False(first.CanClaim);
            Assert.Equal($"guide-completion-{fixture.AccountId:N}", first.MailId);
        }

        await using (var retryContext = fixture.NewContext())
        {
            var retry = await NewRepository(retryContext, [Guide(ChapterOneId, "step-a")])
                .ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId);
            Assert.True(retry.Claimed);
        }

        await using var verification = fixture.NewContext();
        var receipt = Assert.Single(await verification.AccountGuideCompletionRewards.ToListAsync());
        var mail = Assert.Single(await verification.PlayerMailDeliveries.ToListAsync());
        Assert.Equal(mail.MailId, receipt.MailId);
        Assert.Contains("reward-item", mail.PayloadJson);
        Assert.Single(await verification.AccountGuideStepProgresses.ToListAsync());

        // Publishing Chapter 2 leaves the Chapter 1 completion and receipt usable.
        var afterAddition = await NewRepository(verification,
            [Guide(ChapterOneId, "step-a"), Guide(ChapterTwoId, "step-new")])
            .GetAsync(fixture.AccountId, ChapterOneId);
        Assert.True(afterAddition.AllCompleted);
        Assert.True(afterAddition.Claimed);
        Assert.False(afterAddition.CanClaim);
    }

    [Fact]
    public async Task MailWriteFailureRollsBackReceiptAndCanBeRetried()
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        var mailId = $"guide-completion-{fixture.AccountId:N}";
        await using (var setup = fixture.NewContext())
        {
            setup.PlayerMailDeliveries.Add(new PlayerMailDeliveryEntity
            {
                PlayerMailDeliveryId = Guid.NewGuid(), AccountId = fixture.AccountId,
                MailId = mailId, PayloadJson = "{}", Version = 1,
                CreatedAt = DateTime.UtcNow, UpdatedAt = DateTime.UtcNow,
                CreatedBy = fixture.UserId, UpdatedBy = fixture.UserId,
            });
            await setup.SaveChangesAsync();
        }
        await using (var context = fixture.NewContext())
        {
            var repository = NewRepository(context, [Guide(ChapterOneId, "step-a")]);
            await Assert.ThrowsAsync<DbUpdateException>(
                () => repository.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId));
        }
        await using (var verify = fixture.NewContext())
        {
            Assert.Empty(await verify.AccountGuideCompletionRewards.ToListAsync());
            await verify.PlayerMailDeliveries.ExecuteDeleteAsync();
        }
        await using (var retry = fixture.NewContext())
        {
            Assert.True((await NewRepository(retry, [Guide(ChapterOneId, "step-a")])
                .ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId)).Claimed);
        }
    }

    [Fact]
    public async Task MasterRewardsDeliverExactAmountsAndClaimsAreIndependentByGuide()
    {
        await using var fixture = await Fixture.CreateAsync();
        var chapterOneRewards = new GuideRewardsResponse
        {
            Gold = 3000,
            Items =
            [
                new GuideRewardItemResponse { ItemId = "40a00011", Category = "orb", Amount = 10 },
                new GuideRewardItemResponse { ItemId = "30a00032", Category = "consumable", Amount = 10 },
                new GuideRewardItemResponse { ItemId = "30a00035", Category = "consumable", Amount = 10 },
            ],
        };
        var guides = new[]
        {
            GuideWithRewards(ChapterOneId, chapterOneRewards, "step-a", "step-b"),
            GuideWithRewards(ChapterTwoId, new GuideRewardsResponse { Gold = 125 }, "step-new"),
        };
        await fixture.CompleteAsync(ChapterOneId, "step-a");
        await using (var partialContext = fixture.NewContext())
        {
            var repository = new AccountGuideCompletionRewardRepository(partialContext, new FixedGuideRepository(guides),
                new FixedItemRepository());
            var status = await repository.GetAsync(fixture.AccountId, ChapterOneId);
            Assert.True(status.Configured);
            Assert.False(status.CanClaim);
            await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
                () => repository.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId));
        }

        await fixture.CompleteAsync(ChapterOneId, "step-b");
        await using var context = fixture.NewContext();
        var claims = new AccountGuideCompletionRewardRepository(context, new FixedGuideRepository(guides),
            new FixedItemRepository());
        var first = await claims.ClaimAsync(fixture.AccountId, ChapterOneId, fixture.UserId);
        Assert.Equal(ChapterOneId, first.GuideId);
        Assert.True(first.Claimed);
        Assert.Equal($"guide-completion-{fixture.AccountId:N}", first.MailId);
        Assert.False((await claims.GetAsync(fixture.AccountId, ChapterTwoId)).AllCompleted);
        await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
            () => claims.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId));

        await fixture.CompleteAsync(ChapterTwoId, "step-new");
        Assert.True((await claims.GetAsync(fixture.AccountId, ChapterTwoId)).CanClaim);
        var second = await claims.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId);
        Assert.Equal(ChapterTwoId, second.GuideId);
        Assert.True(second.Claimed);
        Assert.NotNull(second.MailId);
        Assert.NotEqual(first.MailId, second.MailId);
        Assert.InRange(second.MailId.Length, 1, 128);
        Assert.Equal(second.MailId, (await claims.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId)).MailId);

        var deliveries = await context.PlayerMailDeliveries.ToDictionaryAsync(delivery => delivery.MailId);
        Assert.Equal(2, deliveries.Count);
        var firstMail = JsonSerializer.Deserialize<MailResponse>(deliveries[first.MailId!].PayloadJson, MasterDataPayloadJson.Options)!;
        var secondMail = JsonSerializer.Deserialize<MailResponse>(deliveries[second.MailId].PayloadJson, MasterDataPayloadJson.Options)!;
        Assert.Equal(new[]
        {
            ("99a00001", "currency", 3000),
            ("40a00011", "orb", 10),
            ("30a00032", "consumable", 10),
            ("30a00035", "consumable", 10),
        }, firstMail.Rewards.Select(reward => (reward.ItemId, reward.Category, reward.Amount)));
        Assert.All(firstMail.Rewards, reward => Assert.Null(reward.InstanceId));
        var gold = Assert.Single(secondMail.Rewards);
        Assert.Equal(("99a00001", "currency", 125), (gold.ItemId, gold.Category, gold.Amount));
        var receipts = await context.AccountGuideCompletionRewards.ToDictionaryAsync(receipt => receipt.GuideId);
        Assert.Equal(first.MailId, receipts[ChapterOneId].MailId);
        Assert.Equal(second.MailId, receipts[ChapterTwoId].MailId);
    }

    [Theory]
    [InlineData(2999, "40a00011", "orb", 10, true)]
    [InlineData(3000, "40a00001", "orb", 10, true)]
    [InlineData(3000, "40a00011", "consumable", 10, true)]
    [InlineData(3000, "40a00011", "orb", 9, true)]
    [InlineData(3000, "40a00011", "orb", 10, false)]
    public async Task StaleExpectedRewardsDoNotCreateMailOrReceipt(
        int gold, string itemId, string category, int amount, bool includeItem)
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterTwoId, "step-a");
        await using var context = fixture.NewContext();
        var currentRewards = new GuideRewardsResponse
        {
            Gold = 3000,
            Items = [new GuideRewardItemResponse { ItemId = "40a00011", Category = "orb", Amount = 10 }],
        };
        var expectedRewards = new GuideRewardsResponse
        {
            Gold = gold,
            Items = includeItem ? [new GuideRewardItemResponse { ItemId = itemId, Category = category, Amount = amount }] : [],
        };
        var repository = new AccountGuideCompletionRewardRepository(context,
            new FixedGuideRepository([GuideWithRewards(ChapterTwoId, currentRewards, "step-a")]), new FixedItemRepository());

        var rejected = await Assert.ThrowsAsync<AccountGuideCompletionRewardUnavailableException>(
            () => repository.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId, expectedRewards));
        Assert.Equal("Guide completion rewards have changed.", rejected.Message);
        Assert.Empty(await context.PlayerMailDeliveries.ToListAsync());
        Assert.Empty(await context.AccountGuideCompletionRewards.ToListAsync());
        Assert.True((await repository.GetAsync(fixture.AccountId, ChapterTwoId)).CanClaim);
    }

    [Fact]
    public async Task MatchingRewardsAreIssuedAndRetryReturnsReceiptEvenAfterDefinitionChanges()
    {
        await using var fixture = await Fixture.CreateAsync();
        await fixture.CompleteAsync(ChapterTwoId, "step-a");
        await using var context = fixture.NewContext();
        var displayedRewards = new GuideRewardsResponse
        {
            Gold = 125,
            Items = [new GuideRewardItemResponse { ItemId = "40a00011", Category = "orb", Amount = 10 }],
        };
        var repository = new AccountGuideCompletionRewardRepository(context,
            new FixedGuideRepository([GuideWithRewards(ChapterTwoId, displayedRewards, "step-a")]), new FixedItemRepository());
        var claim = await repository.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId, displayedRewards);

        var changedRepository = new AccountGuideCompletionRewardRepository(context,
            new FixedGuideRepository([GuideWithRewards(ChapterTwoId, new GuideRewardsResponse { Gold = 450 }, "step-a")]),
            new FixedItemRepository());
        var retry = await changedRepository.ClaimAsync(fixture.AccountId, ChapterTwoId, fixture.UserId, displayedRewards);
        Assert.Equal(claim, retry);
        Assert.True(retry.Claimed);
        Assert.Single(await context.PlayerMailDeliveries.ToListAsync());
        Assert.Single(await context.AccountGuideCompletionRewards.ToListAsync());
    }

    private static AccountGuideCompletionRewardRepository NewRepository(
        AstralRecordDbContext context, IReadOnlyList<GuideResponse> guides, bool configured = true,
        string itemId = "reward-item", string category = "MATERIAL", int amount = 1)
    {
        var rewards = configured ? new GuideRewardsResponse
        {
            Items = [new GuideRewardItemResponse { ItemId = itemId, Category = category, Amount = amount }],
        } : null;
        var withRewards = guides.Select(guide => GuideWithRewards(guide.Id, rewards,
            guide.Steps.Select(step => step.Id).ToArray())).ToArray();
        return new AccountGuideCompletionRewardRepository(context, new FixedGuideRepository(withRewards),
            new FixedItemRepository());
    }

    private static GuideResponse Guide(string id, params string[] steps) => GuideWithRewards(id, null, steps);

    private static GuideResponse GuideWithRewards(string id, GuideRewardsResponse? rewards, params string[] steps) => new()
    {
        SchemaVersion = 3,
        Id = id,
        Category = "beginner",
        Title = id,
        Steps = steps.Select(step => new GuideStepResponse
        {
            Id = step,
            Text = step,
            Condition = new GuideConditionResponse { Type = "manual" },
        }).ToArray(),
        Rewards = rewards,
    };

    private sealed class FixedGuideRepository(IReadOnlyList<GuideResponse> guides) : IGuideRepository
    {
        public IReadOnlyList<GuideResponse> GetAll() => guides;
        public GuideResponse? GetById(string guideId) => guides.FirstOrDefault(guide => guide.Id == guideId);
    }

    private sealed class FixedItemRepository : IItemRepository
    {
        public IReadOnlyList<ItemSummaryResponse> GetAllSummaries() =>
            [
                new ItemSummaryResponse { Id = "reward-item", Category = "material", Name = "test reward" },
                new ItemSummaryResponse { Id = "40a00011", Category = "orb", Name = "Sindri fixture" },
                new ItemSummaryResponse { Id = "30a00032", Category = "consumable", Name = "HP fixture" },
                new ItemSummaryResponse { Id = "30a00035", Category = "consumable", Name = "MP fixture" },
                new ItemSummaryResponse { Id = "reward-pet", Category = "pet", Name = "test pet" },
                new ItemSummaryResponse { Id = "reward-egg", Category = "pet_egg", Name = "test egg" },
            ];

        public ItemResponse? GetById(string itemId) => null;
    }

    private sealed class Fixture : IAsyncDisposable
    {
        private readonly SqliteConnection connection;
        private readonly DbContextOptions<AstralRecordDbContext> options;
        public Guid AccountId { get; } = Guid.NewGuid();
        public Guid UserId { get; } = Guid.NewGuid();

        private Fixture(SqliteConnection connection)
        {
            this.connection = connection;
            options = new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(connection).Options;
        }

        public static async Task<Fixture> CreateAsync()
        {
            var connection = new SqliteConnection("Data Source=:memory:");
            await connection.OpenAsync();
            var fixture = new Fixture(connection);
            await using var context = fixture.NewContext();
            await context.Database.ExecuteSqlRawAsync("""
                CREATE TABLE account (uuid TEXT NOT NULL PRIMARY KEY, is_deleted INTEGER NOT NULL);
                CREATE TABLE account_guide_step_progress (
                    account_guide_step_progress_id TEXT NOT NULL PRIMARY KEY,
                    account_id TEXT NOT NULL, guide_id TEXT NOT NULL, step_id TEXT NOT NULL,
                    completed_at TEXT NOT NULL, created_at TEXT NOT NULL, created_by TEXT NOT NULL);
                CREATE TABLE account_guide_completion_reward (
                    account_id TEXT NOT NULL, guide_id TEXT NOT NULL, mail_id TEXT NULL UNIQUE,
                    claimed_at TEXT NOT NULL, claimed_by TEXT NOT NULL,
                    inherited_from_account_id TEXT NULL, PRIMARY KEY (account_id, guide_id));
                CREATE TABLE player_mail_delivery (
                    player_mail_delivery_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL,
                    mail_id TEXT NOT NULL, payload_json TEXT NOT NULL, version INTEGER NOT NULL,
                    created_at TEXT NOT NULL, updated_at TEXT NOT NULL, created_by TEXT NOT NULL,
                    updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL,
                    UNIQUE (account_id, mail_id));
                """);
            await context.Database.ExecuteSqlInterpolatedAsync(
                $"INSERT INTO account (uuid, is_deleted) VALUES ({fixture.AccountId}, 0)");
            return fixture;
        }

        public AstralRecordDbContext NewContext() => new(options);

        public async Task CompleteAsync(string guideId, string stepId)
        {
            await using var context = NewContext();
            var now = DateTime.UtcNow;
            context.AccountGuideStepProgresses.Add(new AccountGuideStepProgressEntity
            {
                AccountGuideStepProgressId = Guid.NewGuid(), AccountId = AccountId,
                GuideId = guideId, StepId = stepId, CompletedAt = now,
                CreatedAt = now, CreatedBy = UserId,
            });
            await context.SaveChangesAsync();
        }

        public async ValueTask DisposeAsync() => await connection.DisposeAsync();
    }
}
