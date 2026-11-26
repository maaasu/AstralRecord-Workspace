using System.Text.Json;
using System.Text.Json.Nodes;
using AstralRecordApi.Data;
using AstralRecordApi.Repositories;
using AstralRecordApi.Tests.TestSupport;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public class GuideRepositoryTests
{
    [Theory]
    [InlineData("valid")]
    [InlineData("missing")]
    [InlineData("incomplete")]
    [InlineData("wrong-condition")]
    [InlineData("wrong-target")]
    [InlineData("missing-condition")]
    public async Task PublishesChapterFourOnlyForItsCurrentMaster(string masterState)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string chapterFourId = "beginner_weapon_care";
        if (masterState != "missing")
        {
            var payload = JsonNode.Parse("""
                {
                    "id": "beginner_weapon_care", "schemaVersion": 3, "category": "beginner", "title": "武器を強化して、次の敵に挑もう",
                    "steps": [
                        {"id": "enhance_simple_weapon", "text": "簡素な武器を＋1にする", "condition": {"type": "ORB_USED", "targetId": "40a00003"}},
                        {"id": "defeat_moss_shell", "text": "モスシェルを1体倒す", "condition": {"type": "MOB_DEFEATED", "targetId": "midgard_moss_shell"}},
                        {"id": "repair_weapon", "text": "武器を修理する", "condition": {"type": "ORB_USED", "targetId": "40a00011"}}
                    ]
                }
                """)!.AsObject();
            var steps = payload["steps"]!.AsArray();
            switch (masterState)
            {
                case "incomplete":
                    steps.RemoveAt(2);
                    break;
                case "wrong-condition":
                    steps[1]!["condition"]!["type"] = "SKILL_CAST";
                    break;
                case "wrong-target":
                    steps[0]!["condition"]!["targetId"] = "40a00011";
                    break;
                case "missing-condition":
                    steps[0]!.AsObject().Remove("condition");
                    break;
            }
            await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);
        }

        const string chapterThreeId = "beginner_astral_edge";
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload(chapterThreeId, ["learn_astral_edge", "bind_astral_edge", "cast_astral_edge"]), "guide", null);

        var repository = new GuideRepository(db);
        var chapterIds = repository.GetAll().Select(chapter => chapter.Id);
        var chapterFour = repository.GetById(chapterFourId);
        if (masterState == "valid")
        {
            Assert.Equal([chapterThreeId, chapterFourId], chapterIds);
            Assert.NotNull(chapterFour);
            Assert.Equal(["enhance_simple_weapon", "defeat_moss_shell", "repair_weapon"], chapterFour.Steps.Select(step => step.Id));
            Assert.Null(chapterFour.Rewards);
        }
        else
        {
            Assert.Equal([chapterThreeId], chapterIds);
            Assert.Null(chapterFour);
        }
    }

    [Theory]
    [InlineData(true, 4, true)]
    [InlineData(true, 4, false)]
    [InlineData(true, 0, true)]
    [InlineData(true, 0, false)]
    [InlineData(false, 4, true)]
    [InlineData(false, 4, false)]
    [InlineData(false, 0, true)]
    [InlineData(false, 0, false)]
    [InlineData(true, 2, true)]
    public async Task ListsOnlyPublishedChaptersInChapterOrder(
        bool currentChapterOne,
        int publishedChapterTwoStepCount,
        bool currentChapterThree)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);
        string[] chapterOneSteps = currentChapterOne
            ? ["open_menu", "receive_welcome_mail", "open_initial_bundle", "buy_starter_weapon",
               "equip_starter_weapon", "defeat_grassboar"]
            : ["login", "open_guide", "defeat_grassboar"];
        bool currentChapterTwo = publishedChapterTwoStepCount > 0;
        string[] chapterTwoSteps = publishedChapterTwoStepCount switch
        {
            4 => ["accept_grassboar_quest", "report_grassboar_quest", "accept_nightbone_quest", "report_nightbone_quest"],
            2 => ["accept_grassboar_quest", "report_grassboar_quest"],
            _ => ["report_grassboar_quest", "accept_grassboar_quest"],
        };
        string[] chapterThreeSteps = currentChapterThree
            ? ["learn_astral_edge", "bind_astral_edge", "cast_astral_edge"]
            : ["learn_astral_edge", "cast_astral_edge", "bind_astral_edge"];
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload("beginner_astral_edge", chapterThreeSteps), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload("beginner_grassboar_hunt", chapterTwoSteps), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, Payload("first_weapon_upgrade", ["buy"]), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload("beginner_onboarding", chapterOneSteps), "guide", null);

        var repository = new GuideRepository(db);
        var expectedIds = new List<string>();
        if (currentChapterOne) expectedIds.Add("beginner_onboarding");
        if (currentChapterTwo) expectedIds.Add("beginner_grassboar_hunt");
        if (currentChapterThree) expectedIds.Add("beginner_astral_edge");
        Assert.Equal(expectedIds, repository.GetAll().Select(chapter => chapter.Id));
        Assert.Null(repository.GetById("first_weapon_upgrade"));

        var chapterOne = repository.GetById("beginner_onboarding");
        if (currentChapterOne)
        {
            Assert.Equal(chapterOneSteps, chapterOne!.Steps.Select(step => step.Id));
            var rewards = Assert.IsType<AstralRecordApi.Models.GuideRewardsResponse>(chapterOne.Rewards);
            Assert.Equal(3000, rewards.Gold);
            var item = Assert.Single(rewards.Items);
            Assert.Equal(("40a00011", "orb", 10), (item.ItemId, item.Category, item.Amount));
            using var serialized = JsonDocument.Parse(JsonSerializer.Serialize(chapterOne, new JsonSerializerOptions(JsonSerializerDefaults.Web)));
            Assert.Equal("40a00011", serialized.RootElement.GetProperty("rewards").GetProperty("items")[0].GetProperty("itemId").GetString());
        }
        else Assert.Null(chapterOne);

        var chapterTwo = repository.GetById("beginner_grassboar_hunt");
        if (currentChapterTwo)
        {
            Assert.Equal(chapterTwoSteps, chapterTwo!.Steps.Select(step => step.Id));
            Assert.Null(chapterTwo.Rewards);
        }
        else Assert.Null(chapterTwo);

        var chapterThree = repository.GetById("beginner_astral_edge");
        if (currentChapterThree) Assert.Equal(chapterThreeSteps, chapterThree!.Steps.Select(step => step.Id));
        else Assert.Null(chapterThree);
    }

    private static string Payload(string id, string[] steps) => JsonSerializer.Serialize(new
    {
        id, schemaVersion = 3, category = "beginner", title = id,
        rewards = id == "beginner_onboarding" ? new
        {
            gold = 3000, items = new[] { new { itemId = new { @ref = "item:40a00011" }, category = "orb", amount = 10 } },
        } : null,
        steps = steps.Select(step => new { id = step, text = step, condition = new { type = "TEST" } })
    });
}
