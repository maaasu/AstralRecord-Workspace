using System.IO.Compression;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Options;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Options;
using SkillTreeEditor.Server.Services;
using Xunit;

namespace SkillTreeEditor.Server.Tests;

public sealed class TelemetryTests : IDisposable
{
    private readonly string _root;
    private readonly string _telemetryDir;
    private readonly WorkspacePaths _workspace;
    private readonly TelemetryConfigStore _config;
    private readonly TelemetryIndexService _index;
    private readonly TelemetryQueryService _query;

    public TelemetryTests()
    {
        _root = Path.Combine(Path.GetTempPath(), "astral-telemetry-test-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase", "20.features.class"));
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase", "30.features.skill"));
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase", "40.features.mob", "boss"));
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase", "65.features.dungeon"));
        Directory.CreateDirectory(Path.Combine(_root, "10_plugin"));
        Directory.CreateDirectory(Path.Combine(_root, "60_tool", "05-master-data-editor", "src", "SkillTreeEditor.Server"));

        // Seed minimal Filebase master definitions (including an UNUSED skill!)
        File.WriteAllText(Path.Combine(_root, "40_filebase", "20.features.class", "v1.swordsman.yml"), """
            id: swordsman
            name: "&b剣士"
            role: DEALER
            usableSkills:
              - flame_slash
              - guard_counter
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "30.features.skill", "v1.flame_slash.yml"), """
            id: flame_slash
            name: "&cフレイムスラッシュ"
            kind: ACTIVE
            requiredClasses: [swordsman]
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "30.features.skill", "v1.guard_counter.yml"), """
            id: guard_counter
            name: "&7ガードカウンター"
            kind: ACTIVE
            requiredClasses: [swordsman]
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "40.features.mob", "boss", "v1.morgras.yml"), """
            id: morgras_lord
            name: "&5モーグラス"
            category: BOSS
            level: 50
            """, new UTF8Encoding(false));

        _telemetryDir = Path.Combine(_root, "server_telemetry");
        Directory.CreateDirectory(Path.Combine(_telemetryDir, "2026", "12"));
        File.WriteAllText(Path.Combine(_telemetryDir, "manifest.json"), """
            {"schemaVersion":1,"serverId":"TestSrv","channelName":"TestSrv","timezone":"Asia/Tokyo"}
            """, new UTF8Encoding(false));

        _workspace = new WorkspacePaths(_root);
        var opts = new StaticOptionsMonitor<EditorOptions>(new EditorOptions
        {
            WorkspaceRoot = _root,
            Telemetry = new TelemetryOptions
            {
                CacheDirectory = Path.Combine(_root, ".cache", "telemetry"),
                Sources = [new TelemetrySourceOption { Id = "test", Label = "Test Server", Path = _telemetryDir, Enabled = true }]
            }
        });
        var masterPaths = new MasterDataPaths(_workspace);
        var codec = new MasterDataCodec();
        var cache = new FilebaseSnapshotCache(masterPaths, codec);
        var lookup = new TelemetryMasterLookupService(cache);
        _config = new TelemetryConfigStore(_workspace, opts);
        _index = new TelemetryIndexService(_config);
        _query = new TelemetryQueryService(_config, _index, lookup);
    }

    public void Dispose()
    {
        Microsoft.Data.Sqlite.SqliteConnection.ClearAllPools();
        try { Directory.Delete(_root, recursive: true); } catch { }
    }

    [Fact]
    public async Task ConfigStore_PreservesUnrelatedSettings_WhenSavingSources()
    {
        File.WriteAllText(_config.LocalSettingsPath, """
            {
              "SkillTreeEditor": {
                "Ai": { "ApiKey": "keep-me-secret" }
              }
            }
            """, new UTF8Encoding(false));

        _config.SaveSources([new TelemetrySourceConfigItem("prod", "Prod", _telemetryDir, true)]);

        var saved = await File.ReadAllTextAsync(_config.LocalSettingsPath);
        Assert.Contains("keep-me-secret", saved);
        Assert.Contains("\"prod\"", saved);
        var loaded = _config.GetSources();
        Assert.Single(loaded);
        Assert.Equal("prod", loaded[0].Id);
    }

    [Fact]
    public async Task Sync_TailsActiveJsonl_HandlesPartialLine_AndDeduplicatesOnGzipRollover()
    {
        var chatPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.chat.jsonl");
        var line1 = """{"v":1,"ts":"2026-12-14T10:00:00Z","serverId":"TestSrv","msgId":"m1","channel":"GLOBAL","roomId":"global","sender":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","classId":"swordsman","level":50,"characterMode":0,"isAdmin":false},"text":"モーグラスの氷耐性アクセが強い"}""" + "\n";
        var partialLine2 = """{"v":1,"ts":"2026-12-14T10:01:00Z","serverId":"TestSrv","msgId":"m2","channel":"GLOBAL","roomId":"global","sender":{"userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ","classId":"swordsman","level":48,"characterMode":0,"isAdmin":false},"text":"氷耐性の指輪""";

        await File.WriteAllTextAsync(chatPath, line1 + partialLine2, new UTF8Encoding(false));
        var sync1 = await _index.SyncAsync(false, CancellationToken.None);
        Assert.Single(sync1.Results);
        Assert.Equal(1, sync1.Results[0].RowsInserted);

        // Complete the trailing line and append a 3rd line
        var line2Finish = """ドロップしました"}\n""".Replace(@"\n", "\n");
        var line3 = """{"v":1,"ts":"2026-12-14T10:02:00Z","serverId":"TestSrv","msgId":"m3","channel":"PARTY","roomId":"party:p1","sender":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","classId":"swordsman","level":50,"characterMode":0,"isAdmin":false},"text":"次も行きましょう"}""" + "\n";
        await File.AppendAllTextAsync(chatPath, line2Finish + line3, new UTF8Encoding(false));

        var sync2 = await _index.SyncAsync(false, CancellationToken.None);
        Assert.Equal(2, sync2.Results[0].RowsInserted);

        // Simulate daily gzip rollover (.jsonl -> .jsonl.gz)
        var gzPath = chatPath + ".gz";
        await using (var fs = File.Create(gzPath))
        await using (var gz = new GZipStream(fs, CompressionMode.Compress))
        await using (var sw = new StreamWriter(gz, new UTF8Encoding(false)))
        {
            await sw.WriteAsync(line1 + partialLine2 + line2Finish + line3);
        }
        File.Delete(chatPath);

        var sync3 = await _index.SyncAsync(false, CancellationToken.None);
        Assert.Equal(3, sync3.Results[0].RowsInserted);

        // FTS5 trigram Japanese substring search + Discord operator from: + Jump-to-Context
        var search = await _query.SearchChatAsync(
            new TelemetryFilter(null, null, null, null, false, false),
            "from:Alice 氷耐性", null, null, 1, 50, CancellationToken.None);
        Assert.Equal(1, search.TotalCount);
        Assert.Equal("Alice", search.Messages[0].SenderMcid);

        // Ensure zero duplicate rows after rollover!
        var all = await _query.SearchChatAsync(
            new TelemetryFilter(null, null, null, null, false, false),
            null, null, null, 1, 50, CancellationToken.None);
        Assert.Equal(3, all.TotalCount);

        var ctx = await _query.GetChatContextAsync(search.Messages[0].RowId, 10, CancellationToken.None);
        Assert.NotNull(ctx);
        Assert.Equal(2, ctx!.Messages.Count); // 2 GLOBAL messages in surrounding context
    }

