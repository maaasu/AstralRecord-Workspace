using System.Text.Json;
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
    [InlineData(true, true, true)]
    [InlineData(true, true, false)]
    [InlineData(true, false, true)]
    [InlineData(true, false, false)]
    [InlineData(false, true, true)]
    [InlineData(false, true, false)]
    [InlineData(false, false, true)]
    [InlineData(false, false, false)]
    public async Task ListsOnlyPublishedChaptersInChapterOrder(
        bool currentChapterOne,
        bool currentChapterTwo,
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
        string[] chapterTwoSteps = currentChapterTwo
            ? ["accept_grassboar_quest", "report_grassboar_quest"]
            : ["report_grassboar_quest", "accept_grassboar_quest"];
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
        if (currentChapterOne) Assert.Equal(chapterOneSteps, chapterOne!.Steps.Select(step => step.Id));
        else Assert.Null(chapterOne);

        var chapterTwo = repository.GetById("beginner_grassboar_hunt");
        if (currentChapterTwo) Assert.Equal(chapterTwoSteps, chapterTwo!.Steps.Select(step => step.Id));
        else Assert.Null(chapterTwo);

        var chapterThree = repository.GetById("beginner_astral_edge");
        if (currentChapterThree) Assert.Equal(chapterThreeSteps, chapterThree!.Steps.Select(step => step.Id));
        else Assert.Null(chapterThree);
    }

    private static string Payload(string id, string[] steps) => JsonSerializer.Serialize(new
    {
        id, schemaVersion = 3, category = "beginner", title = id,
        steps = steps.Select(step => new { id = step, text = step, condition = new { type = "TEST" } })
    });
}
