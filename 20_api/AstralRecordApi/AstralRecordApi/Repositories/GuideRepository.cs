using AstralRecordApi.Data;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>MasterDataDB の <c>master_type = guide</c> からガイドマスターを取得します。</summary>
public class GuideRepository(MasterDataDbContext dbContext) : IGuideRepository
{
    private const string MasterTypeGuide = "guide";
    internal const string ChapterOneId = "beginner_onboarding";
    private const string ChapterTwoId = "beginner_grassboar_hunt";

    private static readonly string[] ChapterOneSteps =
    [
        "open_menu", "receive_welcome_mail", "open_initial_bundle",
        "buy_starter_weapon", "equip_starter_weapon", "defeat_grassboar",
    ];

    private static readonly string[] ChapterTwoSteps = ["accept_grassboar_quest", "report_grassboar_quest"];

    public IReadOnlyList<GuideResponse> GetAll() =>
        new[] { GetById(ChapterOneId), GetById(ChapterTwoId) }.OfType<GuideResponse>().ToArray();

    public GuideResponse? GetById(string guideId)
    {
        var expectedSteps = guideId switch
        {
            ChapterOneId => ChapterOneSteps,
            ChapterTwoId => ChapterTwoSteps,
            _ => null,
        };
        if (expectedSteps is null) return null;

        var payload = dbContext.Entries
            .AsNoTracking()
            .Where(entry => !entry.IsDeleted
                && entry.MasterType == MasterTypeGuide
                && entry.MasterId == guideId)
            .Select(entry => entry.PayloadJson)
            .FirstOrDefault();

        var chapter = payload is null ? null : MasterDataPayloadJson.Deserialize<GuideResponse>(payload);
        return chapter is { SchemaVersion: 3, Steps: not null }
            && chapter.Id == guideId
            && chapter.Steps.Select(step => step.Id).SequenceEqual(expectedSteps) ? chapter : null;
    }
}
