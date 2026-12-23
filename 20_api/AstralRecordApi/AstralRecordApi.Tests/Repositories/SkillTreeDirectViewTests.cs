using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using AstralRecordApi.Services;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;
using static AstralRecordApi.Tests.Repositories.SkillTreeOperationRepositoryTests;

namespace AstralRecordApi.Tests.Repositories;

public sealed class SkillTreeDirectViewTests
{
    private const string Canonical = """
        {
          "rootNodeId": "1",
          "relockGoldCost": 200,
          "classes": {
            "adventurer": { "name": "冒険者", "unlockClassLevel": [] },
            "swordsman": { "name": "&aソードマン", "unlockClassLevel": [{ "classId": "adventurer", "level": 10 }] },
            "hunter": { "name": "ハンター", "unlockClassLevel": [{ "classId": "adventurer", "level": 10 }] }
          },
          "nodes": [
            { "nodeId": "1", "name": "起点", "icon": "CAMPFIRE", "pointType": "PASSIVE_POINT", "pointCost": 0, "unlockCondition": { "classId": null, "playerLevel": 0 }, "effects": [] },
            {
              "nodeId": "2", "name": "能力選択", "icon": "BOOK", "pointType": "PASSIVE_POINT", "pointCost": 2,
              "unlockCondition": { "classId": null, "playerLevel": 0 }, "effects": [],
              "statusChoice": {
                "modifierType": "FLAT", "value": 5,
                "options": [
                  { "status": "STR", "icon": "IRON_SWORD", "label": "筋力" },
                  { "status": "INT", "icon": "BLAZE_POWDER", "label": "知力" }
                ]
              }
            },
            {
              "nodeId": "3", "name": "剣の道", "icon": "DIAMOND_SWORD", "pointType": "CLASS_POINT", "pointCost": 3,
              "unlockCondition": { "classId": "swordsman", "playerLevel": 5 },
              "effects": [
                { "type": "status", "status": "ATTACK", "modifierType": "FLAT", "value": 15, "displayName": "攻撃力", "suffix": "", "decimalPlaces": 0 },
                { "type": "skill", "skillId": "slash", "displayName": "スラッシュ" }
              ]
            },
            {
              "nodeId": "4", "name": "狩人の目", "icon": "BOW", "pointType": "CLASS_POINT", "pointCost": 2,
              "unlockCondition": { "classId": "hunter", "playerLevel": 1 }, "effects": []
            }
          ],
          "positions": [
            { "nodeId": "1", "x": 0, "y": 0, "z": 0 },
            { "nodeId": "2", "x": 2, "y": 0, "z": 0 },
            { "nodeId": "3", "x": 4, "y": 0, "z": 0 },
            { "nodeId": "4", "x": -2, "y": 0, "z": 0 }
          ],
          "edges": ["1->2", "2->3", "1->4"]
        }
        """;

