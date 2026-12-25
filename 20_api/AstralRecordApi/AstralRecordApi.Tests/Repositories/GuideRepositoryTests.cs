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
    [InlineData(70, "DUNGEON_CLEARED", "middle_earth_ruins", false, true)]
    [InlineData(60, "DUNGEON_CLEARED", "middle_earth_ruins", false, false)]
    [InlineData(70, "DUNGEON_CLEARED", "alda_origin_ruins", false, false)]
    [InlineData(70, "MOB_DEFEATED", "middle_earth_ruins", false, false)]
    [InlineData(70, "DUNGEON_CLEARED", "middle_earth_ruins", true, false)]
    public async Task PublishesMossTombRuinsOnlyAsTheCurrentSeventhChapter(
        int displayOrder, string condition, string target, bool hasChapterReward, bool published)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string classChangeId = "beginner_class_change";
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, """
            {
                "id": "beginner_class_change", "schemaVersion": 3, "category": "beginner",
                "title": "自分に合った職業に転職しよう", "displayOrder": 60,
                "steps": [{"id": "change_class", "text": "転職する",
                    "condition": {"type": "CLASS_CHANGED", "targetIds": ["swordsman", "hunter", "mage"]}}]
            }
            """, "guide", null);

        const string mossTombId = "beginner_moss_tomb_ruins";
        var payload = JsonSerializer.Serialize(new
        {
            id = mossTombId, schemaVersion = 3, category = "beginner", displayOrder,
            title = "モス・トゥームの地下遺跡に挑もう",
            rewards = hasChapterReward ? new { items = new[] { new { itemId = "20a00027", category = "equipment", amount = 1 } } } : null,
            steps = new[] { new { id = "clear_moss_tomb_ruins", text = "遺跡を1回踏破する",
                condition = new { type = condition, targetId = target } } }
        });
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload, "guide", null);

        var repository = new GuideRepository(db);
        Assert.Equal(published ? [classChangeId, mossTombId] : new[] { classChangeId },
            repository.GetAll().Select(guide => guide.Id));
        var chapter = repository.GetById(mossTombId);
        if (published)
        {
            Assert.NotNull(chapter);
            Assert.Equal(70, chapter.DisplayOrder);
            Assert.Null(chapter.Rewards);
            var step = Assert.Single(chapter.Steps);
            Assert.Equal("clear_moss_tomb_ruins", step.Id);
            Assert.Equal("DUNGEON_CLEARED", step.Condition.Type);
            Assert.Equal("middle_earth_ruins", step.Condition.TargetId);
        }
        else
        {
            Assert.Null(chapter);
        }
    }

    [Theory]
    [InlineData("CLASS_CHANGED", "swordsman,hunter,mage", true)]
    [InlineData("CLASS_CHANGED", "swordsman,hunter", false)]
    [InlineData("CLASS_CHANGED", "swordsman,hunter,adventurer", false)]
    [InlineData("SKILL_CAST", "swordsman,hunter,mage", false)]
    public async Task PublishesClassChangeOnlyForTheThreeSpecializations(
        string condition, string targets, bool published)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string classChangeId = "beginner_class_change";
        var payload = JsonNode.Parse("""
            {
                "id": "beginner_class_change", "schemaVersion": 3, "category": "beginner",
                "title": "自分に合った職業に転職しよう", "displayOrder": 60,
                "steps": [{
                    "id": "change_class", "text": "転職する",
                    "action": {"type": "NAVIGATE_NPC", "npcId": "class_guide"},
                    "condition": {}
                }]
            }
            """)!;
        var stepCondition = payload["steps"]![0]!["condition"]!;
        stepCondition["type"] = condition;
        stepCondition["targetIds"] = JsonSerializer.SerializeToNode(targets.Split(','));
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, HuntPayload("current"), "guide", null);

        var repository = new GuideRepository(db);
        Assert.Equal(published ? ["beginner_grassboar_hunt", classChangeId] : new[] { "beginner_grassboar_hunt" },
            repository.GetAll().Select(guide => guide.Id));
        var chapter = repository.GetById(classChangeId);
        if (published)
        {
            Assert.NotNull(chapter);
            Assert.Equal(60, chapter.DisplayOrder);
            Assert.Null(chapter.Rewards);
        }
        else
        {
            Assert.Null(chapter);
        }
    }

    [Theory]
    [InlineData("valid")]
    [InlineData("missing")]
    [InlineData("missing-weapon")]
    [InlineData("duplicate-weapon")]
    [InlineData("wrong-quest")]
    [InlineData("wrong-condition")]
    [InlineData("wrong-order")]
    public async Task PublishesWeaponCraftingOnlyForItsCurrentMaster(string masterState)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string weaponCraftingId = "beginner_weapon_crafting";
        if (masterState != "missing")
        {
            var payload = JsonNode.Parse("""
                {
                    "id": "beginner_weapon_crafting", "schemaVersion": 3, "category": "beginner",
                    "title": "討伐依頼を進めて、武器を仕立てよう", "displayOrder": 50,
                    "steps": [
                        {"id": "accept_arneria_hunt", "text": "受注", "condition": {"type": "QUEST_ACCEPTED", "targetId": "arneria_orb_hunt"}},
                        {"id": "obtain_crafted_weapon", "text": "交換", "condition": {"type": "SHOP_PURCHASED",
                            "targetIds": ["20a00002", "20a00003", "20a00004", "20a00466", "20a00467", "20a00468",
                                          "20a00469", "20a00470", "20a00471", "20a00472", "20a00473"]}},
                        {"id": "report_arneria_hunt", "text": "報告", "condition": {"type": "QUEST_COMPLETED", "targetId": "arneria_orb_hunt"}}
                    ]
                }
                """)!;
            var steps = payload["steps"]!.AsArray();
            var weaponIds = steps[1]!["condition"]!["targetIds"]!.AsArray();
            switch (masterState)
            {
                case "missing-weapon":
                    weaponIds.RemoveAt(10);
                    break;
                case "duplicate-weapon":
                    weaponIds[10] = "20a00002";
                    break;
                case "wrong-quest":
                    steps[2]!["condition"]!["targetId"] = "arneria_grassboar_hunt";
                    break;
                case "wrong-condition":
                    steps[1]!["condition"]!["type"] = "ITEM_EQUIPPED";
                    break;
                case "wrong-order":
                    var acceptStep = steps[0];
                    steps.RemoveAt(0);
                    steps.Add(acceptStep);
                    break;
            }
            await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);
        }
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, HuntPayload("current"), "guide", null);

        var repository = new GuideRepository(db);
        var chapterIds = repository.GetAll().Select(chapter => chapter.Id);
        var weaponCrafting = repository.GetById(weaponCraftingId);
        if (masterState == "valid")
        {
            Assert.Equal(["beginner_grassboar_hunt", weaponCraftingId], chapterIds);
            Assert.NotNull(weaponCrafting);
            Assert.Equal(50, weaponCrafting.DisplayOrder);
            Assert.Null(weaponCrafting.Rewards);
        }
        else
        {
            Assert.Equal(["beginner_grassboar_hunt"], chapterIds);
            Assert.Null(weaponCrafting);
        }
    }

    [Theory]
    [InlineData(null, null)]
    [InlineData(0, "1048")]
    [InlineData(1, "2542")]
    [InlineData(2, "2542")]
    [InlineData(3, "adventurer_astral_edge")]
    public async Task PublishesSkillTreeChapterOnlyWithItsCurrentTargets(int? changedStep, string? targetId)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string skillTreeId = "beginner_skill_tree";
        var payload = JsonNode.Parse("""
            {
                "id": "beginner_skill_tree", "schemaVersion": 3, "category": "beginner", "title": "スキルツリーで冒険者を育てよう",
                "steps": [
                    {"id": "unlock_meditation_node", "text": "中央ノードを解放する", "condition": {"type": "SKILLTREE_NODE_UNLOCKED", "targetId": "1047"}},
                    {"id": "unlock_pp_node", "text": "PPを使う", "condition": {"type": "SKILLTREE_PP_NODE_UNLOCKED"}},
                    {"id": "unlock_adventurer_cp_node", "text": "冒険者CPを使う", "condition": {"type": "SKILLTREE_CP_NODE_UNLOCKED"}},
                    {"id": "bind_meditation", "text": "パッシブ枠に設定する", "condition": {"type": "SKILL_BOUND", "targetId": "adventurer_meditation"}}
                ]
            }
            """)!.AsObject();
        if (changedStep is int index)
        {
            payload["steps"]![index]!["condition"]!["targetId"] = targetId;
        }
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);

        var repository = new GuideRepository(db);
        var chapter = repository.GetById(skillTreeId);
        if (changedStep is null)
        {
            Assert.NotNull(chapter);
            Assert.Equal([skillTreeId], repository.GetAll().Select(guide => guide.Id));
            Assert.Null(chapter.Rewards);
        }
        else
        {
            Assert.Null(chapter);
            Assert.Empty(repository.GetAll());
        }
    }

    [Theory]
    [InlineData("valid")]
    [InlineData("missing")]
    [InlineData("incomplete")]
    [InlineData("wrong-condition")]
    [InlineData("wrong-target")]
    [InlineData("missing-condition")]
    public async Task PublishesWeaponCareOnlyForItsCurrentMaster(string masterState)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string weaponCareId = "beginner_weapon_care";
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

        var repository = new GuideRepository(db);
        var chapterIds = repository.GetAll().Select(chapter => chapter.Id);
        var weaponCare = repository.GetById(weaponCareId);
        if (masterState == "valid")
        {
            Assert.Equal([weaponCareId], chapterIds);
            Assert.NotNull(weaponCare);
            Assert.Equal(["enhance_simple_weapon", "defeat_moss_shell", "repair_weapon"], weaponCare.Steps.Select(step => step.Id));
            Assert.Null(weaponCare.Rewards);
        }
        else
        {
            Assert.Empty(chapterIds);
            Assert.Null(weaponCare);
        }
    }

    [Theory]
    [InlineData(true, "current")]
    [InlineData(false, "current")]
    [InlineData(true, "legacy")]
    [InlineData(true, "one-target")]
    [InlineData(true, "wrong-type")]
    [InlineData(true, "wrong-order")]
    public async Task ListsOnlyPublishedChaptersInChapterOrder(
        bool currentChapterOne,
        string huntMasterState)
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
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload("beginner_astral_edge", ["learn_astral_edge", "bind_astral_edge", "cast_astral_edge"]), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            HuntPayload(huntMasterState), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, Payload("first_weapon_upgrade", ["buy"]), "guide", null);
        await MasterDataTestSeed.SeedInlinePayloadAsync(db,
            Payload("beginner_onboarding", chapterOneSteps), "guide", null);

        var repository = new GuideRepository(db);
        var expectedIds = new List<string>();
        if (currentChapterOne) expectedIds.Add("beginner_onboarding");
        if (huntMasterState == "current") expectedIds.Add("beginner_grassboar_hunt");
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
        if (huntMasterState == "current")
        {
            Assert.NotNull(chapterTwo);
            Assert.Equal(["accept_hunt_quest", "learn_astral_edge", "bind_astral_edge", "cast_astral_edge", "report_hunt_quest"],
                chapterTwo.Steps.Select(step => step.Id));
            Assert.Equal(["arneria_grassboar_hunt", "arneria_nightbone_hunt"], chapterTwo.Steps[0].Condition.TargetIds);
            Assert.Null(chapterTwo.Rewards);
        }
        else Assert.Null(chapterTwo);

        Assert.Null(repository.GetById("beginner_astral_edge"));
    }

    [Theory]
    [InlineData("valid", true)]
    [InlineData("wrong-order", false)]
    [InlineData("wrong-display-order", false)]
    [InlineData("missing-weapon", false)]
    [InlineData("has-reward", false)]
    public async Task PublishesSavannaFrontierOnlyAsTheCurrentEighthChapter(string state, bool published)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string savannaId = "beginner_savanna_frontier";
        var payload = JsonNode.Parse("""
            {
                "id": "beginner_savanna_frontier", "schemaVersion": 3, "category": "beginner",
                "title": "アルネリア・サバンナで新たな武器を仕立てよう", "displayOrder": 80,
                "steps": [
                    {"id": "accept_savanna_hunt", "text": "受注", "condition": {"type": "QUEST_ACCEPTED", "targetId": "arneria_savanna_orb_hunt"}},
                    {"id": "report_savanna_hunt", "text": "報告", "condition": {"type": "QUEST_COMPLETED", "targetId": "arneria_savanna_orb_hunt"}},
                    {"id": "obtain_sandbone_weapon", "text": "交換", "condition": {"type": "SHOP_PURCHASED",
                        "targetIds": ["20a00479", "20a00480", "20a00481", "20a00482",
                                      "20a00483", "20a00484", "20a00485", "20a00486"]}}
                ]
            }
            """)!;
        switch (state)
        {
            case "wrong-order":
                var first = payload["steps"]![0]!;
                payload["steps"]!.AsArray().RemoveAt(0);
                payload["steps"]!.AsArray().Add(first);
                break;
            case "wrong-display-order":
                payload["displayOrder"] = 75;
                break;
            case "missing-weapon":
                payload["steps"]![2]!["condition"]!["targetIds"]!.AsArray().RemoveAt(7);
                break;
            case "has-reward":
                payload["rewards"] = JsonNode.Parse("""{"gold": 100, "items": []}""");
                break;
        }
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);

        var repository = new GuideRepository(db);
        var chapter = repository.GetById(savannaId);
        if (published)
        {
            Assert.NotNull(chapter);
            Assert.Equal(80, chapter.DisplayOrder);
            Assert.Null(chapter.Rewards);
            Assert.Equal(["accept_savanna_hunt", "report_savanna_hunt", "obtain_sandbone_weapon"],
                chapter.Steps.Select(step => step.Id));
            Assert.Equal([savannaId], repository.GetAll().Select(guide => guide.Id));
        }
        else
        {
            Assert.Null(chapter);
            Assert.Empty(repository.GetAll());
        }
    }

    [Theory]
    [InlineData("valid", true)]
    [InlineData("wrong-order", false)]
    [InlineData("wrong-display-order", false)]
    [InlineData("missing-armor", false)]
    [InlineData("wrong-dungeon", false)]
    [InlineData("has-reward", false)]
    public async Task PublishesSandCryptOnlyAsTheCurrentNinthChapter(string state, bool published)
    {
        await using var connection = new SqliteConnection("Data Source=:memory:");
        await connection.OpenAsync();
        var options = new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(connection).Options;
        await using var db = new MasterDataDbContext(options);
        await MasterDataTestSeed.CreateSchemaAsync(db);

        const string sandCryptId = "beginner_sand_crypt";
        var payload = JsonNode.Parse("""
            {
                "id": "beginner_sand_crypt", "schemaVersion": 3, "category": "beginner",
                "title": "サンド・クリプトの地下砂窟に挑もう", "displayOrder": 90,
                "steps": [
                    {"id": "obtain_sand_mail_armor", "text": "防具交換", "condition": {"type": "SHOP_PURCHASED",
                        "targetIds": ["sand_mail_helmet", "sand_mail_plate", "sand_mail_leggings", "sand_mail_boots"]}},
                    {"id": "clear_sand_crypt", "text": "地下砂窟を踏破", "condition": {"type": "DUNGEON_CLEARED", "targetId": "sand_crypt"}}
                ]
            }
            """)!;
        switch (state)
        {
            case "wrong-order":
                var first = payload["steps"]![0]!;
                payload["steps"]!.AsArray().RemoveAt(0);
                payload["steps"]!.AsArray().Add(first);
                break;
            case "wrong-display-order":
                payload["displayOrder"] = 85;
                break;
            case "missing-armor":
                payload["steps"]![0]!["condition"]!["targetIds"]!.AsArray().RemoveAt(3);
                break;
            case "wrong-dungeon":
                payload["steps"]![1]!["condition"]!["targetId"] = "middle_earth_ruins";
                break;
            case "has-reward":
                payload["rewards"] = JsonNode.Parse("""{"gold": 100, "items": []}""");
                break;
        }
        await MasterDataTestSeed.SeedInlinePayloadAsync(db, payload.ToJsonString(), "guide", null);

        var repository = new GuideRepository(db);
        var chapter = repository.GetById(sandCryptId);
        if (published)
        {
            Assert.NotNull(chapter);
            Assert.Equal(90, chapter.DisplayOrder);
            Assert.Null(chapter.Rewards);
            Assert.Equal(["obtain_sand_mail_armor", "clear_sand_crypt"],
                chapter.Steps.Select(step => step.Id));
            Assert.Equal([sandCryptId], repository.GetAll().Select(guide => guide.Id));
        }
        else
        {
            Assert.Null(chapter);
            Assert.Empty(repository.GetAll());
        }
    }

    private static string HuntPayload(string masterState)
    {
        const string id = "beginner_grassboar_hunt";
        if (masterState == "legacy")
            return Payload(id, ["accept_grassboar_quest", "report_grassboar_quest", "accept_nightbone_quest", "report_nightbone_quest"]);

        var payload = JsonNode.Parse("""
            {
                "id": "beginner_grassboar_hunt", "schemaVersion": 3, "category": "beginner", "title": "討伐依頼",
                "steps": [
                    {"id": "accept_hunt_quest", "text": "受注", "condition": {"type": "QUEST_ACCEPTED", "targetIds": ["arneria_grassboar_hunt", "arneria_nightbone_hunt"]}},
                    {"id": "learn_astral_edge", "text": "習得", "condition": {"type": "SKILL_LEARNED", "targetId": "adventurer_astral_edge"}},
                    {"id": "bind_astral_edge", "text": "登録", "condition": {"type": "SKILL_BOUND", "targetId": "adventurer_astral_edge"}},
                    {"id": "cast_astral_edge", "text": "発動", "condition": {"type": "SKILL_CAST", "targetId": "adventurer_astral_edge"}},
                    {"id": "report_hunt_quest", "text": "報告", "condition": {"type": "QUEST_COMPLETED", "targetIds": ["arneria_nightbone_hunt", "arneria_grassboar_hunt"]}}
                ]
            }
            """)!;
        var steps = payload["steps"]!.AsArray();
        switch (masterState)
        {
            case "one-target":
                steps[4]!["condition"]!["targetIds"]!.AsArray().RemoveAt(1);
                break;
            case "wrong-type":
                steps[4]!["condition"]!["type"] = "QUEST_ACCEPTED";
                break;
            case "wrong-order":
                var first = steps[0];
                steps.RemoveAt(0);
                steps.Add(first);
                break;
        }
        return payload.ToJsonString();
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
