using System.Net;
using System.Text;
using System.Text.Json;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Options;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class GitCommitMessageTests
{
    [Theory]
    [InlineData("plain subject")]
    [InlineData("fix: ")]
    [InlineData("other: 変更")]
    [InlineData("fix: 変更\n本文")]
    [InlineData("fix: 変更\u2028本文")]
    public async Task RejectsSuggestionsOutsideProjectFormat(string message)
    {
        using var client = new HttpClient(new ResponseHandler(JsonSerializer.Serialize(new { message })));
        var provider = new MasterDataAiProvider(client, Microsoft.Extensions.Options.Options.Create(new MasterDataAiOptions()));

        var error = await Assert.ThrowsAsync<MasterDataAiException>(() =>
            provider.GenerateCommitMessageAsync("fake-key", "test-model", "{}", default));

        Assert.Equal(502, error.StatusCode);
    }

    [Fact]
    public async Task RejectsUnexpectedOutputPropertiesWithoutLeakingThem()
    {
        using var client = new HttpClient(new ResponseHandler("""{"message":"fix: テスト","unexpected":"response-secret"}"""));
        var provider = new MasterDataAiProvider(client, Microsoft.Extensions.Options.Options.Create(new MasterDataAiOptions()));

        var error = await Assert.ThrowsAsync<MasterDataAiException>(() =>
            provider.GenerateCommitMessageAsync("fake-key", "test-model", "{}", default));

        Assert.Equal(502, error.StatusCode);
        Assert.DoesNotContain("response-secret", error.ToString());
    }

    private sealed class ResponseHandler(string body) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
            => Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(JsonSerializer.Serialize(new
                {
                    status = "completed",
                    output = new[] { new { type = "message", content = new[] { new { type = "output_text", text = body } } } }
                }), Encoding.UTF8, "application/json")
            });
    }
}
