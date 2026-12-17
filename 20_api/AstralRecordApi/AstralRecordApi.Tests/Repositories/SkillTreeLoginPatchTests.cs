using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using System.Text.Json.Nodes;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Diagnostics;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class SkillTreeLoginPatchTests
{
    [Fact]
    public async Task KnownOldUnpublishedDefinitionCannotBeRenumberedAsANewPatch()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var oldDefinition = await f.Db.SkillTreeDefinitionGenerations.SingleAsync();
        oldDefinition.PatchVersion = 0;
        await f.Db.SaveChangesAsync();
        var canonical = f.Canonical.Replace("\"classes\":{}", "\"classes\":{},\"name\":\"next\"");
        var target = SkillTreeOperationRepositoryTests.Hash(canonical);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, canonical, 2)));
        // DBの時刻精度が同じでも公開順を取り違えない。
        await f.Db.SkillTreeDefinitionGenerations.ExecuteUpdateAsync(s => s.SetProperty(x => x.CreatedAtUtc, f.Started));
        Assert.Null(await f.Repository.PublishPatchAsync(f.Server, Guid.NewGuid(), new() { DefinitionGenerationId = target }));
        Assert.Equal(1, (await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = target }))?.PatchVersion);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, f.Canonical, 3)));
        Assert.Null(await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = f.Generation }));
        Assert.Equal(0, (await f.Db.SkillTreeDefinitionGenerations.AsNoTracking().SingleAsync(x => x.DefinitionGenerationId == f.Generation)).PatchVersion);
    }

    [Fact]
    public async Task PreviewPreservesStateAndApplyIsAtomicAndRetryable()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var target = await PrepareAsync(f);
        var preview = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target));
        Assert.Equal("UPDATE_REQUIRED", preview?.Status);
        Assert.Empty(preview?.RemovedNodeIds ?? []);
        Assert.Equal(1, (await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync()).Version);
        Assert.Empty(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
        Assert.Null(await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true, 0)));
        var result = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true));
        Assert.Equal("APPLIED", result?.Status);
        Assert.Equal(2, result?.StateVersion);
        var repeat = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true));
        Assert.Equal("CURRENT", repeat?.Status);
        Assert.Equal(2, repeat?.StateVersion);
        Assert.Single(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
        Assert.Equal("root", (await f.Db.AccountSkillTreeUnlockedNodes.SingleAsync()).NodeId);
        Assert.Empty(await f.Db.SkillTreeServerPlayerViews.ToArrayAsync());
        Assert.True(await f.Repository.ValidateRuntimeStateSaveAsync(f.Account, f.Server, f.Boot, target, f.Session, f.Token));
        Assert.False(await f.Repository.ValidateRuntimeStateSaveAsync(f.Account, f.Server, f.Boot, f.Generation, f.Session, f.Token));
    }

    [Fact]
    public async Task ChangedOrphanIsRemovedOnlyWhenApplyConfirmsThePreviewedNodeIds()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var state = await f.Db.AccountSkillTreeStates.SingleAsync();
        f.Db.AccountSkillTreeUnlockedNodes.Add(new()
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = state.AccountSkillTreeStateId,
            NodeId = "gain", CreatedAt = DateTime.UtcNow, UpdatedAt = DateTime.UtcNow,
            CreatedBy = f.User, UpdatedBy = f.User,
        });
        await f.Db.SaveChangesAsync();
        var target = await PrepareAsync(f, MoveGainBehindBridge(f.Canonical));

        var preview = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target));
        Assert.Equal("UPDATE_REQUIRED", preview?.Status);
        Assert.Equal(["gain"], preview?.RemovedNodeIds);
        Assert.Collection(preview!.Refunds, refund =>
        {
            Assert.Equal("gain", refund.NodeId);
            Assert.Equal("PP", refund.PointType);
            Assert.Equal(2, refund.Points);
        });
        Assert.Null(await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)));
        Assert.Equal(1, (await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync()).Version);
        Assert.Equal(2, await f.Db.AccountSkillTreeUnlockedNodes.CountAsync());

        var applied = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account,
            Request(f, target, true, removeNodeIds: ["gain"]));
        Assert.Equal("APPLIED", applied?.Status);
        Assert.Equal(["gain"], applied?.RemovedNodeIds);
        Assert.Equal(["root"], await f.Db.AccountSkillTreeUnlockedNodes.Select(x => x.NodeId).ToArrayAsync());
        Assert.Equal(target, (await f.Db.AccountSkillTreeStates.SingleAsync()).DefinitionGenerationId);
        Assert.Equal("CURRENT", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account,
            Request(f, target, true, removeNodeIds: ["gain"])))?.Status);
        Assert.Single(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task RetiredUnlockedLeafIsRefundedOnlyAfterConfirmingThePreview(bool removeDefinition)
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var state = await f.Db.AccountSkillTreeStates.SingleAsync();
        f.Db.AccountSkillTreeUnlockedNodes.Add(new()
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = state.AccountSkillTreeStateId,
            NodeId = "gain", CreatedAt = DateTime.UtcNow, UpdatedAt = DateTime.UtcNow,
            CreatedBy = f.User, UpdatedBy = f.User,
        });
        await f.Db.SaveChangesAsync();
        var targetSnapshot = JsonNode.Parse(f.Canonical)!;
        targetSnapshot["positions"]!.AsArray().RemoveAt(1);
        if (removeDefinition) targetSnapshot["nodes"]!.AsArray().RemoveAt(1);
        // 廃止されたノードへの古い辺が残っていても、配置のないノードを到達可能としない。
        var target = await PrepareAsync(f, targetSnapshot.ToJsonString());
        var preview = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target));
        Assert.Equal("UPDATE_REQUIRED", preview?.Status);
        Assert.Equal(["gain"], preview?.RemovedNodeIds);
        var refund = Assert.Single(preview!.Refunds);
        Assert.Equal("PP", refund.PointType);
        Assert.Equal(2, refund.Points);
        Assert.Equal(2, await f.Db.AccountSkillTreeUnlockedNodes.CountAsync());
        Assert.Null(await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)));
        var applied = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account,
            Request(f, target, true, removeNodeIds: ["gain"]));
        Assert.Equal("APPLIED", applied?.Status);
        Assert.Equal(["root"], await f.Db.AccountSkillTreeUnlockedNodes.Select(x => x.NodeId).ToArrayAsync());
        Assert.Equal(target, (await f.Db.AccountSkillTreeStates.SingleAsync()).DefinitionGenerationId);
        Assert.Equal("CURRENT", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account,
            Request(f, target, true, removeNodeIds: ["gain"])))?.Status);
        Assert.Single(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task DisconnectedDescendantSubtreeIsRefundedAndRemovedWithChangedOrRetiredParent(bool retireParent)
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var source = JsonNode.Parse(f.Canonical)!;
        source["nodes"]!.AsArray().Add(JsonNode.Parse("""{"nodeId":"tail","pointType":"PASSIVE_POINT","pointCost":1,"unlockCondition":{"classId":null,"playerLevel":0}}"""));
        source["positions"]!.AsArray().Add(JsonNode.Parse("""{"nodeId":"tail"}"""));
        source["edges"]!.AsArray().Add("gain->tail");
        var sourceJson = source.ToJsonString();
        var sourceGeneration = SkillTreeOperationRepositoryTests.Hash(sourceJson);
        await f.CloseAsync();
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, sourceJson, 2)));
        var state = await f.Db.AccountSkillTreeStates.SingleAsync();
        state.DefinitionGenerationId = sourceGeneration;
        foreach (var nodeId in new[] { "gain", "tail" })
            f.Db.AccountSkillTreeUnlockedNodes.Add(new()
            {
                AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = state.AccountSkillTreeStateId,
                NodeId = nodeId, CreatedAt = DateTime.UtcNow, UpdatedAt = DateTime.UtcNow,
                CreatedBy = f.User, UpdatedBy = f.User,
            });
        await f.Db.SaveChangesAsync();
        Assert.Equal(1, (await f.Repository.PublishPatchAsync(f.Server, f.Boot,
            new() { DefinitionGenerationId = sourceGeneration }))?.PatchVersion);
        var targetJson = MoveGainBehindBridge(sourceJson);
        if (retireParent)
        {
            var targetSnapshot = JsonNode.Parse(sourceJson)!;
            targetSnapshot["nodes"]!.AsArray().RemoveAt(1);
            targetSnapshot["positions"]!.AsArray().RemoveAt(1);
            targetJson = targetSnapshot.ToJsonString();
        }
        var target = SkillTreeOperationRepositoryTests.Hash(targetJson);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, targetJson, 3)));
        Assert.Equal(2, (await f.Repository.PublishPatchAsync(f.Server, f.Boot,
            new() { DefinitionGenerationId = target }))?.PatchVersion);
        f.Session = Guid.NewGuid();
        f.Token = SkillTreeOperationRepositoryTests.Hash(f.Session.ToString());
        Assert.True(await f.Repository.AcquireAccountSessionAsync(f.Server, f.Account, new()
        {
            ServerSessionId = f.Boot, AccountSessionId = f.Session, AccountLeaseToken = f.Token,
            DefinitionGenerationId = target,
        }));
        var preview = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target));
        Assert.Equal("UPDATE_REQUIRED", preview?.Status);
        Assert.Equal(["gain", "tail"], preview?.RemovedNodeIds);
        Assert.Equal(2, preview!.Refunds.Count);
        Assert.Contains(preview.Refunds, r => r.NodeId == "gain" && r.PointType == "PP" && r.Points == 2);
        Assert.Contains(preview.Refunds, r => r.NodeId == "tail" && r.PointType == "PP" && r.Points == 1);
        var applied = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account,
            Request(f, target, true, removeNodeIds: ["gain", "tail"]));
        Assert.Equal("APPLIED", applied?.Status);
        Assert.Equal(["root"], await f.Db.AccountSkillTreeUnlockedNodes.Select(x => x.NodeId).ToArrayAsync());
        Assert.Equal(target, (await f.Db.AccountSkillTreeStates.SingleAsync()).DefinitionGenerationId);
    }

    [Fact]
    public async Task LoginPatchRetainsUnlockedPassiveNodeWhenItsLevelRequirementIsRemoved()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        await f.CloseAsync();
        var oldSnapshot = JsonNode.Parse(f.Canonical)!;
        oldSnapshot["nodes"]![1]!["unlockCondition"]!["playerLevel"] = 10;
        var oldCanonical = oldSnapshot.ToJsonString();
        var oldGeneration = SkillTreeOperationRepositoryTests.Hash(oldCanonical);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, oldCanonical, 2)));
        var state = await f.Db.AccountSkillTreeStates.SingleAsync();
        state.DefinitionGenerationId = oldGeneration;
        f.Db.AccountSkillTreeUnlockedNodes.Add(new()
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = state.AccountSkillTreeStateId,
            NodeId = "gain", CreatedAt = DateTime.UtcNow, UpdatedAt = DateTime.UtcNow,
            CreatedBy = f.User, UpdatedBy = f.User,
        });
        await f.Db.SaveChangesAsync();
        Assert.Equal(1, (await f.Repository.PublishPatchAsync(f.Server, f.Boot,
            new() { DefinitionGenerationId = oldGeneration }))?.PatchVersion);

        var newCanonical = f.Canonical.Replace("\"classes\":{}", "\"classes\":{},\"name\":\"next\"");
        var newGeneration = SkillTreeOperationRepositoryTests.Hash(newCanonical);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, newCanonical, 3)));
        Assert.Equal(2, (await f.Repository.PublishPatchAsync(f.Server, f.Boot,
            new() { DefinitionGenerationId = newGeneration }))?.PatchVersion);
        f.Session = Guid.NewGuid();
        f.Token = SkillTreeOperationRepositoryTests.Hash(f.Session.ToString());
        Assert.True(await f.Repository.AcquireAccountSessionAsync(f.Server, f.Account, new()
        {
            ServerSessionId = f.Boot, AccountSessionId = f.Session, AccountLeaseToken = f.Token,
            DefinitionGenerationId = newGeneration,
        }));
        Assert.Equal("UPDATE_REQUIRED", (await f.Repository.PrepareLoginPatchAsync(
            f.Server, f.Account, Request(f, newGeneration)))?.Status);
        Assert.Equal("APPLIED", (await f.Repository.PrepareLoginPatchAsync(
            f.Server, f.Account, Request(f, newGeneration, true)))?.Status);
        f.Db.ChangeTracker.Clear();
        var saved = await f.Db.AccountSkillTreeStates.SingleAsync();
        Assert.Equal(newGeneration, saved.DefinitionGenerationId);
        Assert.Equal(2, saved.Version);
        Assert.Equal(new[] { "gain", "root" }, await f.Db.AccountSkillTreeUnlockedNodes
            .OrderBy(node => node.NodeId).Select(node => node.NodeId).ToArrayAsync());
    }

    [Fact]
    public async Task NewPlayerStateCannotBeMovedBackToOlderChannelEvenAfterRepublish()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var target = await PrepareAsync(f);
        Assert.Equal("APPLIED", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)))?.Status);
        await f.CloseAsync();
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, f.Canonical, 3)));
        var old = await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = f.Generation });
        Assert.Equal(1, old?.PatchVersion);
        await f.NewSessionAsync();
        Assert.Equal("CHANNEL_OUTDATED", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, f.Generation, true, 2)))?.Status);
        var state = await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync();
        Assert.Equal(target, state.DefinitionGenerationId);
        Assert.Equal(2, state.Version);
    }

    [Fact]
    public async Task UnpublishedDefinitionsCannotChangePlayerState()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var target = await PrepareAsync(f, publish: false);
        Assert.Equal("UNPUBLISHED", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)))?.Status);
        Assert.Equal(f.Generation, (await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync()).DefinitionGenerationId);
        Assert.Empty(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    [Theory]
    [InlineData("token")]
    [InlineData("session")]
    [InlineData("boot")]
    [InlineData("expired")]
    [InlineData("playing")]
    public async Task OnlyPreAdmissionOwnerCanPatch(string rejectedCase)
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var target = await PrepareAsync(f);
        if (rejectedCase is "expired" or "playing")
        {
            var session = await f.Db.SkillTreeAccountSessions.SingleAsync(x => x.AccountSessionId == f.Session);
            if (rejectedCase == "expired") session.ExpiresAtUtc = DateTime.UtcNow.AddSeconds(-1);
            else session.ViewSequence = 1;
            await f.Db.SaveChangesAsync();
        }
        var request = new SkillTreeLoginPatchRequest
        {
            DefinitionGenerationId = target, ServerSessionId = rejectedCase == "boot" ? Guid.NewGuid() : f.Boot,
            AccountSessionId = rejectedCase == "session" ? Guid.NewGuid() : f.Session,
            AccountLeaseToken = rejectedCase == "token" ? new string('0', 64) : f.Token,
            Apply = true, ExpectedStateVersion = 1,
        };
        Assert.Null(await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, request));
        Assert.Equal(1, (await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync()).Version);
        Assert.Empty(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    [Theory]
    [InlineData("cost", "INCOMPATIBLE")]
    [InlineData("removed", "INCOMPATIBLE")]
    [InlineData("legacy", "LEGACY_REQUIRES_REPAIR")]
    [InlineData("unknown", "LEGACY_REQUIRES_REPAIR")]
    public async Task UnsafeUpdatesLeaveSavedProgressUntouched(string change, string status)
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var canonical = change switch
        {
            "cost" => f.Canonical.Replace("\"pointCost\":0", "\"pointCost\":3"),
            "removed" => f.Canonical.Replace("\"nodeId\":\"root\"", "\"nodeId\":\"renamed\""),
            _ => null,
        };
        var target = await PrepareAsync(f, canonical);
        if (change == "legacy")
            (await f.Db.AccountSkillTreeStates.SingleAsync()).DefinitionGenerationId = null;
        if (change == "unknown")
            (await f.Db.SkillTreeDefinitionGenerations.SingleAsync(x => x.DefinitionGenerationId == f.Generation)).PatchVersion = null;
        await f.Db.SaveChangesAsync();
        Assert.Equal(status, (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)))?.Status);
        Assert.Equal(1, (await f.Db.AccountSkillTreeStates.AsNoTracking().SingleAsync()).Version);
        Assert.Equal("root", (await f.Db.AccountSkillTreeUnlockedNodes.SingleAsync()).NodeId);
        Assert.Empty(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    [Fact]
    public async Task BaselineCanUpgradeAndPendingEditsAreCanceledOnlyOnApply()
    {
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.CreateAsync();
        var target = await PrepareAsync(f);
        (await f.Db.SkillTreeDefinitionGenerations.SingleAsync(x => x.DefinitionGenerationId == f.Generation)).PatchVersion = 0;
        var operation = new SkillTreeOperationEntity
        {
            OperationId = Guid.NewGuid(), AccountId = f.Account, ActorUserId = f.User, TargetServerId = f.Server,
            RequestHash = new string('c', 64), ExpectedDefinitionGenerationId = f.Generation,
            ExpectedPlayerStateVersion = 1, Action = "UNLOCK", NodeId = "gain",
            Status = SkillTreeOperationStatuses.PendingOffline, CreatedAtUtc = DateTime.UtcNow, ExpiresAtUtc = DateTime.UtcNow.AddDays(1),
        };
        f.Db.SkillTreeOperations.Add(operation);
        await f.Db.SaveChangesAsync();
        Assert.Equal("UPDATE_REQUIRED", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target)))?.Status);
        Assert.Equal(SkillTreeOperationStatuses.PendingOffline, (await f.Db.SkillTreeOperations.AsNoTracking().SingleAsync()).Status);
        Assert.Equal("APPLIED", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, target, true)))?.Status);
        Assert.Equal(SkillTreeOperationStatuses.Canceled, (await f.Db.SkillTreeOperations.AsNoTracking().SingleAsync()).Status);
    }

    [Fact]
    public async Task CurrentAndNewEmptyPlayersNeedNoPatchWrite()
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var commands = new List<string>();
        var db = new AstralRecordDbContext(new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(connection)
            .LogTo(commands.Add, [RelationalEventId.CommandExecuted]).Options);
        await db.Database.EnsureCreatedAsync();
        await using var f = await SkillTreeOperationRepositoryTests.Fixture.SeedAsync(db);
        await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = f.Generation });
        await f.CloseAsync();
        await f.NewSessionAsync();
        commands.Clear();
        Assert.Equal("CURRENT", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, f.Generation)))?.Status);
        Assert.Contains(commands, sql => sql.Contains("patch_version"));
        Assert.DoesNotContain(commands, sql => sql.Contains("canonical_snapshot_json") || sql.Contains("account_skilltree_unlocked_node"));
        await f.Db.AccountSkillTreeUnlockedNodes.ExecuteDeleteAsync();
        await f.Db.AccountSkillTreeStates.ExecuteUpdateAsync(s => s.SetProperty(x => x.DefinitionGenerationId, (string?)null));
        var empty = await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, f.Generation));
        Assert.Equal("CURRENT", empty?.Status);
        Assert.Equal(1, empty?.StateVersion);
        await f.Db.AccountSkillTreeStates.ExecuteDeleteAsync();
        Assert.Equal("CURRENT", (await f.Repository.PrepareLoginPatchAsync(f.Server, f.Account, Request(f, f.Generation)))?.Status);
        Assert.Empty(await f.Db.AccountSkillTreeStates.ToArrayAsync());
        Assert.Empty(await f.Db.SkillTreeMigrationOperations.ToArrayAsync());
    }

    private static SkillTreeLoginPatchRequest Request(SkillTreeOperationRepositoryTests.Fixture f, string generation,
        bool apply = false, int version = 1, IReadOnlyList<string>? removeNodeIds = null) => new()
    {
        ServerSessionId = f.Boot, AccountSessionId = f.Session, AccountLeaseToken = f.Token,
        DefinitionGenerationId = generation, Apply = apply, ExpectedStateVersion = version,
        RemoveNodeIds = removeNodeIds ?? [],
    };

    private static string MoveGainBehindBridge(string sourceJson)
    {
        var target = JsonNode.Parse(sourceJson)!;
        target["nodes"]!.AsArray().Add(JsonNode.Parse("""{"nodeId":"bridge","pointType":"PASSIVE_POINT","pointCost":0,"unlockCondition":{"classId":null,"playerLevel":0}}"""));
        target["positions"]!.AsArray().Add(JsonNode.Parse("""{"nodeId":"bridge"}"""));
        target["edges"]!.AsArray().RemoveAt(0);
        target["edges"]!.AsArray().Add("root->bridge");
        target["edges"]!.AsArray().Add("bridge->gain");
        return target.ToJsonString();
    }

    private static SkillTreeServerRegistrationRequest Registration(SkillTreeOperationRepositoryTests.Fixture f, string canonical, long revision) => new()
    {
        ServerSessionId = f.Boot, ServerStartedAtUtc = f.Started, PublicationRevision = revision,
        DefinitionGenerationId = SkillTreeOperationRepositoryTests.Hash(canonical), CanonicalSnapshotJson = canonical,
        PluginVersion = "fixture", CompatibilityVersion = "skilltree-operation-v2", Ready = true,
    };

    private static async Task<string> PrepareAsync(SkillTreeOperationRepositoryTests.Fixture f, string? canonical = null, bool publish = true)
    {
        Assert.Equal(1, (await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = f.Generation }))?.PatchVersion);
        await f.CloseAsync();
        canonical ??= f.Canonical.Replace("\"classes\":{}", "\"classes\":{},\"name\":\"next\"");
        var target = SkillTreeOperationRepositoryTests.Hash(canonical);
        Assert.NotNull(await f.Repository.RegisterServerAsync(f.Server, Registration(f, canonical, 2)));
        if (publish)
        {
            Assert.Equal(2, (await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = target }))?.PatchVersion);
            Assert.Equal(2, (await f.Repository.PublishPatchAsync(f.Server, f.Boot, new() { DefinitionGenerationId = target }))?.PatchVersion);
        }
        f.Session = Guid.NewGuid();
        Assert.True(await f.Repository.AcquireAccountSessionAsync(f.Server, f.Account, new()
        {
            ServerSessionId = f.Boot, AccountSessionId = f.Session, AccountLeaseToken = f.Token, DefinitionGenerationId = target,
        }));
        return target;
    }
}
