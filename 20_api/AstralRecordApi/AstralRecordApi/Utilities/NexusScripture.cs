using System.Text.Json;

namespace AstralRecordApi.Utilities;

internal static class NexusScripture
{
    internal const string ItemId = "20a00474";
    internal const string OrbItemId = "40a00044";
    internal const int MaximumOrigins = 3;

    internal static bool IsScripture(string? itemId) =>
        string.Equals(itemId?.Trim(), ItemId, StringComparison.OrdinalIgnoreCase);

    internal static bool TryResolveCreation(string? itemId, string? origin, out string? originsJson)
    {
        originsJson = null;
        if (!IsScripture(itemId))
            return origin is null;

        var normalized = origin?.Trim().ToLowerInvariant();
        if (normalized is not ("morgras" or "test_a" or "test_b"))
            return false;

        originsJson = JsonSerializer.Serialize(new[] { normalized });
        return true;
    }

    internal static string[] ReadOrigins(string? originsJson) =>
        originsJson is null ? [] : JsonSerializer.Deserialize<string[]>(originsJson) ?? [];
}