    [Fact]
    public async Task BalanceAnalytics_ComputesSkillDps_DetectsUnusedMasterSkill_AndExcludesAdminAndDummy()
    {
        var snapPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.snapshot.jsonl");
        await File.WriteAllTextAsync(snapPath,
            """{"v":1,"ts":"2026-12-14T09:00:00Z","serverId":"TestSrv","masterRev":"rev-1","userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"learnedSkills":[{"id":"flame_slash","level":5}],"activeRingSlots":["flame_slash"],"passiveSlots":[],"equipment":{}}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T09:05:00Z","serverId":"TestSrv","masterRev":"rev-1","userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"learnedSkills":[{"id":"flame_slash","level":5}],"activeRingSlots":["flame_slash"],"passiveSlots":[],"equipment":{}}""" + "\n",
            new UTF8Encoding(false));

        var combatPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.combat.jsonl");
        var sb = new StringBuilder();
        for (var i = 0; i < 6; i++)
        {
            var acc = i % 2 == 0 ? "a1" : "a2";
            var user = i % 2 == 0 ? "u1" : "u2";
            var mcid = i % 2 == 0 ? "Alice" : "Bob";
            // 15000 damage over 10s = 1500 DPS (exceeds Lv50 target 850 * 1.3 = 1105 -> OP!)
            sb.AppendLine($$"""{"v":1,"ts":"2026-12-14T10:0{{i}}:00Z","serverId":"TestSrv","masterRev":"rev-1","encounterId":"e{{i}}","contextType":"BOSS","challengeId":"boss_morgras","outcome":"VICTORY","durationMs":10000,"partySize":1,"target":{"mobId":"morgras_lord","mobName":"モーグラス","mobLevel":50,"mobMaxHp":20000,"isBoss":true},"participants":[{"userUuid":"{{user}}","accountId":"{{acc}}","mcid":"{{mcid}}","accountName":"{{mcid}}","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"rebirth":false,"weaponItemId":"sword_1","weaponEnhance":5,"engagedMs":10000,"damageTaken":100,"healingDone":0,"deaths":0,"dodges":1,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"flame_slash","implId":"flame_slash","skillLevel":5,"sigilIds":["sigil_fire"],"attackKind":"MELEE","primaryElement":"FIRE","casts":5,"hits":10,"misses":0,"crits":3,"superCrits":1,"totalDamage":15000,"healthDamage":15000,"shieldDamage":0,"minHit":1200,"maxHit":2500,"castTimeMsTotal":2500,"resourceType":"MANA","resourceSpent":100}]}]}""");
        }
        // Admin encounter & Dummy encounter (should be excluded by default)
        sb.AppendLine("""{"v":1,"ts":"2026-12-14T10:20:00Z","serverId":"TestSrv","masterRev":"rev-1","encounterId":"e_admin","contextType":"BOSS","outcome":"VICTORY","durationMs":1000,"partySize":1,"target":{"mobId":"morgras_lord","mobName":"モーグラス","mobLevel":50,"mobMaxHp":20000,"isBoss":true},"participants":[{"userUuid":"u9","accountId":"a9","mcid":"Admin","accountName":"Admin","characterMode":2,"classId":"swordsman","playerLevel":100,"classLevel":100,"rebirth":false,"engagedMs":1000,"damageTaken":0,"healingDone":0,"deaths":0,"dodges":0,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"flame_slash","skillLevel":5,"sigilIds":[],"casts":1,"hits":1,"misses":0,"crits":1,"superCrits":1,"totalDamage":999999,"healthDamage":999999,"shieldDamage":0,"minHit":999999,"maxHit":999999}]}]}""");
        sb.AppendLine("""{"v":1,"ts":"2026-12-14T10:21:00Z","serverId":"TestSrv","masterRev":"rev-1","encounterId":"e_dummy","contextType":"DUMMY","outcome":"DUMMY_SESSION","durationMs":1000,"partySize":1,"target":{"mobId":"__training_dummy__","mobName":"ダミー","mobLevel":0,"mobMaxHp":0,"isBoss":false},"participants":[{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"rebirth":false,"engagedMs":1000,"damageTaken":0,"healingDone":0,"deaths":0,"dodges":0,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"flame_slash","skillLevel":5,"sigilIds":[],"casts":1,"hits":1,"misses":0,"crits":0,"superCrits":0,"totalDamage":500000,"healthDamage":500000,"shieldDamage":0,"minHit":500000,"maxHit":500000}]}]}""");
        await File.WriteAllTextAsync(combatPath, sb.ToString(), new UTF8Encoding(false));

        await _index.SyncAsync(false, CancellationToken.None);

        var balance = await _query.GetSkillBalanceAsync(
            new TelemetryFilter(null, null, null, null, ExcludeAdmin: true, ExcludeDummy: true),
            "morgras_lord", null, null, 5, 5, null, null, null, CancellationToken.None);

        var flame = Assert.Single(balance.Rows, r => r.SkillId == "flame_slash");
        Assert.Equal(6, flame.EncounterCount); // Admin & Dummy excluded!
        Assert.Equal(1500d, flame.MedianDps);
        Assert.Equal("OP", flame.StatusFlag);
        Assert.Equal(100d, flame.LearnRatePct);
        Assert.Equal(100d, flame.EquipRatePct);
        Assert.Equal("フレイムスラッシュ", flame.SkillName);
        Assert.NotNull(flame.SkillPath);

        // Master skill guard_counter has 0 combat records -> MUST still appear as UNUSED!
        var unused = Assert.Single(balance.Rows, r => r.SkillId == "guard_counter");
        Assert.Equal("UNUSED", unused.StatusFlag);
        Assert.Equal(0, unused.CastCount);
        Assert.Equal("ガードカウンター", unused.SkillName);

        var unusedFunnel = Assert.Single(balance.Funnel, f => f.SkillId == "guard_counter");
        Assert.Equal("UNUSED_ZERO", unusedFunnel.Category);
    }

