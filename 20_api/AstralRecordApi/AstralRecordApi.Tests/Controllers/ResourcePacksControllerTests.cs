using System.Text.Json;
using AstralRecordApi.Controllers;
using Microsoft.AspNetCore.Hosting;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.FileProviders;
using Xunit;

namespace AstralRecordApi.Tests.Controllers;

public sealed class ResourcePacksControllerTests : IDisposable
{
    private readonly string root = Path.Combine(Path.GetTempPath(), "astralrecord-pack-test-" + Guid.NewGuid());
    private static readonly JsonSerializerOptions WebJson = new(JsonSerializerDefaults.Web);

    [Theory]
    [InlineData("2")]
    [InlineData("1")]
    [InlineData("99")]
    public async Task ManifestPreservesMossZombieCapabilityThroughFileReadAndResponse(string version)
    {
        await WriteManifest($$"""
            {"sha1":"0123456789abcdef0123456789abcdef01234567",
             "mossZombiePresentation":"{{version}}","sunbirdPresentation":"2"}
            """);

        var result = await Controller().GetManifest(CancellationToken.None);
        Assert.NotNull(result.Value);
        using var response = JsonDocument.Parse(JsonSerializer.Serialize(result.Value, WebJson));
        var java = response.RootElement.GetProperty("java");
        Assert.Equal(version, java.GetProperty("mossZombiePresentation").GetString());
        Assert.Equal("2", java.GetProperty("sunbirdPresentation").GetString());
        Assert.Equal("0123456789abcdef0123456789abcdef01234567", java.GetProperty("sha1").GetString());
        Assert.Equal("12345678-1234-4234-8234-123456789abc",
            response.RootElement.GetProperty("bedrock").GetProperty("uuid").GetString());
    }

    [Theory]
    [InlineData("{\"sha1\":\"0123456789abcdef0123456789abcdef01234567\"}")]
    [InlineData("{\"sha1\":\"0123456789abcdef0123456789abcdef01234567\",\"mossZombiePresentation\":null}")]
    public async Task LegacyManifestDoesNotAdvertiseMossZombieCapability(string java)
    {
        await WriteManifest(java);

        var result = await Controller().GetManifest(CancellationToken.None);
        Assert.NotNull(result.Value);
        using var response = JsonDocument.Parse(JsonSerializer.Serialize(result.Value, WebJson));
        Assert.Equal(JsonValueKind.Null,
            response.RootElement.GetProperty("java").GetProperty("mossZombiePresentation").ValueKind);
    }

    [Theory]
    [InlineData("actionRingCooldownHud", null, null)]
    [InlineData("actionRingCooldownHud", "null", null)]
    [InlineData("actionRingCooldownHud", "\"1\"", "1")]
    [InlineData("actionRingCooldownHud", "\"99\"", "99")]
    [InlineData("actionRingLabel", null, null)]
    [InlineData("actionRingLabel", "null", null)]
    [InlineData("actionRingLabel", "\"1\"", "1")]
    [InlineData("dodgeChargesHud", null, null)]
    [InlineData("dodgeChargesHud", "\"1\"", "1")]
    [InlineData("dodgeChargesHud", "\"2\"", "2")]
    [InlineData("campfireRecovery", null, null)]
    [InlineData("campfireRecovery", "null", null)]
    [InlineData("campfireRecovery", "\"1\"", "1")]
    [InlineData("campfireRecovery", "\"99\"", "99")]
    [InlineData("mobOverhead", null, null)]
    [InlineData("mobOverhead", "\"1\"", "1")]
    [InlineData("mobCombatCues", null, null)]
    [InlineData("mobCombatCues", "null", null)]
    [InlineData("mobCombatCues", "\"1\"", "1")]
    [InlineData("dungeonGeneration", null, null)]
    [InlineData("dungeonGeneration", "null", null)]
    [InlineData("dungeonGeneration", "\"1\"", "1")]
    [InlineData("dungeonGeneration", "\"2\"", "2")]
    [InlineData("challengeEntry", null, null)]
    [InlineData("challengeEntry", "null", null)]
    [InlineData("challengeEntry", "\"1\"", "1")]
    [InlineData("challengeEntry", "\"2\"", "2")]
    [InlineData("challengePanel", null, null)]
    [InlineData("challengePanel", "null", null)]
    [InlineData("challengePanel", "\"1\"", "1")]
    [InlineData("challengePanel", "\"2\"", "2")]
    [InlineData("dungeonClearSound", null, null)]
    [InlineData("dungeonClearSound", "null", null)]
    [InlineData("dungeonClearSound", "\"1\"", "1")]
    [InlineData("dungeonClearSound", "\"99\"", "99")]
    [InlineData("levelUpSounds", null, null)]
    [InlineData("levelUpSounds", "null", null)]
    [InlineData("levelUpSounds", "\"1\"", "1")]
    [InlineData("levelUpSounds", "\"99\"", "99")]
    [InlineData("skillSounds", null, null)]
    [InlineData("skillSounds", "null", null)]
    [InlineData("skillSounds", "\"1\"", "1")]
    [InlineData("skillSounds", "\"99\"", "99")]
    [InlineData("skillVisuals", null, null)]
    [InlineData("skillVisuals", "null", null)]
    [InlineData("skillVisuals", "\"1\"", "1")]
    [InlineData("skillVisuals", "\"99\"", "99")]
    [InlineData("menuPanel", null, null)]
    [InlineData("menuPanel", "null", null)]
    [InlineData("menuPanel", "\"1\"", "1")]
    [InlineData("menuPanel", "\"2\"", "2")]
    [InlineData("hotbarEmptySlot", null, null)]
    [InlineData("hotbarEmptySlot", "null", null)]
    [InlineData("hotbarEmptySlot", "\"1\"", "1")]
    [InlineData("hotbarEmptySlot", "\"2\"", "2")]
    [InlineData("dungeonReturnPortal", null, null)]
    [InlineData("dungeonReturnPortal", "null", null)]
    [InlineData("dungeonReturnPortal", "\"1\"", "1")]
    [InlineData("dungeonReturnPortal", "\"2\"", "2")]
    [InlineData("stellaSeedPortal", null, null)]
    [InlineData("stellaSeedPortal", "null", null)]
    [InlineData("stellaSeedPortal", "\"1\"", "1")]
    [InlineData("stellaSeedPortal", "\"2\"", "2")]
    [InlineData("stellaMapTable", null, null)]
    [InlineData("stellaMapTable", "null", null)]
    [InlineData("stellaMapTable", "\"1\"", "1")]
    [InlineData("stellaMapTable", "\"2\"", "2")]
    [InlineData("skillCastHud", null, null)]
    [InlineData("skillCastHud", "null", null)]
    [InlineData("skillCastHud", "\"1\"", "1")]
    [InlineData("skillCastHud", "\"2\"", "2")]
    [InlineData("statusSheetPanel", null, null)]
    [InlineData("statusSheetPanel", "null", null)]
    [InlineData("statusSheetPanel", "\"1\"", "1")]
    [InlineData("equipmentPanel", null, null)]
    [InlineData("equipmentPanel", "null", null)]
    [InlineData("equipmentPanel", "\"1\"", "1")]
    [InlineData("skillAndBestiaryPanels", null, null)]
    [InlineData("skillAndBestiaryPanels", "null", null)]
    [InlineData("skillAndBestiaryPanels", "\"1\"", "1")]
    [InlineData("menuLayoutPanels", null, null)]
    [InlineData("menuLayoutPanels", "null", null)]
    [InlineData("menuLayoutPanels", "\"1\"", "1")]
    public async Task ManifestRoundTripsOptionalJavaCapability(string capability, string? capabilityJson, string? expected)
    {
        var option = capabilityJson is null ? "" : $",\"{capability}\":{capabilityJson}";
        await WriteManifest("{\"sha1\":\"0123456789abcdef0123456789abcdef01234567\"" + option + "}");

        var result = await Controller().GetManifest(CancellationToken.None);
        Assert.NotNull(result.Value);
        using var response = JsonDocument.Parse(JsonSerializer.Serialize(result.Value, WebJson));
        Assert.Equal(expected, response.RootElement.GetProperty("java").GetProperty(capability).GetString());
        Assert.False(response.RootElement.GetProperty("bedrock").TryGetProperty(capability, out _));
    }

