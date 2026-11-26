using System.Text.Json;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using AstralRecordApi.Utilities;
using Microsoft.AspNetCore.Mvc;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public class MasterDataStatusRequirementTests
{
    private static readonly JsonSerializerOptions WireOptions = new JsonOptions().JsonSerializerOptions;

    private const string EquipmentYaml = """
        schemaVersion: 1
        id: test_equipment
        category: equipment
        name: Test equipment
        icon: IRON_SWORD
        rarity: COMMON
        equipment:
          slot: WEAPON
        """;

    private const string SkillYaml = """
        schemaVersion: 1
        id: test_skill
        type: SKILL
        implementationId: test_skill
        name: Test skill
        """;

    [Fact]
    public void EquipmentYaml_RequiredStatusesRoundTripThroughTypedDetails()
    {
        var item = ReadYaml<ItemResponse>(EquipmentYaml + """

          requiredStatuses:
            - { status: STRENGTH, value: 8 }
            - { status: VITALITY, value: 7.5 }
        """);

        Assert.NotNull(item.Equipment);
        Assert.Collection(item.Equipment.RequiredStatuses,
            requirement => AssertRequirement(requirement, "STRENGTH", 8),
            requirement => AssertRequirement(requirement, "VITALITY", 7.5));
        foreach (var master in SerializeDetails(item))
        {
            var requirements = master.GetProperty("equipment").GetProperty("requiredStatuses");
            Assert.Equal(2, requirements.GetArrayLength());
            AssertWireRequirement(requirements[0], "STRENGTH", 8);
            AssertWireRequirement(requirements[1], "VITALITY", 7.5);
        }
    }

    [Fact]
    public void SkillYaml_RequiredStatusesRoundTripThroughTypedDetails()
    {
        var skill = ReadYaml<SkillResponse>(SkillYaml + """

        requiredStatuses:
          - { status: DEXTERITY, value: 6.25 }
        """);

        AssertRequirement(Assert.Single(skill.RequiredStatuses), "DEXTERITY", 6.25);
        foreach (var master in SerializeDetails(skill))
        {
            var requirements = master.GetProperty("requiredStatuses");
            AssertWireRequirement(Assert.Single(requirements.EnumerateArray()), "DEXTERITY", 6.25);
        }
    }

    [Fact]
    public void OmittedRequirements_ReturnEmptyArraysIncludingForPassiveSkills()
    {
        var item = ReadYaml<ItemResponse>(EquipmentYaml);
        var skill = ReadYaml<SkillResponse>(SkillYaml + "\npassive: { bindRequired: false }");

        Assert.NotNull(skill.Passive);
        Assert.Empty(item.Equipment!.RequiredStatuses);
        Assert.Empty(skill.RequiredStatuses);
        foreach (var master in SerializeDetails(item))
            Assert.Equal(0, master.GetProperty("equipment").GetProperty("requiredStatuses").GetArrayLength());
        foreach (var master in SerializeDetails(skill))
            Assert.Equal(0, master.GetProperty("requiredStatuses").GetArrayLength());
    }

    [Theory]
    [InlineData("[]")]
    [InlineData("[{ status: STRENGTH, value: 8 }]")]
    public void PassiveSkillYaml_RejectsExplicitRequirements(string requirements)
    {
        var yaml = SkillYaml + $"\npassive: {{ bindRequired: false }}\nrequiredStatuses: {requirements}";

        Assert.Throws<JsonException>(() => ReadYaml<SkillResponse>(yaml));
    }

    [Fact]
    public void SkillYaml_RejectsAQuotedRequirementValue()
    {
        var yaml = SkillYaml + """

        requiredStatuses:
          - { status: DEXTERITY, value: "6.25" }
        """;

        Assert.Throws<JsonException>(() => ReadYaml<SkillResponse>(yaml));
    }

    private static T ReadYaml<T>(string yaml) where T : class =>
        Assert.IsType<T>(MasterDataPayloadJson.Deserialize<T>(MasterDataYamlParser.ParseObject(yaml, "fixture.yml").ToJsonString()));

    private static JsonElement[] SerializeDetails<T>(T master)
    {
        var entry = MasterDataDetailResponse<T>.Create(master, WireOptions);
        var page = new MasterDataPageResponse<MasterDataDetailResponse<T>>("test", 1, [entry]);
        return [
            JsonSerializer.SerializeToElement(master, WireOptions),
            JsonSerializer.SerializeToElement(page, WireOptions).GetProperty("items")[0].GetProperty("master"),
        ];
    }

    private static void AssertRequirement(StatusRequirementResponse requirement, string status, double value)
    {
        Assert.Equal(status, requirement.Status);
        Assert.Equal(value, requirement.Value);
    }

    private static void AssertWireRequirement(JsonElement requirement, string status, double value)
    {
        Assert.Equal(status, requirement.GetProperty("status").GetString());
        Assert.Equal(value, requirement.GetProperty("value").GetDouble());
    }
}
