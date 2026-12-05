using System.Text;
using System.Text.Json;
using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using Microsoft.Extensions.Options;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class RuntimeFilebaseRepositoryTests
{
    private static readonly string[] Directories =
    [
        "35.features.skilltree/nodes",
        "35.features.skilltree/structures",
        "45.features.shop",
        "85.shared.recipe",
        "51.features.quest",
        "52.features.quest_board",
        "42.features.gathering",
        "43.features.gathering.spawner",
        "41.features.mob.spawner",
        "65.features.dungeon",
    ];

    [Fact]
    public async Task GetSnapshot_IncludesOnlyRuntimeDefinitionsWithOriginalText()
    {
        using var fixture = new FilebaseFixture();
        var expected = new Dictionary<string, string>();
        foreach (var directory in Directories)
        {
            var extension = directory.StartsWith("35.features.skilltree/", StringComparison.Ordinal)
                ? ".json" : ".yml";
            var relativePath = directory + "/definition" + extension;
            var content = extension == ".json" ? "{\r\n  \"id\": 1\r\n}\r\n" : "id: test\r\nname: テスト\r\n";
            fixture.Write(relativePath, content);
            expected.Add(relativePath, content);
        }
        fixture.Write("42.features.gathering/mining/deep.yml", "id: deep\n");
        expected.Add("42.features.gathering/mining/deep.yml", "id: deep\n");
        fixture.Write("35.features.skilltree/schemas/private.json", "{}\n");
        fixture.Write("35.features.skilltree/node-id-sequence.json", "{}\n");
        const string presetPath = "90.shared.progression_preset/v1.adventurer_default.yml";
        fixture.Write(presetPath, "id: adventurer_default\n");
        expected.Add(presetPath, "id: adventurer_default\n");
        fixture.Write("36.features.progression_preset/v1.adventurer_default.yml", "id: old_version\n");
        fixture.Write("90.shared.progression_preset/schemas/private.json", "{}\n");
        fixture.Write("45.features.shop/docs.shop.yml", "not a runtime definition\n");
        fixture.Write("45.features.shop/other.json", "{}\n");
        fixture.Write("45.features.shop/nested/hidden.yml", "id: hidden\n");
        fixture.Write("99.work/private.yml", "private\n");
        fixture.Write("45.features.shop/ignored.YML", "id: ignored\n");
        fixture.Write("35.features.skilltree/nodes/uppercase.JSON", "{}\n");
        expected.Add("35.features.skilltree/nodes/uppercase.JSON", "{}\n");

        var snapshot = await fixture.Repository.GetSnapshotAsync();

        Assert.Equal(1, snapshot.SchemaVersion);
        Assert.Equal(expected.Keys.Order(StringComparer.Ordinal), snapshot.Files.Select(file => file.Path));
        foreach (var file in snapshot.Files)
            Assert.Equal(expected[file.Path], file.Content);
        var legacyResponse = new { snapshot.SchemaVersion, snapshot.Files };
        Assert.Equal(JsonSerializer.Serialize(legacyResponse, JsonSerializerOptions.Web),
            JsonSerializer.Serialize(snapshot, JsonSerializerOptions.Web));
    }

    [Fact]
    public async Task GetSnapshot_AcceptsExistingDeploymentsWithoutProgressionPresets()
    {
        using var fixture = new FilebaseFixture();

        var snapshot = await fixture.Repository.GetSnapshotAsync();

        Assert.Empty(snapshot.Files);
    }

    [Fact]
    public async Task GetSnapshot_ReturnsOnlyRequestedCategoriesInRequestOrder()
    {
        using var fixture = new FilebaseFixture(includeLegacy: false);
        string[] categories = ["65.features.dungeon", "45.features.shop"];
        var expected = categories.Select(directory => directory + "/definition.yml");
        foreach (var path in expected)
            fixture.Write(path, "id: example\r\n");
        fixture.Write("85.shared.recipe/definition.yml", "id: excluded\n");

        var snapshot = await fixture.Repository.GetSnapshotAsync(categories: categories);

        Assert.Equal(1, snapshot.SchemaVersion);
        Assert.Equal(categories, snapshot.Categories);
        Assert.Equal(expected.Order(StringComparer.Ordinal), snapshot.Files.Select(file => file.Path));
        Assert.All(snapshot.Files, file => Assert.Equal("id: example\r\n", file.Content));
        await Assert.ThrowsAsync<DirectoryNotFoundException>(() => fixture.Repository.GetSnapshotAsync());
    }

    [Fact]
    public async Task GetSnapshot_DoesNotReadUnrequestedDirectories()
    {
        using var fixture = new FilebaseFixture();
        fixture.Write("90.shared.progression_preset/example.yml", "id: legacy\n");
        File.WriteAllBytes(Path.Combine(fixture.Root, "35.features.skilltree", "nodes", "bad.json"), [0xff, 0xfe]);
        fixture.Write("42.features.gathering/mining/deep.yml", "id: included\n");

        var snapshot = await fixture.Repository.GetSnapshotAsync(categories: ["42.features.gathering"]);

        Assert.Equal("42.features.gathering/mining/deep.yml", Assert.Single(snapshot.Files).Path);
        await Assert.ThrowsAsync<DecoderFallbackException>(() => fixture.Repository.GetSnapshotAsync());
    }

    [Fact]
    public async Task GetSnapshot_OmitsMissingOptionalCategory()
    {
        using var fixture = new FilebaseFixture();

        var snapshot = await fixture.Repository.GetSnapshotAsync(
            categories: ["90.shared.progression_preset", "35.features.skilltree/nodes"]);

        Assert.Equal("35.features.skilltree/nodes", Assert.Single(snapshot.Categories!));
        Assert.Empty(snapshot.Files);
    }

    [Fact]
    public async Task GetSnapshot_OmitsMissingRequiredCategoryFromExplicitRequest()
    {
        using var fixture = new FilebaseFixture();
        Directory.Delete(Path.Combine(fixture.Root, "65.features.dungeon"));
        fixture.Write("51.features.quest/definition.yml", "id: quest\n");

        var snapshot = await fixture.Repository.GetSnapshotAsync(
            categories: ["51.features.quest", "65.features.dungeon"]);

        Assert.Equal(["51.features.quest"], snapshot.Categories);
        Assert.Equal("51.features.quest/definition.yml", Assert.Single(snapshot.Files).Path);
    }

    [Fact]
    public async Task GetSnapshot_LegacyDev2ReturnsTheFixedEightCategoriesInTheOldShape()
    {
        using var fixture = new FilebaseFixture();
        foreach (var directory in Directories)
            fixture.Write(directory + "/definition" + (IsSkillTreeDirectory(directory) ? ".json" : ".yml"), "{}\n");
        fixture.Write("90.shared.progression_preset/v1.preset.yml", "id: preset\n");

        var snapshot = await fixture.Repository.GetLegacyDev2SnapshotAsync();

        Assert.Null(snapshot.Categories);
        Assert.Equal(
            Directories.Where(directory => !IsSkillTreeDirectory(directory))
                .Select(directory => directory + "/definition.yml").Order(StringComparer.Ordinal),
            snapshot.Files.Select(file => file.Path));
        Assert.False(JsonSerializer.SerializeToElement(snapshot, JsonSerializerOptions.Web)
            .TryGetProperty("categories", out _));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task GetSnapshot_RejectsMissingRuntimeDirectory(bool legacyDev2)
    {
        using var fixture = new FilebaseFixture();
        Directory.Delete(Path.Combine(fixture.Root, "65.features.dungeon"));

        await Assert.ThrowsAsync<DirectoryNotFoundException>(() => legacyDev2
            ? fixture.Repository.GetLegacyDev2SnapshotAsync()
            : fixture.Repository.GetSnapshotAsync());
    }

    [Fact]
    public async Task GetSnapshot_RejectsUnreadableUtf8()
    {
        using var fixture = new FilebaseFixture();
        File.WriteAllBytes(Path.Combine(fixture.Root, "45.features.shop", "bad.yml"), [0xff, 0xfe]);

        await Assert.ThrowsAsync<DecoderFallbackException>(() => fixture.Repository.GetSnapshotAsync());
    }

    private static bool IsSkillTreeDirectory(string directory) =>
        directory.StartsWith("35.features.skilltree/", StringComparison.Ordinal);

    private sealed class FilebaseFixture : IDisposable
    {
        public string Root { get; } = Path.Combine(Path.GetTempPath(), "astral-runtime-filebase-" + Guid.NewGuid().ToString("N"));

        public RuntimeFilebaseRepository Repository { get; }

        public FilebaseFixture(bool includeLegacy = true)
        {
            foreach (var directory in Directories.Where(directory => includeLegacy || !IsSkillTreeDirectory(directory)))
                Directory.CreateDirectory(Path.Combine(Root, directory.Replace('/', Path.DirectorySeparatorChar)));
            Repository = new RuntimeFilebaseRepository(
                Microsoft.Extensions.Options.Options.Create(new FileDatabaseOptions { RootPath = Root }));
        }

        public void Write(string relativePath, string content)
        {
            var path = Path.Combine(Root, relativePath.Replace('/', Path.DirectorySeparatorChar));
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllText(path, content, new UTF8Encoding(false));
        }

        public void Dispose() => Directory.Delete(Root, recursive: true);
    }
}
