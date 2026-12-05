using System.Text;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using Microsoft.Extensions.Options;

namespace AstralRecordApi.Repositories;

/// <summary>Plugin が実行時に利用する filebase 定義だけを読み取る。</summary>
public sealed class RuntimeFilebaseRepository(IOptions<FileDatabaseOptions> options) : IRuntimeFilebaseRepository
{
    private static readonly Source[] FullSources =
    [
        new("35.features.skilltree/nodes", ".json"),
        new("35.features.skilltree/structures", ".json"),
        new("90.shared.progression_preset", ".yml", Optional: true),
        new("45.features.shop", ".yml"),
        new("85.shared.recipe", ".yml"),
        new("51.features.quest", ".yml"),
        new("52.features.quest_board", ".yml"),
        new("42.features.gathering", ".yml", Recursive: true),
        new("43.features.gathering.spawner", ".yml"),
        new("41.features.mob.spawner", ".yml"),
        new("65.features.dungeon", ".yml"),
    ];

    private static readonly Dictionary<string, Source> SourcesByDirectory =
        FullSources.ToDictionary(source => source.Directory, StringComparer.Ordinal);

    // category を送らず scope=dev2 だけを送る旧 Dev2 との互換用。旧契約のまま凍結し、カテゴリを追加しない。
    // 現行の Dev2 は必要なカテゴリを category で明示する（正本は Dev2 の RuntimeFilebaseCategory）。
    private static readonly string[] LegacyDev2Categories =
    [
        "45.features.shop",
        "85.shared.recipe",
        "51.features.quest",
        "52.features.quest_board",
        "42.features.gathering",
        "43.features.gathering.spawner",
        "41.features.mob.spawner",
        "65.features.dungeon",
    ];

    private static readonly UTF8Encoding StrictUtf8 = new(false, true);

    public static bool IsKnownCategory(string? category) =>
        category is not null && SourcesByDirectory.ContainsKey(category);

