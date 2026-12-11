using System.Text.Json;
using AstralRecordApi.Models;
using Microsoft.AspNetCore.Mvc;

namespace AstralRecordApi.Controllers;

/// <summary>配布中の Minecraft リソースパックを取得します。</summary>
[ApiController]
[Route("api/resource-packs")]
[ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
public sealed class ResourcePacksController(IWebHostEnvironment environment, IConfiguration? configuration = null) : ControllerBase
{
    private static readonly JsonSerializerOptions ManifestJson = new(JsonSerializerDefaults.Web);
    private readonly string directory = ResolveDirectory(environment, configuration);
    private readonly string manifestFileName = ResolveManifestFileName(configuration);

    private static string ResolveDirectory(IWebHostEnvironment environment, IConfiguration? configuration)
    {
        var configured = configuration?["ResourcePacks:Directory"]?.Trim();
        return string.IsNullOrWhiteSpace(configured)
            ? Path.Combine(environment.ContentRootPath, "resource-packs")
            : configured;
    }

    private static string ResolveManifestFileName(IConfiguration? configuration)
    {
        var configured = configuration?["ResourcePacks:ManifestFileName"]?.Trim();
        if (string.IsNullOrWhiteSpace(configured))
            return "manifest.json";

        var fileName = Path.GetFileName(configured);
        return string.IsNullOrWhiteSpace(fileName) || fileName != configured
            ? throw new InvalidOperationException("ResourcePacks:ManifestFileName must be a file name without path separators.")
            : fileName;
    }

    /// <summary>配布中の両版パックのハッシュ、Bedrock UUID、モルグラスの外観・攻撃演出を含むJava版の表示機能と立体着用対応の兜モデル番号、釣り竿の表示位置、焚き火回復の粒子と効果音、ダンジョン生成演出の互換情報を取得します。</summary>
    [HttpGet("manifest")]
    public async Task<ActionResult<ResourcePackManifest>> GetManifest(CancellationToken cancellationToken)
    {
        var manifest = await ReadManifestAsync(cancellationToken);
        if (manifest is null)
            return NotFound();

        return manifest;
    }

    /// <summary>指定された SHA-1 に一致する Java パックを取得します。</summary>
    [HttpGet("java/{sha1}.zip")]
    public IActionResult GetJava(string sha1) =>
        IsLowerHex(sha1, 40)
            ? GetArchive($"{sha1}.zip", "application/zip")
            : NotFound();

    /// <summary>指定された SHA-256 に一致する Bedrock パックを取得します。</summary>
    [HttpGet("bedrock/{sha256}.mcpack")]
    public IActionResult GetBedrock(string sha256) =>
        IsLowerHex(sha256, 64)
            ? GetArchive($"{sha256}.mcpack", "application/octet-stream")
            : NotFound();

    private async Task<ResourcePackManifest?> ReadManifestAsync(CancellationToken cancellationToken)
    {
        var path = Path.Combine(directory, manifestFileName);
        if (!System.IO.File.Exists(path))
            return null;

        await using var stream = System.IO.File.OpenRead(path);
        return await JsonSerializer.DeserializeAsync<ResourcePackManifest>(stream, ManifestJson, cancellationToken);
    }

    private IActionResult GetArchive(string fileName, string contentType)
    {
        var path = Path.Combine(directory, fileName);
        return System.IO.File.Exists(path) ? PhysicalFile(path, contentType) : NotFound();
    }

    private static bool IsLowerHex(string value, int length) =>
        value.Length == length && value.All(c => c is >= '0' and <= '9' or >= 'a' and <= 'f');
}