    [Fact]
    public async Task ActivityDossier_AndSameIpCluster_WorkEndToEnd()
    {
        var actPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.activity.jsonl");
        await File.WriteAllTextAsync(actPath,
            """{"v":1,"ts":"2026-12-14T08:00:00Z","serverId":"TestSrv","eventType":"SESSION_LOGIN","actor":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"rebirth":false},"ipHash":"deadbeef1234567890"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:05:00Z","serverId":"TestSrv","eventType":"SESSION_LOGIN","actor":{"userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ","characterMode":0,"classId":"swordsman","playerLevel":40,"classLevel":35,"rebirth":false},"ipHash":"deadbeef1234567890"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:10:00Z","serverId":"TestSrv","eventType":"TRADE","operationId":"op1","actor":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス"},"targetPlayer":{"userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ"},"gold":50000,"items":[{"itemId":"potion_hp","itemName":"HPポーション","quantity":10}]}""" + "\n",
            new UTF8Encoding(false));

        await _index.SyncAsync(false, CancellationToken.None);

        var sameIp = await _query.GetSameIpClustersAsync(
            new TelemetryFilter(null, null, null, null, false, false), CancellationToken.None);
        var cluster = Assert.Single(sameIp.Clusters);
        Assert.Equal(2, cluster.AccountCount);
        Assert.Equal(1, cluster.InternalTradeCount);

        var trades = await _query.GetTradesAsync(
            new TelemetryFilter(null, null, null, null, false, false), null, 10000, "gold", 1, 50, CancellationToken.None);
        Assert.Equal(1, trades.TotalCount);
        Assert.Equal(50000, trades.TotalGoldVolume);
        Assert.Single(trades.Trades[0].Items);

        var dossier = await _query.GetPlayerDossierAsync(
            new TelemetryFilter(null, null, null, null, false, false), "a1", CancellationToken.None);
        Assert.NotNull(dossier);
        Assert.Contains("ボブ", dossier!.SameIpPeerAccounts);
        Assert.Equal(2, dossier.Timeline.Count);
    }

    [Fact]
    public async Task GetConfigBeforeSync_DoesNotLeakQueryOnlyPragma_AndRebuildSucceeds()
    {
        var chatPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.chat.jsonl");
        await File.WriteAllTextAsync(chatPath,
            """{"v":1,"ts":"2026-12-14T10:00:00Z","serverId":"TestSrv","msgId":"m1","channel":"GLOBAL","roomId":"global","sender":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","classId":"swordsman","level":50,"characterMode":0,"isAdmin":false},"text":"初期同期テスト"}""" + "\n",
            new UTF8Encoding(false));

        // 実画面と同じ順序: GetConfigAsync (読取接続) -> SyncAsync (書込接続)
        var initialCfg = await _query.GetConfigAsync(CancellationToken.None);
        Assert.Single(initialCfg.Sources);

        var sync = await _index.SyncAsync(false, CancellationToken.None);
        Assert.True(sync.Results[0].Reachable, sync.Results[0].Error ?? "");
        Assert.Equal(1, sync.Results[0].RowsInserted);

        // 読取接続を開いた状態でも完全再構築（トランザクション DELETE + FTS rebuild）が失敗しないこと
        using (var readerConn = _index.OpenReadConnection())
        {
            var rebuild = await _index.SyncAsync(true, CancellationToken.None);
            Assert.True(rebuild.Rebuilt);
            Assert.True(rebuild.Results[0].Reachable, rebuild.Results[0].Error ?? "");
            Assert.Equal(1, rebuild.Results[0].RowsInserted);
        }
    }