    [Fact]
    public async Task MinestomOnlineSessionWithoutViewPush_EvaluatesTreeAndPointsDirectlyFromDb()
    {
        await using var env = await CreateEnvironmentAsync();
        var generation = Hash(Canonical);
        var boot = Guid.NewGuid();
        var session = Guid.NewGuid();
        var token = Hash("minestom-lease");

        Assert.NotNull(await env.Repository.RegisterServerAsync("dev", new()
        {
            ServerSessionId = boot, ServerStartedAtUtc = DateTime.UtcNow, PublicationRevision = 1,
            DefinitionGenerationId = generation, CanonicalSnapshotJson = Canonical,
            PluginVersion = "AstralRecord-Minestom-Dev", CompatibilityVersion = "skilltree-operation-v2", Ready = true,
        }));
        Assert.True(await env.Repository.AcquireAccountSessionAsync("dev", env.AccountId, new()
        {
            ServerSessionId = boot, AccountSessionId = session, AccountLeaseToken = token, DefinitionGenerationId = generation,
        }));

        await SeedPlayerProgressAsync(env, generation, level: 10, classId: "swordsman", swordsmanLevel: 5, adventurerLevel: 10, goldCoins: 35);

        var editor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.NotNull(editor);
        Assert.Equal("online", editor.Connection.Status);
        Assert.Equal("dev", editor.Connection.ServerId);
        Assert.Equal("SAVED", editor.BalanceKind);
        Assert.Equal(generation, editor.GenerationId);
        Assert.Equal("swordsman", editor.CurrentClassId);
        Assert.False(editor.CanEdit);
        Assert.Equal(SkillTreeOperationRepository.DirectViewReadOnlyReason, editor.Reason);
        Assert.Equal(200m, editor.RelockGoldCost);

        // PP: initial 5 + (10 - 1) = 14, spent = 2 (node 2) => available 12
        // Gold: 35 gold_coin (10 each) = 350
        var points = editor.Points!.Value;
        Assert.Equal(12, points.GetProperty("pp").GetInt64());
        Assert.Equal(14, points.GetProperty("earnedPp").GetInt64());
        Assert.Equal(2, points.GetProperty("spentPp").GetInt32());
        Assert.Equal(350, points.GetProperty("gold").GetInt64());

        var classes = points.GetProperty("classes").EnumerateArray().ToDictionary(x => x.GetProperty("classId").GetString()!);
        // adventurer Lv10: 4 + (10 - 1) * 2 = 22
        Assert.Equal(22, classes["adventurer"].GetProperty("availableCp").GetInt64());
        // swordsman Lv5: 4 + (5 - 1) * 1 = 8
        Assert.Equal(8, classes["swordsman"].GetProperty("availableCp").GetInt64());
        Assert.Equal("ソードマン", classes["swordsman"].GetProperty("className").GetString());

        var tree = editor.Tree!.Value;
        Assert.Equal("1", tree.GetProperty("rootNodeId").GetString());
        var nodes = tree.GetProperty("nodes").EnumerateArray().ToDictionary(x => x.GetProperty("nodeId").GetString()!);
        // hunter (node 4) is outside swordsman scope -> hidden
        Assert.DoesNotContain("4", nodes.Keys);
        // node 1 (bridge to node 2): unlocked, cannot relock without disconnecting node 2
        Assert.True(nodes["1"].GetProperty("isUnlocked").GetBoolean());
        Assert.False(nodes["1"].GetProperty("canRelock").GetBoolean());
        // node 2 (leaf): unlocked, selectedStatus=STR -> icon overridden to IRON_SWORD, gold 350 >= 200 -> canRelock=true
        Assert.True(nodes["2"].GetProperty("isUnlocked").GetBoolean());
        Assert.True(nodes["2"].GetProperty("canRelock").GetBoolean());
        Assert.Equal("IRON_SWORD", nodes["2"].GetProperty("icon").GetString());
        Assert.Equal("BOOK", nodes["2"].GetProperty("unselectedIcon").GetString());
        Assert.Equal("STR", nodes["2"].GetProperty("selectedStatus").GetString());
        Assert.Equal(["選択: 筋力"],
            nodes["2"].GetProperty("displayEffects").EnumerateArray().Select(x => x.GetString()!).ToArray());
        // node 3 (swordsman, adjacent to unlocked node 2, level 10 >= 5, CP 8 >= 3): canUnlock=true
        Assert.False(nodes["3"].GetProperty("isUnlocked").GetBoolean());
        Assert.True(nodes["3"].GetProperty("canUnlock").GetBoolean());
        Assert.Equal(["攻撃力 +15", "- スラッシュ"],
            nodes["3"].GetProperty("displayEffects").EnumerateArray().Select(x => x.GetString()!).ToArray());

        // Direct view is read-only: CreateAsync must reject Web edit operations
        Assert.Null(await env.Repository.CreateAsync(env.AccountId, new()
        {
            OperationId = Guid.NewGuid(), ActorUserId = env.UserId, TargetServerId = "dev",
            ExpectedDefinitionGenerationId = generation, ExpectedPlayerStateVersion = 2,
            Action = "UNLOCK", NodeId = "3",
        }));
    }

