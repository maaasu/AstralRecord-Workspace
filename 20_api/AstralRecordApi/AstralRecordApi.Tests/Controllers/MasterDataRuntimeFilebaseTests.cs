using System.Text.Json;
using AstralRecordApi.Controllers;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Mvc;
using Xunit;

namespace AstralRecordApi.Tests.Controllers;

public sealed class MasterDataRuntimeFilebaseTests
{
    [Fact]
    public async Task RuntimeFilebase_WithoutQueryParametersGetsFullSnapshot()
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase([], [], CancellationToken.None);

        var ok = Assert.IsType<OkObjectResult>(response.Result);
        Assert.Equal(1, Assert.IsType<RuntimeFilebaseSnapshotResponse>(ok.Value).SchemaVersion);
        Assert.True(repository.Called);
        Assert.Null(repository.ReceivedCategories);
    }

    [Fact]
    public async Task RuntimeFilebase_ForDev2PassesCategoriesInRequestOrder()
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);
        string[] categories = ["51.features.quest", "35.features.skilltree/nodes"];

        var response = await controller.GetRuntimeFilebase(["dev2"], categories, CancellationToken.None);

        Assert.IsType<OkObjectResult>(response.Result);
        Assert.Equal(categories, repository.ReceivedCategories);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task RuntimeFilebase_ForDev2WithoutCategoryKeepsTheLegacyContract(bool emptyCategory)
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase(
            ["dev2"], emptyCategory ? [] : null, CancellationToken.None);

        Assert.IsType<OkObjectResult>(response.Result);
        Assert.True(repository.LegacyCalled);
        Assert.False(repository.Called);
    }

    [Theory]
    [InlineData(null, new[] { "51.features.quest" }, "requires scope=dev")]
    [InlineData(new[] { "dev" }, new[] { "unknown" }, "Unknown category: 'unknown'")]
    [InlineData(new[] { "dev2" }, new[] { "unknown" }, "Unknown category: 'unknown'")]
    [InlineData(new[] { "dev2" }, new[] { "51.features.QUEST" }, "Unknown category: '51.features.QUEST'")]
    [InlineData(new[] { "dev2" }, new[] { "51.features.quest", "51.features.quest" }, "Duplicate category: '51.features.quest'")]
    public async Task RuntimeFilebase_RejectsInvalidCategoryRequests(
        string[]? scope, string[]? category, string error)
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase(scope, category, CancellationToken.None);

        var badRequest = Assert.IsType<BadRequestObjectResult>(response.Result);
        Assert.Contains(error, JsonSerializer.SerializeToElement(badRequest.Value).GetProperty("error").GetString());
        Assert.False(repository.Called);
    }

    [Theory]
    [InlineData("")]
    [InlineData("full")]
    [InlineData("paper")]
    [InlineData("../workspace")]
    [InlineData("dev2", "dev2")]
    public async Task RuntimeFilebase_RejectsUnknownOrRepeatedScope(params string[] values)
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase(values, [], CancellationToken.None);

        Assert.IsType<BadRequestObjectResult>(response.Result);
        Assert.False(repository.Called);
    }

    private sealed class RecordingRepository : IRuntimeFilebaseRepository
    {
        public bool Called { get; private set; }
        public IReadOnlyList<string>? ReceivedCategories { get; private set; }

        public Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
            CancellationToken cancellationToken, IReadOnlyList<string>? categories)
        {
            Called = true;
            ReceivedCategories = categories;
            return Task.FromResult(new RuntimeFilebaseSnapshotResponse(1, [], categories));
        }

        public bool LegacyCalled { get; private set; }

        public Task<RuntimeFilebaseSnapshotResponse> GetLegacyDev2SnapshotAsync(CancellationToken cancellationToken)
        {
            LegacyCalled = true;
            return Task.FromResult(new RuntimeFilebaseSnapshotResponse(1, [], null));
        }
    }
}
