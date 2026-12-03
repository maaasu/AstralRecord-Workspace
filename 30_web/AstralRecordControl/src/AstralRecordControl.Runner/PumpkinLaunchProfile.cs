using System.Security.Cryptography;
using AstralRecordControl.Contracts;

namespace AstralRecordControl.Runner;

// The Web inventory still describes a Java Edition server. Only the local administrator
// can bind a native executable and its JVM, both already allowlisted on this host.
public sealed record PumpkinLaunchProfile(Guid ExecutableId, Guid JavaExecutableId, string Sha256)
{
    private static bool IsPumpkin(string path) => Path.GetFileName(path).ToLowerInvariant()
        is "pumpkin.exe" or "pumpkin-x64-windows.exe" or "pumpkin-arm64-windows.exe";

    internal static void ValidateResources(RunnerConfiguration configuration)
    {
        var profiles = configuration.PumpkinLaunchProfiles;
        var binaries = configuration.LocalResources.Executables;
        if (profiles is null || profiles.Any(p => p is null) || profiles.Select(p => p.ExecutableId).Distinct().Count() != profiles.Length)
            throw new RunnerFault(ErrorCode.PathOutsideRoot);
        foreach (var profile in profiles)
        {
            if (!ControlProtocol.IsHash(profile.Sha256) || !binaries.Any(e => e.Id == profile.ExecutableId && e.Kind == ServerKind.Java && IsPumpkin(e.Path)))
                throw new RunnerFault(ErrorCode.PathOutsideRoot);
            profile.JavaHome(binaries);
        }
        if (binaries.Any(e => IsPumpkin(e.Path) && !profiles.Any(p => p.ExecutableId == e.Id)))
            throw new RunnerFault(ErrorCode.PathOutsideRoot);
    }

    internal static PumpkinLaunchProfile? ForServer(ServerConfig server, ManagedExecutable executable, string directory, PumpkinLaunchProfile[] profiles)
    {
        if (!IsPumpkin(executable.Path)) return null;
        if (server.Kind != ServerKind.Java || server.ArgumentList.Length != 0 || server.StopCommand != "stop" ||
            !string.Equals(Path.GetDirectoryName(Path.GetFullPath(executable.Path)), directory, StringComparison.OrdinalIgnoreCase))
            throw new RunnerFault(ErrorCode.PathOutsideRoot);
        return profiles.SingleOrDefault(p => p.ExecutableId == executable.Id) ?? throw new RunnerFault(ErrorCode.PathOutsideRoot);
    }

    internal string JavaHome(ManagedExecutable[] executables)
    {
        var java = executables.SingleOrDefault(e => e.Id == JavaExecutableId && e.Kind == ServerKind.Java);
        if (java is null || !string.Equals(Path.GetFileName(java.Path), "java.exe", StringComparison.OrdinalIgnoreCase))
            throw new RunnerFault(ErrorCode.PathOutsideRoot);
        var bin = Path.GetDirectoryName(Path.GetFullPath(java.Path))!;
        if (!string.Equals(Path.GetFileName(bin), "bin", StringComparison.OrdinalIgnoreCase)) throw new RunnerFault(ErrorCode.PathOutsideRoot);
        var home = Path.GetDirectoryName(bin)!;
        var dll = Path.Combine(bin, "server", "jvm.dll");
        var release = Path.Combine(home, "release");
        LocalResourceBoundary.ValidateLocalPath(dll);
        LocalResourceBoundary.ValidateLocalPath(release);
        if (!File.Exists(dll) || !File.Exists(release) || !File.ReadLines(release).Any(IsCompatibleJavaVersion))
            throw new RunnerFault(ErrorCode.UnsupportedCapability);
        return home;
    }

    private static bool IsCompatibleJavaVersion(string line)
    {
        const string prefix = "JAVA_VERSION=\"";
        if (line.Length <= prefix.Length || !line.StartsWith(prefix, StringComparison.Ordinal) || !line.EndsWith('"')) return false;
        var major = line[prefix.Length..^1].Split('.', '-', '+')[0];
        return int.TryParse(major, out var value) && value >= 25;
    }

    internal FileStream OpenVerified(string path)
    {
        LocalResourceBoundary.ValidateLocalPath(path);
        var config = Path.Combine(Path.GetDirectoryName(path)!, "pumpkin.toml");
        LocalResourceBoundary.ValidateLocalPath(config);
        if (!File.Exists(config)) throw new RunnerFault(ErrorCode.PathOutsideRoot);
        var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        try
        {
            if (Convert.ToHexStringLower(SHA256.HashData(stream)) != Sha256) throw new RunnerFault(ErrorCode.HashMismatch);
            return stream;
        }
        catch
        {
            stream.Dispose();
            throw;
        }
    }
}
