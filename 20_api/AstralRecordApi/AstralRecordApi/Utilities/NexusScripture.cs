using System.Text.Json;

namespace AstralRecordApi.Utilities;

internal static class NexusScripture
{
    internal const string ItemId = "20a00474";
    internal const string OrbItemId = "40a00044";
    internal const int MaximumOrigins = 3;
    internal const int MaxOriginLength = 30;
    internal const int MaxOriginsJsonLength = 100;

    internal static bool IsScripture(string? itemId) =>
        string.Equals(itemId?.Trim(), ItemId, StringComparison.OrdinalIgnoreCase);

    internal static bool TryResolveCreation(string? itemId, string? origin, out string? originsJson)
    {
        originsJson = null;
        if (!IsScripture(itemId))
            return origin is null;

        var normalized = origin?.Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(normalized) || normalized.Length > MaxOriginLength
            || normalized.Any(char.IsWhiteSpace) || normalized.Any(char.IsControl))
            return false;

        var serialized = JsonSerializer.Serialize(new[] { normalized });
        if (serialized.Length > MaxOriginsJsonLength)
            return false;

        originsJson = serialized;
        return true;
    }

    internal static string[] ReadOrigins(string? originsJson) =>
        originsJson is null ? [] : JsonSerializer.Deserialize<string[]>(originsJson) ?? [];
}
