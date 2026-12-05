using System.Text.Json.Serialization;

namespace AstralRecordApi.Models;

public sealed record RuntimeFilebaseSnapshotResponse(
    int SchemaVersion,
    IReadOnlyList<RuntimeFilebaseFileResponse> Files,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] IReadOnlyList<string>? Categories);

public sealed record RuntimeFilebaseFileResponse(string Path, string Content);