    public Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
        CancellationToken cancellationToken = default, IReadOnlyList<string>? categories = null) =>
        categories is null
            ? CreateSnapshotAsync(FullSources, explicitCategories: false, cancellationToken)
            : CreateSnapshotAsync(ToSources(categories), explicitCategories: true, cancellationToken);

    public Task<RuntimeFilebaseSnapshotResponse> GetLegacyDev2SnapshotAsync(
        CancellationToken cancellationToken = default) =>
        CreateSnapshotAsync(ToSources(LegacyDev2Categories), explicitCategories: false, cancellationToken);

    private static Source[] ToSources(IReadOnlyList<string> categories) =>
        categories.Select(category => SourcesByDirectory[category]).ToArray();

    /// <param name="explicitCategories">
    /// true のときは未配置のカテゴリを読み飛ばし、読み込んだカテゴリを応答の categories で返す。
    /// 要求側はその一覧との差分で欠けたカテゴリを特定する。false のときは従来どおり必須カテゴリの欠落を例外にする。
    /// </param>
    private async Task<RuntimeFilebaseSnapshotResponse> CreateSnapshotAsync(
        IReadOnlyList<Source> sources, bool explicitCategories, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(options.Value.RootPath))
            throw new InvalidOperationException("FileDatabase:RootPath is not configured.");

        var root = new DirectoryInfo(Path.GetFullPath(options.Value.RootPath));
        RequireSafeDirectory(root);

        var before = EnumerateFiles(root, sources, explicitCategories, out var loadedCategories);
        var files = new List<RuntimeFilebaseFileResponse>(before.Count);
        foreach (var entry in before)
        {
            cancellationToken.ThrowIfCancellationRequested();
            RequireSafeFile(entry.File);
            var bytes = await File.ReadAllBytesAsync(entry.File.FullName, cancellationToken);
            if (!MetadataMatches(entry.File, entry.Length, entry.LastWriteTimeUtc))
                throw new IOException($"Runtime filebase changed while reading: {entry.Path}");
            files.Add(new RuntimeFilebaseFileResponse(entry.Path, StrictUtf8.GetString(bytes)));
        }

        var after = EnumerateFiles(root, sources, explicitCategories, out var finalCategories);
        if ((explicitCategories && !loadedCategories.SequenceEqual(finalCategories))
            || before.Count != after.Count || before.Where((entry, index) =>
                entry.Path != after[index].Path
                || entry.Length != after[index].Length
                || entry.LastWriteTimeUtc != after[index].LastWriteTimeUtc).Any())
            throw new IOException("Runtime filebase changed while creating the snapshot.");

        return new RuntimeFilebaseSnapshotResponse(1, files, explicitCategories ? loadedCategories : null);
    }

    private static List<FileEntry> EnumerateFiles(
        DirectoryInfo root, IReadOnlyList<Source> sources, bool skipMissing, out List<string> loadedCategories)
    {
        var files = new List<FileEntry>();
        loadedCategories = new List<string>(sources.Count);
        foreach (var source in sources)
        {
            var directory = root;
            var missing = false;
            foreach (var component in source.Directory.Split('/'))
            {
                directory = new DirectoryInfo(Path.Combine(directory.FullName, component));
                // 既存の配布先では任意カテゴリが未配置の場合もある。カテゴリ明示の要求では欠落を categories で伝える。
                if ((source.Optional || skipMissing) && IsMissing(directory.FullName))
                {
                    missing = true;
                    break;
                }
                RequireSafeDirectory(directory);
            }
            if (missing)
                continue;
            Collect(directory, source.Extension, source.Recursive, root.FullName, files);
            loadedCategories.Add(source.Directory);
        }
        files.Sort((left, right) => StringComparer.Ordinal.Compare(left.Path, right.Path));
        return files;
    }

    private static void Collect(
        DirectoryInfo directory,
        string extension,
        bool recursive,
        string rootPath,
        List<FileEntry> files)
    {
        foreach (var entry in directory.EnumerateFileSystemInfos())
        {
            if (entry.Attributes.HasFlag(FileAttributes.ReparsePoint))
                throw new IOException($"Runtime filebase contains a link: {entry.FullName}");
            if (entry is DirectoryInfo child)
            {
                if (recursive)
                    Collect(child, extension, true, rootPath, files);
                continue;
            }
            if (entry is not FileInfo file
                || !file.Extension.Equals(extension, extension == ".json"
                    ? StringComparison.OrdinalIgnoreCase : StringComparison.Ordinal)
                || file.Name.StartsWith("docs.", StringComparison.OrdinalIgnoreCase)
                || file.Name.Contains("YAML", StringComparison.Ordinal)
                || file.Name.EndsWith("定義.yml", StringComparison.Ordinal))
                continue;
            RequireSafeFile(file);
            files.Add(new FileEntry(
                Path.GetRelativePath(rootPath, file.FullName).Replace('\\', '/'),
                file,
                file.Length,
                file.LastWriteTimeUtc));
        }
    }

    private static void RequireSafeDirectory(DirectoryInfo directory)
    {
        if (!directory.Exists)
            throw new DirectoryNotFoundException($"Runtime filebase directory is missing: {directory.FullName}");
        if (directory.Attributes.HasFlag(FileAttributes.ReparsePoint))
            throw new IOException($"Runtime filebase directory is a link: {directory.FullName}");
    }

    private static bool IsMissing(string path)
    {
        try
        {
            File.GetAttributes(path);
            return false;
        }
        catch (FileNotFoundException)
        {
            return true;
        }
        catch (DirectoryNotFoundException)
        {
            return true;
        }
    }

    private static void RequireSafeFile(FileInfo file)
    {
        file.Refresh();
        if (!file.Exists || file.Attributes.HasFlag(FileAttributes.ReparsePoint))
            throw new IOException($"Runtime filebase file is missing or linked: {file.FullName}");
    }

    private static bool MetadataMatches(FileInfo file, long length, DateTime lastWriteTimeUtc)
    {
        file.Refresh();
        return file.Exists
            && !file.Attributes.HasFlag(FileAttributes.ReparsePoint)
            && file.Length == length
            && file.LastWriteTimeUtc == lastWriteTimeUtc;
    }

    private sealed record FileEntry(string Path, FileInfo File, long Length, DateTime LastWriteTimeUtc);
    private sealed record Source(string Directory, string Extension, bool Recursive = false, bool Optional = false);
}
