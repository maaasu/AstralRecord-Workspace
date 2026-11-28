using System.Globalization;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.AspNetCore.Hosting.Server;
using Microsoft.AspNetCore.Hosting.Server.Features;
using Microsoft.Extensions.DependencyInjection;
using SkillTreeEditor.Server.Endpoints;
using Xunit;

namespace SkillTreeEditor.Server.Tests;

public sealed class WorldPlacementRadiusTests : IDisposable
{
    private readonly string _workspace = Path.Combine(Path.GetTempPath(), $"world-placement-catalog-{Guid.NewGuid():N}");

    [Theory]
    [InlineData("{}", 16)]
    [InlineData("{\"radiusMeters\":null}", 16)]
    [InlineData("{\"radiusMeters\":64}", 64)]
    [InlineData("{\"radiusMeters\":32.5}", 32.5)]
    [InlineData("{\"radiusMeters\":0}", 1)]
    [InlineData("{\"radiusMeters\":-2}", 1)]
    [InlineData("{\"radiusMeters\":0.5}", 1)]
    public void RadiusMatchesPluginDefaultMinimumAndDecimal(string document, double expected)
    {
        var previous = CultureInfo.CurrentCulture;
        try
        {
            CultureInfo.CurrentCulture = CultureInfo.GetCultureInfo("fr-FR");
            Assert.Equal(expected, WorldPlacementEndpoints.ReadSpawnerRadius(JsonNode.Parse(document)));
        }
        finally { CultureInfo.CurrentCulture = previous; }
    }

    [Theory]
    [InlineData("null")]
    [InlineData("[]")]
    [InlineData("{\"radiusMeters\":\"32.5\"}")]
    [InlineData("{\"radiusMeters\":\"invalid\"}")]
    [InlineData("{\"radiusMeters\":true}")]
    [InlineData("{\"radiusMeters\":{}}")]
    [InlineData("{\"radiusMeters\":1e999}")]
    public void MalformedOrNonFiniteRadiusRemainsUnknown(string document) =>
        Assert.Null(WorldPlacementEndpoints.ReadSpawnerRadius(JsonNode.Parse(document)));

    [Fact]
    public async Task CatalogReturnsTrimmedRegionAndNullForMissingOrInvalidValues()
    {
        var spawners = Directory.CreateDirectory(Path.Combine(_workspace, "40_filebase", "41.features.mob.spawner"));
        Directory.CreateDirectory(Path.Combine(_workspace, "10_plugin"));
        Directory.CreateDirectory(Path.Combine(_workspace, "60_tool"));
        foreach (var (id, region) in new (string, string)[]
        {
            ("named", "region: \"  アルネリア草原  \"\n"),
            ("missing", ""),
            ("empty", "region: \"\"\n"),
            ("blank", "region: \"  \"\n"),
            ("number", "region: 42\n"),
            ("object", "region: { name: 草原 }\n"),
        })
        {
            File.WriteAllText(Path.Combine(spawners.FullName, $"v1.{id}.yml"), $"id: {id}\n{region}");
        }

        await using var app = EditorApplication.Create([
            "--contentRoot", _workspace,
            "--SkillTreeEditor:WorkspaceRoot", _workspace,
            "--urls", "http://127.0.0.1:0",
        ]);
        await app.StartAsync();
        var address = Assert.Single(app.Services.GetRequiredService<IServer>().Features.Get<IServerAddressesFeature>()!.Addresses);
        using var client = new HttpClient { BaseAddress = new Uri(address) };
        var catalog = await client.GetFromJsonAsync<JsonElement>("/api/world-placements/catalog");
        var regions = catalog.GetProperty("spawners").EnumerateArray().ToDictionary(
            spawner => spawner.GetProperty("id").GetString()!,
            spawner => spawner.GetProperty("region").GetString());

        Assert.Equal(6, regions.Count);
        Assert.Equal("アルネリア草原", regions["named"]);
        foreach (var id in new[] { "missing", "empty", "blank", "number", "object" })
            Assert.Null(regions[id]);
        await app.StopAsync();
    }

    public void Dispose()
    {
        if (Directory.Exists(_workspace)) Directory.Delete(_workspace, recursive: true);
    }
}
