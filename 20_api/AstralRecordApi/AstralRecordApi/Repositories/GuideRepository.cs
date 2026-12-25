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
    private const string ChapterThreeId = "beginner_weapon_care";
    private const string ChapterFourId = "beginner_skill_tree";
    private const string ChapterFiveId = "beginner_weapon_crafting";
    private const string ChapterSixId = "beginner_class_change";
    private const string ChapterSevenId = "beginner_moss_tomb_ruins";
    private const string ChapterEightId = "beginner_savanna_frontier";
    private const string ChapterNineId = "beginner_sand_crypt";
    private const string ArneriaHuntId = "arneria_orb_hunt";
    private const string ArneriaSavannaHuntId = "arneria_savanna_orb_hunt";
    private const string AstralEdgeId = "adventurer_astral_edge";

    private static readonly string[] ChapterOneSteps =
    [
        "open_menu", "receive_welcome_mail", "open_initial_bundle",
        "buy_starter_weapon", "equip_starter_weapon", "defeat_grassboar",
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterTwoRequirements =
    [
        ("accept_hunt_quest", "QUEST_ACCEPTED", ["arneria_grassboar_hunt", "arneria_nightbone_hunt"]),
        ("learn_astral_edge", "SKILL_LEARNED", [AstralEdgeId]),
        ("bind_astral_edge", "SKILL_BOUND", [AstralEdgeId]),
        ("cast_astral_edge", "SKILL_CAST", [AstralEdgeId]),
        ("report_hunt_quest", "QUEST_COMPLETED", ["arneria_grassboar_hunt", "arneria_nightbone_hunt"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterThreeRequirements =
    [
        ("enhance_simple_weapon", "ORB_USED", ["40a00003"]),
        ("defeat_moss_shell", "MOB_DEFEATED", ["midgard_moss_shell"]),
        ("repair_weapon", "ORB_USED", ["40a00011"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterFourRequirements =
    [
        ("unlock_meditation_node", "SKILLTREE_NODE_UNLOCKED", ["1047"]),
        ("unlock_pp_node", "SKILLTREE_PP_NODE_UNLOCKED", []),
        ("unlock_adventurer_cp_node", "SKILLTREE_CP_NODE_UNLOCKED", []),
        ("bind_meditation", "SKILL_BOUND", ["adventurer_meditation"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterFiveRequirements =
    [
        ("accept_arneria_hunt", "QUEST_ACCEPTED", [ArneriaHuntId]),
        ("obtain_crafted_weapon", "SHOP_PURCHASED",
            ["20a00002", "20a00003", "20a00004", "20a00466", "20a00467", "20a00468",
             "20a00469", "20a00470", "20a00471", "20a00472", "20a00473"]),
        ("report_arneria_hunt", "QUEST_COMPLETED", [ArneriaHuntId]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterSixRequirements =
    [
        ("change_class", "CLASS_CHANGED", ["swordsman", "hunter", "mage"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterSevenRequirements =
    [
        ("clear_moss_tomb_ruins", "DUNGEON_CLEARED", ["middle_earth_ruins"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterEightRequirements =
    [
        ("accept_savanna_hunt", "QUEST_ACCEPTED", [ArneriaSavannaHuntId]),
        ("report_savanna_hunt", "QUEST_COMPLETED", [ArneriaSavannaHuntId]),
        ("obtain_sandbone_weapon", "SHOP_PURCHASED",
            ["20a00479", "20a00480", "20a00481", "20a00482",
             "20a00483", "20a00484", "20a00485", "20a00486"]),
    ];

    private static readonly (string Id, string ConditionType, string[] TargetIds)[] ChapterNineRequirements =
    [
        ("obtain_sand_mail_armor", "SHOP_PURCHASED",
            ["sand_mail_helmet", "sand_mail_plate", "sand_mail_leggings", "sand_mail_boots"]),
        ("clear_sand_crypt", "DUNGEON_CLEARED", ["sand_crypt"]),
    ];

    public IReadOnlyList<GuideResponse> GetAll() =>
        new[]
        {
            GetById(ChapterOneId), GetById(ChapterTwoId), GetById(ChapterThreeId), GetById(ChapterFourId),
            GetById(ChapterFiveId), GetById(ChapterSixId), GetById(ChapterSevenId), GetById(ChapterEightId),
            GetById(ChapterNineId),
        }.OfType<GuideResponse>().ToArray();

    public GuideResponse? GetById(string guideId)
    {
        if (guideId is not (ChapterOneId or ChapterTwoId or ChapterThreeId or ChapterFourId or ChapterFiveId or ChapterSixId or ChapterSevenId or ChapterEightId or ChapterNineId)) return null;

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

        var valid = guideId switch
        {
            ChapterOneId => chapter.Steps.Select(step => step?.Id).SequenceEqual(ChapterOneSteps),
            ChapterTwoId => MatchesRequirements(chapter, ChapterTwoRequirements),
            ChapterThreeId => MatchesRequirements(chapter, ChapterThreeRequirements),
            ChapterFourId => MatchesRequirements(chapter, ChapterFourRequirements),
            ChapterFiveId => MatchesRequirements(chapter, ChapterFiveRequirements),
            ChapterSixId => MatchesRequirements(chapter, ChapterSixRequirements),
            ChapterSevenId => chapter is { DisplayOrder: 70, Rewards: null }
                && MatchesRequirements(chapter, ChapterSevenRequirements),
            ChapterEightId => chapter is { DisplayOrder: 80, Rewards: null }
                && MatchesRequirements(chapter, ChapterEightRequirements),
            ChapterNineId => chapter is { DisplayOrder: 90, Rewards: null }
                && MatchesRequirements(chapter, ChapterNineRequirements),
            _ => false,
        };
        return valid ? chapter : null;
    }

    /// <summary>公開チャプターの手順順序、条件種別、対象を照合します。</summary>
    private static bool MatchesRequirements(GuideResponse chapter,
        (string Id, string ConditionType, string[] TargetIds)[] requirements) =>
        chapter.Category == "beginner" && chapter.Steps.Count == requirements.Length
        && chapter.Steps.Zip(requirements, (step, requirement) =>
            step?.Id == requirement.Id && step.Condition is { TargetIds: not null } condition
            && condition.Type == requirement.ConditionType
            && (requirement.TargetIds.Length == 1
                ? condition.TargetIds.Count == 0 && condition.TargetId == requirement.TargetIds[0]
                : condition.TargetId is null && condition.TargetIds.Count == requirement.TargetIds.Length
                  && requirement.TargetIds.All(condition.TargetIds.Contains))).All(matches => matches);
}