    [Fact]
    public async Task ConfiguredDirectoryAndManifestFileNameIsolateDevManifest()
    {
        var sharedDirectory = Path.Combine(root, "shared-packs");
        Directory.CreateDirectory(sharedDirectory);
        await File.WriteAllTextAsync(Path.Combine(sharedDirectory, "manifest.json"), """
            {"java":{"sha1":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},"bedrock":{
              "sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","uuid":"12345678-1234-4234-8234-123456789abc"}}
            """);
        await File.WriteAllTextAsync(Path.Combine(sharedDirectory, "manifest-dev.json"), """
            {"java":{"sha1":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},"bedrock":{
              "sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","uuid":"12345678-1234-4234-8234-123456789abc"}}
            """);

        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["ResourcePacks:Directory"] = sharedDirectory,
                ["ResourcePacks:ManifestFileName"] = "manifest-dev.json"
            })
            .Build();
        var controller = new ResourcePacksController(new TestEnvironment { ContentRootPath = root }, config);

        var result = await controller.GetManifest(CancellationToken.None);
        Assert.NotNull(result.Value);
        Assert.Equal("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", result.Value.Java.Sha1);
    }

    [Fact]
    public async Task ManifestPreservesOrbRemotePanelCapability()
    {
        await WriteManifest("""
            {"sha1":"0123456789abcdef0123456789abcdef01234567","orbRemotePanel":"1"}
            """);

        var result = await Controller().GetManifest(CancellationToken.None);
        Assert.NotNull(result.Value);
        using var response = JsonDocument.Parse(JsonSerializer.Serialize(result.Value, WebJson));
        Assert.Equal("1", response.RootElement.GetProperty("java").GetProperty("orbRemotePanel").GetString());
    }

    private async Task WriteManifest(string java)
    {
        var directory = Path.Combine(root, "resource-packs");
        Directory.CreateDirectory(directory);
        await File.WriteAllTextAsync(Path.Combine(directory, "manifest.json"), $$$"""
            {"java":{{{java}}},"bedrock":{
              "sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123",
              "uuid":"12345678-1234-4234-8234-123456789abc"}}
            """);
    }

    private ResourcePacksController Controller() => new(new TestEnvironment { ContentRootPath = root });

    public void Dispose()
    {
        if (Directory.Exists(root)) Directory.Delete(root, true);
    }

    private sealed class TestEnvironment : IWebHostEnvironment
    {
        public string ApplicationName { get; set; } = "AstralRecordApi.Tests";
        public string EnvironmentName { get; set; } = "Testing";
        public string ContentRootPath { get; set; } = "";
        public IFileProvider ContentRootFileProvider { get; set; } = new NullFileProvider();
        public string WebRootPath { get; set; } = "";
        public IFileProvider WebRootFileProvider { get; set; } = new NullFileProvider();
    }
}
