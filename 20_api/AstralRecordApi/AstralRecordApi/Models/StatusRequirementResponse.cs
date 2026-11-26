using System.Text.Json.Serialization;

namespace AstralRecordApi.Models;

/// <summary>装備・スキルの使用に必要な基本能力値とその下限値。</summary>
public sealed class StatusRequirementResponse
{
    public required string Status { get; init; }

    [JsonNumberHandling(JsonNumberHandling.Strict)]
    public required double Value { get; init; }
}
