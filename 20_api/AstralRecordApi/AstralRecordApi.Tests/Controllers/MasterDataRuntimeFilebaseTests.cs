using AstralRecordApi.Controllers;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Mvc;
using Xunit;

namespace AstralRecordApi.Tests.Controllers;

public sealed class MasterDataRuntimeFilebaseTests
{
    [Theory]
    [InlineData(null, RuntimeFilebaseScope.Full)]
    [InlineData("dev2", RuntimeFilebaseScope.Dev2)]
    public async Task RuntimeFilebase_UsesSelectedScope(string? value, RuntimeFilebaseScope expected)
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase(value is null ? [] : [value], CancellationToken.None);

        var ok = Assert.IsType<OkObjectResult>(response.Result);
        Assert.Equal(1, Assert.IsType<RuntimeFilebaseSnapshotResponse>(ok.Value).SchemaVersion);
        Assert.Equal(expected, repository.ReceivedScope);
    }

    [Theory]
    [InlineData("")]
    [InlineData("full")]
    [InlineData("../workspace")]
    [InlineData("dev2", "dev2")]
    public async Task RuntimeFilebase_RejectsUnknownOrRepeatedScope(params string[] values)
    {
        var repository = new RecordingRepository();
        var controller = new MasterDataController(null!, null!, null!, repository);

        var response = await controller.GetRuntimeFilebase(values, CancellationToken.None);

        Assert.IsType<BadRequestResult>(response.Result);
        Assert.Null(repository.ReceivedScope);
    }

    private sealed class RecordingRepository : IRuntimeFilebaseRepository
    {
        public RuntimeFilebaseScope? ReceivedScope { get; private set; }

        public Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
            CancellationToken cancellationToken, RuntimeFilebaseScope scope)
        {
            ReceivedScope = scope;
            return Task.FromResult(new RuntimeFilebaseSnapshotResponse(1, []));
        }
    }
}