    [Fact]
    public async Task RealFilebaseSchema_StripsSkillPrefix_DetectsPassives_AndCollectsSkillTreeNodes()
    {
        // 実 40_filebase スキーマ（usableSkills に skill: プレフィックス、type: SKILL + passive オブジェクト、node.unlockCondition.classId）
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase", "35.features.skilltree", "nodes"));
        File.WriteAllText(Path.Combine(_root, "40_filebase", "20.features.class", "v1.archer.yml"), """
            id: archer
            name: "&aアーチャー"
            role: DEALER
            usableSkills:
              - skill:arrow_rain
              - skill:archer_passive_focus
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "30.features.skill", "v1.arrow_rain.yml"), """
            id: arrow_rain
            name: "&eアローレイン"
            type: SKILL
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "30.features.skill", "v1.archer_passive_focus.yml"), """
            id: archer_passive_focus
            name: "&7集中パッシブ"
            type: SKILL
            passive:
              bindRequired: false
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "30.features.skill", "v1.tree_frost_shot.yml"), """
            id: tree_frost_shot
            name: "&bフロストショット"
            type: SKILL
            """, new UTF8Encoding(false));

        File.WriteAllText(Path.Combine(_root, "40_filebase", "35.features.skilltree", "nodes", "node_archer_1.json"), """
            {
              "nodeId": "node_archer_1",
              "unlockCondition": { "classId": "archer" },
              "effects": [
                { "type": "skill", "skillId": "skill:tree_frost_shot" }
              ]
            }
            """, new UTF8Encoding(false));

        var snapPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.snapshot.jsonl");
        await File.WriteAllTextAsync(snapPath,
            """{"v":1,"ts":"2026-12-14T09:50:00Z","serverId":"TestSrv","masterRev":"rev-1","userUuid":"u5","accountId":"a5","mcid":"Robin","accountName":"ロビン","characterMode":0,"classId":"archer","playerLevel":50,"classLevel":40,"learnedSkills":[{"id":"arrow_rain","level":5},{"id":"archer_passive_focus","level":3}],"activeRingSlots":["arrow_rain"],"passiveSlots":[],"equipment":{}}""" + "\n",
            new UTF8Encoding(false));

        var combatPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.combat.jsonl");
        await File.WriteAllTextAsync(combatPath,
            """{"v":1,"ts":"2026-12-14T10:00:00Z","serverId":"TestSrv","masterRev":"rev-1","encounterId":"e_arch","contextType":"FIELD","outcome":"KILL","durationMs":10000,"partySize":1,"target":{"mobId":"morgras_lord","mobName":"モーグラス","mobLevel":50,"mobMaxHp":20000,"isBoss":false},"participants":[{"userUuid":"u5","accountId":"a5","mcid":"Robin","accountName":"ロビン","characterMode":0,"classId":"archer","playerLevel":50,"classLevel":40,"rebirth":false,"engagedMs":10000,"damageTaken":0,"healingDone":0,"deaths":0,"dodges":0,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"arrow_rain","skillLevel":5,"sigilIds":[],"casts":4,"hits":8,"misses":0,"crits":0,"superCrits":0,"totalDamage":8000,"healthDamage":8000,"shieldDamage":0,"minHit":1000,"maxHit":1000}]}]}""" + "\n",
            new UTF8Encoding(false));

        await _index.SyncAsync(false, CancellationToken.None);

        var balance = await _query.GetSkillBalanceAsync(
            new TelemetryFilter(null, null, null, null, true, true),
            null, "archer", null, null, 1, null, null, null, CancellationToken.None);

        // skill: プレフィックス付きの偽未使用行が出ず、実戦 arrow_rain のみが解決されること
        Assert.DoesNotContain(balance.Rows, r => r.SkillId.StartsWith("skill:", StringComparison.OrdinalIgnoreCase));
        var arrow = Assert.Single(balance.Rows, r => r.SkillId == "arrow_rain");
        Assert.Equal("アローレイン", arrow.SkillName);
        Assert.NotNull(arrow.SkillPath);
        Assert.Equal(2000d, arrow.Dpc); // 8000 / 4 casts (NOT / 8 hits!)

        // パッシブは DPS 一覧の UNUSED として誤表示されず、習得済みの PASSIVE_NO_BIND はファネルでも ACTIVE になること
        Assert.DoesNotContain(balance.Rows, r => r.SkillId == "archer_passive_focus");
        var passiveFunnel = Assert.Single(balance.Funnel, f => f.SkillId == "archer_passive_focus");
        Assert.Equal("PASSIVE_NO_BIND", passiveFunnel.SkillKind);
        Assert.Equal("ACTIVE", passiveFunnel.Category);

        // スキルツリーノード経由のスキルが未使用として検出されること
        var treeSkill = Assert.Single(balance.Rows, r => r.SkillId == "tree_frost_shot");
        Assert.Equal("UNUSED", treeSkill.StatusFlag);
        Assert.Equal("フロストショット", treeSkill.SkillName);
    }

    [Fact]
    public async Task PatchDiff_HandlesSkillPlusDot_AndExcludesCastDeniedOnlyRowsFromDps()
    {
        var combatPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.combat.jsonl");
        await File.WriteAllTextAsync(combatPath,
            """{"v":1,"ts":"2026-12-14T10:00:00Z","serverId":"TestSrv","masterRev":"rev-1","encounterId":"e1","contextType":"BOSS","outcome":"VICTORY","durationMs":10000,"partySize":1,"target":{"mobId":"morgras_lord","mobName":"モーグラス","mobLevel":50,"mobMaxHp":20000,"isBoss":true},"participants":[{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"rebirth":false,"engagedMs":10000,"damageTaken":0,"healingDone":0,"deaths":0,"dodges":0,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"flame_slash","skillLevel":5,"sigilIds":[],"casts":5,"hits":10,"misses":0,"crits":0,"superCrits":0,"totalDamage":10000,"healthDamage":10000,"shieldDamage":0,"minHit":1000,"maxHit":1000},{"sourceType":"SKILL","skillId":"flame_slash","skillLevel":5,"sigilIds":[],"casts":0,"castDenied":4,"hits":0,"misses":0,"crits":0,"superCrits":0,"totalDamage":0,"healthDamage":0,"shieldDamage":0,"minHit":0,"maxHit":0},{"sourceType":"DOT","skillId":"flame_slash","skillLevel":0,"sigilIds":[],"casts":0,"hits":5,"misses":0,"crits":0,"superCrits":0,"totalDamage":2000,"healthDamage":2000,"shieldDamage":0,"minHit":400,"maxHit":400}]}]}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T11:00:00Z","serverId":"TestSrv","masterRev":"rev-2","encounterId":"e2","contextType":"BOSS","outcome":"VICTORY","durationMs":10000,"partySize":1,"target":{"mobId":"morgras_lord","mobName":"モーグラス","mobLevel":50,"mobMaxHp":20000,"isBoss":true},"participants":[{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50,"classLevel":45,"rebirth":false,"engagedMs":10000,"damageTaken":0,"healingDone":0,"deaths":0,"dodges":0,"evades":0,"sources":[{"sourceType":"SKILL","skillId":"flame_slash","skillLevel":5,"sigilIds":[],"casts":5,"hits":10,"misses":0,"crits":0,"superCrits":0,"totalDamage":12000,"healthDamage":12000,"shieldDamage":0,"minHit":1200,"maxHit":1200},{"sourceType":"DOT","skillId":"flame_slash","skillLevel":0,"sigilIds":[],"casts":0,"hits":5,"misses":0,"crits":0,"superCrits":0,"totalDamage":2500,"healthDamage":2500,"shieldDamage":0,"minHit":500,"maxHit":500}]}]}""" + "\n",
            new UTF8Encoding(false));

        await _index.SyncAsync(false, CancellationToken.None);

        var diff = await _query.GetSkillBalanceAsync(
            new TelemetryFilter(null, null, null, null, true, true),
            "morgras_lord", "swordsman", null, null, 1, null, "rev-1", "rev-2", CancellationToken.None);

        var skillRow = Assert.Single(diff.Rows, r => r.SkillId == "flame_slash" && r.SourceType == "SKILL");
        var dotRow = Assert.Single(diff.Rows, r => r.SkillId == "flame_slash" && r.SourceType == "DOT");
        Assert.Equal(1, skillRow.EncounterCount);
        Assert.Equal(1200d, skillRow.MedianDps);
        Assert.Equal(20d, skillRow.DiffMedianDpsPct); // 1000 -> 1200 = +20%
        Assert.Equal(25d, dotRow.DiffMedianDpsPct);   // 200 -> 250 = +25%
    }

    [Fact]
    public async Task ConfigStore_HandlesCommentsTrailingCommasAndCaseInsensitiveKeys()
    {
        File.WriteAllText(_config.LocalSettingsPath, """
            {
              // ローカル設定コメント
              "skillTreeEditor": {
                "ai": { "apiKey": "keep-camel-secret", },
                "telemetry": { "sources": [], },
              }
            }
            """, new UTF8Encoding(false));

        _config.SaveSources([new TelemetrySourceConfigItem("dev2", "Dev2", _telemetryDir, true)]);
        var saved = await File.ReadAllTextAsync(_config.LocalSettingsPath);
        Assert.Contains("keep-camel-secret", saved);
        Assert.DoesNotContain("\"SkillTreeEditor\"", saved); // 既存の "skillTreeEditor" を再利用し重複させない
        Assert.Single(_config.GetSources());
    }

    [Fact]
    public async Task ChallengesMobLethalityAndIncomingTrades_HandleAdminExclusionAndExactMatch()
    {
        var actPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.activity.jsonl");
        await File.WriteAllTextAsync(actPath,
            """{"v":1,"ts":"2026-12-14T08:00:00Z","serverId":"TestSrv","masterRev":"rev-1","eventType":"PLAYER_DEATH","actor":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス","characterMode":0,"classId":"swordsman","playerLevel":50},"causeMobId":"morgras_lord","causeMobName":"モーグラス"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:01:00Z","serverId":"TestSrv","masterRev":"rev-1","eventType":"PLAYER_DEATH","actor":{"userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ","characterMode":0,"classId":"swordsman","playerLevel":50},"causeMobId":"morgras_lord","causeMobName":"モーグラス"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:02:00Z","serverId":"TestSrv","masterRev":"rev-1","eventType":"PLAYER_DEATH","actor":{"userUuid":"u3","accountId":"a3","mcid":"Carol","accountName":"キャロル","characterMode":0,"classId":"swordsman","playerLevel":50},"causeMobId":"morgras_lord","causeMobName":"モーグラス"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:03:00Z","serverId":"TestSrv","masterRev":"rev-1","eventType":"PLAYER_DEATH","actor":{"userUuid":"u9","accountId":"a9","mcid":"Admin","accountName":"管理者","characterMode":2,"classId":"swordsman","playerLevel":99},"causeMobId":"morgras_lord","causeMobName":"モーグラス"}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T08:10:00Z","serverId":"TestSrv","eventType":"TRADE","operationId":"op1","actor":{"userUuid":"u1","accountId":"a1","mcid":"Alice","accountName":"アリス"},"targetPlayer":{"userUuid":"u2","accountId":"a2","mcid":"Bob","accountName":"ボブ"},"gold":12000,"items":[]}""" + "\n",
            new UTF8Encoding(false));

        var chalPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.challenge.jsonl");
        await File.WriteAllTextAsync(chalPath,
            """{"v":1,"ts":"2026-12-14T09:00:00Z","serverId":"TestSrv","masterRev":"rev-1","runId":"r1","challengeType":"BOSS","challengeId":"morgras_lord","challengeName":"モーグラス","outcome":"VICTORY","durationMs":60000,"reachedStage":1,"partySize":1,"participants":[{"userUuid":"u10","accountId":"a10","mcid":"AliceTen","accountName":"アリス10","characterMode":0,"classId":"swordsman","playerLevel":50,"damageDealt":10000}]}""" + "\n" +
            """{"v":1,"ts":"2026-12-14T09:10:00Z","serverId":"TestSrv","masterRev":"rev-1","runId":"r2","challengeType":"BOSS","challengeId":"morgras_lord","challengeName":"モーグラス","outcome":"DEFEAT","durationMs":10000,"reachedStage":1,"partySize":1,"participants":[{"userUuid":"u9","accountId":"a9","mcid":"Admin","accountName":"管理者","characterMode":2,"classId":"swordsman","playerLevel":99,"damageDealt":100}]}""" + "\n",
            new UTF8Encoding(false));

        await _index.SyncAsync(false, CancellationToken.None);

        var challenges = await _query.GetChallengesAsync(
            new TelemetryFilter(null, null, null, null, ExcludeAdmin: true, ExcludeDummy: true),
            null, null, null, 1, 30, CancellationToken.None);

        // 管理者試行が除外され 1 件のみ残ること、および Mob 脅威度の死亡数が 1 に丸められず 3 件（管理者除外）となること
        Assert.Equal(1, challenges.TotalRuns);
        var lethal = Assert.Single(challenges.DeadliestMobs, m => m.MobId == "morgras_lord");
        Assert.Equal(3, lethal.PlayerDeaths);

        // a1 のドシエに a10 の攻略履歴が誤一致しないこと
        var dossierA1 = await _query.GetPlayerDossierAsync(
            new TelemetryFilter(null, null, null, null, true, true), "a1", CancellationToken.None);
        Assert.NotNull(dossierA1);
        Assert.Equal(0, dossierA1!.Summary.Challenges);

        // 着信トレード (a2) の相手表示が送信者（アリス）になり、a2 自身のプロフィールが上書きされないこと
        var dossierA2 = await _query.GetPlayerDossierAsync(
            new TelemetryFilter(null, null, null, null, true, true), "a2", CancellationToken.None);
        Assert.NotNull(dossierA2);
        Assert.Equal("Bob", dossierA2!.Summary.Mcid);
        var tradeEntry = Assert.Single(dossierA2.Timeline, t => t.EventType == "TRADE");
        Assert.Contains("受信 ← アリス", tradeEntry.Detail);
    }

    [Fact]
    public async Task Perf_IngestsAllRecordTypes_IgnoresUnknownType_AndAggregates()
    {
        var perfService = new TelemetryPerfService(_config, _index);
        await WritePerfFixturesAsync();

        var sync = await _index.SyncAsync(false, CancellationToken.None);
        Assert.True(sync.Results[0].Reachable, sync.Results[0].Error ?? "");
        // tick_minute x2 + section_minute x2 + tick_spike + profile = 6（未知 type・壊れた行は無視）
        Assert.Equal(6, sync.Results[0].RowsInserted);

        var filter = new TelemetryPerfFilter("test", "2026-12-14", "2026-12-14");
        var timeline = await perfService.GetTimelineAsync(filter, CancellationToken.None);
        Assert.Equal(1, timeline.BucketMinutes);
        Assert.Equal(2, timeline.Points.Count);
        Assert.Equal(2, timeline.Summary.Minutes);
        Assert.Equal(183.4, timeline.Summary.MsptMax);
        Assert.Equal(28.3, timeline.Summary.MsptP95Max);
        Assert.Equal(1, timeline.Summary.SpikeCount);
        Assert.Equal(1, timeline.Summary.ProfileCount);
        Assert.Equal(8, timeline.Summary.TicksOver50Ms);

        var sections = await perfService.GetSectionsAsync(filter, null, null, 200, CancellationToken.None);
        var mobAi = Assert.Single(sections.Rows, r => r.Name == "mob.ai");
        Assert.Equal(48000, mobAi.Calls);
        Assert.Equal(6241d, mobAi.TotalMs);
        Assert.Equal(2, mobAi.Minutes);
        Assert.Equal(29760d, sections.TickTotalMs);
        Assert.Equal(20.97, mobAi.SharePct);
        var asyncRow = Assert.Single(sections.Rows, r => r.Name == "api.save_character");
        Assert.Equal("async", asyncRow.Kind);
        Assert.Null(asyncRow.SharePct);

        var asyncOnly = await perfService.GetSectionsAsync(filter, "async", null, 200, CancellationToken.None);
        Assert.All(asyncOnly.Rows, r => Assert.Equal("async", r.Kind));
        Assert.Single(asyncOnly.Rows);

        var spikes = await perfService.GetSpikesAsync(filter, "tick", 50, CancellationToken.None);
        var spike = Assert.Single(spikes.Spikes);
        Assert.Equal(183.4, spike.TickMs);
        Assert.Equal("mob.ai", spike.TopSectionName);

        var detail = await perfService.GetSpikeDetailAsync(spike.Id, CancellationToken.None);
        Assert.NotNull(detail);
        Assert.Equal(2, detail!.Sections.Count);
        Assert.Equal("20261214-235012-prod", detail.NearestProfileId);

        var profiles = await perfService.GetProfilesAsync(filter, 50, CancellationToken.None);
        var profile = Assert.Single(profiles.Profiles);
        Assert.Equal("profiles/2026/12/20261214-235012-prod.json", profile.File);
        Assert.Equal("dev.astralrecord.server.feature.mob.MobAi.tick", profile.TopAppHotspots[0].Frame);

        var loaded = await perfService.GetProfileDetailAsync("test", "20261214-235012-prod", CancellationToken.None);
        Assert.Equal(TelemetryPerfService.ProfileLoadStatus.Ok, loaded.Status);
        Assert.Equal(5800, loaded.Profile!.Samples);
        Assert.Single(loaded.Profile.Folded);
        Assert.Equal(18.2, loaded.Profile.AppHotspots.Self[0].Pct);
        Assert.Equal("profiles/2026/12/20261214-235012-prod.jfr.gz", loaded.Profile.JfrFile);

        // 再同期で重複しないこと
        var resync = await _index.SyncAsync(false, CancellationToken.None);
        Assert.Equal(0, resync.Results[0].RowsInserted);
        var rebuilt = await _index.SyncAsync(true, CancellationToken.None);
        Assert.Equal(6, rebuilt.Results[0].RowsInserted);
        var timelineAfter = await perfService.GetTimelineAsync(filter, CancellationToken.None);
        Assert.Equal(2, timelineAfter.Summary.Minutes);
    }

    [Fact]
    public async Task Perf_AiSummary_ContainsSectionsSpikesAndProfile_WithinBudget()
    {
        var perfService = new TelemetryPerfService(_config, _index);
        await WritePerfFixturesAsync();
        await _index.SyncAsync(false, CancellationToken.None);

        var summary = await perfService.GetAiSummaryAsync(
            new TelemetryPerfFilter("test", "2026-12-14", "2026-12-14"), CancellationToken.None);
        Assert.Contains("# AstralRecord サーバーパフォーマンス要約", summary.Markdown);
        Assert.Contains("| mob.ai | tick |", summary.Markdown);
        Assert.Contains("tick 183.4ms", summary.Markdown);
        Assert.Contains("20261214-235012-prod", summary.Markdown);
        Assert.Contains("| dev.astralrecord.server.feature.mob.MobAi.tick | 1056 | 18.2 |", summary.Markdown);
        Assert.Contains("tick;TickThread.run;MobAi.tick;HashMap.getNode 300", summary.Markdown);
        Assert.True(summary.Bytes < 12 * 1024, $"AI summary too large: {summary.Bytes} bytes");
    }

    [Fact]
    public async Task Perf_ProfileDetail_RejectsTraversalAndInvalidIds()
    {
        var perfService = new TelemetryPerfService(_config, _index);
        await _index.SyncAsync(false, CancellationToken.None);

        var invalid = await perfService.GetProfileDetailAsync("test", "../../manifest", CancellationToken.None);
        Assert.Equal(TelemetryPerfService.ProfileLoadStatus.InvalidId, invalid.Status);
        var missing = await perfService.GetProfileDetailAsync("test", "20261214-000000-none", CancellationToken.None);
        Assert.Equal(TelemetryPerfService.ProfileLoadStatus.NotFound, missing.Status);

        // 索引に不正な file が入っていても profiles/ 外は読まない
        var perfPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.perf.jsonl");
        await File.WriteAllTextAsync(perfPath,
            """{"v":1,"ts":"2026-12-14T14:51:12Z","serverId":"prod","type":"profile","profileId":"20261214-235012-evil","trigger":"auto","startedAt":"2026-12-14T14:50:12Z","endedAt":"2026-12-14T14:51:12Z","durationSec":60,"samples":1,"file":"profiles/../manifest.json","jfrFile":null,"topAppHotspots":[]}""" + "\n",
            new UTF8Encoding(false));
        await _index.SyncAsync(false, CancellationToken.None);
        var evil = await perfService.GetProfileDetailAsync("test", "20261214-235012-evil", CancellationToken.None);
        Assert.Equal(TelemetryPerfService.ProfileLoadStatus.InvalidId, evil.Status);

        var root = _telemetryDir;
        Assert.True(TelemetryPerfService.TryResolveProfilePath(root, "profiles/2026/12/a.json", out var ok));
        Assert.StartsWith(Path.Combine(root, "profiles"), ok, StringComparison.OrdinalIgnoreCase);
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "profiles/../manifest.json", out _));
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "profiles\\..\\x.json", out _));
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "/etc/profiles/a.json", out _));
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "C:/profiles/a.json", out _));
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "2026/12/2026-12-14.chat.jsonl", out _));
        Assert.False(TelemetryPerfService.TryResolveProfilePath(root, "profiles/2026/12/a.jfr.gz", out _));
    }

    private async Task WritePerfFixturesAsync()
    {
        var perfPath = Path.Combine(_telemetryDir, "2026", "12", "2026-12-14.perf.jsonl");
        var lines = new[]
        {
            """{"v":1,"ts":"2026-12-14T14:50:00Z","serverId":"prod","type":"tick_minute","windowSec":60,"ticks":1200,"tps":20.0,"msptAvg":10.0,"msptP50":9.0,"msptP95":20.0,"msptP99":30.0,"msptMax":45.0,"ticksOver50ms":1,"ticksOver100ms":0,"players":20,"instances":5,"entities":900,"chunks":1800,"heapUsedMb":2200.0,"heapMaxMb":6144.0,"gcCount":2,"gcMs":20.0,"processCpuPct":30.0,"threads":96}""",
            """{"v":1,"ts":"2026-12-14T14:51:00Z","serverId":"prod","type":"tick_minute","windowSec":60,"ticks":1200,"tps":20.0,"msptAvg":12.4,"msptP50":10.1,"msptP95":28.3,"msptP99":61.0,"msptMax":183.4,"ticksOver50ms":7,"ticksOver100ms":1,"players":24,"instances":5,"entities":930,"chunks":1840,"heapUsedMb":2310.5,"heapMaxMb":6144.0,"gcCount":3,"gcMs":41.0,"processCpuPct":38.2,"threads":96}""",
            """{"v":1,"ts":"2026-12-14T14:50:00Z","serverId":"prod","type":"section_minute","windowSec":60,"tickTotalMs":14880.0,"sections":[{"name":"mob.ai","kind":"tick","calls":24000,"totalMs":3120.5,"avgMs":0.13,"p95Ms":0.41,"maxMs":9.8,"sharePct":20.97}]}""",
            """{"v":1,"ts":"2026-12-14T14:51:00Z","serverId":"prod","type":"section_minute","windowSec":60,"tickTotalMs":14880.0,"sections":[{"name":"mob.ai","kind":"tick","calls":24000,"totalMs":3120.5,"avgMs":0.13,"p95Ms":0.41,"maxMs":9.8,"sharePct":20.97},{"name":"script.skill.archmage_phoenix","kind":"tick","calls":1840,"totalMs":412.3,"avgMs":0.224,"p95Ms":0.61,"maxMs":7.9,"sharePct":2.77},{"name":"api.save_character","kind":"async","calls":12,"totalMs":980.0,"avgMs":81.7,"p95Ms":140.0,"maxMs":160.2}]}""",
            """{"v":1,"ts":"2026-12-14T14:50:12.345Z","serverId":"prod","type":"tick_spike","tickMs":183.4,"thresholdMs":100,"players":24,"entities":930,"gcMs":41.0,"sections":[{"name":"mob.ai","kind":"tick","ms":88.1,"calls":400},{"name":"script.skill.archmage_phoenix","kind":"tick","ms":31.5,"calls":12}],"unattributedMs":63.8,"profileId":"20261214-235012-prod"}""",
            """{"v":1,"ts":"2026-12-14T14:51:12Z","serverId":"prod","type":"profile","profileId":"20261214-235012-prod","trigger":"auto","reason":"msptAvg10s>40ms","requestedBy":null,"startedAt":"2026-12-14T14:50:12Z","endedAt":"2026-12-14T14:51:12Z","durationSec":60,"samples":5800,"file":"profiles/2026/12/20261214-235012-prod.json","jfrFile":"profiles/2026/12/20261214-235012-prod.jfr.gz","topAppHotspots":[{"frame":"dev.astralrecord.server.feature.mob.MobAi.tick","selfPct":18.2}]}""",
            """{"v":1,"ts":"2026-12-14T14:52:00Z","serverId":"prod","type":"future_record","value":1}""",
            """{"v":1,"ts":"2026-12-14T14:52:00Z","serverId":"prod","type":"tick_minute",""",
        };
        await File.WriteAllTextAsync(perfPath, string.Join("\n", lines) + "\n", new UTF8Encoding(false));

        var profileDir = Path.Combine(_telemetryDir, "profiles", "2026", "12");
        Directory.CreateDirectory(profileDir);
        await File.WriteAllTextAsync(Path.Combine(profileDir, "20261214-235012-prod.json"), """
            {
              "schemaVersion": 1,
              "profileId": "20261214-235012-prod",
              "serverId": "prod",
              "trigger": "auto",
              "reason": "msptAvg10s>40ms",
              "requestedBy": null,
              "startedAt": "2026-12-14T14:50:12Z",
              "endedAt": "2026-12-14T14:51:12Z",
              "durationSec": 60,
              "samplePeriodMs": 20,
              "samples": 5800,
              "mspt": {"avg": 42.1, "max": 183.4},
              "gc": {"count": 4, "totalMs": 66.0, "maxPauseMs": 41.0},
              "threads": [{"name": "Ms-Tick-0", "group": "tick", "samples": 2900}],
              "hotspots": {
                "self":  [{"frame": "java.util.HashMap.getNode", "samples": 300, "pct": 5.17}],
                "total": [{"frame": "net.minestom.server.thread.TickThread.run", "samples": 2900, "pct": 50.0}]
              },
              "appHotspots": {
                "self":  [{"frame": "dev.astralrecord.server.feature.mob.MobAi.tick", "samples": 1056, "pct": 18.2}],
                "total": [{"frame": "dev.astralrecord.server.feature.mob.MobAi.tick", "samples": 1400, "pct": 24.1}]
              },
              "folded": [
                "tick;net.minestom.server.thread.TickThread.run;dev.astralrecord.server.feature.mob.MobAi.tick;java.util.HashMap.getNode 300"
              ],
              "foldedTruncated": false
            }
            """, new UTF8Encoding(false));
    }

    private sealed class StaticOptionsMonitor<T>(T value) : IOptionsMonitor<T>
    {
        public T CurrentValue => value;
        public T Get(string? name) => value;
        public IDisposable? OnChange(Action<T, string?> listener) => null;
    }
}
