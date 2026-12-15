namespace SkillTreeEditor.Server.Options;

public sealed class EditorOptions
{
    public const string SectionName = "SkillTreeEditor";

    public string? WorkspaceRoot { get; set; }
    public string? SpawnerPlanningDataDirectory { get; set; }
    public string? GatheringSpawnerLocationsPath { get; set; }
    public string? WorldPlacementApiBaseUrl { get; set; }
    public string? WorldPlacementApiKey { get; set; }
    public string? WorldPlacementWriteKey { get; set; }

    public string MinecraftIconsBaseUrl { get; set; } = "https://mc-icons.com";

    public string MinecraftIconsFallbackBaseUrl { get; set; } =
        "https://raw.githubusercontent.com/Owen1212055/mc-assets/551e4a68f23a59eecc84a310902f7e10864945f9/item-assets/";

    public TelemetryOptions Telemetry { get; set; } = new();
}

public sealed class TelemetryOptions
{
    public List<TelemetrySourceOption> Sources { get; set; } = [];
    public string? CacheDirectory { get; set; }
}

public sealed class TelemetrySourceOption
{
    public string Id { get; set; } = "";
    public string Label { get; set; } = "";
    public string Path { get; set; } = "";
    public bool Enabled { get; set; } = true;
}
