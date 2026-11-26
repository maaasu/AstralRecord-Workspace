using System.Text.Json;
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
    private const string ChapterThreeId = "beginner_astral_edge";
    private const string ChapterFourId = "beginner_weapon_care";

    private static readonly string[] ChapterOneSteps =
    [
        "open_menu", "receive_welcome_mail", "open_initial_bundle",
        "buy_starter_weapon", "equip_starter_weapon", "defeat_grassboar",
    ];

    private static readonly string[] LegacyChapterTwoSteps = ["accept_grassboar_quest", "report_grassboar_quest"];
    private static readonly string[] ChapterTwoSteps = [.. LegacyChapterTwoSteps, "accept_nightbone_quest", "report_nightbone_quest"];

    private static readonly string[] ChapterThreeSteps = ["learn_astral_edge", "bind_astral_edge", "cast_astral_edge"];

    private static readonly (string Id, string ConditionType, string TargetId)[] ChapterFourRequirements =
    [
        ("enhance_simple_weapon", "ORB_USED", "40a00003"),
        ("defeat_moss_shell", "MOB_DEFEATED", "midgard_moss_shell"),
        ("repair_weapon", "ORB_USED", "40a00011"),
    ];

    private static readonly string[] ChapterFourSteps = ChapterFourRequirements.Select(step => step.Id).ToArray();

    public IReadOnlyList<GuideResponse> GetAll() =>
        new[] { GetById(ChapterOneId), GetById(ChapterTwoId), GetById(ChapterThreeId), GetById(ChapterFourId) }
            .OfType<GuideResponse>().ToArray();

    public GuideResponse? GetById(string guideId)
    {
        var expectedSteps = guideId switch
        {
            ChapterOneId => ChapterOneSteps,
            ChapterTwoId => ChapterTwoSteps,
            ChapterThreeId => ChapterThreeSteps,
            ChapterFourId => ChapterFourSteps,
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

        if (payload is null) return null;

        GuideResponse? chapter;
        try
        {
            chapter = MasterDataPayloadJson.Deserialize<GuideResponse>(payload);
        }
        catch (JsonException)
        {
            // 不正な章は一覧から除外し、ほかの公開中の章を取得できるようにします。
            return null;
        }
        if (chapter is not { SchemaVersion: 3, Steps: not null } || chapter.Id != guideId) return null;

        var steps = chapter.Steps.Select(step => step?.Id);
        // マスターを更新するまでは、既存の第2章も公開します。
        if (!steps.SequenceEqual(expectedSteps)
            && (guideId != ChapterTwoId || !steps.SequenceEqual(LegacyChapterTwoSteps))) return null;

        if (guideId == ChapterFourId && (chapter.Category != "beginner" || !chapter.Steps
            .Zip(ChapterFourRequirements, (step, requirement) =>
                step.Condition is { TargetIds.Count: 0 } condition
                && condition.Type == requirement.ConditionType && condition.TargetId == requirement.TargetId)
            .All(matches => matches))) return null;

        return chapter;
    }
}
