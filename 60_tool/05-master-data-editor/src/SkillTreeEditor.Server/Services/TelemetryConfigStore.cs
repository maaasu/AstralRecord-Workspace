using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Microsoft.Extensions.Options;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Options;

namespace SkillTreeEditor.Server.Services;

/// <summary>
/// テレメトリ参照元フォルダの設定管理（<c>appsettings.local.json</c> の安全な読込・更新）、
/// 既知サーバー配置先の自動検出、および SMB/ローカル疎通プローブを担当する。
/// </summary>
public sealed class TelemetryConfigStore
{
    private static readonly Regex SourceIdPattern = new(@"^[a-z0-9][a-z0-9_-]{0,47}$", RegexOptions.Compiled);
    private static readonly Regex TelemetryFileDate = new(@"^(\d{4}-\d{2}-\d{2})\.[a-z0-9_-]+\.jsonl(\.gz)?$", RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly JsonSerializerOptions WriteJsonOptions = new() { WriteIndented = true };
    private static readonly JsonDocumentOptions ReadJsonOptions = new() { CommentHandling = JsonCommentHandling.Skip, AllowTrailingCommas = true };
    private static readonly TimeSpan ProbeTimeout = TimeSpan.FromSeconds(3);

    private static readonly (string Id, string Label, string Path)[] WellKnownCandidates =
    [
        ("prod", "本番 (MC-01 10_Prod)", @"\\MC-01\mc-01\10_Prod\telemetry"),
        ("dev2", "開発 (DEV-01 99_Dev)", @"C:\server\AstralRecord-Dev\99_Dev\telemetry")
    ];

    private readonly WorkspacePaths _workspace;
    private readonly IOptionsMonitor<EditorOptions> _options;
    private readonly object _gate = new();
    private List<TelemetrySourceConfigItem>? _runtimeOverride;

    public TelemetryConfigStore(WorkspacePaths workspace, IOptionsMonitor<EditorOptions> options)
    {
        _workspace = workspace;
        _options = options;
    }

    public string LocalSettingsPath => Path.Combine(
        _workspace.WorkspaceRoot,
        "60_tool", "05-master-data-editor", "src", "SkillTreeEditor.Server", "appsettings.local.json");

    public string CacheDirectoryPath
    {
        get
        {
            var configured = _options.CurrentValue.Telemetry.CacheDirectory;
            if (!string.IsNullOrWhiteSpace(configured))
                return Path.GetFullPath(Environment.ExpandEnvironmentVariables(configured), _workspace.WorkspaceRoot);
            return Path.Combine(_workspace.WorkspaceRoot, "60_tool", "05-master-data-editor", ".cache", "telemetry");
        }
    }

    public string CacheDatabasePath => Path.Combine(CacheDirectoryPath, "index.sqlite");

    public IReadOnlyList<TelemetrySourceConfigItem> GetSources()
    {
        lock (_gate)
        {
            if (_runtimeOverride is not null)
                return _runtimeOverride.ToArray();
        }

        // 起動後に保存された appsettings.local.json があれば最優先で読む。
        var fromFile = TryReadSourcesFromLocalSettings();
        if (fromFile is not null) return fromFile;

        var configured = _options.CurrentValue.Telemetry.Sources;
        if (configured.Count > 0)
        {
            return configured
                .Where(s => !string.IsNullOrWhiteSpace(s.Id) && !string.IsNullOrWhiteSpace(s.Path))
                .Select(s => new TelemetrySourceConfigItem(
                    s.Id.Trim().ToLowerInvariant(),
                    string.IsNullOrWhiteSpace(s.Label) ? s.Id.Trim() : s.Label.Trim(),
                    s.Path.Trim(),
                    s.Enabled))
                .ToArray();
        }

        return [];
    }

    public TelemetrySourceConfigItem? FindSource(string id)
        => GetSources().FirstOrDefault(s => string.Equals(s.Id, id, StringComparison.OrdinalIgnoreCase));

    /// <summary>
    /// 文字列のみでパスを正規化・検証する（ディスクや SMB I/O は行わない）。
    /// </summary>
    public string NormalizeConfiguredPath(string configuredPath)
    {
        var trimmed = (configuredPath ?? "").Trim();
        if (string.IsNullOrWhiteSpace(trimmed))
            throw new ArgumentException("フォルダパスが空です。");
        if (trimmed.Any(c => char.IsControl(c)))
            throw new ArgumentException("フォルダパスに制御文字は使用できません。");
        var expanded = Environment.ExpandEnvironmentVariables(trimmed);
        return Path.GetFullPath(expanded, _workspace.WorkspaceRoot);
    }

    /// <summary>
    /// ユーザーがサーバー本体フォルダ（例: <c>99_Dev</c>）を指定した場合でも、配下に <c>telemetry/</c> があれば自動補正する。
    /// ブロッキングな SMB I/O を伴うため、必ずタイムアウト付きワーカースレッド内から呼ぶこと。
    /// </summary>
    public string ResolveTelemetryPath(string configuredPath)
    {
        var full = NormalizeConfiguredPath(configuredPath);
        var child = Path.Combine(full, "telemetry");
        if (!File.Exists(Path.Combine(full, "manifest.json")) && Directory.Exists(child))
            return child;
        return full;
    }

    public IReadOnlyList<TelemetrySourceConfigItem> SaveSources(IReadOnlyList<TelemetrySourceConfigItem> input)
    {
        ArgumentNullException.ThrowIfNull(input);
        var normalized = new List<TelemetrySourceConfigItem>(input.Count);
        var seenIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var raw in input)
        {
            var id = (raw.Id ?? "").Trim().ToLowerInvariant();
            if (!SourceIdPattern.IsMatch(id))
                throw new ArgumentException($"参照元 ID が不正です: '{raw.Id}'（半角小文字英数字・ハイフン・アンダースコア、先頭英数字）");
            if (!seenIds.Add(id))
                throw new ArgumentException($"参照元 ID '{id}' が重複しています。");
            var path = (raw.Path ?? "").Trim();
            if (string.IsNullOrWhiteSpace(path))
                throw new ArgumentException($"参照元 '{id}' のフォルダパスを入力してください。");
            try
            {
                _ = NormalizeConfiguredPath(path);
            }
            catch (Exception ex)
            {
                throw new ArgumentException($"参照元 '{id}' のフォルダパスが不正です: {ex.Message}");
            }
            var label = string.IsNullOrWhiteSpace(raw.Label) ? id : raw.Label.Trim();
            normalized.Add(new TelemetrySourceConfigItem(id, label, path, raw.Enabled));
        }

        lock (_gate)
        {
            WriteSourcesToLocalSettings(normalized);
            _runtimeOverride = normalized;
        }
        return normalized;
    }

