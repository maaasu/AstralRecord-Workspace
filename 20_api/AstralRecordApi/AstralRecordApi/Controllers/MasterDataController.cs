using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using AstralRecordApi.Services;
using Microsoft.AspNetCore.Mvc;

namespace AstralRecordApi.Controllers;

/// <summary>MasterDataDB の Seeder 管理 API</summary>
[ApiController]
[Route("api/master-data")]
public class MasterDataController(
    IMasterDataSeeder seeder,
    IMasterDataRepository repository,
    IMasterDataFileService files,
    IRuntimeFilebaseRepository runtimeFilebase) : ControllerBase
{
    /// <summary>Plugin 実行時に必要な filebase 定義を一括取得する</summary>
    /// <param name="scope">省略時は全定義。カテゴリを指定する場合は dev（互換: dev2）を1つ指定する。</param>
    /// <param name="category">scope が dev / dev2 のときに取得するディレクトリ名。省略時は旧互換の固定カテゴリ。</param>
    /// <param name="cancellationToken">要求のキャンセルを通知するトークン。</param>
    /// <response code="200">定義ファイルの一貫したスナップショット</response>
    /// <response code="400">scope と category の組み合わせ、カテゴリ名、または指定回数が不正</response>
    [HttpGet("runtime-filebase")]
    [ProducesResponseType<RuntimeFilebaseSnapshotResponse>(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status400BadRequest)]
    public async Task<ActionResult<RuntimeFilebaseSnapshotResponse>> GetRuntimeFilebase(
        [FromQuery] string[]? scope,
        [FromQuery] string[]? category,
        CancellationToken cancellationToken)
    {
        if (scope is null or [])
        {
            if (category is not (null or []))
                return BadRequest(new { error = "The category parameter requires scope=dev." });
            return Ok(await runtimeFilebase.GetSnapshotAsync(cancellationToken));
        }
        if (scope is not ["dev"] and not ["dev2"])
            return BadRequest(new { error = "Specify scope=dev exactly once." });
        // category を送らない旧クライアントには旧契約の固定カテゴリを返し、API を先に更新できるようにする。
        if (category is null or [])
            return Ok(await runtimeFilebase.GetLegacyDev2SnapshotAsync(cancellationToken));

        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var value in category)
        {
            if (!RuntimeFilebaseRepository.IsKnownCategory(value))
                return BadRequest(new { error = $"Unknown category: '{value}'." });
            if (!seen.Add(value))
                return BadRequest(new { error = $"Duplicate category: '{value}'." });
        }
        return Ok(await runtimeFilebase.GetSnapshotAsync(cancellationToken, category));
    }

    [HttpGet("files")]
    public ActionResult<IReadOnlyList<MasterDataFileSummaryResponse>> ListFiles([FromQuery] string? directory)
        => Ok(files.List(directory));

    [HttpGet("files/{*relativePath}")]
    public ActionResult<MasterDataFileResponse> GetFile(string relativePath)
        => files.Get(relativePath) is { } file ? Ok(file) : NotFound();

    [HttpPut("files/{*relativePath}")]
    public ActionResult<MasterDataFileResponse> PutFile(string relativePath, [FromBody] MasterDataFileWriteRequest request)
        => Ok(files.Put(relativePath, request.Content));

    [HttpDelete("files/{*relativePath}")]
    public IActionResult DeleteFile(string relativePath)
        => files.Delete(relativePath) ? NoContent() : NotFound();
    /// <summary>filebase から MasterDataDB を同期する</summary>
    /// <remarks>
    /// filebase の YAML を走査し、差分を MasterDataDB へ反映します。
    /// <c>mode=rebuild</c> を指定すると entry/reference を全削除してから再投入します。
    /// </remarks>
    /// <param name="mode">同期モード。<c>diff</c>（既定）または <c>rebuild</c>。</param>
    /// <param name="sources">同期対象を限定するソース名（カンマ区切りまたは複数指定、例: <c>skill,mob,buff</c>）。<c>mode=diff</c> のみ指定可能。</param>
    /// <param name="cancellationToken">キャンセルトークン</param>
    /// <response code="200">同期成功</response>
    /// <response code="400">パラメータの組み合わせが不正</response>
    /// <response code="422">YAML 構文エラーや必須参照未解決により同期失敗</response>
    [HttpPost("seed")]
    [ProducesResponseType<MasterDataSeedResultResponse>(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status400BadRequest)]
    [ProducesResponseType<MasterDataSeedResultResponse>(StatusCodes.Status422UnprocessableEntity)]
    public async Task<ActionResult<MasterDataSeedResultResponse>> Seed(
        [FromQuery] string? mode,
        [FromQuery] string[]? sources,
        CancellationToken cancellationToken)
    {
        var seedMode = string.Equals(mode, "rebuild", StringComparison.OrdinalIgnoreCase)
            ? MasterDataSeedMode.Rebuild
            : MasterDataSeedMode.Diff;

        if (sources is { Length: > 0 } && seedMode == MasterDataSeedMode.Rebuild)
            return BadRequest(new { error = "The sources parameter is only supported when mode=diff." });

        MasterDataSeedResultResponse result;
        try
        {
            result = await seeder.RunAsync(
                MasterDataSeedTrigger.SeederApi, seedMode, sources, cancellationToken);
        }
        catch (ArgumentException ex)
        {
            return BadRequest(new { error = ex.Message });
        }

        return result.Status == "FAILED"
            ? UnprocessableEntity(result)
            : Ok(result);
    }

    /// <summary>Seeder 実行履歴を取得する</summary>
    /// <param name="limit">取得件数。1〜100。既定は 20。</param>
    /// <response code="200">実行履歴の取得成功</response>
    [HttpGet("seed-runs")]
    [ProducesResponseType<IReadOnlyList<MasterDataSeedRunResponse>>(StatusCodes.Status200OK)]
    public async Task<ActionResult<IReadOnlyList<MasterDataSeedRunResponse>>> GetSeedRuns(
        [FromQuery] int limit = 20)
    {
        var runs = await repository.GetSeedRunsAsync(Math.Clamp(limit, 1, 100));
        return Ok(runs);
    }

    /// <summary>MasterDataDB の参照可能状態を取得する</summary>
    /// <response code="200">状態の取得成功</response>
    [HttpGet("health")]
    [ProducesResponseType<MasterDataHealthResponse>(StatusCodes.Status200OK)]
    public async Task<ActionResult<MasterDataHealthResponse>> GetHealth()
    {
        var health = await repository.GetHealthAsync();
        return Ok(health);
    }
}
