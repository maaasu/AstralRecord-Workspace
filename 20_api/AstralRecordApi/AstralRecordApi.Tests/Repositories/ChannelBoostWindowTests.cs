using System.Text.Json;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Repositories;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class ChannelBoostWindowTests
{
    private static readonly DateTime Now = new(2026, 12, 7, 0, 0, 0, DateTimeKind.Utc);

    [Fact]
    public void CanonicalWindowPreservesScheduledExpiryAndNeverStacks()
    {
        var strong = Row("old-strong", 1.9, 5, 1.2, 30);
        var weaker = Row("old-weak", 1.3, 50, 1.8, 10);
        var dominated = Row("canonical", 1.2, 20, 1.1, 4);
        var projection = ChannelBoostState.Effective("canonical", [weaker, strong, dominated, strong], Now);
        Assert.Equal(new[] { 1.9, 1.3 }, projection.ExpWindows!.Select(w => w.Multiplier).ToArray());
        Assert.Equal(new[] { 1.8, 1.2 }, projection.DropWindows!.Select(w => w.Multiplier).ToArray());
        Assert.Equal(strong.ExpOperationId, projection.Exp!.OperationId);
        Assert.Equal(weaker.DropOperationId, projection.Drop!.OperationId);
        Assert.Equal(Now.AddSeconds(5), projection.Exp.ExpiresAt);
        Assert.Equal(Now.AddSeconds(50), projection.ExpWindows![1].ExpiresAt);
        Assert.Equal(Now.AddSeconds(10), projection.Drop.ExpiresAt);

        // An unchanged client snapshot switches independently on expiry, not by adding rates.
        var decisive = projection.ExpWindows!.First(w => w.ExpiresAt > Now.AddSeconds(5));
        var drop = projection.DropWindows!.First(w => w.ExpiresAt > Now.AddSeconds(5));
        Assert.Equal(1.3, decisive.Multiplier);
        Assert.Equal(1.8, drop.Multiplier);
        Assert.Equal(1.2, projection.DropWindows!.First(w => w.ExpiresAt > Now.AddSeconds(10)).Multiplier);
        var refreshed = ChannelBoostState.Effective("canonical", [strong, dominated, weaker], Now.AddSeconds(5));
        Assert.Equal(decisive, refreshed.Exp);
        Assert.Equal(drop, refreshed.Drop);
    }

    [Fact]
    public void LegacyJsonOmitsWindowsAndEmptyCanonicalJsonIncludesArrays()
    {
        var options = new JsonSerializerOptions(JsonSerializerDefaults.Web);
        using var legacy = JsonDocument.Parse(JsonSerializer.Serialize(
            ChannelBoostState.Describe(Row("old", 1.9, 5, 1.2, 30), Now), options));
        Assert.False(legacy.RootElement.TryGetProperty("expWindows", out _));
        Assert.False(legacy.RootElement.TryGetProperty("dropWindows", out _));
        using var canonical = JsonDocument.Parse(JsonSerializer.Serialize(
            ChannelBoostState.Effective("canonical", [], Now), options));
        Assert.Equal(0, canonical.RootElement.GetProperty("expWindows").GetArrayLength());
        Assert.Equal(0, canonical.RootElement.GetProperty("dropWindows").GetArrayLength());
    }

    [Fact]
    public void MaximumConfiguredSourcesDoNotSilentlyTruncateWindows()
    {
        var rows = Enumerable.Range(0, 65)
            .Select(i => Row("source" + i, 2.0 - i * .01, i + 1, 1.2, 30)).ToArray();
        var projected = ChannelBoostState.Effective("canonical", rows.Reverse(), Now);
        Assert.Equal(65, projected.ExpWindows!.Count);
        Assert.Single(projected.DropWindows!);
        Assert.Equal(Enumerable.Range(1, 65).Select(i => Now.AddSeconds(i)), projected.ExpWindows!.Select(w => w.ExpiresAt));
        Assert.Throws<ArgumentException>(() => ChannelBoostState.Effective("canonical", rows.Append(rows[0]), Now));
    }

    private static ChannelBoostEntity Row(string channel, double exp, int expSeconds, double drop, int dropSeconds) => new()
    {
        ChannelId = channel,
        ExpMultiplier = exp, ExpExpiresAt = Now.AddSeconds(expSeconds), ExpOperationId = Guid.NewGuid(),
        DropMultiplier = drop, DropExpiresAt = Now.AddSeconds(dropSeconds), DropOperationId = Guid.NewGuid(),
    };
}
