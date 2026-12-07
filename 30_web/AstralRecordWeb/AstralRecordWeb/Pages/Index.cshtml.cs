using AstralRecordWeb.Models;
using AstralRecordWeb.Options;
using AstralRecordWeb.Services;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.RazorPages;
using Microsoft.Extensions.Options;

namespace AstralRecordWeb.Pages
{
    public class IndexModel(
        IOptions<PublicSiteOptions> publicSiteOptions,
        MinecraftServerStatusService statusService,
        ReleaseNoteCatalog releaseNoteCatalog) : PageModel
    {
        public PublicSiteOptions PublicSite { get; } = publicSiteOptions.Value;

        public EntranceStatus ServerStatus { get; private set; } = new("unknown", DateTimeOffset.MinValue);

        // The public Java list ping describes the entry point, not game admission or player counts.
        public sealed record EntranceStatus(string State, DateTimeOffset CheckedAt)
        {
            public string EntranceLabel => State switch
            {
                "online" => "入口が応答しています",
                "offline" => "入口から応答がありません",
                _ => "入口の応答を確認できません",
            };

            internal static EntranceStatus From(MinecraftServerStatus ping)
                => new(ping.State is "online" or "offline" ? ping.State : "unknown", ping.CheckedAt);
        }

        public ReleaseNoteDocument? LatestRelease { get; private set; }

        public async Task OnGetAsync(CancellationToken ct)
        {
            var statusTask = statusService.GetAsync(ct);
            var releasesTask = releaseNoteCatalog.GetPublishedAsync(ct);
            await Task.WhenAll(statusTask, releasesTask);

            ServerStatus = EntranceStatus.From(await statusTask);
            LatestRelease = (await releasesTask).FirstOrDefault();
        }

        public async Task<JsonResult> OnGetServerStatusAsync(CancellationToken ct)
        {
            Response.Headers.CacheControl = "no-store";
            return new JsonResult(EntranceStatus.From(await statusService.GetAsync(ct)));
        }
    }
}
