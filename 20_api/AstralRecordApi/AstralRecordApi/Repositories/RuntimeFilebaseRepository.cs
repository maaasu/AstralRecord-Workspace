using System.Text;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using Microsoft.Extensions.Options;

namespace AstralRecordApi.Repositories;

/// <summary>Plugin が実行時に利用する filebase 定義だけを読み取る。</summary>
public sealed class RuntimeFilebaseRepository(IOptions<FileDatabaseOptions> options) : IRuntimeFilebaseRepository
{
    // Minestom が実行中に読む定義のディレクトリと拡張子に限定する。
    private static readonly Source[] Dev2Sources =
    [
        new("45.features.shop", ".yml"),
        new("85.shared.recipe", ".yml"),
        new("51.features.quest", ".yml"),
        new("52.features.quest_board", ".yml"),
        new("42.features.gathering", ".yml", Recursive: true),
        new("43.features.gathering.spawner", ".yml"),
        new("41.features.mob.spawner", ".yml"),
        new("65.features.dungeon", ".yml"),
    ];

    private static readonly Source[] FullSources =
    [
        new("35.features.skilltree/nodes", ".json"),
        new("35.features.skilltree/structures", ".json"),
        new("90.shared.progression_preset", ".yml", Optional: true),
        .. Dev2Sources,
    ];

    private static readonly UTF8Encoding StrictUtf8 = new(false, true);

    public async Task<RuntimeFilebaseSnapshotResponse> GetSnapshotAsync(
        CancellationToken cancellationToken = default, RuntimeFilebaseScope scope = RuntimeFilebaseScope.Full)
    {
        var sources = scope switch
        {
            RuntimeFilebaseScope.Full => FullSources,
            RuntimeFilebaseScope.Dev2 => Dev2Sources,
            _ => throw new ArgumentOutOfRangeException(nameof(scope)),
        };
        if (string.IsNullOrWhiteSpace(options.Value.RootPath))
            throw new InvalidOperationException("FileDatabase:RootPath is not configured.");

        var root = new DirectoryInfo(Path.GetFullPath(options.Value.RootPath));
        RequireSafeDirectory(root);

        var before = EnumerateFiles(root, sources);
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

        var after = EnumerateFiles(root, sources);
        if (before.Count != after.Count || before.Where((entry, index) =>
                entry.Path != after[index].Path
                || entry.Length != after[index].Length
                || entry.LastWriteTimeUtc != after[index].LastWriteTimeUtc).Any())
            throw new IOException("Runtime filebase changed while creating the snapshot.");

        return new RuntimeFilebaseSnapshotResponse(1, files);
    }

    private static List<FileEntry> EnumerateFiles(DirectoryInfo root, IReadOnlyList<Source> sources)
    {
        var files = new List<FileEntry>();
        foreach (var source in sources)
        {
            var directory = root;
            var missing = false;
            foreach (var component in source.Directory.Split('/'))
            {
                directory = new DirectoryInfo(Path.Combine(directory.FullName, component));
                // 既存の配布先では任意カテゴリが未配置の場合もある。
                if (source.Optional && IsMissing(directory.FullName))
                {
                    missing = true;
                    break;
                }
                RequireSafeDirectory(directory);
            }
            if (missing)
                continue;
            Collect(directory, source.Extension, source.Recursive, root.FullName, files);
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
