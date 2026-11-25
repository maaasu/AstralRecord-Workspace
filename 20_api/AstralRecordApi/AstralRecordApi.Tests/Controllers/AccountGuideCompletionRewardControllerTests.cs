using System.Net;
using System.Net.Http.Json;
using AstralRecordApi.Authentication;
using AstralRecordApi.Controllers;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Authentication;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Logging;
using Xunit;

namespace AstralRecordApi.Tests.Controllers;

public sealed class AccountGuideCompletionRewardControllerTests
{
    [Fact]
    public async Task LegacyAndGuideSpecificRoutesRequireAuthorizationAndSelectTheRequestedGuide()
    {
        const string apiKey = "guide-reward-test";
        var builder = WebApplication.CreateBuilder(new WebApplicationOptions
        {
            ApplicationName = typeof(AccountGuideCompletionRewardController).Assembly.GetName().Name,
        });
        builder.Logging.ClearProviders();
        builder.WebHost.UseUrls("http://127.0.0.1:0");
        builder.Configuration.AddInMemoryCollection(new Dictionary<string, string?> { ["ApiKey:Key"] = apiKey });
        builder.Services.AddSingleton<IAccountGuideCompletionRewardRepository>(new EchoRepository());
        builder.Services.AddAuthentication(ApiKeyAuthenticationHandler.SchemeName)
            .AddScheme<AuthenticationSchemeOptions, ApiKeyAuthenticationHandler>(ApiKeyAuthenticationHandler.SchemeName, _ => { });
        builder.Services.AddAuthorization();
        builder.Services.AddControllers();

        await using var app = builder.Build();
        app.UseAuthentication();
        app.UseAuthorization();
        app.MapControllers().RequireAuthorization();
        await app.StartAsync();

        var accountId = Guid.NewGuid();
        using var client = new HttpClient { BaseAddress = new Uri($"{app.Urls.Single()}/api/account-guide/{accountId:D}/") };
        using var denied = await client.GetAsync("guides/beginner_astral_edge/completion-reward");
        Assert.Equal(HttpStatusCode.Unauthorized, denied.StatusCode);
        client.DefaultRequestHeaders.Add(ApiKeyAuthenticationHandler.HeaderName, apiKey);

        await AssertRoutesAsync("completion-reward", "beginner_onboarding", checksExpectedRewards: false);
        await AssertRoutesAsync("guides/beginner_astral_edge/completion-reward", "beginner_astral_edge", checksExpectedRewards: true);

        using var stale = await client.PostAsJsonAsync("guides/beginner_astral_edge/completion-reward/claim",
            new GuideCompletionRewardClaimRequest
            {
                UpdatedBy = Guid.NewGuid(),
                ExpectedRewards = new GuideRewardsResponse { Gold = 123 },
            });
        Assert.Equal(HttpStatusCode.Conflict, stale.StatusCode);
        Assert.Equal("Guide completion rewards have changed.", await stale.Content.ReadAsStringAsync());

        async Task AssertRoutesAsync(string path, string guideId, bool checksExpectedRewards)
        {
            var status = await client.GetFromJsonAsync<AccountGuideCompletionRewardResponse>(path);
            Assert.Equal(new(accountId, guideId, true, true, false, true, null), status);

            var updatedBy = Guid.NewGuid();
            using var response = await client.PostAsJsonAsync(path + "/claim", new GuideCompletionRewardClaimRequest
            {
                UpdatedBy = updatedBy,
                ExpectedRewards = new GuideRewardsResponse { Gold = 3000 },
            });
            response.EnsureSuccessStatusCode();
            var claim = await response.Content.ReadFromJsonAsync<AccountGuideCompletionRewardResponse>();
            var mailId = checksExpectedRewards ? $"{updatedBy}/3000" : updatedBy.ToString();
            Assert.Equal(new(accountId, guideId, true, true, true, false, mailId), claim);
        }
    }

    private sealed class EchoRepository : IAccountGuideCompletionRewardRepository
    {
        public Task<AccountGuideCompletionRewardResponse> GetAsync(Guid accountId, string guideId) =>
            Task.FromResult(new AccountGuideCompletionRewardResponse(accountId, guideId, true, true, false, true, null));

        public Task<AccountGuideCompletionRewardResponse> ClaimAsync(
            Guid accountId, string guideId, Guid updatedBy, GuideRewardsResponse? expectedRewards = null)
        {
            if (expectedRewards?.Gold == 123)
                throw new AccountGuideCompletionRewardUnavailableException("Guide completion rewards have changed.");
            var mailId = expectedRewards is null ? updatedBy.ToString() : $"{updatedBy}/{expectedRewards.Gold}";
            return Task.FromResult(new AccountGuideCompletionRewardResponse(accountId, guideId, true, true, true, false, mailId));
        }
    }
}
