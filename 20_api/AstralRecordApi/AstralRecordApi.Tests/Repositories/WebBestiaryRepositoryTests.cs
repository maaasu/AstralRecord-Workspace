using System.Text.Json;
using System.Text.Json.Nodes;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Repositories;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class WebBestiaryRepositoryTests
{
    [Theory]
    [InlineData("\"visible_item\"")]
    [InlineData("\"item:visible_item\"")]
    [InlineData("{\"ref\":\"item:visible_item\"}")]
    [InlineData("{\"ref\":\"im:visible_item\"}")]
    [InlineData("{\"ref\":\" ITEM:visible_item \"}")]
    public async Task Detail_UsesOwnedAccountAndStandardLevel_WithoutHiddenDrops(string itemReferenceJson)
    {
        await using var fixture = await Fixture.CreateAsync();
        var userId = Guid.NewGuid();
        var accountId = Guid.NewGuid();
        var otherAccountId = Guid.NewGuid();
        await fixture.AddAccountAsync(userId, accountId, "main", active: true);
        await fixture.AddAccountAsync(userId, otherAccountId, "sub", active: false);
        await fixture.AddRecordAsync(accountId, "test_mob", 3);
        await fixture.AddMobAsync(itemReferenceJson);
        await fixture.AddItemAsync("visible_item", "&a表示アイテム", "PLAYER_HEAD", "head-texture", 220069);

        var list = await fixture.Repository.GetListAsync(userId, null);
        var detail = await fixture.Repository.GetDetailAsync(userId, null, "test_mob");
        var forged = await fixture.Repository.GetDetailAsync(userId, Guid.NewGuid(), "test_mob");
        var unrecorded = await fixture.Repository.GetDetailAsync(userId, otherAccountId, "test_mob");

        Assert.NotNull(list);
        Assert.Equal(3, list.TotalDefeats);
        Assert.Equal(2, list.Accounts.Count);
        Assert.Equal(5, Assert.Single(list.Mobs).Level);
        Assert.Equal("テストモブ", list.Mobs[0].Name);
        Assert.Null(list.Mobs[0].Equipment);
        Assert.NotNull(detail);
        Assert.Equal(5, detail.Mob.Level);
        Assert.Equal([5, 8], detail.Mob.Levels.Select(level => level.Level));
        Assert.Equal("ZOMBIE", detail.Mob.EntityType);
        Assert.Null(detail.Mob.Equipment);
        Assert.Equal("最大HP", Assert.Single(detail.Mob.BaseStats).DisplayName);
        Assert.Equal("1200", detail.Mob.BaseStats[0].DisplayValue);
        var visibleDrop = Assert.Single(detail.Mob.Drops.Items);
        Assert.Equal("visible_item", visibleDrop.ItemId);
        Assert.Equal("表示アイテム", visibleDrop.Name);
        Assert.Equal("PLAYER_HEAD", visibleDrop.Icon);
        Assert.Equal("head-texture", visibleDrop.IconTexture);
        Assert.Equal(220069, visibleDrop.CustomModelData);
        Assert.Equal(20, detail.Mob.Drops.Exp);
        Assert.NotNull(detail.Mob.Drops.Money);
        Assert.Equal(2, detail.Mob.Drops.Money.Min);
        Assert.Equal(4, detail.Mob.Drops.Money.Max);
        Assert.True(detail.Mob.Drops.HasAdditionalDrops);
        var levelEight = detail.Mob.Levels[1];
        Assert.Equal("テストモブ Lv.8", levelEight.Name);
        Assert.Equal("1800", Assert.Single(levelEight.BaseStats).DisplayValue);
        Assert.Equal(30, levelEight.Drops.Exp);
        Assert.NotNull(levelEight.Drops.Money);
        Assert.Equal(8, levelEight.Drops.Money.Max);
        Assert.Equal(220069, Assert.Single(levelEight.Drops.Items).CustomModelData);
        Assert.Null(forged);
        Assert.Null(unrecorded);
    }

    [Fact]
    public async Task ListAndDetail_ReturnEffectiveEquipmentForEachLevel()
    {
        await using var fixture = await Fixture.CreateAsync();
        var user = Guid.NewGuid();
        var account = Guid.NewGuid();
        await fixture.AddAccountAsync(user, account, "main", active: true);
        await fixture.AddRecordAsync(account, "test_mob", 1);
        await fixture.AddMobAsync("\"visible_item\"");
        var entry = await fixture.Master.Entries.SingleAsync();
        var mob = JsonNode.Parse(entry.PayloadJson)!.AsObject();
        mob["equipment"] = JsonNode.Parse("""
            {
                "mainHand":"IRON_SWORD","offHand":"SHIELD","helmet":"IRON_HELMET",
                "chestplate":"IRON_CHESTPLATE","leggings":"IRON_LEGGINGS","boots":"IRON_BOOTS",
                "trim":{"material":"EMERALD","pattern":"WILD"}
            }
            """);
        mob["levels"] = JsonNode.Parse("""
            [
                {"level":8,"equipment":{"offHand":null,"trim":{"material":"AMETHYST"}}},
                {"level":5,"equipment":{"mainHand":"STONE_SWORD"}},
                {"level":12,"equipment":null},
                {"level":14}
            ]
            """);
        entry.PayloadJson = mob.ToJsonString();
        await fixture.Master.SaveChangesAsync();

        var list = await fixture.Repository.GetListAsync(user, null);
        var detail = await fixture.Repository.GetDetailAsync(user, null, "test_mob");

        var summaryEquipment = Assert.Single(list!.Mobs).Equipment;
        Assert.NotNull(summaryEquipment);
        Assert.Equal("STONE_SWORD", summaryEquipment.MainHand);
        Assert.Equal("SHIELD", summaryEquipment.OffHand);
        Assert.Equal("IRON_HELMET", summaryEquipment.Helmet);
        Assert.Equal("IRON_CHESTPLATE", summaryEquipment.Chestplate);
        Assert.Equal("IRON_LEGGINGS", summaryEquipment.Leggings);
        Assert.Equal("IRON_BOOTS", summaryEquipment.Boots);
        Assert.Equal("EMERALD", summaryEquipment.Trim!.Material);
        Assert.Equal("WILD", summaryEquipment.Trim.Pattern);
        var detailEquipment = detail!.Mob.Equipment;
        Assert.Equal(summaryEquipment.MainHand, detailEquipment!.MainHand);
        Assert.Equal([5, 8, 12, 14], detail.Mob.Levels.Select(level => level.Level));
        Assert.Equal("STONE_SWORD", detail.Mob.Levels[0].Equipment!.MainHand);
        var levelEight = detail.Mob.Levels[1].Equipment;
        Assert.NotNull(levelEight);
        Assert.Equal("IRON_SWORD", levelEight.MainHand);
        Assert.Null(levelEight.OffHand);
        Assert.Equal("AMETHYST", levelEight.Trim!.Material);
        Assert.Equal("WILD", levelEight.Trim.Pattern);
        Assert.Null(detail.Mob.Levels[2].Equipment);
        Assert.Equal("SHIELD", detail.Mob.Levels[3].Equipment!.OffHand);

        var json = JsonSerializer.SerializeToElement(detail, JsonSerializerOptions.Web);
        var equipmentJson = json.GetProperty("mob").GetProperty("equipment");
        Assert.Equal("STONE_SWORD", equipmentJson.GetProperty("mainHand").GetString());
        Assert.Equal("WILD", equipmentJson.GetProperty("trim").GetProperty("pattern").GetString());
        Assert.Equal(JsonValueKind.Null, json.GetProperty("mob").GetProperty("levels")[2].GetProperty("equipment").ValueKind);
    }

    [Theory]
    [InlineData("\"missing_item\"", "missing_item")]
    [InlineData("{\"ref\":\"item:missing_item\"}", "missing_item")]
    [InlineData("{\"ref\":\"mob.enemy:visible_item\"}", "mob.enemy:visible_item")]
    [InlineData("{\"ref\":\"mb:visible_item\"}", "mb:visible_item")]
    public async Task Detail_UnresolvedOrWrongTypeReference_RemainsUnregistered(string reference, string expectedId)
    {
        await using var fixture = await Fixture.CreateAsync();
        var user = Guid.NewGuid();
        var account = Guid.NewGuid();
        await fixture.AddAccountAsync(user, account, "main", active: true);
        await fixture.AddRecordAsync(account, "test_mob", 1);
        await fixture.AddMobAsync(reference);
        await fixture.AddItemAsync("visible_item", "登録済み素材", "EMERALD");

        var detail = await fixture.Repository.GetDetailAsync(user, null, "test_mob");

        var drop = Assert.Single(detail!.Mob.Drops.Items);
        Assert.Equal(expectedId, drop.ItemId);
        Assert.Equal("未登録のアイテム", drop.Name);
        Assert.Equal("BARRIER", drop.Icon);
        Assert.Null(drop.IconTexture);
        Assert.Null(drop.CustomModelData);
    }

    [Fact]
    public async Task Detail_DeletedItem_IsNotExposedAsRegisteredDrop()
    {
        await using var fixture = await Fixture.CreateAsync();
        var user = Guid.NewGuid();
        var account = Guid.NewGuid();
        await fixture.AddAccountAsync(user, account, "main", active: true);
        await fixture.AddRecordAsync(account, "test_mob", 1);
        await fixture.AddMobAsync("{\"ref\":\"item:visible_item\"}");
        await fixture.AddItemAsync("visible_item", "削除済み素材", "EMERALD");
        (await fixture.Master.Entries.SingleAsync(entry => entry.MasterType == "item")).IsDeleted = true;
        await fixture.Master.SaveChangesAsync();

        var detail = await fixture.Repository.GetDetailAsync(user, null, "test_mob");

        Assert.Equal("未登録のアイテム", Assert.Single(detail!.Mob.Drops.Items).Name);
    }

    [Fact]
    public async Task ListAndDetail_ResolveSpawnSources_FromSpawnersDungeonsAndBossChallenge()
    {
        await using var fixture = await Fixture.CreateAsync();
        var user = Guid.NewGuid();
        var account = Guid.NewGuid();
        await fixture.AddAccountAsync(user, account, "main", active: true);
        await fixture.AddRecordAsync(account, "field_wolf", 5);
        await fixture.AddRecordAsync(account, "dungeon_skeleton", 3);
        await fixture.AddRecordAsync(account, "boss_charon", 1);
        await fixture.AddRecordAsync(account, "hybrid_wolf", 2);
        await fixture.AddRecordAsync(account, "unplaced_slime", 1);

        await fixture.AddCustomMobAsync("field_wolf", "mob.enemy", """{"schemaVersion":1,"id":"field_wolf","type":"MOB","category":"ENEMY","name":"草原オオカミ","level":3,"entityType":"WOLF"}""");
        await fixture.AddCustomMobAsync("dungeon_skeleton", "mob.enemy", """{"schemaVersion":1,"id":"dungeon_skeleton","type":"MOB","category":"ENEMY","name":"遺跡スケルトン","level":15,"entityType":"SKELETON"}""");
        await fixture.AddCustomMobAsync("boss_charon", "mob.boss", """{"schemaVersion":1,"id":"boss_charon","type":"MOB","category":"BOSS","name":"冥河の渡し守カロン","level":20,"entityType":"BOGGED","challenge":{"recommendedPlayerLevel":20,"fieldWorldId":"boss_charon_field","entryLocation":{"worldId":"eriva_supercontinent","x":0,"y":64,"z":0},"playerSpawnLocation":{"x":0,"y":64,"z":0},"bossSpawnLocation":{"x":0,"y":64,"z":10}}}""");
        await fixture.AddCustomMobAsync("hybrid_wolf", "mob.enemy", """{"schemaVersion":1,"id":"hybrid_wolf","type":"MOB","category":"ENEMY","name":"疾風オオカミ","level":10,"entityType":"WOLF"}""");
        await fixture.AddCustomMobAsync("unplaced_slime", "mob.enemy", """{"schemaVersion":1,"id":"unplaced_slime","type":"MOB","category":"ENEMY","name":"未配置スライム","level":1,"entityType":"SLIME"}""");

        await fixture.AddReferenceAsync("mob_spawner", "spawner_1", "mob", "field_wolf");
        await fixture.AddReferenceAsync("dungeon", "dungeon_1", "mob", "dungeon_skeleton");
        await fixture.AddReferenceAsync("mob_spawner", "spawner_2", "mob", "hybrid_wolf");
        await fixture.AddReferenceAsync("dungeon", "dungeon_2", "mob", "hybrid_wolf");
        await fixture.AddReferenceAsync("mob_spawner", "deleted_spawner", "mob", "unplaced_slime", isDeleted: true);

        var list = await fixture.Repository.GetListAsync(user, null);
        var byId = list!.Mobs.ToDictionary(mob => mob.MobId);

        Assert.Equal(["FIELD"], byId["field_wolf"].SpawnSources);
        Assert.Equal(["DUNGEON"], byId["dungeon_skeleton"].SpawnSources);
        Assert.Equal(["BOSS_INSTANCE"], byId["boss_charon"].SpawnSources);
        Assert.Equal(["FIELD", "DUNGEON"], byId["hybrid_wolf"].SpawnSources);
        Assert.Empty(byId["unplaced_slime"].SpawnSources);

        var summaries = new MobRepository(fixture.Master).GetAllSummaries();
        Assert.Equal(byId.Count, summaries.Count);
        foreach (var summary in summaries)
            Assert.Equal(byId[summary.Id].SpawnSources, summary.SpawnSources);

        var bossDetail = await fixture.Repository.GetDetailAsync(user, null, "boss_charon");
        Assert.Equal(["BOSS_INSTANCE"], bossDetail!.Mob.SpawnSources);
    }

    private sealed class Fixture : IAsyncDisposable
    {
        private readonly SqliteConnection gameConnection;
        private readonly SqliteConnection masterConnection;
        private Fixture(SqliteConnection gameConnection, SqliteConnection masterConnection, AstralRecordDbContext game, MasterDataDbContext master)
        {
            this.gameConnection = gameConnection; this.masterConnection = masterConnection; Game = game; Master = master;
            Repository = new WebBestiaryRepository(game, master);
        }
        public AstralRecordDbContext Game { get; }
        public MasterDataDbContext Master { get; }
        public WebBestiaryRepository Repository { get; }
        public static async Task<Fixture> CreateAsync()
        {
            var gameConnection = new SqliteConnection("Data Source=:memory:");
            var masterConnection = new SqliteConnection("Data Source=:memory:");
            await gameConnection.OpenAsync(); await masterConnection.OpenAsync();
            var game = new AstralRecordDbContext(new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(gameConnection).Options);
            var master = new MasterDataDbContext(new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(masterConnection).Options);
            await game.Database.EnsureCreatedAsync(); await master.Database.EnsureCreatedAsync();
            return new Fixture(gameConnection, masterConnection, game, master);
        }
        public async Task AddAccountAsync(Guid userId, Guid accountId, string name, bool active)
        {
            var now = DateTime.UtcNow;
            if (!await Game.Users.AnyAsync(user => user.Uuid == userId))
                Game.Users.Add(new UserEntity { Uuid = userId, Mcid = "Tester", GlobalIp = "127.0.0.1", AccountId = accountId, JoinDate = now, LastJoinDate = now, CreatedAt = now, UpdatedAt = now, CreatedBy = userId, UpdatedBy = userId });
            Game.Accounts.Add(new AccountEntity { Uuid = accountId, UserId = userId, AccountName = name, SlotIndex = active ? 0 : 1, IsActive = active, CreatedAt = now, UpdatedAt = now, CreatedBy = userId, UpdatedBy = userId });
            await Game.SaveChangesAsync();
        }
        public async Task AddRecordAsync(Guid accountId, string mobId, long count)
        {
            var now = DateTime.UtcNow;
            Game.AccountMobRecords.Add(new AccountMobRecordEntity { AccountMobRecordId = Guid.NewGuid(), AccountId = accountId, MobId = mobId, MobCategory = "ENEMY", DefeatCount = count, FirstDefeatedAt = now, LastDefeatedAt = now, CreatedAt = now, UpdatedAt = now, CreatedBy = accountId, UpdatedBy = accountId });
            await Game.SaveChangesAsync();
        }
        public async Task AddMobAsync(string itemReferenceJson)
        {
            var now = DateTime.UtcNow;
            Master.Entries.Add(new MasterDataEntryEntity { EntryId = Guid.NewGuid(), SourceId = Guid.NewGuid(), MasterType = "mob.enemy", MasterId = "test_mob", SchemaVersion = 1, SourceFilePath = "test.yml", SourceFileHash = new string('0', 64), PayloadVersion = 1, EffectiveFrom = now, CreatedAt = now, UpdatedAt = now, PayloadJson = """{"schemaVersion":1,"id":"test_mob","type":"MOB","category":"ENEMY","name":"&aテストモブ","level":1,"entityType":"ZOMBIE","baseStats":[{"status":"MAX_HEALTH","value":100}],"drops":{"exp":10,"money":{"min":2,"max":4},"items":[{"itemId":"visible_item","rate":50,"amount":"1","hidden":false},{"itemId":"secret_item","rate":1,"amount":"1","hidden":true}],"lootTable":"secret_table"},"levels":[{"level":5,"entityType":"CREEPER","baseStats":[{"status":"MAX_HEALTH","value":1200}],"drops":{"exp":20}},{"level":8,"name":"&bテストモブ Lv.8","baseStats":[{"status":"MAX_HEALTH","value":1800}],"drops":{"exp":30,"money":{"max":8}}}]}""" });
            var mob = Master.ChangeTracker.Entries<MasterDataEntryEntity>().Single(entry => entry.Entity.MasterType == "mob.enemy").Entity;
            mob.PayloadJson = mob.PayloadJson.Replace("\"visible_item\"", itemReferenceJson, StringComparison.Ordinal);
            await Master.SaveChangesAsync();
        }
        public async Task AddCustomMobAsync(string id, string masterType, string payloadJson)
        {
            var now = DateTime.UtcNow;
            Master.Entries.Add(new MasterDataEntryEntity { EntryId = Guid.NewGuid(), SourceId = Guid.NewGuid(), MasterType = masterType, MasterId = id, SchemaVersion = 1, SourceFilePath = id + ".yml", SourceFileHash = new string('0', 64), PayloadVersion = 1, EffectiveFrom = now, CreatedAt = now, UpdatedAt = now, PayloadJson = payloadJson });
            await Master.SaveChangesAsync();
        }
        public async Task AddReferenceAsync(string fromMasterType, string fromMasterId, string referenceType, string referenceIdValue, bool isDeleted = false)
        {
            var now = DateTime.UtcNow;
            Master.References.Add(new MasterDataReferenceEntity { ReferenceId = Guid.NewGuid(), FromEntryId = Guid.NewGuid(), FromMasterType = fromMasterType, FromMasterId = fromMasterId, ReferenceType = referenceType, ReferenceIdValue = referenceIdValue, CreatedAt = now, UpdatedAt = now, IsDeleted = isDeleted });
            await Master.SaveChangesAsync();
        }
        public async Task AddItemAsync(string id, string name, string icon, string? iconTexture = null, int? customModelData = null)
        {
            var now = DateTime.UtcNow;
            var payload = JsonSerializer.Serialize(new { schemaVersion = 1, id, category = "material", name, icon, rarity = "COMMON", iconTexture, customModelData });
            Master.Entries.Add(new MasterDataEntryEntity { EntryId = Guid.NewGuid(), SourceId = Guid.NewGuid(), MasterType = "item", MasterId = id, SchemaVersion = 1, SourceFilePath = id + ".yml", SourceFileHash = new string('0', 64), PayloadVersion = 1, EffectiveFrom = now, CreatedAt = now, UpdatedAt = now, PayloadJson = payload });
            await Master.SaveChangesAsync();
        }
        public async ValueTask DisposeAsync() { await Game.DisposeAsync(); await Master.DisposeAsync(); await gameConnection.DisposeAsync(); await masterConnection.DisposeAsync(); }
    }
}