    public async Task<IReadOnlyList<TelemetryDetectedCandidateDto>> DetectCandidatesAsync(CancellationToken token)
    {
        // オフライン UNC パスでブロックしないよう、既存設定はディスク I/O なしのパス正規化のみで比較集合を作る。
        var existingPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var s in GetSources())
        {
            try
            {
                var full = NormalizeConfiguredPath(s.Path);
                existingPaths.Add(NormalizeForCompare(full));
                existingPaths.Add(NormalizeForCompare(Path.Combine(full, "telemetry")));
            }
            catch
            {
                // 不正パス設定が 1 件あっても既知候補の検出は継続する。
            }
        }

        var tasks = WellKnownCandidates.Select(async candidate =>
        {
            var probe = await ProbeDirectoryAsync(candidate.Path, token);
            if (!probe.Reachable) return null;
            var already = existingPaths.Contains(NormalizeForCompare(probe.ResolvedPath));
            return new TelemetryDetectedCandidateDto(
                candidate.Id,
                candidate.Label,
                probe.ResolvedPath,
                probe.ServerId is not null,
                probe.FileCount,
                already);
        });

        var found = await Task.WhenAll(tasks);
        return found.Where(item => item is not null).Select(item => item!).ToArray();
    }

    public sealed record ProbeResult(
        string ResolvedPath,
        bool Reachable,
        string? Error,
        string? ServerId,
        string? ChannelName,
        int FileCount,
        string? EarliestDate,
        string? LatestDate,
        string? LastWriteAtUtc);

    public async Task<ProbeResult> ProbeDirectoryAsync(string configuredPath, CancellationToken token)
    {
        string normalized;
        try
        {
            normalized = NormalizeConfiguredPath(configuredPath);
        }
        catch (Exception ex)
        {
            return new ProbeResult(configuredPath, false, $"パスが不正です: {ex.Message}", null, null, 0, null, null, null);
        }

        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeoutCts.CancelAfter(ProbeTimeout);
        try
        {
            var probeTask = Task.Run(() => ProbeDirectorySync(configuredPath), timeoutCts.Token);
            return await probeTask.WaitAsync(ProbeTimeout, token);
        }
        catch (TimeoutException)
        {
            return new ProbeResult(normalized, false, "フォルダへの接続がタイムアウトしました（オフラインまたは SMB 未到達）。", null, null, 0, null, null, null);
        }
        catch (OperationCanceledException) when (!token.IsCancellationRequested)
        {
            return new ProbeResult(normalized, false, "フォルダへの接続がタイムアウトしました。", null, null, 0, null, null, null);
        }
        catch (Exception ex)
        {
            return new ProbeResult(normalized, false, ex.Message, null, null, 0, null, null, null);
        }
    }

    private ProbeResult ProbeDirectorySync(string configuredPath)
    {
        var resolved = ResolveTelemetryPath(configuredPath);
        if (!Directory.Exists(resolved))
            return new ProbeResult(resolved, false, "フォルダが見つかりません。", null, null, 0, null, null, null);

        string? serverId = null;
        string? channelName = null;
        string? lastWriteAt = null;
        var manifestPath = Path.Combine(resolved, "manifest.json");
        if (File.Exists(manifestPath))
        {
            try
            {
                using var fs = new FileStream(manifestPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                using var doc = JsonDocument.Parse(fs);
                var root = doc.RootElement;
                if (root.TryGetProperty("serverId", out var sid) && sid.ValueKind == JsonValueKind.String)
                    serverId = sid.GetString();
                if (root.TryGetProperty("channelName", out var ch) && ch.ValueKind == JsonValueKind.String)
                    channelName = ch.GetString();
                if (root.TryGetProperty("lastWriteAt", out var lw) && lw.ValueKind == JsonValueKind.String)
                    lastWriteAt = lw.GetString();
            }
            catch
            {
                // manifest 読込失敗は致命的ではないため続行する。
            }
        }

        var count = 0;
        string? earliest = null;
        string? latest = null;
        var enumOptions = new EnumerationOptions
        {
            RecurseSubdirectories = true,
            MaxRecursionDepth = 3,
            IgnoreInaccessible = true
        };
        foreach (var file in Directory.EnumerateFiles(resolved, "*.jsonl*", enumOptions))
        {
            var name = Path.GetFileName(file);
            var m = TelemetryFileDate.Match(name);
            if (!m.Success) continue;
            count++;
            var date = m.Groups[1].Value;
            if (earliest is null || string.CompareOrdinal(date, earliest) < 0) earliest = date;
            if (latest is null || string.CompareOrdinal(date, latest) > 0) latest = date;
        }

        return new ProbeResult(resolved, true, null, serverId, channelName, count, earliest, latest, lastWriteAt);
    }

    private List<TelemetrySourceConfigItem>? TryReadSourcesFromLocalSettings()
    {
        if (!File.Exists(LocalSettingsPath)) return null;
        try
        {
            var text = File.ReadAllText(LocalSettingsPath, Encoding.UTF8);
            var root = JsonNode.Parse(text, documentOptions: ReadJsonOptions) as JsonObject;
            var editorObj = GetPropertyCaseInsensitive(root, "SkillTreeEditor") as JsonObject;
            var telemetryObj = GetPropertyCaseInsensitive(editorObj, "Telemetry") as JsonObject;
            var sourcesNode = GetPropertyCaseInsensitive(telemetryObj, "Sources") as JsonArray;
            if (sourcesNode is null) return null;
            var list = new List<TelemetrySourceConfigItem>();
            foreach (var item in sourcesNode)
            {
                if (item is not JsonObject obj) continue;
                var id = GetPropertyCaseInsensitive(obj, "Id")?.GetValue<string>()?.Trim().ToLowerInvariant();
                var path = GetPropertyCaseInsensitive(obj, "Path")?.GetValue<string>()?.Trim();
                if (string.IsNullOrWhiteSpace(id) || string.IsNullOrWhiteSpace(path)) continue;
                var label = GetPropertyCaseInsensitive(obj, "Label")?.GetValue<string>()?.Trim();
                var enabled = GetPropertyCaseInsensitive(obj, "Enabled")?.GetValue<bool>() ?? true;
                list.Add(new TelemetrySourceConfigItem(id, string.IsNullOrWhiteSpace(label) ? id : label, path, enabled));
            }
            return list;
        }
        catch
        {
            return null;
        }
    }

    private void WriteSourcesToLocalSettings(IReadOnlyList<TelemetrySourceConfigItem> sources)
    {
        var dir = Path.GetDirectoryName(LocalSettingsPath)!;
        Directory.CreateDirectory(dir);

        JsonObject root;
        if (File.Exists(LocalSettingsPath))
        {
            var existing = File.ReadAllText(LocalSettingsPath, Encoding.UTF8);
            root = JsonNode.Parse(existing, documentOptions: ReadJsonOptions) as JsonObject ?? new JsonObject();
        }
        else
        {
            root = new JsonObject();
        }

        var editorSection = GetOrCreateObjectCaseInsensitive(root, "SkillTreeEditor");
        var telemetrySection = GetOrCreateObjectCaseInsensitive(editorSection, "Telemetry");
        var sourcesKey = FindKeyCaseInsensitive(telemetrySection, "Sources") ?? "Sources";

        var arr = new JsonArray();
        foreach (var s in sources)
        {
            arr.Add(new JsonObject
            {
                ["Id"] = s.Id,
                ["Label"] = s.Label,
                ["Path"] = s.Path,
                ["Enabled"] = s.Enabled
            });
        }
        telemetrySection[sourcesKey] = arr;

        var tmpPath = $"{LocalSettingsPath}.{Guid.NewGuid():N}.tmp";
        try
        {
            File.WriteAllText(tmpPath, root.ToJsonString(WriteJsonOptions) + Environment.NewLine, new UTF8Encoding(false));
            File.Move(tmpPath, LocalSettingsPath, overwrite: true);
        }
        finally
        {
            if (File.Exists(tmpPath))
            {
                try { File.Delete(tmpPath); } catch { }
            }
        }
    }

    private static string? FindKeyCaseInsensitive(JsonObject? obj, string targetKey)
    {
        if (obj is null) return null;
        foreach (var pair in obj)
        {
            if (string.Equals(pair.Key, targetKey, StringComparison.OrdinalIgnoreCase))
                return pair.Key;
        }
        return null;
    }

    private static JsonNode? GetPropertyCaseInsensitive(JsonObject? obj, string targetKey)
    {
        var key = FindKeyCaseInsensitive(obj, targetKey);
        return key is null ? null : obj![key];
    }

    private static JsonObject GetOrCreateObjectCaseInsensitive(JsonObject parent, string preferredKey)
    {
        var existingKey = FindKeyCaseInsensitive(parent, preferredKey);
        if (existingKey is not null)
        {
            if (parent[existingKey] is JsonObject existingObj) return existingObj;
            var replacement = new JsonObject();
            parent[existingKey] = replacement;
            return replacement;
        }
        var created = new JsonObject();
        parent[preferredKey] = created;
        return created;
    }

    private static string NormalizeForCompare(string path)
        => path.Trim().TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
}
