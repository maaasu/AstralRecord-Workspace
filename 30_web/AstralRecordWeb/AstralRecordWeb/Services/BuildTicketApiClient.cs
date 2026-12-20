using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using AstralRecordWeb.Models;

namespace AstralRecordWeb.Services;

public sealed class BuildTicketApiClient(HttpClient httpClient, ILogger<BuildTicketApiClient> logger)
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    public async Task<BuilderAccessResponse> GetAccessAsync(Guid userUuid, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets/access/{userUuid:D}", ct);
            if (!response.IsSuccessStatusCode) return new BuilderAccessResponse(false, false, false);
            return await response.Content.ReadFromJsonAsync<BuilderAccessResponse>(JsonOptions, ct)
                ?? new BuilderAccessResponse(false, false, false);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to check builder access for {UserUuid}.", userUuid);
            return new BuilderAccessResponse(false, false, false);
        }
    }

    public async Task<ResolveBuilderTokenResponse?> ResolveTokenAsync(string token, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsJsonAsync("/api/build-tickets/tokens/resolve", new { token }, JsonOptions, ct);
            if (!response.IsSuccessStatusCode) return null;
            return await response.Content.ReadFromJsonAsync<ResolveBuilderTokenResponse>(JsonOptions, ct);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to resolve builder token.");
            return null;
        }
    }

    public async Task<(HttpStatusCode Status, IReadOnlyList<BuildTicketSummary>? Tickets, string? Error)> ListTicketsAsync(Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var list = await response.Content.ReadFromJsonAsync<IReadOnlyList<BuildTicketSummary>>(JsonOptions, ct) ?? [];
            return (response.StatusCode, list, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to list build tickets.");
            return (HttpStatusCode.ServiceUnavailable, null, "建築チケットAPIへ接続できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, BuildTicketDetail? Ticket, string? Error)> GetTicketAsync(string id, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets/{Uri.EscapeDataString(id)}?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var detail = await response.Content.ReadFromJsonAsync<BuildTicketDetail>(JsonOptions, ct);
            return (response.StatusCode, detail, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to get build ticket {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, "建築チケットAPIへ接続できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, BuildTicketDetail? Ticket, string? Error)> UpdateMetadataAsync(
        string id, Guid actor, UpdateBuildTicketMetadataRequest request, CancellationToken ct)
    {
        try
        {
            using var message = new HttpRequestMessage(HttpMethod.Patch, $"/api/build-tickets/{Uri.EscapeDataString(id)}?actor_user_uuid={actor:D}")
            {
                Content = JsonContent.Create(request, options: JsonOptions),
            };
            using var response = await httpClient.SendAsync(message, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var detail = await response.Content.ReadFromJsonAsync<BuildTicketDetail>(JsonOptions, ct);
            return (response.StatusCode, detail, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to update build ticket {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, "建築チケットを更新できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, byte[]? Content, string? FileName)> DownloadSourceAsync(string id, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets/{Uri.EscapeDataString(id)}/source?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, null);
            var bytes = await response.Content.ReadAsByteArrayAsync(ct);
            var fileName = response.Content.Headers.ContentDisposition?.FileNameStar
                ?? response.Content.Headers.ContentDisposition?.FileName?.Trim('"')
                ?? $"{id}-source.schem";
            return (response.StatusCode, bytes, fileName);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to download source schematic for {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, null);
        }
    }

    public async Task<(HttpStatusCode Status, byte[]? Content, string? FileName)> DownloadCandidateAsync(string id, Guid actor, int? revision, CancellationToken ct)
    {
        try
        {
            var revQuery = revision.HasValue ? $"&revision={revision.Value}" : string.Empty;
            using var response = await httpClient.GetAsync($"/api/build-tickets/{Uri.EscapeDataString(id)}/candidate?actor_user_uuid={actor:D}{revQuery}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, null);
            var bytes = await response.Content.ReadAsByteArrayAsync(ct);
            var fileName = response.Content.Headers.ContentDisposition?.FileNameStar
                ?? response.Content.Headers.ContentDisposition?.FileName?.Trim('"')
                ?? $"{id}-candidate.schem";
            return (response.StatusCode, bytes, fileName);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to download candidate schematic for {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, null);
        }
    }

    public async Task<(HttpStatusCode Status, BuildTicketDetail? Ticket, string? Error)> SubmitCandidateAsync(
        string id, Guid actor, string sourceType, string? note, byte[] content, string fileName, CancellationToken ct)
    {
        try
        {
            using var form = new MultipartFormDataContent();
            form.Add(new StringContent(sourceType), "sourceType");
            if (!string.IsNullOrWhiteSpace(note)) form.Add(new StringContent(note), "note");
            var fileContent = new ByteArrayContent(content);
            fileContent.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
            form.Add(fileContent, "file", string.IsNullOrWhiteSpace(fileName) ? "candidate.schem" : fileName);

            using var response = await httpClient.PutAsync($"/api/build-tickets/{Uri.EscapeDataString(id)}/candidate?actor_user_uuid={actor:D}", form, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var detail = await response.Content.ReadFromJsonAsync<BuildTicketDetail>(JsonOptions, ct);
            return (response.StatusCode, detail, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to submit candidate schematic for {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, "候補をアップロードできませんでした。");
        }
    }

    public async Task<HttpStatusCode> DeleteTicketAsync(string id, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.DeleteAsync($"/api/build-tickets/{Uri.EscapeDataString(id)}?actor_user_uuid={actor:D}", ct);
            return response.StatusCode;
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to delete build ticket {TicketId}.", id);
            return HttpStatusCode.ServiceUnavailable;
        }
    }

    public async Task<BuilderTokenStatusResponse?> GetTokenStatusAsync(Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets/tokens/me?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return null;
            return await response.Content.ReadFromJsonAsync<BuilderTokenStatusResponse>(JsonOptions, ct);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to get builder token status.");
            return null;
        }
    }

    public async Task<IssueBuilderTokenResponse?> IssueTokenAsync(Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsync($"/api/build-tickets/tokens/me?actor_user_uuid={actor:D}", null, ct);
            if (!response.IsSuccessStatusCode) return null;
            return await response.Content.ReadFromJsonAsync<IssueBuilderTokenResponse>(JsonOptions, ct);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to issue builder token.");
            return null;
        }
    }

    public async Task<bool> RevokeTokenAsync(Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.DeleteAsync($"/api/build-tickets/tokens/me?actor_user_uuid={actor:D}", ct);
            return response.IsSuccessStatusCode;
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to revoke builder token.");
            return false;
        }
    }

    public async Task<BuilderOnlinePresenceResponse> GetPresenceAsync(Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/build-tickets/presence?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return new BuilderOnlinePresenceResponse(false, null, null);
            return await response.Content.ReadFromJsonAsync<BuilderOnlinePresenceResponse>(JsonOptions, ct)
                ?? new BuilderOnlinePresenceResponse(false, null, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to get builder online presence for {Actor}.", actor);
            return new BuilderOnlinePresenceResponse(false, null, null);
        }
    }

    public async Task<(HttpStatusCode Status, RequestBuildTicketTeleportResponse? Result, string? Error)> RequestTeleportAsync(
        string id, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsync(
                $"/api/build-tickets/{Uri.EscapeDataString(id)}/teleport?actor_user_uuid={actor:D}", null, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var payload = await response.Content.ReadFromJsonAsync<RequestBuildTicketTeleportResponse>(JsonOptions, ct);
            return (response.StatusCode, payload, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to request ticket teleport for {TicketId}.", id);
            return (HttpStatusCode.ServiceUnavailable, null, "テレポート要求を送信できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, RequestBuildTicketApplyResponse? Result, string? Error)> RequestApplyAsync(
        string id, int? revision, Guid actor, CancellationToken ct)
    {
        try
        {
            var revQuery = revision.HasValue ? $"&revision={revision.Value}" : string.Empty;
            using var response = await httpClient.PostAsync(
                $"/api/build-tickets/{Uri.EscapeDataString(id)}/apply?actor_user_uuid={actor:D}&source_label=WEB{revQuery}", null, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var payload = await response.Content.ReadFromJsonAsync<RequestBuildTicketApplyResponse>(JsonOptions, ct);
            return (response.StatusCode, payload, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to request ticket apply for {TicketId} rev={Revision}.", id, revision);
            return (HttpStatusCode.ServiceUnavailable, null, "サーバー反映要求を送信できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, BuilderWorldsOverviewResponse? Overview, string? Error)> GetWorldsOverviewAsync(
        Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync($"/api/builder-worlds?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var overview = await response.Content.ReadFromJsonAsync<BuilderWorldsOverviewResponse>(JsonOptions, ct);
            return (response.StatusCode, overview, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to get builder worlds overview.");
            return (HttpStatusCode.ServiceUnavailable, null, "ワールド一覧APIへ接続できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, QueueBuilderWorldActionResponse? Result, string? Error)> CreateTemporaryWorldAsync(
        Guid actor, CreateTemporaryWorldRequest request, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsJsonAsync(
                $"/api/builder-worlds/temp?actor_user_uuid={actor:D}", request, JsonOptions, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var result = await response.Content.ReadFromJsonAsync<QueueBuilderWorldActionResponse>(JsonOptions, ct);
            return (response.StatusCode, result, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to create temporary world.");
            return (HttpStatusCode.ServiceUnavailable, null, "テンポラリワールド作成要求を送信できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, QueueBuilderWorldActionResponse? Result, string? Error)> CloneTemporaryWorldAsync(
        string worldId, Guid actor, CloneTemporaryWorldRequest request, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsJsonAsync(
                $"/api/builder-worlds/temp/{Uri.EscapeDataString(worldId)}/clone?actor_user_uuid={actor:D}",
                request, JsonOptions, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var result = await response.Content.ReadFromJsonAsync<QueueBuilderWorldActionResponse>(JsonOptions, ct);
            return (response.StatusCode, result, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to clone temporary world {WorldId}.", worldId);
            return (HttpStatusCode.ServiceUnavailable, null, "テンポラリワールド複製要求を送信できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, QueueBuilderWorldActionResponse? Result, string? Error)> DeleteTemporaryWorldAsync(
        string worldId, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.DeleteAsync(
                $"/api/builder-worlds/temp/{Uri.EscapeDataString(worldId)}?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var result = await response.Content.ReadFromJsonAsync<QueueBuilderWorldActionResponse>(JsonOptions, ct);
            return (response.StatusCode, result, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to delete temporary world {WorldId}.", worldId);
            return (HttpStatusCode.ServiceUnavailable, null, "テンポラリワールド削除要求を送信できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, BuilderWorldActionStatusResponse? Action, string? Error)> GetWorldActionAsync(
        Guid requestId, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.GetAsync(
                $"/api/builder-worlds/actions/{requestId:D}?actor_user_uuid={actor:D}", ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var action = await response.Content.ReadFromJsonAsync<BuilderWorldActionStatusResponse>(JsonOptions, ct);
            return (response.StatusCode, action, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to get world action {RequestId}.", requestId);
            return (HttpStatusCode.ServiceUnavailable, null, "操作状態を取得できませんでした。");
        }
    }

    public async Task<(HttpStatusCode Status, RequestBuilderWorldTeleportResponse? Result, string? Error)> RequestWorldTeleportAsync(
        string worldId, Guid actor, CancellationToken ct)
    {
        try
        {
            using var response = await httpClient.PostAsync(
                $"/api/builder-worlds/{Uri.EscapeDataString(worldId)}/teleport?actor_user_uuid={actor:D}", null, ct);
            if (!response.IsSuccessStatusCode) return (response.StatusCode, null, await ReadErrorAsync(response, ct));
            var result = await response.Content.ReadFromJsonAsync<RequestBuilderWorldTeleportResponse>(JsonOptions, ct);
            return (response.StatusCode, result, null);
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to request world teleport for {WorldId}.", worldId);
            return (HttpStatusCode.ServiceUnavailable, null, "ワールドへのテレポート要求を送信できませんでした。");
        }
    }

    private static async Task<string?> ReadErrorAsync(HttpResponseMessage response, CancellationToken ct)
    {
        try
        {
            using var doc = await JsonDocument.ParseAsync(await response.Content.ReadAsStreamAsync(ct), cancellationToken: ct);
            if (doc.RootElement.TryGetProperty("message", out var msg) && msg.ValueKind == JsonValueKind.String)
                return msg.GetString();
        }
        catch { }
        return null;
    }
}
