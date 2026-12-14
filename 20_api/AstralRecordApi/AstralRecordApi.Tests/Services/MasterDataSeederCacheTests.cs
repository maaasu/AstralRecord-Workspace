using AstralRecordApi.Data;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using AstralRecordApi.Services;
using AstralRecordApi.Tests.TestSupport;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Logging.Abstractions;
using Microsoft.Extensions.Options;
using Xunit;

namespace AstralRecordApi.Tests.Services;

public class MasterDataSeederCacheTests
{
    [Theory]
    [InlineData("success")]
    [InlineData("invalid-config")]
    [InlineData("rollback")]
    public async Task Seed_InvalidatesOnlyAfterCommittedMasterChanges(string scenario)
    {
        var root = Path.Combine(Path.GetTempPath(), "master-cache-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try
        {
            var config = scenario switch
            {
                "success" => "schemaVersion: 1\ndatabase: []\n",
                "rollback" => "schemaVersion: 1\ndatabase:\n  - name: skill\n    path: skills\n",
                _ => "database: [\n",
            };
            await File.WriteAllTextAsync(Path.Combine(root, "config.yml"), config);
            if (scenario == "rollback")
            {
                Directory.CreateDirectory(Path.Combine(root, "skills"));
                await File.WriteAllTextAsync(Path.Combine(root, "skills", "v1.invalid.yml"),
                    "schemaVersion: 1\nid: invalid\ntype: SKILL\nname: Invalid\n");
            }
            await using var connection = new SqliteConnection("Data Source=:memory:");
            await connection.OpenAsync();
            var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
            await using var db = new MasterDataDbContext(options);
            await db.Database.EnsureCreatedAsync();
            await MasterDataTestSeed.SeedInlinePayloadAsync(db,
                """{"schemaVersion":1,"id":"item_a","name":"星","icon":"PAPER","rarity":"COMMON"}""", "item", "material");
            var cache = new MasterDataCache();
            var repository = new ItemRepository(db, cache);
            var before = await repository.GetDetailsAsync(0, 100);
            Assert.Single(before.Items);
            var seeder = new MasterDataSeeder(db, Microsoft.Extensions.Options.Options.Create(new FileDatabaseOptions { RootPath = root }),
                Microsoft.Extensions.Options.Options.Create(new MasterDataOptions()), NullLogger<MasterDataSeeder>.Instance, cache);
            var result = await seeder.RunAsync(MasterDataSeedTrigger.Manual, MasterDataSeedMode.Diff);
            var after = await repository.GetDetailsAsync(0, 100);
            if (scenario == "success")
            {
                Assert.Equal("SUCCEEDED", result.Status);
                Assert.NotEqual(before.Generation, after.Generation);
                Assert.Empty(after.Items);
            }
            else
            {
                Assert.Equal("FAILED", result.Status);
                Assert.Equal(before.Generation, after.Generation);
                Assert.Single(after.Items);
                Assert.False(await db.Entries.AsNoTracking().Where(entry => entry.MasterId == "item_a").Select(entry => entry.IsDeleted).SingleAsync());
            }
        }
        finally { Directory.Delete(root, recursive: true); }
    }

    [Fact]
    public async Task Seed_ScopedSources_UpdatesOnlyTargetSourcesAndPreservesOthers()
    {
        var root = Path.Combine(Path.GetTempPath(), "master-scoped-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(Path.Combine(root, "items", "10.material"));
        Directory.CreateDirectory(Path.Combine(root, "skills"));
        Directory.CreateDirectory(Path.Combine(root, "buffs"));
        try
        {
            await File.WriteAllTextAsync(Path.Combine(root, "config.yml"), """
                schemaVersion: 1
                database:
                  - name: item
                    path: items
                  - name: skill
                    path: skills
                  - name: buff
                    path: buffs
                """);
            await File.WriteAllTextAsync(Path.Combine(root, "items", "10.material", "v1.10a00001.star_shard.yml"), """
                schemaVersion: 1
                id: 10a00001
                category: material
                name: 星屑の欠片
                icon: PAPER
                rarity: COMMON
                """);
            await File.WriteAllTextAsync(Path.Combine(root, "buffs", "v1.buff_a.yml"), """
                schemaVersion: 1
                id: buff_a
                name: 攻撃強化
                """);

            await using var connection = new SqliteConnection("Data Source=:memory:");
            await connection.OpenAsync();
            var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
            await using var db = new MasterDataDbContext(options);
            await db.Database.EnsureCreatedAsync();

            var cache = new MasterDataCache();
            var seeder = new MasterDataSeeder(
                db,
                Microsoft.Extensions.Options.Options.Create(new FileDatabaseOptions { RootPath = root }),
                Microsoft.Extensions.Options.Options.Create(new MasterDataOptions()),
                NullLogger<MasterDataSeeder>.Instance,
                cache);

            // 初回フルシード
            var full = await seeder.RunAsync(MasterDataSeedTrigger.Manual, MasterDataSeedMode.Diff);
            Assert.Equal("SUCCEEDED", full.Status);
            Assert.Equal(2, full.UpsertedCount);

            // buff のみ更新し、scoped で buff だけ同期する
            await File.WriteAllTextAsync(Path.Combine(root, "buffs", "v1.buff_a.yml"), """
                schemaVersion: 1
                id: buff_a
                name: 攻撃強化改
                """);
            var scoped = await seeder.RunAsync(
                MasterDataSeedTrigger.SeederApi,
                MasterDataSeedMode.Diff,
                new[] { "buff" });
            Assert.Equal("SUCCEEDED", scoped.Status);
            Assert.Equal(1, scoped.FileCount);
            Assert.Equal(1, scoped.UpsertedCount);
            Assert.Equal(0, scoped.DeletedCount);

            // 未変更の再実行は高速スキップされる
            var skipped = await seeder.RunAsync(
                MasterDataSeedTrigger.SeederApi,
                MasterDataSeedMode.Diff,
                new[] { "buff" });
            Assert.Equal("SUCCEEDED", skipped.Status);
            Assert.Equal(1, skipped.SkippedCount);
            Assert.Equal(0, skipped.UpsertedCount);

            // 対象外の item は削除されずに残っている
            var itemActive = await db.Entries.AsNoTracking()
                .SingleAsync(entry => entry.MasterType == "item" && entry.MasterId == "10a00001");
            Assert.False(itemActive.IsDeleted);
            var buffUpdated = await db.Entries.AsNoTracking()
                .SingleAsync(entry => entry.MasterType == "buff" && entry.MasterId == "buff_a");
            Assert.Equal("攻撃強化改", buffUpdated.DisplayName);

            // Rebuild と sources の併用は拒否される
            await Assert.ThrowsAsync<ArgumentException>(() =>
                seeder.RunAsync(MasterDataSeedTrigger.SeederApi, MasterDataSeedMode.Rebuild, new[] { "buff" }));

            // 未知の sources 指定は拒否される
            await Assert.ThrowsAsync<ArgumentException>(() =>
                seeder.RunAsync(MasterDataSeedTrigger.SeederApi, MasterDataSeedMode.Diff, new[] { "unknown_source" }));
        }
        finally { Directory.Delete(root, recursive: true); }
    }
}
