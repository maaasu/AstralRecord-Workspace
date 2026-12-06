using System.Net;
using Microsoft.AspNetCore.Mvc;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Endpoints;

public static class GitWorkspaceEndpoints
{
    public static IEndpointRouteBuilder MapGitWorkspaceEndpoints(this IEndpointRouteBuilder endpoints)
    {
        var api = endpoints.MapGroup("/api/git");
        api.AddEndpointFilter(async (context, next) =>
        {
            context.HttpContext.Response.Headers.CacheControl = "no-store";
            if (context.HttpContext.Connection.RemoteIpAddress is { } remoteIp
                && !IPAddress.IsLoopback(remoteIp.IsIPv4MappedToIPv6 ? remoteIp.MapToIPv4() : remoteIp))
                return Results.Problem(title: "Git 操作はローカル接続で利用できます。", statusCode: StatusCodes.Status403Forbidden);
            try { return await next(context); }
            catch (GitWorkspaceException error)
            { return Results.Problem(title: error.Message, statusCode: error.StatusCode); }
            catch (MasterDataAiException error)
            { return Results.Problem(title: error.Message, statusCode: error.StatusCode); }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            { return Results.Problem(title: "Git ワークスペースにアクセスできません。", statusCode: StatusCodes.Status503ServiceUnavailable); }
        });

        api.MapGet("/status", (GitWorkspaceService git, CancellationToken token) => git.GetStatusAsync(token)).AllowMobileOperations();
        api.MapGet("/diff", (string source, string path, string? commit, string? revision, GitWorkspaceService git, CancellationToken token)
            => git.GetDiffAsync(source, path, commit, token, revision)).AllowMobileOperations();
        api.MapGet("/history", (string? scope, int? limit, GitWorkspaceService git, CancellationToken token)
            => git.GetHistoryAsync(scope ?? "all", limit ?? 100, token)).AllowMobileOperations();
        api.MapGet("/commits/{hash}", (string hash, GitWorkspaceService git, CancellationToken token)
            => git.GetCommitDetailsAsync(hash, token)).AllowMobileOperations();
        api.MapPost("/stage", async (GitStageRequest request, GitWorkspaceService git, CancellationToken token) =>
        {
            await git.SetStagedAsync(request, token);
            return Results.NoContent();
        }).WithMetadata(new RequestSizeLimitAttribute(8192)).AllowMobileOperations();
        api.MapPost("/message", async (GitSelectionRequest request, GitCommitMessageService messages, CancellationToken token)
            => new { message = await messages.GenerateAsync(request, token) })
            .WithMetadata(new RequestSizeLimitAttribute(131_072)).AllowMobileOperations();
        api.MapPost("/commit", (GitCommitRequest request, GitWorkspaceService git, CancellationToken token)
            => git.CommitAsync(request, token))
            .WithMetadata(new RequestSizeLimitAttribute(131_072)).AllowMobileOperations();
        return endpoints;
    }
}