    [Fact]
    public async Task DirectView_DeactivatesExcessSpentPointsNewestFirst_AndRejectsInvalidOrLegacyState()
    {
        await using var env = await CreateEnvironmentAsync();
        var generation = Hash(Canonical);
        env.Db.SkillTreeDefinitionGenerations.Add(new()
        {
            DefinitionGenerationId = generation,
            CanonicalSnapshotJson = Canonical,
            CreatedAtUtc = DateTime.UtcNow,
            PatchVersion = 1,
        });
        await env.Db.SaveChangesAsync();

        // 1) Unmigrated legacy state (DefinitionGenerationId == null with unlocked nodes) -> must not display under latest generation
        var now = DateTime.UtcNow;
        var stateId = Guid.NewGuid();
        env.Db.AccountSkillTreeStates.Add(new AccountSkillTreeStateEntity
        {
            AccountSkillTreeStateId = stateId, AccountId = env.AccountId, Version = 1, DefinitionGenerationId = null,
            CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        env.Db.AccountSkillTreeUnlockedNodes.Add(new AccountSkillTreeUnlockedNodeEntity
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = stateId, NodeId = "1",
            CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        await env.Db.SaveChangesAsync();

        var legacyEditor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.NotNull(legacyEditor);
        Assert.Null(legacyEditor.Tree);
        Assert.Equal("UNKNOWN", legacyEditor.BalanceKind);

        // 2) Disconnected unlocked node (node 3 without node 2) -> rejected (Tree == null)
        var state = await env.Db.AccountSkillTreeStates.SingleAsync(x => x.AccountId == env.AccountId);
        state.DefinitionGenerationId = generation;
        env.Db.AccountSkillTreeUnlockedNodes.Add(new AccountSkillTreeUnlockedNodeEntity
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = stateId, NodeId = "3",
            ConsumedClassId = "swordsman", CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        var account = await env.Db.Accounts.SingleAsync(x => x.Uuid == env.AccountId);
        account.Level = 10; account.HighestLevel = 10; account.ClassId = "swordsman"; account.ClassLevel = 1;
        env.Db.AccountClassProgresses.Add(new AccountClassProgressEntity
        {
            AccountId = env.AccountId, ClassId = "swordsman", Level = 1, UpdatedAt = now, UpdatedBy = env.UserId,
        });
        await env.Db.SaveChangesAsync();

        var disconnectedEditor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.Null(disconnectedEditor!.Tree);

        // 3) Invalid CP consumedClassId (not matching requiredClass) -> rejected (Tree == null)
        env.Db.AccountSkillTreeUnlockedNodes.Add(new AccountSkillTreeUnlockedNodeEntity
        {
            AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = stateId, NodeId = "2",
            CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        var node3 = await env.Db.AccountSkillTreeUnlockedNodes.SingleAsync(x => x.NodeId == "3");
        node3.ConsumedClassId = "adventurer";
        await env.Db.SaveChangesAsync();

        var badSourceEditor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.Null(badSourceEditor!.Tree);

        // 4) Excess spent PP (> budget) deactivates highest nodeId first -> isEffectiveUnlocked = false
        var excessCanonical = Canonical.Replace("\"pointCost\": 2,", "\"pointCost\": 6,", StringComparison.Ordinal);
        var excessGen = Hash(excessCanonical);
        env.Db.SkillTreeDefinitionGenerations.Add(new()
        {
            DefinitionGenerationId = excessGen,
            CanonicalSnapshotJson = excessCanonical,
            CreatedAtUtc = DateTime.UtcNow,
            PatchVersion = 2,
        });
        env.Db.AccountSkillTreeUnlockedNodes.Remove(node3);
        state.DefinitionGenerationId = excessGen;
        account.Level = 1; account.HighestLevel = 1; account.ClassId = "adventurer"; account.ClassLevel = 1;
        await env.Db.SaveChangesAsync();

        var excessEditor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.NotNull(excessEditor?.Tree);
        Assert.Equal(0, excessEditor.Points!.Value.GetProperty("pp").GetInt64());
        var excessNodes = excessEditor.Tree!.Value.GetProperty("nodes").EnumerateArray()
            .ToDictionary(x => x.GetProperty("nodeId").GetString()!);
        Assert.True(excessNodes["2"].GetProperty("isUnlocked").GetBoolean());
        Assert.False(excessNodes["2"].GetProperty("isEffectiveUnlocked").GetBoolean());
        Assert.Equal("解放済み・ポイント不足のため無効", excessNodes["2"].GetProperty("stateText").GetString());
    }

    [Fact]
    public async Task OfflineAccountWithNoSavedView_EvaluatesTreeFromLatestPublishedGeneration()
    {
        await using var env = await CreateEnvironmentAsync();
        var generation = Hash(Canonical);
        env.Db.SkillTreeDefinitionGenerations.Add(new()
        {
            DefinitionGenerationId = generation,
            CanonicalSnapshotJson = Canonical,
            CreatedAtUtc = DateTime.UtcNow,
            PatchVersion = 1,
        });
        await env.Db.SaveChangesAsync();

        var editor = await env.Repository.GetEditorAsync(env.AccountId, env.UserId);
        Assert.NotNull(editor);
        Assert.Equal("offline", editor.Connection.Status);
        Assert.Equal("SAVED", editor.BalanceKind);
        Assert.Equal(generation, editor.GenerationId);
        Assert.False(editor.CanEdit);

        // Brand-new Lv1 adventurer: initial PP 5, initial CP 4, root node 1 is available to unlock
        var points = editor.Points!.Value;
        Assert.Equal(5, points.GetProperty("pp").GetInt64());
        var nodes = editor.Tree!.Value.GetProperty("nodes").EnumerateArray()
            .ToDictionary(x => x.GetProperty("nodeId").GetString()!);
        Assert.True(nodes["1"].GetProperty("canUnlock").GetBoolean());
        Assert.False(nodes["2"].GetProperty("canUnlock").GetBoolean());
    }

    private sealed class Env(SqliteConnection connection, AstralRecordDbContext db, SkillTreeOperationRepository repository, Guid userId, Guid accountId) : IAsyncDisposable
    {
        public SqliteConnection Connection { get; } = connection;
        public AstralRecordDbContext Db { get; } = db;
        public SkillTreeOperationRepository Repository { get; } = repository;
        public Guid UserId { get; } = userId;
        public Guid AccountId { get; } = accountId;
        public async ValueTask DisposeAsync() { await Db.DisposeAsync(); await Connection.DisposeAsync(); }
    }

    private static async Task<Env> CreateEnvironmentAsync()
    {
        var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var db = new AstralRecordDbContext(new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(connection).Options);
        await db.Database.EnsureCreatedAsync();
        var now = DateTime.UtcNow;
        var userId = Guid.NewGuid();
        var accountId = Guid.NewGuid();
        db.Users.Add(new UserEntity
        {
            Uuid = userId, Mcid = "direct-view-user",
            JoinDate = now, LastJoinDate = now, CreatedAt = now, UpdatedAt = now,
            CreatedBy = userId, UpdatedBy = userId,
        });
        db.Accounts.Add(new AccountEntity
        {
            Uuid = accountId, UserId = userId, AccountName = "Tester", SlotIndex = 0, IsActive = true,
            Level = 1, HighestLevel = 1, ClassId = "adventurer", ClassLevel = 1,
            CreatedAt = now, UpdatedAt = now, CreatedBy = userId, UpdatedBy = userId,
        });
        await db.SaveChangesAsync();
        return new Env(connection, db, new SkillTreeOperationRepository(db, new NetworkRuntimeService(TimeProvider.System)), userId, accountId);
    }

    private static async Task SeedPlayerProgressAsync(
        Env env, string generation, int level, string classId, int swordsmanLevel, int adventurerLevel, long goldCoins)
    {
        var now = DateTime.UtcNow;
        var account = await env.Db.Accounts.SingleAsync(x => x.Uuid == env.AccountId);
        account.Level = level;
        account.HighestLevel = level;
        account.ClassId = classId;
        account.ClassLevel = swordsmanLevel;
        env.Db.AccountClassProgresses.AddRange(
            new AccountClassProgressEntity { AccountId = env.AccountId, ClassId = "adventurer", Level = adventurerLevel, UpdatedAt = now, UpdatedBy = env.UserId },
            new AccountClassProgressEntity { AccountId = env.AccountId, ClassId = "swordsman", Level = swordsmanLevel, UpdatedAt = now, UpdatedBy = env.UserId });

        var stateId = Guid.NewGuid();
        env.Db.AccountSkillTreeStates.Add(new AccountSkillTreeStateEntity
        {
            AccountSkillTreeStateId = stateId, AccountId = env.AccountId, Version = 2, DefinitionGenerationId = generation,
            CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        env.Db.AccountSkillTreeUnlockedNodes.AddRange(
            new AccountSkillTreeUnlockedNodeEntity { AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = stateId, NodeId = "1", CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId },
            new AccountSkillTreeUnlockedNodeEntity { AccountSkillTreeUnlockedNodeId = Guid.NewGuid(), AccountSkillTreeStateId = stateId, NodeId = "2", SelectedStatus = "STR", CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId });

        var invId = Guid.NewGuid();
        env.Db.Inventories.Add(new InventoryEntity
        {
            InventoryId = invId, AccountId = env.AccountId, InventoryType = "CURRENCY", InventoryProfile = "GAME",
            IsEnabled = true, CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        env.Db.InventoryEntries.Add(new InventoryEntryEntity
        {
            InventoryEntryId = Guid.NewGuid(), InventoryId = invId, ItemCategory = "currency", ItemId = "99a00002",
            Quantity = goldCoins, CreatedAt = now, UpdatedAt = now, CreatedBy = env.UserId, UpdatedBy = env.UserId,
        });
        await env.Db.SaveChangesAsync();
    }
}
