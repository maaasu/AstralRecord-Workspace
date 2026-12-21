using System.Text;
using System.Text.Json.Nodes;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class PersistenceTests : IDisposable
{
    private readonly string _workspace = Path.Combine(Path.GetTempPath(), $"master-data-editor-tests-{Guid.NewGuid():N}");

    [Fact]
    public async Task BomNoOpSaveReturnsTheActualPersistedRevision()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        Directory.CreateDirectory(paths.Nodes);
        var repository = new FilebaseRepository(paths, new BackupService(paths));
        var node = Node("1000", "Original");
        var path = Path.Combine(paths.Nodes, "1000.json");
        await File.WriteAllTextAsync(path, StableJson.Serialize(node), new UTF8Encoding(true));
        var original = (await repository.GetNodeAsync("1000", CancellationToken.None))!;
        var saved = await repository.SaveNodeAsync("1000", node, CancellationToken.None);
        var reloaded = (await repository.GetNodeAsync("1000", CancellationToken.None))!;
        Assert.Equal(original.Revision, saved.Revision);
        Assert.Equal(reloaded.Revision, saved.Revision);
        Assert.False(Directory.Exists(Path.Combine(paths.Backups, "nodes")));
    }

    [Fact]
    public async Task SaveNodeCreatesTimestampedBackupAndStableLfJson()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repository = new FilebaseRepository(paths, new BackupService(paths));
        var original = Node("1000", "Original");
        await repository.CreateNodeAsync(original, CancellationToken.None);

        var changed = Node("1000", "Changed");
        await repository.SaveNodeAsync("1000", changed, CancellationToken.None);

        var savedPath = Path.Combine(paths.Nodes, "1000.json");
        var saved = await File.ReadAllTextAsync(savedPath, Encoding.UTF8);
        Assert.DoesNotContain("\r\n", saved);
        Assert.EndsWith("\n", saved);
        Assert.Contains("\"name\": \"Changed\"", saved);
        var backups = Directory.GetFiles(Path.Combine(paths.Backups, "nodes"), "1000.json.*.bak");
        Assert.Single(backups);
        Assert.Contains("\"name\": \"Original\"", await File.ReadAllTextAsync(backups[0], Encoding.UTF8));
    }

    [Fact]
    public async Task StableJsonUsesCanonicalOrderAndNoOpSaveDoesNotCreateBackup()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repository = new FilebaseRepository(paths, new BackupService(paths));
        var node = Node("1000", "Canonical");
        await repository.CreateNodeAsync(node, CancellationToken.None);

        await repository.SaveNodeAsync("1000", node, CancellationToken.None);

        var saved = await File.ReadAllTextAsync(Path.Combine(paths.Nodes, "1000.json"), Encoding.UTF8);
        Assert.True(saved.IndexOf("\"$schema\"", StringComparison.Ordinal) < saved.IndexOf("\"schemaVersion\"", StringComparison.Ordinal));
        Assert.True(saved.IndexOf("\"schemaVersion\"", StringComparison.Ordinal) < saved.IndexOf("\"nodeId\"", StringComparison.Ordinal));
        Assert.False(Directory.Exists(Path.Combine(paths.Backups, "nodes")));
        Assert.Equal(saved, StableJson.Serialize(JsonNode.Parse(saved)!));
    }

    [Fact]
    public async Task DeletedHighestNodeIdIsNotReusedBecauseSequenceRemainsAdvanced()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repository = new FilebaseRepository(paths, new BackupService(paths));
        await repository.CreateNodeAsync(Node("1000", "First"), CancellationToken.None);

        await repository.DeleteNodeAsync("1000", CancellationToken.None);

        Assert.Equal("1001", await repository.GetNextNodeIdAsync(CancellationToken.None));
        var second = await repository.CreateNodeAsync(Node("", "Second"), CancellationToken.None);
        Assert.Equal("1001", JsonValueReader.String(second.Content["nodeId"]));
        Assert.Equal("1001", JsonValueReader.String(
            JsonNode.Parse(await File.ReadAllTextAsync(paths.NodeIdSequence))?["lastIssuedNodeId"]));
        Assert.Equal(2, Directory.GetFiles(Path.Combine(paths.Backups, "node-id-sequence"), "node-id-sequence.json.*.bak").Length);
    }

    [Fact]
    public async Task NodeIdAllocationSupportsTheFullHundredDigitContract()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        Directory.CreateDirectory(paths.SkillTreeRoot);
        var issued = new string('9', 99);
        await File.WriteAllTextAsync(paths.NodeIdSequence, $$"""
            { "$schema": "./schemas/node-id-sequence.v1.schema.json", "schemaVersion": 1, "lastIssuedNodeId": "{{issued}}" }
            """);
        var repository = new FilebaseRepository(paths, new BackupService(paths));

        Assert.Equal("1" + new string('0', 99), await repository.GetNextNodeIdAsync(CancellationToken.None));
    }

    [Fact]
    public async Task ConcurrentNodeCreatesReserveDistinctIdsInOrder()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repository = new FilebaseRepository(paths, new BackupService(paths));

        var created = await Task.WhenAll(Enumerable.Range(0, 10)
            .Select(index => repository.CreateNodeAsync(Node("", $"Node {index}"), CancellationToken.None)));
        var ids = created
            .Select(document => JsonValueReader.String(document.Content["nodeId"]))
            .OrderBy(value => value, StringComparer.Ordinal)
            .ToArray();

        Assert.Equal(Enumerable.Range(1000, 10).Select(value => value.ToString()).ToArray(), ids);
        var sequence = JsonNode.Parse(await File.ReadAllTextAsync(paths.NodeIdSequence))!.AsObject();
        Assert.Equal("1009", JsonValueReader.String(sequence["lastIssuedNodeId"]));
    }

    [Fact]
    public async Task ConcurrentRepositoryInstancesCannotRegressNodeIdHighWater()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repositories = Enumerable.Range(0, 12)
            .Select(_ => new FilebaseRepository(paths, new BackupService(paths)))
            .ToArray();

        var created = await Task.WhenAll(repositories.Select((repository, index) =>
            repository.CreateNodeAsync(Node("", $"Node {index}"), CancellationToken.None)));

        var ids = created
            .Select(document => int.Parse(JsonValueReader.String(document.Content["nodeId"])!))
            .OrderBy(value => value)
            .ToArray();
        Assert.Equal(Enumerable.Range(1000, 12).ToArray(), ids);
        Assert.Equal("1011", JsonValueReader.String(
            JsonNode.Parse(await File.ReadAllTextAsync(paths.NodeIdSequence))?["lastIssuedNodeId"]));
    }

    [Fact]
    public async Task MissingOrBehindSequenceRefusesAllocation()
    {
        CreateWorkspace();
        var paths = new WorkspacePaths(_workspace);
        var repository = new FilebaseRepository(paths, new BackupService(paths));
        await repository.CreateNodeAsync(Node("", "First"), CancellationToken.None);
        await File.WriteAllTextAsync(paths.NodeIdSequence, """
            { "$schema": "./schemas/node-id-sequence.v1.schema.json", "schemaVersion": 1, "lastIssuedNodeId": "999" }
            """);

        await Assert.ThrowsAsync<InvalidDataException>(() => repository.GetNextNodeIdAsync(CancellationToken.None));
        File.Delete(paths.NodeIdSequence);
        await Assert.ThrowsAsync<InvalidDataException>(() => repository.CreateNodeAsync(Node("", "Second"), CancellationToken.None));
    }

    public void Dispose()
    {
        if (Directory.Exists(_workspace))
            Directory.Delete(_workspace, recursive: true);
    }

    private void CreateWorkspace()
    {
        Directory.CreateDirectory(Path.Combine(_workspace, "40_filebase"));
        Directory.CreateDirectory(Path.Combine(_workspace, "10_plugin"));
        Directory.CreateDirectory(Path.Combine(_workspace, "60_tool"));
        var paths = new WorkspacePaths(_workspace);
        Directory.CreateDirectory(paths.SkillTreeRoot);
        File.WriteAllText(paths.NodeIdSequence, """
            {
              "$schema": "./schemas/node-id-sequence.v1.schema.json",
              "schemaVersion": 1,
              "lastIssuedNodeId": "999"
            }
            """);
    }

    private static JsonObject Node(string nodeId, string name) => new()
    {
        ["$schema"] = "../schemas/node.v1.schema.json",
        ["schemaVersion"] = 1,
        ["nodeId"] = nodeId,
        ["name"] = name,
        ["icon"] = new JsonObject(),
        ["tags"] = new JsonArray(),
        ["pointType"] = "skill",
        ["pointCost"] = 1,
        ["effects"] = new JsonArray()
    };
}
