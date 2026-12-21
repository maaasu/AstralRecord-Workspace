using System.Diagnostics;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Http.HttpResults;
using Microsoft.Extensions.Configuration;
using SkillTreeEditor.Server.Endpoints;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Options;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class ToolJobServiceTests
{
    [Theory]
    [InlineData(null, "Update")]
    [InlineData("Update", "Update")]
    [InlineData("KeepStopped", "KeepStopped")]
    [InlineData("BuildOnly", "BuildOnly")]
    [InlineData("RecoverOnly", "RecoverOnly")]
    public void MinestomUpdateModeIsScopedToTheMinestomUpdate(string? mode, string expected)
    {
        var options = ToolJobService.Normalize(new ToolJobPlanRequest("minestom", MinestomUpdateMode: mode));
        Assert.Equal(expected, options.MinestomUpdateMode);
        Assert.Null(options.Recovery);
    }

    [Fact]
    public void MinestomRejectsArgumentsFromOtherToolsAndUnknownModes()
    {
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("minestom", MinestomUpdateMode: "-Offline")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("minestom", Recovery: "Auto")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("02", MinestomUpdateMode: "BuildOnly")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("02", Recovery: "Auto")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("01")));
        Assert.Null(ToolJobService.Normalize(new ToolJobPlanRequest("02")).Recovery);
        Assert.Equal("Auto", ToolJobService.Normalize(new ToolJobPlanRequest("03")).Recovery);
    }

    [Fact]
    public void ApiDeploymentDoesNotAcceptOptionsFromOtherTools()
    {
        var request = new ToolJobPlanRequest("api-resourcepack-dev");
        var prod = new ToolJobPlanRequest("05", ApiReleaseId: new string('a', 64));
        Assert.Equal(prod, ToolJobService.Normalize(prod));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("05")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(prod with { RunMinestomAfter05 = true }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { ApiReleaseId = prod.ApiReleaseId }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(prod with { ApiReleaseId = "../dev" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(prod with { MinestomReleaseId = prod.ApiReleaseId }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { SkipCompanionSync = true }));
        Assert.Equal(request with { RunMinestomAfter05 = false }, ToolJobService.Normalize(request));
        Assert.True(ToolJobService.Normalize(request with { RunMinestomAfter05 = true }).RunMinestomAfter05);
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { Recovery = "Auto" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { MinestomUpdateMode = "BuildOnly" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("06", RunMinestomAfter05: true)));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("minestom", RunMinestomAfter05: false)));
    }

    [Fact]
    public void ArchitectModeIsScopedToTool09()
    {
        Assert.Equal("BuildOnly", ToolJobService.Normalize(new ToolJobPlanRequest("09")).ArchitectMode);
        var deploy = ToolJobService.Normalize(new ToolJobPlanRequest("09", ArchitectMode: "Deploy"));
        Assert.Equal("Deploy", deploy.ArchitectMode);
        Assert.Null(deploy.Recovery);
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("09", ArchitectMode: "Invalid")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("09", Recovery: "Auto")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("12", ArchitectMode: "Deploy")));
    }

    [Fact]
    public void WebModeDefaultsToBuildOnlyAndIsScopedToTool06()
    {
        Assert.Equal("BuildOnly", ToolJobService.Normalize(new ToolJobPlanRequest("06")).WebMode);
        Assert.Equal("Deploy", ToolJobService.Normalize(new ToolJobPlanRequest("06", WebMode: "Deploy")).WebMode);
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("06", WebMode: "Invalid")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("05", WebMode: "Deploy")));
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("ARneria")]
    [InlineData("../arneria")]
    [InlineData("-arneria")]
    [InlineData("アルネリア")]
    [InlineData("arneria\n")]
    [InlineData("nul")]
    [InlineData("com1")]
    public void WorldMapRefreshRequiresAFilebaseWorldId(string? worldId)
    {
        var error = Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("world-map", WorldId: worldId)));
        Assert.Equal(400, error.StatusCode);
    }

    [Fact]
    public void WorldMapOptionsAreScopedToWorldMapRefresh()
    {
        var request = new ToolJobPlanRequest("world-map", WorldId: "arneria_island");
        var options = ToolJobService.Normalize(request);
        Assert.Equal("arneria_island", options.WorldId);
        Assert.Null(options.Recovery);
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { ToolId = "01" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { Recovery = "Restart" }));
    }

    [Fact]
    public async Task BrowserHostDoesNotExposeOperationHistoryOrMaintenanceOptions()
    {
        var workspace = new WorkspacePaths(Path.GetTempPath());
        var service = CreateService(workspace, new ConfigurationBuilder().Build());
        Assert.False(service.GetCapabilities().Enabled);
        Assert.Null(service.GetCapabilities().ActiveRunId);
        var denied = await Assert.ThrowsAsync<ToolJobException>(async () => await service.GetMaintenanceOptionsAsync(default));
        Assert.Equal(404, denied.StatusCode);
        var refreshDenied = await Assert.ThrowsAsync<ToolJobException>(() => service.CreatePlanAsync(
            new ToolJobPlanRequest("world-map", WorldId: "arneria_island"), default));
        Assert.Equal(404, refreshDenied.StatusCode);
        foreach (var toolId in new[] { "minestom", "02" })
        {
            var deniedStart = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest(toolId)), default));
            Assert.Equal(404, deniedStart.StatusCode);
        }
    }

    [Fact]
    public void NetworkModeDefaultsToBuildOnlyAndIsScopedToTool12()
    {
        Assert.Equal("BuildOnly", ToolJobService.Normalize(new ToolJobPlanRequest("12")).NetworkMode);
        Assert.Equal("Deploy", ToolJobService.Normalize(new ToolJobPlanRequest("12", NetworkMode: "Deploy")).NetworkMode);
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("12", NetworkMode: "Invalid")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("05", NetworkMode: "Deploy")));
    }

    [Fact]
    public void DetailedMaintenanceRequiresUniqueIdsAndTheConfigurationDigest()
    {
        var digest = new string('a', 64);
        var request = new ToolJobPlanRequest(
            "16",
            DistributionSelection: ["world-hub-skill-tree", "runtime-server-jar"],
            DistributionConfigurationDigest: digest,
            SeedMasterData: "Disable",
            WorkflowMode: "DeployOnly");
        var settings = ToolJobService.Normalize(request);
        Assert.Equal(new[] { "runtime-server-jar", "world-hub-skill-tree" }, settings.DistributionSelection);
        Assert.Equal(digest.ToUpperInvariant(), settings.DistributionConfigurationDigest);
        Assert.Equal("Config", settings.SeedMasterData);
        Assert.Equal("DeployOnly", settings.WorkflowMode);
        Assert.Equal("Disable", ToolJobService.Normalize(request with { WorkflowMode = "Full" }).SeedMasterData);
        Assert.Equal("Config", ToolJobService.Normalize(new ToolJobPlanRequest("16")).SeedMasterData);
        Assert.Equal("Full", ToolJobService.Normalize(new ToolJobPlanRequest("16")).WorkflowMode);

        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { ToolId = "01" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { SeedMasterData = "Invalid" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { WorkflowMode = "Invalid" }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("12", SeedMasterData: "Enable")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(new ToolJobPlanRequest("12", WorkflowMode: "DeployOnly")));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionConfigurationDigest = null }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionSelection = null }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionSelection = [] }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionSelection = ["runtime-server-jar", "runtime-server-jar"] }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionSelection = ["../escape"] }));
        Assert.Throws<ToolJobException>(() => ToolJobService.Normalize(request with { DistributionSelection = ["UPPER"] }));
    }

    [Fact]
    public void RelocatedCompletedHistoryUsesCurrentLogPathWithoutRewritingJournal()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-relocation-");
        try
        {
            WriteBootstrap(root);
            var jobs = Path.Combine(root.FullName, "60_tool", "master-data-editor", ".cache", "tool-jobs");
            var now = DateTimeOffset.UtcNow;
            var plan = new ToolJobPlan(Guid.NewGuid(), "12", root.FullName, null, null, false, true, [], [], [], [], now);
            var run = new ToolJobRun(Guid.NewGuid(), "12", plan, "succeeded", now, LogPath: "C:/old-editor/log.jsonl");
            WriteRun(jobs, run, 0, 0);
            var directory = Path.Combine(jobs, run.Id.ToString("D"));
            var statePath = Path.Combine(directory, "state.json");
            var original = File.ReadAllBytes(statePath);
            var service = CreateService(root);
            var current = service.GetRun(run.Id);
            Assert.Equal(Path.Combine(directory, "log.jsonl"), current.LogPath);
            Assert.True(File.Exists(current.LogPath));
            Assert.Equal("日本語の作業ログ", Assert.Single(service.GetLogs(run.Id, 0).Lines).Text);
            Assert.Equal(original, File.ReadAllBytes(statePath));
        }
        finally { root.Delete(recursive: true); }
    }

    [Fact]
    public void AReopenedDesktopFindsLiveRunsAndReconcilesDeadWorkers()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-state-");
        try
        {
            var jobs = Path.Combine(root.FullName, "60_tool", "master-data-editor", ".cache", "tool-jobs");
            Directory.CreateDirectory(jobs);
            Directory.CreateDirectory(Path.Combine(root.FullName, "60_tool", "master-data-editor", "scripts"));
            File.WriteAllText(Path.Combine(root.FullName, "60_tool", "invoke-powershell7.ps1"), "");
            File.WriteAllText(Path.Combine(root.FullName, "60_tool", "master-data-editor", "scripts", "Invoke-EditorToolJob.ps1"), "");
            var configuration = new ConfigurationBuilder()
                .AddInMemoryCollection(new Dictionary<string, string?>
                {
                    ["SkillTreeEditor:DesktopSessionToken"] = "test-desktop-token"
                })
                .Build();
            var workspace = new WorkspacePaths(root.FullName);
            var now = DateTimeOffset.UtcNow;
            var plan = new ToolJobPlan(Guid.NewGuid(), "12", root.FullName, null, null,
                false, true, [], [], [], [], now);
            var live = new ToolJobRun(Guid.NewGuid(), "12", plan, "running", now);
            var orphan = new ToolJobRun(Guid.NewGuid(), "12", plan, "waitingForInput", now.AddMinutes(-1),
                Prompt: new ToolJobPrompt(Guid.NewGuid(), "test", []));
            using var process = Process.GetCurrentProcess();
            var startedAtTicks = process.StartTime.ToUniversalTime().Ticks;
            WriteRun(jobs, live, process.Id, startedAtTicks);

            // A recycled PID must not give old work an active lease in the editor.
            WriteRun(jobs, orphan, process.Id, startedAtTicks - 1);
            var service = CreateService(workspace, configuration);
            Assert.Equal(live.Id, service.GetCapabilities().ActiveRunId);
            var reconciled = service.GetRun(orphan.Id);
            Assert.Equal("interrupted", reconciled.Status);
            Assert.NotNull(reconciled.FinishedAtUtc);
            Assert.Null(reconciled.Prompt);

            var reopened = CreateService(workspace, configuration);
            Assert.Equal(reconciled.FinishedAtUtc, reopened.GetRun(orphan.Id).FinishedAtUtc);
            var first = reopened.GetLogs(live.Id, 0);
            var item = Assert.Single(first.Lines);
            Assert.Equal("日本語の作業ログ", item.Text);
            Assert.Empty(reopened.GetLogs(live.Id, first.Next).Lines);
        }
        finally
        {
            root.Delete(recursive: true);
        }
    }

    [Theory]
    [InlineData("配布スクリプト（ReleaseArtifacts.ps1）", true)]
    [InlineData("配布スクリプト（Control.Gate.psm1）", true)]
    [InlineData("実行オプション", true)]
    [InlineData("設定ファイル", true)]
    [InlineData("計画内容", true)]
    [InlineData("配布スクリプト（../private.ps1）", false)]
    [InlineData("配布スクリプト（folder\\other.ps1）", false)]
    [InlineData("配布スクリプト（bad.ps1）\ncredential", false)]
    [InlineData("配布スクリプト（aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.ps1）", false)]
    [InlineData("設定ファイル（local.json）", false)]
    public void PlanDetailsOnlyReportSafeChangedLabels(string key, bool safe)
    {
        var digest = new string('F', 64);
        var before = new Dictionary<string, string> { [key] = digest };
        var after = new Dictionary<string, string>();
        var expected = (safe ? key : "実行計画または設定") + "が変わったため、実行しませんでした。";
        Assert.Equal(expected, ToolJobService.DescribePlanChange(before, after));
        Assert.Equal(expected, ToolJobService.DescribePlanChange(after, before));
        Assert.Equal("実行計画または設定が変わったため、実行しませんでした。", ToolJobService.DescribePlanChange(before, before));
    }

    [Fact]
    public async Task WebPlanRecheckDoesNotLaunchOrExposeWorkerDigests()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-stale-");
        try
        {
            using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(45));
            var token = deadline.Token;
            WriteBootstrap(root);
            var service = CreateService(root);
            var request = new ToolJobPlanRequest("06", WebMode: "Deploy");
            var config = Path.Combine(root.FullName, "fixture.json");
            const string script = "配布スクリプト（ReleaseArtifacts.ps1）";
            void SetConfig(char digit, bool blocked = false) => File.WriteAllText(config, JsonSerializer.Serialize(new
            {
                blocked, inputDigests = new Dictionary<string, string> { [script] = new string(digit, 64) }
            }));
            SetConfig('A');
            var plan = await service.CreatePlanAsync(request, token);
            Assert.DoesNotContain("inputDigests", JsonSerializer.Serialize(plan), StringComparison.OrdinalIgnoreCase);
            SetConfig('B');
            var changed = await Assert.ThrowsAsync<ToolJobException>(() =>
                service.StartAsync(new(plan.Id, ["build"]), token));
            var problem = Assert.IsType<ProblemHttpResult>(ToolJobEndpoints.Problem(changed)).ProblemDetails;
            Assert.Equal(409, problem.Status);
            Assert.Equal("tool_plan_stale", problem.Extensions["code"]);
            Assert.Equal(script + "が変わったため、実行しませんでした。", problem.Detail);
            Assert.DoesNotContain(new string('B', 64), JsonSerializer.Serialize(problem));
            var next = await service.CreatePlanAsync(request, token);
            SetConfig('C', blocked: true);
            var blocked = await Assert.ThrowsAsync<ToolJobException>(() =>
                service.StartAsync(new(next.Id, ["build"]), token));
            Assert.Equal("tool_plan_stale", blocked.Code);
            Assert.Contains("実行条件", blocked.Message);
            Assert.DoesNotContain("Fixture", blocked.Message);
            var disabled = await service.CreatePlanAsync(request, token);
            var disabledError = await Assert.ThrowsAsync<ToolJobException>(() =>
                service.StartAsync(new(disabled.Id, ["build"]), token));
            Assert.Equal("tool_plan_stale", disabledError.Code);
            Assert.Empty(service.GetRuns());
        }
        finally { root.Delete(recursive: true); }
    }

    [Fact]
    public async Task StartingRequiresCurrentPlanAndPreventsConcurrentOrRepeatExecution()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-start-");
        var gate = Path.Combine(root.FullName, "finish");
        var config = Path.Combine(root.FullName, "fixture.json");
        var startedRun = (ToolJobRun?)null;
        var service = CreateService(root);
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(50));
        var cancellation = deadline.Token;
        try
        {
            File.WriteAllText(config, "{}");
            WriteBootstrap(root);

            var options = new ToolJobPlanRequest("16");
            var stale = await service.CreatePlanAsync(options, cancellation);
            var unconfirmed = await Assert.ThrowsAsync<ToolJobException>(() => service.StartAsync(
                new ToolJobStartRequest(stale.Id, []), cancellation));
            Assert.Equal(409, unconfirmed.StatusCode);
            Assert.Null(unconfirmed.Code);
            Assert.False(Assert.IsType<ProblemHttpResult>(ToolJobEndpoints.Problem(unconfirmed)).ProblemDetails.Extensions.ContainsKey("code"));
            File.WriteAllText(config, "{\"changed\":true}");
            var changed = await Record.ExceptionAsync(() => service.StartAsync(
                new ToolJobStartRequest(stale.Id, ["build"]), cancellation));
            Assert.Equal("tool_plan_stale", Assert.IsType<ToolJobException>(changed).Code);
            Assert.Contains("実行計画または設定が変わった", changed.Message);

            var selected = await service.CreatePlanAsync(options, cancellation);
            var competingPlan = await service.CreatePlanAsync(options, cancellation);
            var first = service.StartAsync(new ToolJobStartRequest(selected.Id, ["build"]), cancellation);
            startedRun = await first;
            Assert.Equal(startedRun.Id, service.GetCapabilities().ActiveRunId);
            var competing = await Record.ExceptionAsync(() => service.StartAsync(
                new ToolJobStartRequest(competingPlan.Id, ["build"]), cancellation));
            Assert.Null(Assert.IsType<ToolJobException>(competing).Code);
            Assert.Contains("実行中", competing.Message);

            File.WriteAllText(gate, "");
            while (service.GetRun(startedRun.Id).Status != "succeeded")
                await Task.Delay(100, cancellation);
            var repeated = await Record.ExceptionAsync(() => service.StartAsync(
                new ToolJobStartRequest(selected.Id, ["build"]), cancellation));
            Assert.Equal("tool_plan_stale", Assert.IsType<ToolJobException>(repeated).Code);
            Assert.Contains("失効", repeated.Message);
            Assert.Single(service.GetRuns());
        }
        finally
        {
            if (startedRun is not null)
            {
                File.WriteAllText(gate, "");
                using var cleanup = new CancellationTokenSource(TimeSpan.FromSeconds(22));
                while (service.GetRun(startedRun.Id).Status is "starting" or "running")
                    await Task.Delay(100, cleanup.Token);
                await WaitForLauncherExitAsync(startedRun, cleanup.Token);
            }
            root.Delete(recursive: true);
        }
    }

    [Fact]
    public async Task WorldMapRefreshRequiresRestartConfirmationAndPassesTheEditorMapDirectory()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-world-map-");
        var settingsPath = Path.Combine(root.FullName, "fixture.json");
        var path = Path.Combine("maps", "current");
        var service = CreateService(root, path);
        ToolJobRun? launched = null;
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(50));
        var token = deadline.Token;
        try
        {
            WriteBootstrap(root);
            var options = new ToolJobPlanRequest("world-map", WorldId: "arneria_island");
            var direct = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), options), token));
            Assert.Equal(400, direct.StatusCode);

            File.WriteAllText(settingsPath, "{\"skipRestartConfirmation\":true}");
            var noRestart = await Assert.ThrowsAsync<ToolJobException>(() => service.CreatePlanAsync(options, token));
            Assert.Equal(422, noRestart.StatusCode);

            File.WriteAllText(settingsPath, "{}");
            var plan = await service.CreatePlanAsync(options, token);
            Assert.Equal("arneria_island", plan.WorldId);
            Assert.Equal("restartDev", Assert.Single(plan.Confirmations).Id);
            Assert.Equal(Path.Combine(root.FullName, path), Assert.Single(plan.Summary));
            var unconfirmed = await Assert.ThrowsAsync<ToolJobException>(() => service.StartAsync(new(plan.Id, []), token));
            Assert.Equal(409, unconfirmed.StatusCode);
            Assert.Empty(service.GetRuns());

            launched = await service.StartAsync(new(plan.Id, ["restartDev"]), token);
            Assert.Equal("arneria_island", service.GetRun(launched.Id).Plan.WorldId);
            var requestPath = Path.Combine(Path.GetDirectoryName(launched.LogPath)!, "request.json");
            using var request = JsonDocument.Parse(File.ReadAllText(requestPath));
            Assert.Equal(Path.Combine(root.FullName, path),
                request.RootElement.GetProperty("spawnerPlanningDataDirectory").GetString());
        }
        finally
        {
            if (launched is not null)
            {
                File.WriteAllText(Path.Combine(root.FullName, "finish"), "");
                using var cleanup = new CancellationTokenSource(TimeSpan.FromSeconds(22));
                while (service.GetRun(launched.Id).Status is "starting" or "running")
                    await Task.Delay(100, cleanup.Token);
                await WaitForLauncherExitAsync(launched, cleanup.Token);
            }
            root.Delete(recursive: true);
        }
    }

    [Fact]
    public async Task DifferentToolsCanPrepareAndRunTogetherWhileDuplicatesArePrevented()
    {
        if (!OperatingSystem.IsWindows()) return;
        var root = Directory.CreateTempSubdirectory("editor-tool-direct-");
        var config = Path.Combine(root.FullName, "fixture.json");
        var planGate = Path.Combine(root.FullName, "pause-plan-03");
        var runGate = Path.Combine(root.FullName, "finish");
        var service = CreateService(root);
        Task<ToolJobRun>? starting = null;
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(50));
        var token = deadline.Token;
        try
        {
            WriteBootstrap(root);
            var request = new ToolJobDirectStartRequest(Guid.NewGuid(),
                new ToolJobPlanRequest("03", Recovery: "Restart"));

            var maintenance = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("16")), token));
            Assert.Equal(400, maintenance.StatusCode);
            var architect = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("09", ArchitectMode: "Deploy")), token));
            Assert.Equal(400, architect.StatusCode);
            await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("api-resourcepack-dev")), token));
            var apiDeployment = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("05")), token));
            Assert.Equal(400, apiDeployment.StatusCode);
            var webDeployment = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("06", WebMode: "Deploy")), token));
            Assert.Equal(400, webDeployment.StatusCode);
            var networkDeployment = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(
                new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("12", NetworkMode: "Deploy")), token));
            Assert.Equal(400, networkDeployment.StatusCode);

            File.WriteAllText(config, "{}");
            var stale = await service.CreatePlanAsync(new ToolJobPlanRequest("03", Recovery: "Auto"), token);
            File.WriteAllText(config, "{\"blocked\":true}");
            var blocked = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(request, token));
            Assert.Equal(409, blocked.StatusCode);
            Assert.Null(blocked.Code);
            Assert.Contains("Fixture deployment is blocked.", blocked.Message);
            Assert.Empty(service.GetRuns());

            File.WriteAllText(config, "{\"fresh\":true}");
            File.WriteAllText(planGate, "");
            starting = service.StartDirectAsync(request, token);
            var repeatedDuringPreparation = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(request, token));
            Assert.Equal(409, repeatedDuringPreparation.StatusCode);
            var otherService = CreateService(root);
            var competingRequest = request with { RequestId = Guid.NewGuid() };
            var competingDuringPreparation = await Assert.ThrowsAsync<ToolJobException>(() => otherService.StartDirectAsync(competingRequest, token));
            Assert.Equal(409, competingDuringPreparation.StatusCode);
            Assert.Contains("03", competingDuringPreparation.Message);
            var buildRequest = new ToolJobDirectStartRequest(Guid.NewGuid(), new ToolJobPlanRequest("12"));
            var build = await otherService.StartDirectAsync(buildRequest, token);
            Assert.Equal(buildRequest.RequestId, build.Id);
            Assert.False(starting.IsCompleted);

            File.Delete(planGate);
            var run = await starting;

            Assert.Equal(request.RequestId, run.Id);
            Assert.NotEqual(stale.Id, run.Plan.Id);
            Assert.True(run.Plan.WorkspaceMismatch);
            Assert.Single(run.Plan.Confirmations);
            Assert.Equal(run.Id, otherService.GetCapabilities().ActiveRunId);
            Assert.Equal(run.Id, (await otherService.StartDirectAsync(request, token)).Id);
            var competing = await Assert.ThrowsAsync<ToolJobException>(() => otherService.StartDirectAsync(competingRequest, token));
            Assert.Equal(409, competing.StatusCode);
            Assert.Contains("実行中", competing.Message);
            Assert.Equal(new[] { run.Id, build.Id }, service.GetRuns().Select(entry => entry.Id));
            Assert.All(service.GetRuns(), entry => Assert.Null(entry.FinishedAtUtc));

            var reusedId = buildRequest with { Settings = request.Settings };
            var reused = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(reusedId, token));
            Assert.Equal(409, reused.StatusCode);
            Assert.Contains("異なる実行設定", reused.Message);

            File.WriteAllText(runGate, "");
            while (service.GetRuns().Any(entry => entry.FinishedAtUtc is null))
                await Task.Delay(100, token);
            var failed = await otherService.StartDirectAsync(request, token);
            Assert.Equal("failed", failed.Status);
            Assert.Equal(7, failed.ExitCode);
            Assert.Equal("Synthetic deployment failure.", Assert.Single(service.GetLogs(run.Id, 0).Lines).Text);
            Assert.Equal("Completed.", Assert.Single(service.GetLogs(build.Id, 0).Lines).Text);
            Assert.Equal(2, service.GetRuns().Length);

            var otherSettings = request with { Settings = request.Settings with { Recovery = "Auto" } };
            var changed = await Assert.ThrowsAsync<ToolJobException>(() => service.StartDirectAsync(otherSettings, token));
            Assert.Equal(409, changed.StatusCode);
            Assert.Equal(2, service.GetRuns().Length);
        }
        finally
        {
            File.Delete(planGate);
            File.WriteAllText(runGate, "");
            if (starting is not null)
            {
                await Record.ExceptionAsync(() => starting);
                using var cleanup = new CancellationTokenSource(TimeSpan.FromSeconds(22));
                while (service.GetCapabilities().ActiveRunId is not null)
                    await Task.Delay(100, cleanup.Token);
                foreach (var run in service.GetRuns())
                    await WaitForLauncherExitAsync(run, cleanup.Token);
            }
            root.Delete(recursive: true);
        }
    }

    private static async Task WaitForLauncherExitAsync(ToolJobRun run, CancellationToken token)
    {
        var launcherPath = Path.Combine(Path.GetDirectoryName(run.LogPath)!, "launcher.json");
        if (!File.Exists(launcherPath)) return;
        using var identity = JsonDocument.Parse(File.ReadAllText(launcherPath));
        var record = identity.RootElement;
        try
        {
            using var process = Process.GetProcessById(record.GetProperty("pid").GetInt32());
            if (process.StartTime.ToUniversalTime().Ticks == record.GetProperty("startedAtTicks").GetInt64())
                await process.WaitForExitAsync(token);
        }
        catch (ArgumentException) { } // The fixture process already exited.
        catch (InvalidOperationException) { }
    }

    private static ToolJobService CreateService(DirectoryInfo root, string? mapDirectory = null)
    {
        var workspace = new WorkspacePaths(root.FullName);
        var configuration = new ConfigurationBuilder().AddInMemoryCollection(new Dictionary<string, string?>
        {
            ["SkillTreeEditor:DesktopSessionToken"] = "fixture-token"
        }).Build();
        return CreateService(workspace, configuration, mapDirectory);
    }

    private static ToolJobService CreateService(WorkspacePaths workspace, IConfiguration configuration, string? mapDirectory = null)
    {
        var options = Microsoft.Extensions.Options.Options.Create(new EditorOptions { SpawnerPlanningDataDirectory = mapDirectory });
        return new ToolJobService(workspace, configuration, new SpawnerPlanningService(options, workspace));
    }

    internal static void WriteBootstrap(DirectoryInfo root)
    {
        var tools = Directory.CreateDirectory(Path.Combine(root.FullName, "60_tool"));
        var adapter = Directory.CreateDirectory(Path.Combine(tools.FullName, "master-data-editor", "scripts"));
        File.WriteAllText(Path.Combine(adapter.FullName, "Invoke-EditorToolJob.ps1"), "");
        File.WriteAllText(Path.Combine(tools.FullName, "invoke-powershell7.ps1"), """
            param($Adapter, $Mode, $Job, $Workspace)
            $ErrorActionPreference = 'Stop'
            $utf8 = [Text.UTF8Encoding]::new($false)
            function Save-Json($path, $value) {
                [IO.File]::WriteAllText($path, ($value | ConvertTo-Json -Depth 20 -Compress), $utf8)
            }
            if ($Mode -eq 'Plan') {
                $request = Get-Content -Raw -LiteralPath (Join-Path $Job 'request.json') | ConvertFrom-Json
                $preparing = Join-Path $Workspace ('pause-plan-' + $request.options.toolId)
                for ($i = 0; $i -lt 200 -and (Test-Path -LiteralPath $preparing); $i++) {
                    Start-Sleep -Milliseconds 100
                }
                $configPath = Join-Path $Workspace 'fixture.json'
                $settings = Get-Content -Raw -LiteralPath $configPath | ConvertFrom-Json
                $warnings = @()
                if ($settings.blocked) { $warnings = @('Fixture deployment is blocked.') }
                $summary = @('Fixture plan')
                $confirmations = @(@{id='build';label='Build'})
                if ($request.options.toolId -eq 'world-map') {
                    $summary = @($request.spawnerPlanningDataDirectory)
                    if (!$settings.skipRestartConfirmation) { $confirmations = @(@{id='restartDev';label='Restart Dev'}) }
                }
                $plan = @{ canRun=!$settings.blocked; workspaceMismatch=$true;
                    warnings=$warnings; summary=$summary; paths=@(); confirmations=$confirmations;
                    fingerprint=(Get-FileHash -LiteralPath $configPath).Hash }
                if ($settings.inputDigests) { $plan.inputDigests = $settings.inputDigests }
                Save-Json (Join-Path $Job 'plan.json') $plan
                exit 0
            }
            for ($i = 0; $i -lt 200 -and !(Test-Path -LiteralPath (Join-Path $Workspace 'finish')); $i++) {
                Start-Sleep -Milliseconds 100
            }
            $statePath = Join-Path $Job 'state.json'
            $state = Get-Content -Raw -LiteralPath $statePath | ConvertFrom-Json
            $request = Get-Content -Raw -LiteralPath (Join-Path $Job 'request.json') | ConvertFrom-Json
            $failed = $request.options.recovery -eq 'Restart'
            $state.status = if ($failed) { 'failed' } else { 'succeeded' }
            $state.exitCode = if ($failed) { 7 } else { 0 }
            $message = if ($failed) { 'Synthetic deployment failure.' } else { 'Completed.' }
            $log = @{ sequence=1; stream=if ($failed) { 'error' } else { 'output' }; text=$message }
            [IO.File]::WriteAllText((Join-Path $Job 'log.jsonl'), (($log | ConvertTo-Json -Compress) + "`n"), $utf8)
            $state.finishedAtUtc = [DateTimeOffset]::UtcNow.ToString('o')
            Save-Json "$statePath.swap" $state
            Move-Item -LiteralPath "$statePath.swap" -Destination $statePath -Force
            exit $state.exitCode
            """);
    }

    private static void WriteRun(string jobs, ToolJobRun run, int pid, long startedAtTicks)
    {
        var json = new JsonSerializerOptions(JsonSerializerDefaults.Web);
        var path = Directory.CreateDirectory(Path.Combine(jobs, run.Id.ToString("D"))).FullName;
        File.WriteAllText(Path.Combine(path, "state.json"), JsonSerializer.Serialize(run, json));
        File.WriteAllText(Path.Combine(path, "worker.json"), JsonSerializer.Serialize(new { pid, startedAtTicks }, json));
        var log = JsonSerializer.Serialize(new ToolJobLogLine(1, "output", "日本語の作業ログ"), json);
        File.WriteAllText(Path.Combine(path, "log.jsonl"), log + "\n", new UTF8Encoding(false));
    }
}
