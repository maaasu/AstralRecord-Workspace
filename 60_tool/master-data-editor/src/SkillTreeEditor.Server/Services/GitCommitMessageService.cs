using System.Text.Encodings.Web;
using System.Text.Json;
using System.Text.Unicode;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

public sealed class GitCommitMessageService(GitWorkspaceService git, MasterDataAiSettingsService settings, MasterDataAiProvider provider)
{
    private static readonly JsonSerializerOptions ContextJsonOptions = new(JsonSerializerDefaults.Web)
    { Encoder = JavaScriptEncoder.Create(UnicodeRanges.All) };

    public async Task<string> GenerateAsync(GitSelectionRequest request, CancellationToken token)
    {
        var (key, model) = settings.Credentials();
        var context = await git.GetCommitContextAsync(request, token);
        return await provider.GenerateCommitMessageAsync(key, model, JsonSerializer.Serialize(context, ContextJsonOptions), token);
    }
}
