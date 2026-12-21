using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using AstralRecordApi.Authentication;
using AstralRecordApi.Controllers;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Data.Sqlite;
using Microsoft.Extensions.Configuration;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class BuildTicketRepositoryTests : IDisposable
{
    private readonly string _tempDir = Path.Combine(Path.GetTempPath(), "ar-build-tickets-" + Guid.NewGuid().ToString("N"));
    private readonly FakeTimeProvider _clock = new(new DateTimeOffset(2026, 12, 14, 12, 0, 0, TimeSpan.Zero));
    private static readonly byte[] ValidGzip = [0x1f, 0x8b, 0x08, 0x00, 0x01, 0x02];

    public void Dispose()
    {
        if (Directory.Exists(_tempDir)) Directory.Delete(_tempDir, recursive: true);
    }

    [Fact]
    public void CreateUpdateSubmitApplyAndDelete_SupportsNullAndJapaneseTitle_AndRejectsOverlap()
    {
        var repo = CreateRepository();
        var owner = Guid.NewGuid();
        var builder = Guid.NewGuid();
        var names = new Dictionary<Guid, string> { [owner] = "OwnerOne", [builder] = "BuilderTwo" };

        // タイトル null で作成でき、一意な ShortId が採番される
        var created = repo.CreateTicket(owner, null, "overworld", new(0, 60, 0, 15, 75, 15), 4786, ValidGzip, names);
        Assert.Null(created.Title);
        Assert.StartsWith("B-", created.ShortId);
        Assert.Equal(BuildTicketStatus.Open, created.Status);
        Assert.Equal(0, created.LatestRevision);

        // 重複する AABB は拒否される
        Assert.Throws<BuildTicketConflictException>(() =>
            repo.CreateTicket(builder, "重複テスト", "overworld", new(10, 65, 10, 20, 80, 20), 4786, ValidGzip, names));

        // 日本語タイトル・担当者引き継ぎ・メモ更新
        var updated = repo.UpdateMetadata(created.ShortId, new UpdateBuildTicketMetadataRequest
        {
            UpdateTitle = true, Title = "西門の石橋リメイク",
            UpdateAssignee = true, AssignedToUuid = builder,
            UpdateNote = true, Note = "ランタン多めで配置",
        }, names)!;
        Assert.Equal("西門の石橋リメイク", updated.Title);
        Assert.Equal(builder, updated.AssignedToUuid);
        Assert.Equal("BuilderTwo", updated.AssignedToMcid);

        // 候補提出（人間 MOD / 将来 AI の両方の種別を受け付け可能）
        var rev1 = repo.SubmitCandidate(created.ShortId, BuildTicketSourceType.HumanMod, builder, "初稿", ValidGzip, names)!;
        Assert.Equal(1, rev1.LatestRevision);
        Assert.Equal(BuildTicketStatus.CandidateReady, rev1.Status);
        Assert.Single(rev1.Revisions);

        var applied = repo.MarkApplied(created.ShortId, names)!;
        Assert.Equal(BuildTicketStatus.Applied, applied.Status);

        Assert.NotNull(repo.GetSourceBinary(created.ShortId));
        Assert.NotNull(repo.GetCandidateBinary(created.ShortId));
        Assert.True(repo.DeleteTicket(created.ShortId));
        Assert.Null(repo.GetTicket(created.ShortId, names));
    }

    [Fact]
    public void TicketsInactiveForSevenDays_AreAutomaticallyPurged()
    {
        var repo = CreateRepository();
        var owner = Guid.NewGuid();
        var names = new Dictionary<Guid, string> { [owner] = "OwnerOne" };

        var stale = repo.CreateTicket(owner, "古いチケット", "overworld", new(0, 60, 0, 5, 65, 5), 4786, ValidGzip, names);
        var active = repo.CreateTicket(owner, "更新中チケット", "overworld", new(100, 60, 100, 105, 65, 105), 4786, ValidGzip, names);

        _clock.Advance(TimeSpan.FromDays(5));
        Assert.NotNull(repo.UpdateMetadata(active.ShortId, new() { UpdateNote = true, Note = "延長" }, names));

        // 合計 7 日経過 → stale は自動削除、active（最終更新から 2 日）は残る
        _clock.Advance(TimeSpan.FromDays(2));
        var remaining = repo.ListTickets(names);
        var only = Assert.Single(remaining);
        Assert.Equal(active.ShortId, only.ShortId);
        Assert.Null(repo.GetTicket(stale.ShortId, names));
        Assert.Null(repo.GetSourceBinary(stale.ShortId));
    }

    [Fact]
    public void BuilderToken_CanBeIssuedResolvedAndRevoked()
    {
        var repo = CreateRepository();
        var user = Guid.NewGuid();
        Assert.False(repo.GetTokenStatus(user).HasToken);

        var issued = repo.IssueToken(user);
        Assert.StartsWith("ab_", issued.Token);
        Assert.Equal(user, repo.ResolveTokenOwner(issued.Token));
        Assert.True(repo.GetTokenStatus(user).HasToken);
        Assert.NotNull(repo.GetTokenStatus(user).LastUsedAtUtc);

        Assert.True(repo.RevokeToken(user));
        Assert.Null(repo.ResolveTokenOwner(issued.Token));
        Assert.False(repo.GetTokenStatus(user).HasToken);
    }

    [Fact]
    public void OnlinePresenceAndTeleportQueue_WorksWhenOnlineAndRejectsWhenOffline()
    {
        var repo = CreateRepository();
        var builder = Guid.NewGuid();
        var names = new Dictionary<Guid, string> { [builder] = "BuilderOne" };
        var created = repo.CreateTicket(builder, "中央広場", "overworld", new(10, 64, 20, 20, 74, 30), 4786, ValidGzip, names);

        // オフライン中はプレゼンス false かつテレポート要求は拒否される
        Assert.False(repo.GetOnlinePresence(builder).Online);
        Assert.Throws<BuildTicketConflictException>(() => repo.RequestTeleport(created.ShortId, builder));

        // 開発サーバーがオンライン状態を同期すると有効になり、オープンチケットID一覧も返る
        var sync1 = repo.SyncRuntime("dev", [builder]);
        Assert.Empty(sync1.TeleportCommands);
        Assert.Contains(created.ShortId, sync1.OpenTicketShortIds);

        var presence = repo.GetOnlinePresence(builder);
        Assert.True(presence.Online);
        Assert.Equal("dev", presence.ServerId);

        // テレポート要求を登録（中心座標: (10+20)/2+0.5=15.5, (64+74)/2+0.5=69.5, (20+30)/2+0.5=25.5）
        var queued = repo.RequestTeleport(created.ShortId, builder)!;
        Assert.Equal(created.ShortId, queued.ShortId);
        Assert.Equal("overworld", queued.WorldId);
        Assert.Equal(15.5, queued.CenterX);
        Assert.Equal(69.5, queued.CenterY);
        Assert.Equal(25.5, queued.CenterZ);

        // 次回 sync で1回だけ払い出される
        var sync2 = repo.SyncRuntime("dev", [builder]);
        var cmd = Assert.Single(sync2.TeleportCommands);
        Assert.Equal(builder, cmd.UserUuid);
        Assert.Equal(created.ShortId, cmd.ShortId);
        Assert.Equal(10, cmd.Bounds.MinX);
        Assert.Equal(20, cmd.Bounds.MaxX);

        var sync3 = repo.SyncRuntime("dev", [builder]);
        Assert.Empty(sync3.TeleportCommands);

        // 15秒以上同期がない場合はオフライン扱いへ戻る
        _clock.Advance(TimeSpan.FromSeconds(16));
        Assert.False(repo.GetOnlinePresence(builder).Online);
        Assert.Throws<BuildTicketConflictException>(() => repo.RequestTeleport(created.ShortId, builder));
    }

    [Fact]
    public void ApplyQueueAndRevisionManagement_AutoAppliesWhenOnlineAndFallsBackWhenOffline()
    {
        var repo = CreateRepository();
        var builder = Guid.NewGuid();
        var names = new Dictionary<Guid, string> { [builder] = "BuilderOne" };
        var created = repo.CreateTicket(builder, "石造りの橋", "overworld", new(0, 60, 0, 10, 70, 10), 4786, ValidGzip, names);

        // v1 を AI で提出
        var v1 = repo.SubmitCandidate(created.ShortId, BuildTicketSourceType.ArchitectAi, null, "初案", ValidGzip, names)!;
        Assert.Equal(1, v1.LatestRevision);

        // dev サーバー停止中は queued=false / SERVER_OFFLINE を返す
        Assert.False(repo.GetServerStatus().Online);
        var offlineRes = repo.RequestApply(created.ShortId, null, null, BuildTicketSourceType.ArchitectAi)!;
        Assert.False(offlineRes.Queued);
        Assert.False(offlineRes.ServerOnline);
        Assert.Equal("SERVER_OFFLINE", offlineRes.Status);

        // dev サーバーがオンライン同期を開始（プレイヤー 0 人でもサーバー稼働扱い）
        var syncEmpty = repo.SyncRuntime("dev", []);
        Assert.Empty(syncEmpty.ApplyCommands);
        Assert.True(repo.GetServerStatus().Online);
        Assert.Equal("dev", repo.GetServerStatus().ServerId);

        // v1 の自動適用をキュー登録
        var queued1 = repo.RequestApply(created.ShortId, null, null, BuildTicketSourceType.ArchitectAi)!;
        Assert.True(queued1.Queued);
        Assert.True(queued1.ServerOnline);
        Assert.NotNull(queued1.RequestId);
        Assert.Equal(1, queued1.Revision);

        // 次回 sync で dev サーバーへ払い出され、ステータスが PROCESSING になる
        var syncDispatched = repo.SyncRuntime("dev", []);
        var applyCmd = Assert.Single(syncDispatched.ApplyCommands);
        Assert.Equal(queued1.RequestId, applyCmd.RequestId);
        Assert.Equal(1, applyCmd.Revision);
        Assert.Equal(BuildTicketSourceType.ArchitectAi, applyCmd.SourceLabel);
        Assert.Equal("PROCESSING", repo.GetApplyRequest(applyCmd.RequestId)!.Status);

        // 完了報告を記録し、APPLIED 後に v2 を再提出して何度でも修正・適用できることを確認
        var done = repo.CompleteApplyRequest(applyCmd.RequestId, new(true, 128, 2, 0, null))!;
        Assert.Equal("SUCCEEDED", done.Status);
        Assert.Equal(128, done.ChangedBlocks);
        Assert.NotNull(repo.MarkApplied(created.ShortId, names));

        var v2 = repo.SubmitCandidate(created.ShortId, BuildTicketSourceType.ArchitectAi, null, "屋根の修正", ValidGzip, names)!;
        Assert.Equal(2, v2.LatestRevision);
        Assert.Equal(2, v2.Revisions.Count);
        Assert.Equal(BuildTicketStatus.CandidateReady, v2.Status);

        // 過去リビジョン v1 を指定して再適用キューへ登録できる
        var queuedV1 = repo.RequestApply(created.ShortId, 1, builder, "WEB")!;
        Assert.True(queuedV1.Queued);
        Assert.Equal(1, queuedV1.Revision);
    }

    [Fact]
    public void OnlyDevCanTakeAndCompleteARequestOnce()
    {
        var web = CreateRepository(allowRuntime: false);
        var dev = CreateRepository();
        var actor = Guid.NewGuid();
        var names = new Dictionary<Guid, string>();
        var source = dev.CreateTicket(actor, "建築", "hub", new(0, 1, 0, 2, 3, 2), 4786, ValidGzip, names);
        var version = web.SubmitCandidate(source.ShortId, BuildTicketSourceType.ArchitectAi, null, null, ValidGzip, names)!;
        dev.SyncRuntime("Dev", []);
        var pending = web.RequestApply(source.ShortId, version.LatestRevision, actor, "WEB")!;
        var id = pending.RequestId!.Value;
        Assert.Throws<UnauthorizedAccessException>(() => web.SyncRuntime("dev", []));
        Assert.Throws<ArgumentException>(() => dev.SyncRuntime("prod", []));
        Assert.Throws<ArgumentException>(() => dev.SyncRuntime("", []));
        CompleteBuildTicketApplyRequest result = new(true, 128, 2, 0, null);
        Assert.Null(dev.CompleteApplyRequest(id, result));
        Assert.Equal(id, Assert.Single(dev.SyncRuntime("dev", []).ApplyCommands).RequestId);
        Assert.Empty(dev.SyncRuntime("dev", []).ApplyCommands);
        Assert.Throws<UnauthorizedAccessException>(() => web.CompleteApplyRequest(id, result));
        Assert.Throws<UnauthorizedAccessException>(() => web.CompleteWorldAction(id, new(true, null, null)));
        Assert.NotNull(dev.CompleteApplyRequest(id, result));
        Assert.Null(dev.CompleteApplyRequest(id, result));
        Assert.Equal("SUCCEEDED", web.GetApplyRequest(id)!.Status);
    }

    [Fact]
    public void ProdRejectsRuntimeRequestsEvenWithDevHeaderAndNoImplicitSqliteFallback()
    {
        var config = new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
        {
            ["ConnectionStrings:SqlServer"] = "Server=fixture;Database=AstralRecord",
            ["BuilderSchematics:DevKey"] = "fixture-dev",
            ["BuilderSchematics:RootPath"] = _tempDir
        }).Build();
        Assert.False(new BuildTicketRepository(config, _clock).IsEnabled);
        config["ConnectionStrings:Management"] = "Server=fixture;Database=ManagementDB_Dev";
        Assert.False(new BuildTicketRepository(config, _clock).IsEnabled);
        config["ConnectionStrings:Management"] = "Server=fixture;Database=ManagementDB";
        var repo = new BuildTicketRepository(config, _clock);
        Assert.True(repo.IsEnabled);
        // 設定の再読込が起きても、Prod の API が Dev 実行先へ切り替わることはない。
        config["ConnectionStrings:SqlServer"] = "Server=fixture;Database=AstralRecord_Dev";
        Assert.False(repo.IsDevRuntime);
        Assert.True(new BuildTicketRepository(config, _clock).IsDevRuntime);
        var context = new ControllerContext { HttpContext = new DefaultHttpContext() };
        context.HttpContext.Request.Headers[BuilderSchematicAccessAttribute.DevKeyHeader] = "fixture-dev";
        var tickets = new BuildTicketsController(repo, null!, null!, null!, null!, config) { ControllerContext = context };
        var worlds = new BuilderWorldsController(repo, null!, null!, null!, config) { ControllerContext = context };
        Assert.IsType<UnauthorizedResult>(tickets.SyncRuntime(new("dev", [])));
        Assert.IsType<UnauthorizedResult>(tickets.CompleteApplyRequest(Guid.NewGuid(), new(true, 0, 0, 0, null)));
        Assert.IsType<UnauthorizedResult>(worlds.CompleteWorldAction(Guid.NewGuid(), new(true, null, null)));
        Assert.False(Directory.Exists(_tempDir));
    }

    private BuildTicketRepository CreateRepository(bool allowRuntime = true)
    {
        Directory.CreateDirectory(_tempDir);
        var builder = new SqliteConnectionStringBuilder { DataSource = Path.Combine(_tempDir, "build-tickets.db"), Pooling = false };
        using var connection = new SqliteConnection(builder.ConnectionString);
        connection.Open();
        using var schema = connection.CreateCommand();
        schema.CommandText = BuildTicketSqliteFixture.Sql;
        schema.ExecuteNonQuery();
        return new BuildTicketRepository(() => new SqliteConnection(builder.ConnectionString), _clock, allowRuntime);
    }

    private sealed class FakeTimeProvider(DateTimeOffset start) : TimeProvider
    {
        private DateTimeOffset _now = start;
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan delta) => _now = _now.Add(delta);
    }

}
