using System.Text.Json.Nodes;
using SkillTreeEditor.Server.Models;
using SkillTreeEditor.Server.Options;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class MasterDataTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "master-data-editor-tests-" + Guid.NewGuid().ToString("N"));
    private readonly MasterDataService _service;
    private readonly MasterDataValidation _validation;
    private readonly MasterDataCatalog _catalog;
    private readonly MasterDataPaths _paths;
    private readonly WorkspacePaths _workspace;
    private readonly MasterDataCodec _codec = new();

    public MasterDataTests()
    {
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase"));
        Directory.CreateDirectory(Path.Combine(_root, "10_plugin"));
        Directory.CreateDirectory(Path.Combine(_root, "60_tool"));
        _workspace = new WorkspacePaths(_root);
        _paths = new(_workspace);
        var backups = new BackupService(_workspace);
        var skillTreeValidation = new ValidationService(_workspace, new SchemaCatalog(_workspace), new PluginConfigService(_workspace, backups), new MasterTagCatalog(_workspace));
        _catalog = new(_paths);
        _validation = new(_paths, _codec, _catalog, skillTreeValidation);
        _service = new(_paths, _workspace, _codec, _validation, new WorkspaceMutationGate(_workspace), backups);
    }

    [Fact]
    public async Task StatusRequirementsUsePrimaryCatalogAndValidateEquipmentAndSkill()
    {
        const string skill = "30.features.skill/v1.strike.yml";
        const string equipment = "10.features.item/20.equipment/v1.20a00001.sword.yml";
        Write("75.shared.status/v1.status_types.yml", """
            statuses:
              - { id: STRENGTH, category: PRIMARY }
              - { id: VITALITY, category: PRIMARY }
              - { id: ATTACK, category: OFFENSE }
            """);
        Write("30.features.skill/docs.skill.YAMLスキーマ定義.md", """
            | キー | 型 | 必須 | 説明 |
            |--|--|--|--|
            | requiredStatuses[] | List<Object> | × | 必要能力値 |
            | requiredStatuses[].status | String | ○ | 基本能力値 |
            | requiredStatuses[].value | Number | ○ | 必要な下限値 |
            """);
        Write("10.features.item/20.equipment/docs.equipment.YAMLスキーマ定義.md", """
            | キー | 型 | 必須 | 説明 |
            |--|--|--|--|
            | equipment[].requiredStatuses[] | List<Object> | × | 必要能力値 |
            | equipment[].requiredStatuses[].status | String | ○ | 基本能力値 |
            | equipment[].requiredStatuses[].value | Number | ○ | 必要な下限値 |
            """);

        foreach (var (category, prefix) in new[] { ("30.features.skill", ""), ("10.features.item/20.equipment", "/equipment") })
        {
            var metadata = await _catalog.GetAsync(category, default);
            Assert.Equal("必要能力値", Assert.Single(metadata.Fields, field => field.Path == prefix + "/requiredStatuses").Label);
            var primary = Assert.Single(metadata.Fields, field => field.Path == prefix + "/requiredStatuses/*/status");
            Assert.Equal(new[] { "STRENGTH", "VITALITY" }, primary.Enum!.Select(node => node!.GetValue<string>()));
        }

        const string validSkill = "schemaVersion: 1\nid: strike\nrequiredStatuses: [{ status: STRENGTH, value: 8.5 }]\n";
        Assert.True((await _validation.ValidateAsync(skill, validSkill, default)).IsValid);
        var passive = await _validation.ValidateAsync(skill, validSkill + "passive: { bindRequired: false }\n", default);
        Assert.Contains(passive.Issues, issue => issue.Code == "STATUS_REQUIREMENT_PASSIVE");

        var invalid = await _validation.ValidateAsync(equipment, """
            schemaVersion: 1
            id: 20a00001
            category: equipment
            equipment:
              requiredStatuses:
                - { status: ATTACK, value: 10 }
                - { status: STRENGTH, value: 0 }
                - { status: STRENGTH, value: 8 }
            """, default);
        Assert.Contains(invalid.Issues, issue => issue.Code == "STATUS_REQUIREMENT_PRIMARY");
        Assert.Contains(invalid.Issues, issue => issue.Code == "STATUS_REQUIREMENT_MINIMUM");
        Assert.Contains(invalid.Issues, issue => issue.Code == "STATUS_REQUIREMENT_DUPLICATE");
    }

    [Fact]
    public async Task ProgressionEquipmentValidatesAccessoryTagsAndBothLevelRequirementsBeforeSaving()
    {
        const string path = "90.shared.progression_preset/v1.test.yml";
        Write("90.shared.progression_preset/schemas/progression-preset.v1.schema.json", """{"type":"object"}""");
        Write("20.features.class/v1.mage.yml", "id: mage\nusableSkills: [\"skill:slash\"]\n");
        Write("10.features.item/20.equipment/v1.sword.yml", "id: sword\nequipment: { slot: WEAPON }\n");
        Write("10.features.item/20.equipment/v1.charm.yml", "id: charm\nequipment: { slot: ACCESSORY, tag: CHARM }\n");
        Write("10.features.item/20.equipment/v1.book.yml", """
            id: book
            equipment:
              slot: SKILLBOOK
              requiredLevel: 10
              requiredClasses: [{ classId: mage, level: 3 }]
              usableSkills: ["skill:meteor"]
            """);
        Write("30.features.skill/v1.slash.yml", "id: slash\nrequiredLevel: 1\nmaxLevel: 1\n");
        Write("30.features.skill/v1.meteor.yml", "id: meteor\nrequiredLevel: 1\nmaxLevel: 1\n");
        var raw = """
            schemaVersion: 1
            type: PROGRESSION_PRESET
            id: test
            name: Test
            classId: mage
            buildId: magic
            levels:
              - level: 1
                classLevel: 1
                nodes: []
                equipment: [{ slot: MAIN_HAND, item: 'item:sword' }]
                skills: [{ slot: 1, skill: 'skill:slash' }]
              - level: 10
                classLevel: 3
                nodes: []
                equipment:
                  - { slot: MAIN_HAND, item: 'item:sword' }
                  - { slot: SKILLBOOK, item: 'item:book' }
                  - { slot: CHARM_2, item: 'item:charm' }
                skills: [{ slot: 1, skill: 'skill:meteor' }]
            """;
        var valid = await _validation.ValidateAsync(path, raw, default);
        Assert.True(valid.IsValid, string.Join(" / ", valid.Issues.Select(issue => issue.Message)));
        var wrongSlot = await _validation.ValidateAsync(path, raw.Replace("slot: CHARM_2", "slot: RELIC_1"), default);
        Assert.Contains(wrongSlot.Issues, issue => issue.Code == "PROGRESSION_PRESET_EQUIPMENT_SLOT");
        var lowLevel = await _validation.ValidateAsync(path, raw.Replace("level: 10", "level: 9"), default);
        Assert.Contains(lowLevel.Issues, issue => issue.Code == "PROGRESSION_PRESET_EQUIPMENT_LEVEL");
        var lowClass = await _validation.ValidateAsync(path, raw.Replace("classLevel: 3", "classLevel: 2"), default);
        Assert.Contains(lowClass.Issues, issue => issue.Code == "PROGRESSION_PRESET_EQUIPMENT_CLASS_LEVEL");
        var withoutBook = raw.Replace("      - { slot: SKILLBOOK, item: 'item:book' }", "");
        var forbidden = await _validation.ValidateAsync(path, withoutBook, default);
        Assert.Contains(forbidden.Issues, issue => issue.Code == "PROGRESSION_PRESET_SKILL_PERMISSION");
        Write("35.features.skilltree/nodes/1.json", """{"nodeId":"1","effects":[{"type":"skill","skillId":"meteor"}]}""");
        var fromNode = await _validation.ValidateAsync(path, withoutBook.Replace("nodes: []", "nodes: [1]"), default);
        Assert.DoesNotContain(fromNode.Issues, issue => issue.Code == "PROGRESSION_PRESET_SKILL_PERMISSION");
        await _service.CreateAsync(new(path, raw), default);
        Assert.Contains("SKILLBOOK", (await _service.ReadAsync(path, default)).Raw);
        Assert.Contains("CHARM_2", (await _service.ReadAsync(path, default)).Raw);
    }

    [Fact]
    public async Task ProgressionPresetSavesLearnedSkillsSeparatelyFromCurrentSlotReferences()
    {
        const string path = "90.shared.progression_preset/v1.test.yml";
        var repository = new MasterDataPaths(new WorkspacePaths(WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory)));
        var schema = ProgressionPresetValidation.SchemaPath;
        Write(schema, await File.ReadAllTextAsync(repository.Resolve(schema)));
        Write("20.features.class/v1.fighter.yml", "id: fighter\nusableSkills: [slash, guard, aura, other]\n");
        Write("10.features.item/20.equipment/v1.sword.yml", "id: sword\nequipment: {slot: WEAPON}\n");
        Write("30.features.skill/v1.slash.yml", "id: slash\nmaxLevel: 3\n");
        Write("30.features.skill/v1.guard.yml", "id: guard\npassive: {}\n");
        Write("30.features.skill/v1.aura.yml", "id: aura\npassive: {bindRequired: false}\n");
        Write("30.features.skill/v1.other.yml", "id: other\n");
        Write("30.features.skill/v1.inherited.yml", "id: inherited\n");
        const string raw = """
            schemaVersion: 1
            type: PROGRESSION_PRESET
            id: test
            name: Test
            classId: fighter
            buildId: custom
            levels:
              - level: 1
                classLevel: 1
                nodes: []
                equipment: [{slot: MAIN_HAND, item: "item:sword"}]
                learnedSkills:
                  - {skill: "skill:inherited"}
                  - {skill: "skill:slash", skillLevel: 3}
                  - {skill: "skill:guard"}
                  - {skill: "skill:aura"}
                skills: [{slot: 2, skill: "skill:slash"}]
                passives: [{slot: 1, skill: "skill:guard"}]
            """;
        var metadata = await _catalog.GetAsync(ProgressionPresetValidation.Category, default);
        Assert.Contains(metadata.Fields, field => field.Path == "/levels/*/learnedSkills/*/skill" && field.Reference == "skill");
        await _service.CreateAsync(new(path, raw), default);
        var saved = await _service.ReadAsync(path, default);
        Assert.Equal("skill:inherited", saved.Content!["levels"]![0]!["learnedSkills"]![0]!["skill"]!.GetValue<string>());
        Assert.Equal(3L, saved.Content["levels"]![0]!["learnedSkills"]![1]!["skillLevel"]!.GetValue<long>());

        var unlearned = await _validation.ValidateAsync(path, raw.Replace("slot: 2, skill: \"skill:slash\"", "slot: 2, skill: \"skill:other\""), default);
        Assert.Contains(unlearned.Issues, issue => issue.Code == "PROGRESSION_PRESET_SKILL_NOT_LEARNED");
        var bindFree = await _validation.ValidateAsync(path, raw.Replace("slot: 1, skill: \"skill:guard\"", "slot: 1, skill: \"skill:aura\""), default);
        Assert.Contains(bindFree.Issues, issue => issue.Code == "PROGRESSION_PRESET_BIND_FREE_PASSIVE");
        var illegalLevel = await _validation.ValidateAsync(path, raw.Replace("slot: 2, skill: \"skill:slash\"", "slot: 2, skill: \"skill:slash\", skillLevel: 2"), default);
        Assert.Contains(illegalLevel.Issues, issue => issue.Code == "PROGRESSION_PRESET_SKILL_BINDING_CONFIGURATION");
    }

    [Fact]
    public async Task MobHeadModelIsEditableAtBothLevelsAndIncludedInFileSummaries()
    {
        const string category = "40.features.mob/enemy";
        const string path = category + "/v1.wolf.yml";

        Write("40.features.mob/docs.mob.YAMLスキーマ定義.md", """
            # Mob
            | キー | 型 | 必須 | 説明 |
            |---|---|---|---|
            | `iconModel` | String | × | 頭モデル |
            | `levels[]` | List<Map> | × | レベル別設定 |

            ### levels（レベルプロファイル）

            | キー | 型 | 必須 | 説明 |
            |---|---|---|---|
            | `levels[].iconModel` | String | × | 頭モデルの上書き |
            """);
        var pack = Directory.CreateDirectory(Path.Combine(_root, "50_resourcepack"));
        var registry = Path.Combine(pack.FullName, "gui-icons.json");
        File.WriteAllText(registry, """
            { "icons": [
              { "role": "mob_head_wolf", "base_item": "minecraft:paper" },
              { "role": "mob_head_fox", "base_item": "minecraft:paper" }
            ] }
            """);
        var raw = """
            id: wolf
            category: ENEMY
            icon: WOLF_SPAWN_EGG
            iconModel: mob_head_wolf
            levels:
              - level: 3
                iconModel: null
              - level: 1
                iconModel: mob_head_fox
              - level: 2
            """;
        Write(path, raw);

        var catalog = await _catalog.GetAsync(category, default);
        var roleFields = catalog.Fields.Where(field => field.Path is "/iconModel" or "/levels/*/iconModel").ToArray();
        Assert.Equal(2, roleFields.Length);
        Assert.All(roleFields, field =>
            Assert.Equal(new[] { "mob_head_fox", "mob_head_wolf" }, field.Enum!.Select(role => role!.GetValue<string>())));
        Assert.True((await _validation.ValidateAsync(path, raw, default)).IsValid);
        var invalid = await _validation.ValidateAsync(path, raw.Replace("mob_head_fox", "mob_head_missing"), default);
        Assert.Contains(invalid.Issues, issue => issue is { Code: "MOB_HEAD_ICON_MODEL", Path: "/levels/1/iconModel" });

        var file = Assert.Single(await _service.ListAsync(category, null, default));
        Assert.Equal("WOLF_SPAWN_EGG", file.Icon);
        Assert.Equal("mob_head_fox", file.IconModel);

        File.Delete(registry);
        Assert.True((await _validation.ValidateAsync(path, raw, default)).IsValid);
        var malformedRole = await _validation.ValidateAsync(path, raw.Replace("mob_head_wolf", "unrelated"), default);
        Assert.Contains(malformedRole.Issues, issue => issue is { Code: "MOB_HEAD_ICON_MODEL", Path: "/iconModel" });
    }

    [Fact]
    public async Task NpcSummaryListsSkinSeparatelyFromTheMaterialIcon()
    {
        Write("40.features.mob/npc/v1.merchant.yml", """
            id: merchant
            category: NPC
            entityType: PLAYER
            icon: CHEST
            skin:
              texture: npc-texture
              signature: npc-signature
            """);
        Write("40.features.mob/npc/v1.guide.yml", "id: guide\ncategory: NPC\nentityType: VILLAGER\n");
        Write("40.features.mob/enemy/v1.wolf.yml", "id: wolf\ncategory: ENEMY\nskin:\n  texture: enemy-texture\n");

        var files = await _service.ListAsync("40.features.mob", null, default);
        var npc = Assert.Single(files, file => file.Id == "merchant");
        Assert.Equal("CHEST", npc.Icon);
        Assert.Null(npc.IconTexture);
        Assert.Equal("npc-texture", npc.SkinTexture);
        Assert.All(files.Where(file => file.Id != "merchant"), file => Assert.Null(file.SkinTexture));
    }

    [Fact]
    public async Task GatheringSpawnersUseTheSavedBukkitPathAndReadCurrentCoordinates()
    {
        const string file = "gathering_spawners.yml";
        Write("60.features.world/v1.verdia.yml", "id: verdia\nbaseWorldPath: plugins/AstralRecord/worlds/overworld/verdia\n");
        Write("60.features.world/v1.other.yml", "id: other\nbaseWorldPath: plugins/AstralRecord/worlds/other/verdia\n");
        await File.WriteAllTextAsync(Path.Combine(_root, file), """
            spawners:
            - id: flora
              world: plugins/AstralRecord/worlds/overworld/verdia
              x: -418
              y: 13
              z: -579
            - id: mining
              world: verdia
              x: 12
              y: -4
              z: 0
            - id: other_flora
              world: plugins/AstralRecord/worlds/other/verdia
              x: 0
              y: 64
              z: 0
            """);
        var spawners = CreateGatheringPlacementService(file);
        Assert.Equal(new GatheringSpawnerMarker[] { new("flora", -418, 13, -579), new("mining", 12, -4, 0) },
            await spawners.ListAsync("verdia", CancellationToken.None));
        Assert.Equal("other_flora", Assert.Single(await spawners.ListAsync("other", CancellationToken.None)).Id);
        Assert.Empty(await spawners.ListAsync("unknown", CancellationToken.None));

        await File.WriteAllTextAsync(Path.Combine(_root, file), "spawners: []");
        Assert.Empty(await spawners.ListAsync("verdia", CancellationToken.None));
    }

    [Fact]
    public async Task GatheringSpawnersDistinguishMissingFilesAndInvalidCoordinatesFromAnEmptyWorld()
    {
        const string file = "gathering_spawners.yml";
        Write("60.features.world/v1.verdia.yml", "id: verdia\n");
        await Assert.ThrowsAsync<FileNotFoundException>(() => CreateGatheringPlacementService(null).ListAsync("verdia", CancellationToken.None));
        var spawners = CreateGatheringPlacementService(file);
        await Assert.ThrowsAsync<FileNotFoundException>(() => spawners.ListAsync("verdia", CancellationToken.None));
        await File.WriteAllTextAsync(Path.Combine(_root, file), """
            spawners:
            - { id: flora, world: verdia, x: 12.5, y: 6, z: 1 }
            """);
        await Assert.ThrowsAsync<InvalidOperationException>(() => spawners.ListAsync("verdia", CancellationToken.None));
    }

    private GatheringSpawnerPlacementService CreateGatheringPlacementService(string? path) =>
        new(Microsoft.Extensions.Options.Options.Create(new EditorOptions { GatheringSpawnerLocationsPath = path }), _workspace, _codec, _service);

    [Fact]
    public async Task SpawnerListUsesEverySummonedMobJapaneseNameAndLevel()
    {
        Write("40.features.mob/enemy/v1.wolf.yml", "id: wolf\nname: '&c森林狼'\n");
        Write("40.features.mob/enemy/v1.bear.yml", "id: bear\nname: '&6森熊'\n");
        Write("41.features.mob.spawner/v1.forest.yml", "id: forest\nspawnMobs:\n  - mobId: mob:wolf\n    level: 12\n  - mobId: mob:bear\n    level: 15\n");
        var item = Assert.Single(await _service.ListAsync("41.features.mob.spawner", "森林狼", CancellationToken.None));
        Assert.Equal("&c森林狼 Lv.12 / &6森熊 Lv.15", item.Name);
        Assert.Equal("forest", item.Id);
    }

    [Fact]
    public async Task SpawnerGroundMaterialsAreOptionalAndRequireValidSolidBlockNames()
    {
        const string category = "41.features.mob.spawner";
        const string path = category + "/v1.test.yml";
        Write(category + "/docs.spawner.YAMLスキーマ定義.md", """
            | キー | 型 | 必須 | 説明 |
            | --- | --- | --- | --- |
            | spawnGroundMaterials | List<String> | × | 出現候補の真下に許可するブロック |
            """);
        var field = Assert.Single((await _catalog.GetAsync(category, default)).Fields);
        Assert.Equal("/spawnGroundMaterials", field.Path);
        Assert.Equal("List<String>", field.Type);

        foreach (var source in new[] { "", "spawnGroundMaterials: []", "spawnGroundMaterials: [GRASS_BLOCK, MOSS_BLOCK, minecraft:stone, CHAIN]" })
            Assert.True((await _validation.ValidateAsync(path, "id: test\n" + source, default)).IsValid);

        var invalid = await _validation.ValidateAsync(path, "id: test\nspawnGroundMaterials: [GRASS_BLOCK, 1, '', DIAMOND_SWORD, NOT_A_MATERIAL, OAK_LEAVES]\n", default);
        Assert.False(invalid.IsValid);
        var invalidShape = await _validation.ValidateAsync(path, "id: test\nspawnGroundMaterials: GRASS_BLOCK\n", default);
        Assert.Contains(invalidShape.Issues, issue => issue.Path == "/spawnGroundMaterials" && issue.Code == "FIELD_TYPE");
        Assert.Equal(Enumerable.Range(1, 5).Select(index => $"/spawnGroundMaterials/{index}"),
            invalid.Issues.Where(issue => issue.Code == "SPAWNER_GROUND_MATERIAL").Select(issue => issue.Path));
    }

    [Fact]
    public async Task SpawnerTimeOfDayIsOptionalAndValidatesOnlyDocumentedChoices()
    {
        const string category = "41.features.mob.spawner";
        const string path = category + "/v1.test.yml";
        Write(category + "/docs.spawner.YAMLスキーマ定義.md", """
            | キー | 型 | 必須 | デフォルト | 説明 |
            | --- | --- | --- | --- | --- |
            | `spawnMobs[].timeOfDay` | String | × | 終日 | モブ別の出現時間帯 |
            """);
        var field = Assert.Single((await _catalog.GetAsync(category, default)).Fields);
        Assert.Equal("/spawnMobs/*/timeOfDay", field.Path);
        Assert.False(field.Required);
        Assert.Equal(new[] { "DAY", "NIGHT" }, field.Enum!.Select(value => value!.GetValue<string>()));

        const string original = "id: test\nspawnMobs: [{}]\n";
        Write(path, original);
        var document = await _service.ReadAsync(path, default);
        Assert.True((await _validation.ValidateAsync(path, original, default)).IsValid);
        const string timeField = "id: test\nspawnMobs:\n  - timeOfDay: ";
        var saved = await _service.SaveAsync(new(path, timeField + "NIGHT\n", document.Revision), default);
        Assert.Equal("NIGHT", saved.Content!["spawnMobs"]![0]!["timeOfDay"]!.GetValue<string>());

        foreach (var invalidValue in new[] { "EVENING", "day", "null" })
        {
            var invalid = await _validation.ValidateAsync(path, timeField + invalidValue + "\n", default);
            Assert.Contains(invalid.Issues, issue => issue.Path == "/spawnMobs/0/timeOfDay" && issue.Code == "SPAWNER_TIME_OF_DAY");
        }
    }

    [Fact]
    public async Task WorldDaylightCycleUsesAnOptionalBooleanFromTheSchemaDocument()
    {
        const string category = "60.features.world";
        const string path = category + "/v1.test.yml";
        Write(category + "/docs.world.YAMLスキーマ定義.md", """
            ```yaml
            daylightCycleEnabled: boolean
            ```
            | Key | Required | Description |
            | --- | --- | --- |
            | `daylightCycleEnabled` | no | 昼夜サイクル |
            """);
        var field = Assert.Single((await _catalog.GetAsync(category, default)).Fields);
        Assert.Equal("/daylightCycleEnabled", field.Path);
        Assert.Equal("Boolean", field.Type);
        Assert.False(field.Required);
        Assert.True((await _validation.ValidateAsync(path, "id: test\n", default)).IsValid);
        Assert.True((await _validation.ValidateAsync(path, "id: test\ndaylightCycleEnabled: true\n", default)).IsValid);
        foreach (var invalidValue in new[] { "'true'", "null" })
        {
            var invalid = await _validation.ValidateAsync(path, $"id: test\ndaylightCycleEnabled: {invalidValue}\n", default);
            Assert.Contains(invalid.Issues, issue => issue.Path == "/daylightCycleEnabled" && issue.Code == "FIELD_TYPE");
        }
    }

    [Fact]
    public async Task CatalogDistinguishesSpawnerFoldersAndListsResourcePackIconMetadata()
    {
        Write("41.features.mob.spawner/v1.forest.yml", "id: forest\n");
        Write("43.features.gathering.spawner/v1.ore.yml", "id: ore\n");
        Write("10.features.item/10.material/v1.10a00003.windleaf_sprig.yml",
            "id: 10a00003\nicon: FERN\ncustomModelData: 230003\n");
        Write("42.features.gathering/mining/v1.ore.yml", "id: ore\ndisplayBlock: COPPER_ORE\n");
        Write("config.yml", "referenceResolver:\n  - prefix: 'item:'\n    database: item\n    aliases: [im]\n");

        var catalog = await _catalog.ReadAsync(_root, CancellationToken.None);
        var categories = catalog.Categories;
        Assert.Equal("モブスポナー", categories.Single(category => category.Id == "41.features.mob.spawner").Label);
        Assert.Equal("ギャザリング用スポナー", categories.Single(category => category.Id == "43.features.gathering.spawner").Label);
        Assert.Equal("item", catalog.ReferencePrefixes!["im"]);

        var item = Assert.Single(await _service.ListAsync("10.features.item", null, CancellationToken.None));
        Assert.Equal("FERN", item.Icon);
        Assert.Equal(230003, item.CustomModelData);
        var gathering = Assert.Single(await _service.ListAsync("42.features.gathering", null, CancellationToken.None));
        Assert.Equal("COPPER_ORE", gathering.Icon);
        Assert.Null(gathering.CustomModelData);
    }

    [Fact]
    public async Task SpawnerListReplacesEmbeddedMobBaseLevelWithActualSpawnLevels()
    {
        Write("40.features.mob/enemy/v1.hunter.yml", "id: hunter\nname: '&2下草の狩人 Lv.15'\n");
        Write("40.features.mob/enemy/v1.fox.yml", "id: fox\nname: '&aコケギツネ Lv.24'\n");
        Write("41.features.mob.spawner/v1.grass.yml", "id: grass\nspawnMobs:\n  - mobId: mob:hunter\n    level: 21\n  - mobId: mob:hunter\n    level: 24\n  - mobId: mob:fox\n    level: 33\n");

        var item = Assert.Single(await _service.ListAsync("41.features.mob.spawner", "コケギツネ", CancellationToken.None));
        Assert.Equal("&2下草の狩人 Lv.21 / &2下草の狩人 Lv.24 / &aコケギツネ Lv.33", item.Name);
        Assert.DoesNotContain("Lv.15 Lv.21", item.Name);
        Assert.DoesNotContain("Lv.24 Lv.33", item.Name);
    }

    [Fact]
    public async Task MobDefenseEligibilityUsesDocumentedBooleanAndEnemyOnlyRule()
    {
        const string path = "40.features.mob/enemy/v1.test.yml";
        Write("40.features.mob/docs.mob.YAMLスキーマ定義.md", "| キー | 型 | 必須 | デフォルト | 説明 |\n|:--|:--|:--:|:--|:--|\n| `defenseEligible` | Boolean | × | false | 防衛戦への参加を許可 |\n");

        var metadata = await _catalog.GetAsync("40.features.mob/enemy", CancellationToken.None);
        Assert.Contains(metadata.Fields, field => field.Path == "/defenseEligible" && field.Type == "Boolean");

        var valid = await _validation.ValidateAsync(path, "id: test\ncategory: ENEMY\ndefenseEligible: true\n", CancellationToken.None);
        Assert.True(valid.IsValid);
        var wrongType = await _validation.ValidateAsync(path, "id: test\ncategory: ENEMY\ndefenseEligible: 'true'\n", CancellationToken.None);
        Assert.Contains(wrongType.Issues, issue => issue.Code == "FIELD_TYPE" && issue.Path == "/defenseEligible");
        var wrongCategory = await _validation.ValidateAsync("40.features.mob/boss/v1.test.yml", "id: test\ncategory: BOSS\ndefenseEligible: true\n", CancellationToken.None);
        Assert.Contains(wrongCategory.Issues, issue => issue.Code == "MOB_DEFENSE_CATEGORY");
        var levelOverride = await _validation.ValidateAsync(path, "id: test\ncategory: ENEMY\nlevels:\n  - level: 2\n    defenseEligible: true\n", CancellationToken.None);
        Assert.Contains(levelOverride.Issues, issue => issue.Code == "MOB_DEFENSE_LEVEL_OVERRIDE");
    }

    [Fact]
    public async Task OptionalWorldConsumptionBooleanSupportsExistingAndUpdatedDocuments()
    {
        const string category = "60.features.world";
        const string path = category + "/v1.test.yml";
        Write(category + "/docs.world.YAMLスキーマ定義.md", """
            # World
            ```yaml
            id: string
            consumeRequiredItem: boolean
            ```
            | Key | Required | Description |
            |---|---|---|
            | `id` | yes | ワールドID |
            | `consumeRequiredItem` | no | 省略時は消費しない |
            """);
        const string original = "# preserved\nid: test\nfutureField: retained\n";
        Write(path, original);

        var metadata = await _catalog.GetAsync(category, CancellationToken.None);
        var field = Assert.Single(metadata.Fields, field => field.Path == "/consumeRequiredItem");
        Assert.Equal("Boolean", field.Type);
        Assert.Equal("転送時に必要アイテムを消費", field.Label);
        Assert.False(field.Required);
        Assert.True((await _validation.ValidateAsync(path, original, CancellationToken.None)).IsValid);
        var invalid = await _validation.ValidateAsync(path, original + "consumeRequiredItem: 'true'\n", CancellationToken.None);
        Assert.Contains(invalid.Issues, issue => issue.Code == "FIELD_TYPE" && issue.Path == "/consumeRequiredItem");

        var document = await _service.ReadAsync(path, CancellationToken.None);
        foreach (var value in new[] { true, false })
        {
            var raw = original + "consumeRequiredItem: " + value.ToString().ToLowerInvariant() + "\n";
            document = await _service.SaveAsync(new(path, raw, document.Revision), CancellationToken.None);
            Assert.Equal(value, document.Content!["consumeRequiredItem"]!.GetValue<bool>());
            Assert.Equal(raw, document.Raw);
        }
    }

    [Fact]
    public async Task WorldRefRejectsMissingTargetWithoutTreatingDescriptiveTextAsReference()
    {
        Write("config.yml", "referenceResolver:\n  - prefix: 'world:'\n    database: world\n    aliases: [wd]\n");
        Write("60.features.world/v1.existing.yml", "id: existing\n");
        var missing = await _validation.ValidateAsync("test/dungeon.yml",
            "id: dungeon\nentry:\n  worldRef: wd:missing\n", CancellationToken.None);
        Assert.Contains(missing.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND" && issue.Path == "/entry/worldRef");
        var existing = await _validation.ValidateAsync("test/dungeon.yml",
            "id: dungeon\nentry:\n  worldRef: world:existing\ndescription: world:missing\n", CancellationToken.None);
        Assert.True(existing.IsValid);
    }

    [Fact]
    public async Task UnrelatedStructureIdentityDoesNotBlockWorldDeletion()
    {
        const string world = "60.features.world/v1.main.yml";
        Write(world, "id: main\n");
        Write("35.features.skilltree/structures/main.json", "{\"structureId\":\"main\"}");
        Assert.Empty(await _service.ReferencesAsync(world, CancellationToken.None));
        var document = await _service.ReadAsync(world, CancellationToken.None);
        await _service.DeleteAsync(world, document.Revision, CancellationToken.None);
        Assert.False(File.Exists(_paths.Resolve(world)));
    }

    [Fact]
    public async Task BareWorldReferencesOnlyIncludeTypedValuesAndReferenceMaps()
    {
        const string world = "60.features.world/v1.main.yml";
        Write(world, "id: main\n");
        Write("test/consumer.yml", "structureId: main\nworldId:\n  ref: main\n  metadata:\n    sourceId: main\nworldIds: [main]\n");
        var references = await _service.ReferencesAsync(world, CancellationToken.None);
        Assert.Equal(new[] { "/worldId/ref", "/worldIds/0" }, references.Select(reference => reference.Pointer));
        var document = await _service.ReadAsync(world, CancellationToken.None);
        await Assert.ThrowsAsync<InvalidOperationException>(() => _service.DeleteAsync(world, document.Revision, CancellationToken.None));
    }

    [Fact]
    public async Task RawSavePreservesCommentsUnknownFieldsAndCreatesBackupOnlyOnChange()
    {
        const string path = "30.features.skill/custom/v1.alpha.yml";
        const string original = "# design:\r\n#   motif: custom\r\nid: alpha # identity\r\nparams:\r\n  CustomRPCName: 17\r\n";
        Write(path, original);
        var document = await _service.ReadAsync(path, CancellationToken.None);
        var updated = original.Replace("17", "18", StringComparison.Ordinal);
        var saved = await _service.SaveAsync(new(path, updated, document.Revision), CancellationToken.None);
        await _service.SaveAsync(new(path, updated, saved.Revision), CancellationToken.None);

        Assert.Equal(updated, saved.Raw);
        var backup = Assert.Single(Directory.GetFiles(Path.Combine(_root, "60_tool", "master-data-editor", ".backups", "master-data")));
        Assert.Equal(original, await File.ReadAllTextAsync(backup));
        Assert.NotEqual(document.Revision, saved.Revision);
    }

    [Fact]
    public async Task SaveRoundTripPreservesEquipmentRandomUnknownKeyAndComments()
    {
        const string path = "test/random-equipment.yml";
        const string original = "# item comment\nequipment:\n  stats:\n    - status: FIRE_DAMAGE_INCREASE\n      value: 5 # base\n      customNote: keep\n";
        Write(path, original);
        var document = await _service.ReadAsync(path, CancellationToken.None);
        var content = _codec.Parse(path, document.Raw).Content!;
        content["equipment"]!["stats"]![0]!["random"] = JsonNode.Parse("""{"offsetMin":-2,"offsetMax":3,"step":0.5,"zeroChance":0.2}""");
        var rendered = _codec.Render(new(path, content, document.Raw));

        var saved = await _service.SaveAsync(new(path, rendered.Raw, document.Revision), CancellationToken.None);
        var reloaded = await _service.ReadAsync(path, CancellationToken.None);

        Assert.Equal(saved.Raw, reloaded.Raw);
        Assert.True(JsonNode.DeepEquals(content, reloaded.Content));
        Assert.Equal("keep", reloaded.Content!["equipment"]!["stats"]![0]!["customNote"]!.GetValue<string>());
        Assert.Contains("# item comment", reloaded.Raw);
        Assert.Contains("# base", reloaded.Raw);
    }

    [Fact]
    public void CodecDoesNotSilentlyTurnDecimalUnderflowIntoZero()
    {
        var content = _codec.Parse("test.yml", "value: 1e-100\nzero: 0e-100\n").Content!;

        Assert.Equal("1e-100", content["value"]!.ToString());
        Assert.Equal(0m, content["zero"]!.GetValue<decimal>());
    }

    [Theory]
    [InlineData("65.features.dungeon/v1.ruins.yml", "id: ruins\ndisplayName: 遺跡\nname: internal\ntitle: caption\n", "遺跡")]
    [InlineData("60.features.world/v1.central.yml", "id: central\ndisplayName: 星影の街\n", "星影の街")]
    [InlineData("05.features.mail/v1.welcome.yml", "id: welcome\ntitle: 初ログインの贈り物\n", "初ログインの贈り物")]
    [InlineData("09.features.guide/v1.guide.yml", "id: guide\ntitle: 初めてのダンジョン\n", "初めてのダンジョン")]
    [InlineData("40.features.mob/v1.npc.yml", "id: npc\nname: 錬金術師\ntitle: 植物調合\n", "錬金術師")]
    [InlineData("80.shared.loot/table/v1.dungeon.yml", "# design:\r\n#   motif: \"冒険 / ダンジョン共通報酬\"\r\nid: dungeon\r\n", "冒険 / ダンジョン共通報酬")]
    [InlineData("80.shared.loot/table/v1.named.yml", "# design:\n#   motif: \"分類 / 説明\"\nid: named\ndisplayName: 共通報酬\n", "共通報酬")]
    [InlineData("test/v1.blank.yml", "id: blank\ndisplayName: ' '\nname: 名称\n", "名称")]
    [InlineData("test/v1.invalid.yml", "id: invalid\ndisplayName: {value: x}\nname: ''\ntitle: 題名\n", "題名")]
    public async Task ListAndCandidatesResolveJapaneseDisplayNamesWithoutChangingIdentity(string path, string raw, string name)
    {
        Write(path, raw);
        var summary = Assert.Single(await _service.ListAsync(null, name, CancellationToken.None));
        var candidate = Assert.Single(await _service.CandidatesAsync(CancellationToken.None));
        Assert.Equal(name, summary.Name);
        Assert.Equal(name, candidate.Label);
        Assert.Equal(summary.Id, candidate.Value);
        Assert.Equal(path, candidate.Path);
        Assert.Equal("/id", candidate.Pointer);
        Assert.Equal(raw, (await _service.ReadAsync(path, CancellationToken.None)).Raw);
    }

    [Fact]
    public async Task ProgressionPresetSaveValidatesAndPreservesCompletedGuideReferences()
    {
        const string path = "90.shared.progression_preset/v1.guide_progress.yml";
        const string guidePath = "09.features.guide/v3.first.yml";
        const string raw = """
            schemaVersion: 1
            type: PROGRESSION_PRESET
            id: guide_progress
            name: 達成済みガイド
            classId: adventurer
            buildId: first
            levels:
              - level: 1
                classLevel: 1
                nodes: []
                equipment: [{slot: MAIN_HAND, item: "item:sword"}]
                skills: [{slot: 1, skill: "skill:slash"}]
            """;
        var repository = new MasterDataPaths(new WorkspacePaths(WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory)));
        var schema = ProgressionPresetValidation.SchemaPath;
        Write(schema, await File.ReadAllTextAsync(repository.Resolve(schema)));
        Write("20.features.class/v1.adventurer.yml", "id: adventurer\nusableSkills: [slash]\n");
        Write("10.features.item/20.equipment/v1.sword.yml", "id: sword\nequipment: {slot: WEAPON}\n");
        Write("30.features.skill/v1.slash.yml", "id: slash\n");
        Write(guidePath, "id: first\ntitle: 第1章\n");
        Write(path, raw);

        var metadata = await _catalog.GetAsync(ProgressionPresetValidation.Category, default);
        Assert.Contains(metadata.Fields, field => field.Path == "/levels/*/completedGuideIds" && field.Reference == "guide");
        var source = await _service.ReadAsync(path, default);
        var guide = await _service.ReadAsync(guidePath, default);
        var edited = source.Content!.DeepClone();
        edited["levels"]![0]!["completedGuideIds"] = new JsonArray("first");
        var rendered = _codec.Render(new(path, edited, source.Raw));
        var saved = await _service.SaveAsync(new(path, rendered.Raw, source.Revision), default);
        Assert.Equal("first", saved.Content!["levels"]![0]!["completedGuideIds"]![0]!.GetValue<string>());
        Assert.Equal("/levels/0/completedGuideIds/0", Assert.Single(await _service.ReferencesAsync(guidePath, default)).Pointer);
        await Assert.ThrowsAsync<InvalidOperationException>(() => _service.DeleteAsync(guidePath, guide.Revision, default));

        var missing = await _validation.ValidateAsync(path, raw + "\n    completedGuideIds: [missing]\n", default);
        Assert.Contains(missing.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND" && issue.Path == "/levels/0/completedGuideIds/0");
        foreach (var invalid in new[] { "first", "[first, first]", "[1]" })
        {
            var report = await _validation.ValidateAsync(path, raw + "\n    completedGuideIds: " + invalid + "\n", default);
            Assert.Contains(report.Issues, issue => issue.Code == "JSON_SCHEMA");
        }
    }

    [Fact]
    public async Task ReferencesUseTheJapaneseNameOfTheReferringDocument()
    {
        const string world = "60.features.world/v1.greenfields.yml";
        Write(world, "id: greenfields\ndisplayName: ミズガルズの緑野\n");
        Write("65.features.dungeon/v1.ruins.yml", "id: ruins\ndisplayName: アルダ始まりの遺跡\nentry:\n  worldRef: world:greenfields\n");
        var reference = Assert.Single(await _service.ReferencesAsync(world, CancellationToken.None));
        Assert.Equal("アルダ始まりの遺跡", reference.Label);
        Assert.Equal("world:greenfields", reference.Value);
        Assert.Equal("/entry/worldRef", reference.Pointer);
    }

    [Fact]
    public async Task StaleRevisionCannotOverwriteOrDeleteExternalEdit()
    {
        const string path = "test/v1.data.yml";
        Write(path, "id: sample\nname: old\n");
        var original = await _service.ReadAsync(path, CancellationToken.None);
        Write(path, "id: sample\nname: external\n");

        await Assert.ThrowsAsync<InvalidOperationException>(() => _service.SaveAsync(new(path, "id: sample\nname: replacement\n", original.Revision), CancellationToken.None));
        await Assert.ThrowsAsync<InvalidOperationException>(() => _service.DeleteAsync(path, original.Revision, CancellationToken.None));
        Assert.Contains("external", await File.ReadAllTextAsync(_paths.Resolve(path)));
    }

    [Fact]
    public async Task ConcurrentSavesWithSameRevisionHaveOneWinner()
    {
        const string path = "test/v1.data.yml";
        Write(path, "id: sample\nname: initial\n");
        var original = await _service.ReadAsync(path, CancellationToken.None);
        var results = await Task.WhenAll(Enumerable.Range(0, 8).Select(async index =>
        {
            try { await _service.SaveAsync(new(path, $"id: sample\nname: value{index}\n", original.Revision), CancellationToken.None); return true; }
            catch (InvalidOperationException) { return false; }
        }));
        Assert.Single(results, value => value);
    }

    [Theory]
    [InlineData("../external.yml")]
    [InlineData("test/../../external.yml")]
    [InlineData("C:/external.yml")]
    [InlineData("test\\external.yml")]
    [InlineData("test/data.yml:stream")]
    [InlineData("test/data.yml.")]
    public void RejectsUnsafePaths(string path) => Assert.ThrowsAny<ArgumentException>(() => _paths.Resolve(path));

    [Fact]
    public void ParserRejectsDuplicateKeysAndPreservesStringTypes()
    {
        Assert.NotEmpty(_codec.Parse("test.yml", "name: first\nname: second\n").Issues);
        Assert.NotEmpty(_codec.Parse("test.json", "{\"name\":1,\"name\":2}").Issues);
        var content = _codec.Parse("test.yml", "plain: true\nquoted: \"true\"\nnumber: 12\ntext: '12'\n").Content!;
        Assert.True(content["plain"]!.GetValue<bool>());
        Assert.Equal("true", content["quoted"]!.GetValue<string>());
        Assert.Equal(12, content["number"]!.GetValue<long>());
        Assert.Equal("12", content["text"]!.GetValue<string>());
    }

    [Fact]
    public void ScalarFormEditsPreserveInlineCommentsOrderAndCrlf()
    {
        const string raw = "# design:\r\n#   motif: test\r\nid: alpha # identity\r\nparams:\r\n  RPCName: 2 # custom\r\n  untouched: \"raw#value\"\r\n";
        var content = _codec.Parse("sample.yml", raw).Content!;
        content["params"]!["RPCName"] = 3;
        var rendered = _codec.Render(new("sample.yml", content, raw));
        Assert.True(rendered.CommentsPreserved);
        Assert.Empty(rendered.Warnings);
        Assert.Equal(raw.Replace("RPCName: 2", "RPCName: 3", StringComparison.Ordinal), rendered.Raw);
    }

    [Fact]
    public void StructuralFormEditsKeepCommentsAndReportRelocation()
    {
        const string raw = "# design comment\nparams:\n  value: 2 # inline comment\n";
        var content = _codec.Parse("sample.yml", raw).Content!;
        content["params"]!["added"] = "new";
        var rendered = _codec.Render(new("sample.yml", content, raw));
        Assert.False(rendered.CommentsPreserved);
        Assert.NotEmpty(rendered.Warnings);
        Assert.Contains("design comment", rendered.Raw);
        Assert.Contains("inline comment", rendered.Raw);
        Assert.True(JsonNode.DeepEquals(content, _codec.Parse("sample.yml", rendered.Raw).Content));
    }

    [Fact]
    public async Task RuneMaxSlotsMetadataAcceptsFixedIntegerAndRandomRangeWrapper()
    {
        Write("10.features.item/docs.item.YAMLスキーマ定義.md", """
            # ITEM
            | キー | 型 | 必須 | 説明 |
            |:--|:--|:--|:--|
            | `name` | String | ○ | 表示名 |
            """);
        Write("10.features.item/20.equipment/docs.equipment.YAMLスキーマ定義.md", """
            # EQUIPMENT
            | キー | 型 | 必須 | 説明 |
            |:--|:--|:--|:--|
            | `equipment[].rune` | Object | × | ルーン設定 |
            | `equipment[].rune.maxSlots` | Integer / Object | × | 固定値またはランダム範囲 |
            | `equipment[].rune.maxSlots.random` | String | × | 範囲文字列 |
            """);
        var category = await _catalog.GetAsync("10.features.item/20.equipment", CancellationToken.None);
        Assert.Contains(category.Fields, field => field.Path == "/equipment/rune/maxSlots" && field.Type == "Integer / Object");
        Assert.Contains(category.Fields, field => field.Path == "/equipment/rune/maxSlots/random" && field.Type == "String");

        const string path = "10.features.item/20.equipment/v1.20a00001.rune_slots.yml";
        const string fixedValue = """
            schemaVersion: 1
            id: 20a00001
            category: equipment
            name: test
            equipment:
              rune:
                maxSlots: 2
            """;
        const string randomRange = """
            schemaVersion: 1
            id: 20a00001
            category: equipment
            name: test
            equipment:
              rune:
                maxSlots:
                  random: "0~1"
            """;
        const string scalarRange = """
            schemaVersion: 1
            id: 20a00001
            category: equipment
            name: test
            equipment:
              rune:
                maxSlots: "0~1"
            """;

        Assert.True((await _validation.ValidateAsync(path, fixedValue, CancellationToken.None)).IsValid);
        Assert.True((await _validation.ValidateAsync(path, randomRange, CancellationToken.None)).IsValid);
        var invalid = await _validation.ValidateAsync(path, scalarRange, CancellationToken.None);
        Assert.Contains(invalid.Issues, issue => issue.Code == "FIELD_TYPE" && issue.Path == "/equipment/rune/maxSlots");
    }

    [Fact]
    public async Task CatalogCombinesItemCommonAndSubtypeAndAdaptsHistoricalMapPaths()
    {
        Write("10.features.item/docs.item.YAMLスキーマ定義.md", "# ITEM\n| キー | 型 | 必須 | 説明 |\n|:--|:--|:--|:--|\n| `name` | String | ○ | 表示名 |\n");
        Write("10.features.item/20.equipment/docs.equipment.YAMLスキーマ定義.md", "# EQUIPMENT\n| キー | 型 | 必須 | 説明 |\n|:--|:--|:--|:--|\n| `equipment[].slot` | String | ○ | 装備スロット |\n| `equipment[].stats[]` | List | × | 補正 |\n| `equipment[].stats[].status` | String | ○ | status ID |\n");
        var category = await _catalog.GetAsync("10.features.item/20.equipment", CancellationToken.None);
        Assert.Equal(2, category.Documents.Count);
        Assert.Contains(category.Fields, field => field.Path == "/name" && field.Required);
        Assert.Contains(category.Fields, field => field.Path == "/equipment/slot");
        Assert.Contains(category.Fields, field => field.Path == "/equipment/stats" && field.Type == "List");
        Assert.Contains(category.Fields, field => field.Path == "/equipment/stats/*/status" && field.Reference == "status");
    }

    [Fact]
    public async Task ItemTagLabelsUseTheCommonSchemaAndRoundTripThroughTheEditor()
    {
        Write("10.features.item/docs.item.YAMLスキーマ定義.md",
            "# ITEM\n| キー | 型 | 必須 | 説明 |\n|:--|:--|:--|:--|\n| `tags` | List<String> | × | アイテムの表示タグ |\n");
        Write("76.shared.tag/v1.tags.yml", """
            schemaVersion: 1
            categories: [{ id: GROUP }]
            targets: [{ id: ITEM }, { id: EQUIPMENT }]
            tags:
              - { id: orb, displayName: オーブ, description: オーブ。, category: GROUP, appliesTo: [ITEM] }
              - { id: repair, displayName: 修復, description: 耐久値を回復。, category: GROUP, appliesTo: [ITEM] }
              - { id: SWORD, displayName: 剣, description: 武器。, category: GROUP, appliesTo: [EQUIPMENT] }
            """);
        const string path = "10.features.item/40.orb/v1.40a00001.example.yml";
        const string raw = "schemaVersion: 1\nid: 40a00001\ncategory: orb\nname: 試験球\n";
        Write(path, raw);
        var category = await _catalog.GetAsync("10.features.item/40.orb", CancellationToken.None);
        var field = Assert.Single(category.Fields, candidate => candidate.Path == "/tags");
        Assert.False(field.Required);
        Assert.Equal("tag", field.Reference);
        var itemTag = Assert.Single(category.Fields, candidate => candidate.Path == "/tags/*");
        Assert.Equal(["orb", "repair"], itemTag.Enum!.Select(value => value!.GetValue<string>()).ToArray());
        Assert.Equal("List<String>", field.Type);
        Assert.True((await _validation.ValidateAsync(path, raw, CancellationToken.None)).IsValid);

        var original = await _service.ReadAsync(path, CancellationToken.None);
        var saved = await _service.SaveAsync(new(path, raw + "tags: [orb, repair]\n", original.Revision), CancellationToken.None);
        Assert.Equal("repair", saved.Content!["tags"]![1]!.GetValue<string>());
        var invalid = await _validation.ValidateAsync(path, raw + "tags: [SWORD]\n", CancellationToken.None);
        Assert.Contains(invalid.Issues, issue => issue.Path == "/tags/0" && issue.Code == "ITEM_TAG");
    }

    [Fact]
    public async Task OrbGoldAndIconGlintFieldsUseDocumentedBooleanTypesAndEffectRestriction()
    {
        Write("10.features.item/docs.item.YAMLスキーマ定義.md", "# ITEM\n| キー | 型 | 必須 | デフォルト | 説明 |\n|:--|:--|:--|:--|:--|\n| `iconGlint` | Boolean | × | false | アイコンだけを光らせる |\n");
        Write("10.features.item/40.orb/docs.orb.YAMLスキーマ定義.md", "# ORB\n## `orb.effect`\n| キー | 型 | 必須 | デフォルト | 説明 |\n|:--|:--|:--|:--|:--|\n| `chargeSaleValue` | Boolean | × | false | 売却額分のGoldを消費 |\n| `rankBasis` | String | × | TARGET | CURRENT / TARGET |\n");
        const string path = "10.features.item/40.orb/v1.40a00001.sample.yml";
        var category = await _catalog.GetAsync("10.features.item/40.orb", CancellationToken.None);
        Assert.Contains(category.Fields, field => field.Path == "/iconGlint" && field.Type == "Boolean"
            && field.Label == "アイコンのエンチャントエフェクト" && field.Default == "false");
        Assert.Contains(category.Fields, field => field.Path == "/orb/effect/chargeSaleValue" && field.Type == "Boolean"
            && field.Label == "売却額分のGoldを消費" && field.Default == "false");
        Assert.Contains(category.Fields, field => field.Path == "/orb/effect/rankBasis" && field.Type == "String"
            && field.Label == "状態変化のランク判定基準" && field.Default == "TARGET"
            && field.Enum is { Count: 2 } && field.Enum[0]?.ToString() == "CURRENT" && field.Enum[1]?.ToString() == "TARGET");

        const string raw = "id: 40a00001\ncategory: orb\niconGlint: true\nsaleValue: 100\norb:\n  effect:\n    type: ENHANCE\n    chargeSaleValue: true\n";
        Write(path, raw);
        Assert.True((await _validation.ValidateAsync(path, raw, CancellationToken.None)).IsValid);
        var edited = raw.Replace("iconGlint: true", "iconGlint: false", StringComparison.Ordinal);
        var original = await _service.ReadAsync(path, CancellationToken.None);
        var saved = await _service.SaveAsync(new(path, edited, original.Revision), CancellationToken.None);
        Assert.False(saved.Content!["iconGlint"]!.GetValue<bool>());
        Assert.True(saved.Content["orb"]!["effect"]!["chargeSaleValue"]!.GetValue<bool>());
        Assert.Contains("chargeSaleValue: true", saved.Raw);

        var wrongType = await _validation.ValidateAsync(path, raw.Replace("chargeSaleValue: true", "chargeSaleValue: yes", StringComparison.Ordinal), CancellationToken.None);
        Assert.Contains(wrongType.Issues, issue => issue.Code == "FIELD_TYPE" && issue.Path == "/orb/effect/chargeSaleValue");
        var unrelated = await _validation.ValidateAsync(path, raw.Replace("type: ENHANCE", "type: ENCHANT", StringComparison.Ordinal), CancellationToken.None);
        Assert.Contains(unrelated.Issues, issue => issue.Code == "ORB_GOLD_EFFECT_TYPE" && issue.Path == "/orb/effect/chargeSaleValue");
        var invalidRankBasis = await _validation.ValidateAsync(path, raw.Replace("chargeSaleValue: true", "rankBasis: BEFORE", StringComparison.Ordinal), CancellationToken.None);
        Assert.Contains(invalidRankBasis.Issues, issue => issue.Code == "ORB_RANK_BASIS" && issue.Path == "/orb/effect/rankBasis");
    }

    [Fact]
    public async Task EnchantOperationCatalogOffersCraftingOperationsAndMasterReference()
    {
        Write("10.features.item/40.orb/docs.orb.YAMLスキーマ定義.md", "# ORB\n## `orb.effect`\n| キー | 型 | 必須 | デフォルト | 説明 |\n|:--|:--|:--|:--|:--|\n| `enchantMasterId` | String | 条件 | Null | 候補マスタ参照 |\n| `enchantOperation` | String | 条件 | Null | エンチャント操作 |\n");
        var category = await _catalog.GetAsync("10.features.item/40.orb", CancellationToken.None);
        var operation = Assert.Single(category.Fields, field => field.Path == "/orb/effect/enchantOperation");
        Assert.Equal("エンチャント操作", operation.Label);
        Assert.Equal(["OVERWRITE_RANDOM", "FILL_ONE_EMPTY", "FILL_ALL_EMPTY", "REROLL_VALUE_RANDOM", "REMOVE_RANDOM", "LOCK_FIRST"],
            operation.Enum!.Select(value => value!.ToString()).ToArray());
        var master = Assert.Single(category.Fields, field => field.Path == "/orb/effect/enchantMasterId");
        Assert.Equal("enchant", master.Reference);
        Assert.False(master.Required);
    }

    [Theory]
    [InlineData("FILL_ONE_EMPTY", true)]
    [InlineData("FILL_ALL_EMPTY", true)]
    [InlineData("OVERWRITE_RANDOM", true)]
    [InlineData("REROLL_VALUE_RANDOM", true)]
    [InlineData("REMOVE_RANDOM", false)]
    [InlineData("LOCK_FIRST", false)]
    public async Task EnchantOperationsRequireMasterOnlyForValueGeneration(string operation, bool masterRequired)
    {
        const string path = "10.features.item/40.orb/v1.40a00032.stein_orb.yml";
        var raw = "schemaVersion: 1\nid: 40a00032\ncategory: orb\norb:\n  effect:\n    type: ENCHANT\n    enchantOperation: " + operation + "\n";
        var report = await _validation.ValidateAsync(path, raw, CancellationToken.None);
        Assert.Equal(!masterRequired, report.IsValid);
        Assert.Equal(masterRequired, report.Issues.Any(issue => issue.Code == "ORB_ENCHANT_MASTER"));

        var withMaster = raw + "    enchantMasterId: enchant:enchant002\n";
        Write("12.features.enchant/v1.enchant002.yml", "schemaVersion: 1\nid: enchant002\n");
        Write("config.yml", "referenceResolver:\n  - prefix: 'enchant:'\n    database: enchant\n");
        Assert.True((await _validation.ValidateAsync(path, withMaster, CancellationToken.None)).IsValid);
        var document = await _service.CreateAsync(new(path, withMaster), CancellationToken.None);
        var saved = await _service.SaveAsync(new(document.Path, document.Raw + "# preserved\n", document.Revision), CancellationToken.None);
        Assert.Equal(operation, saved.Content!["orb"]!["effect"]!["enchantOperation"]!.ToString());
        Assert.Equal("enchant:enchant002", saved.Content["orb"]!["effect"]!["enchantMasterId"]!.ToString());
    }

    [Fact]
    public async Task EnchantValidationRejectsUnknownOperationAndBrokenMasterReference()
    {
        const string path = "10.features.item/40.orb/v1.40a00032.stein_orb.yml";
        const string raw = "schemaVersion: 1\nid: 40a00032\ncategory: orb\norb:\n  effect:\n    type: ENCHANT\n    enchantOperation: REROLL_VALUE_RANDOM\n    enchantMasterId: enchant:missing\n";
        Write("config.yml", "referenceResolver:\n  - prefix: 'enchant:'\n    database: enchant\n");
        var missing = await _validation.ValidateAsync(path, raw, CancellationToken.None);
        Assert.Contains(missing.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND");
        var unknown = await _validation.ValidateAsync(path, raw.Replace("REROLL_VALUE_RANDOM", "REROLL_UNKNOWN", StringComparison.Ordinal), CancellationToken.None);
        Assert.Contains(unknown.Issues, issue => issue.Code == "ORB_ENCHANT_OPERATION");
        var malformed = await _validation.ValidateAsync(path, raw.Replace("enchant:missing", "item:40a00001", StringComparison.Ordinal), CancellationToken.None);
        Assert.Contains(malformed.Issues, issue => issue.Code == "ORB_ENCHANT_MASTER");
    }

    [Fact]
    public async Task ConcurrentItemCreatesAllocateUniqueIdsAndCanonicalNames()
    {
        const string directory = "10.features.item/20.equipment";
        Write(directory + "/v1.20a99999.old.yml", "schemaVersion: 1\nid: 20a99999\ncategory: equipment\nname: last\n");
        var created = await Task.WhenAll(Enumerable.Range(0, 6).Select(index => _service.CreateAsync(new(directory,
            "# design:\n#   motif: test\nschemaVersion: 1\nid: 20a00001\ncategory: equipment\nname: test\n",
            AutoItemId: true, Slug: "new" + index), CancellationToken.None)));
        Assert.Equal(6, created.Select(document => document.Content!["id"]!.ToString()).Distinct().Count());
        Assert.Contains(created, document => document.Path.EndsWith("v1.20b00001.new0.yml", StringComparison.Ordinal)
            || document.Content!["id"]!.ToString() == "20b00001");
        Assert.All(created, document => Assert.Contains("# design:", document.Raw));
    }

    [Fact]
    public async Task ReferencesBlockDeleteAndDuplicateIdCreation()
    {
        const string item = "10.features.item/10.material/v1.10a00001.test.yml";
        Write(item, "schemaVersion: 1\nid: 10a00001\ncategory: material\nname: material\n");
        Write("85.shared.recipe/v1.recipe.yml", "id: recipe\ningredients:\n  - ref: item:10a00001\n");
        var document = await _service.ReadAsync(item, CancellationToken.None);
        Assert.Single(await _service.ReferencesAsync(item, CancellationToken.None));
        await Assert.ThrowsAsync<InvalidOperationException>(() => _service.DeleteAsync(item, document.Revision, CancellationToken.None));
        var duplicate = await _validation.ValidateAsync("10.features.item/10.material/v1.10a00001.copy.yml", document.Raw, CancellationToken.None);
        Assert.Contains(duplicate.Issues, issue => issue.Code == "DUPLICATE_ID");
    }

    [Fact]
    public async Task ClassAutoNameUsesVersionOrderAndId()
    {
        var created = await _service.CreateAsync(new("20.features.class", "schemaVersion: 1\nid: custom\nname: Custom\norder: 1.5\n", AutoName: true), CancellationToken.None);
        Assert.Equal("20.features.class/v1.15.custom.yml", created.Path);
    }

    [Fact]
    public async Task JSONSchemaValidationAndAdoptionRejectInvalidValues()
    {
        Write("test/schemas/sample.schema.json", "{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\",\"minimum\":0}},\"required\":[\"count\"]}");
        var report = await _validation.ValidateAsync("test/data.yml", "count: -1\n", CancellationToken.None);
        Assert.False(report.IsValid);
        Assert.Contains(report.Issues, issue => issue.Code == "JSON_SCHEMA");
    }

    [Fact]
    public async Task SequenceWritesAndManualNodeCreatesAreProtected()
    {
        Write("35.features.skilltree/node-id-sequence.json", "{\"lastIssuedNodeId\":\"999\"}");
        var document = await _service.ReadAsync("35.features.skilltree/node-id-sequence.json", CancellationToken.None);
        await Assert.ThrowsAsync<UnauthorizedAccessException>(() => _service.SaveAsync(new(document.Path, "{}", document.Revision), CancellationToken.None));
        await Assert.ThrowsAsync<UnauthorizedAccessException>(() => _service.CreateAsync(new("35.features.skilltree/nodes/1000.json", "{}"), CancellationToken.None));
    }

    [Fact]
    public async Task NonItemCopyCanChangeIdentityAndRetainsComments()
    {
        Write("30.features.skill/v1.original.yml", "# custom commentary\nid: original\nparams:\n  RPCName: 7\n");
        var source = await _service.ReadAsync("30.features.skill/v1.original.yml", CancellationToken.None);
        var copy = await _service.CopyAsync(new(source.Path, source.Revision, "30.features.skill/v1.copy.yml", NewId: "copy"), CancellationToken.None);
        Assert.Equal("copy", copy.Content!["id"]!.ToString());
        Assert.Contains("# custom commentary", copy.Raw);
        Assert.Equal(7, copy.Content["params"]!["RPCName"]!.GetValue<long>());
    }

    [Fact]
    public async Task ScopedDocumentTablesDoNotIntroduceUnrelatedRootRequirements()
    {
        Write("75.shared.status/docs.status_types.YAMLスキーマ定義.md", "# Status\n## ルート\n| キー | 型 | 必須 | 説明 |\n|---|---|---|---|\n| `statuses` | List<Status> | 必須 | 定義 |\n## Status\n| キー | 型 | 必須 | 説明 |\n|---|---|---|---|\n| `id` | String | 必須 | ID |\n");
        var category = await _catalog.GetAsync("75.shared.status", CancellationToken.None);
        Assert.Contains(category.Fields, field => field.Path == "/statuses/*/id");
        Assert.DoesNotContain(category.Fields, field => field.Path == "/id");
        Assert.True((await _validation.ValidateAsync("75.shared.status/v1.status_types.yml", "statuses:\n  - id: CUSTOM\n", CancellationToken.None)).IsValid);
    }

    [Fact]
    public async Task ExplicitConfiguredReferencesRejectMissingIdsAndDeletionDetectsAliasesArraysAndSetEffects()
    {
        Write("config.yml", "referenceResolver:\n  - prefix: 'item:'\n    database: item\n    aliases: [im, custom_item]\n");
        Write("10.features.item/70.sigil/v1.70a00001.sample.yml", "schemaVersion: 1\nid: 70a00001\ncategory: sigil\n");
        Write("30.features.skill/v1.skill.yml", "id: skill\nallowedSigilIds: [70a00001]\nother:\n  ref: custom_item:70a00001\n");
        var report = await _validation.ValidateAsync("30.features.skill/v1.missing.yml", "id: missing\nitemId:\n  ref: custom_item:70a00002\n", CancellationToken.None);
        Assert.Contains(report.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND");
        var references = await _service.ReferencesAsync("10.features.item/70.sigil/v1.70a00001.sample.yml", CancellationToken.None);
        Assert.Equal(2, references.Count);
        Assert.Equal("set_effect", MasterDataService.Kind("10.features.item/20.equipment/set_effect/v1.set.yml"));
        Assert.Equal("loot_table", MasterDataService.Kind("80.shared.loot/table/v1.table.yml"));
        Assert.Equal("mob_spawner", MasterDataService.Kind("41.features.mob.spawner/v1.spawner.yml"));
    }

    [Fact]
    public async Task ClassFileNameUsesScaledOrderAndRejectsOrderBeyondOneDecimalPlace()
    {
        var created = await _service.CreateAsync(new("20.features.class", "schemaVersion: 1\nid: custom\nname: Custom\norder: 2.7\n", AutoName: true), CancellationToken.None);
        Assert.Equal("20.features.class/v1.27.custom.yml", created.Path);
        await Assert.ThrowsAsync<ArgumentException>(() => _service.CreateAsync(new("20.features.class", "schemaVersion: 1\nid: invalid\norder: 1.25\n", AutoName: true), CancellationToken.None));
    }

    [Fact]
    public async Task StructureDeletionDetectsPluginConfigurationReference()
    {
        Write("35.features.skilltree/structures/main.json", "{\"structureId\":\"main\"}");
        var pluginConfig = Path.Combine(_root, "10_plugin", "AstralRecord", "src", "main", "resources", "config.yml");
        Directory.CreateDirectory(Path.GetDirectoryName(pluginConfig)!);
        File.WriteAllText(pluginConfig, "skilltree:\n  structureId: main\n");
        var references = await _service.ReferencesAsync("35.features.skilltree/structures/main.json", CancellationToken.None);
        Assert.Contains(references, reference => reference.Pointer == "/skilltree/structureId");
    }

    [Fact]
    public void JapaneseScalarRenderingRemainsReadable()
    {
        const string original = "name: 日本語 # 説明\n";
        var rendered = _codec.Render(new("test.yml", new JsonObject { ["name"] = "新しい名前" }, original));
        Assert.Contains("新しい名前", rendered.Raw);
        Assert.DoesNotContain("\\u", rendered.Raw);
    }

    [Theory]
    [InlineData("[]")]
    [InlineData("null")]
    [InlineData("invalid_scalar")]
    public async Task RootReplacementCannotBypassIdentityAndMasterValidation(string raw)
    {
        Write("20.features.class/v1.10.sample.yml", "id: sample\nname: Sample\n");
        var source = await _service.ReadAsync("20.features.class/v1.10.sample.yml", CancellationToken.None);
        var exception = await Assert.ThrowsAsync<MasterDataValidationException>(() => _service.SaveAsync(new(source.Path, raw, source.Revision), CancellationToken.None));
        Assert.Contains(exception.Report.Issues, issue => issue.Code == "ROOT_SHAPE");
        Assert.Equal(source.Raw, (await _service.ReadAsync(source.Path, CancellationToken.None)).Raw);
    }

    [Fact]
    public async Task NullRequiredFieldIsRejected()
    {
        Write("test/docs.test.YAMLスキーマ定義.md", "# Test\n| キー | 型 | 必須 | 説明 |\n|---|---|---|---|\n| `name` | String | ○ | 表示名 |\n");
        var report = await _validation.ValidateAsync("test/v1.data.yml", "name: null\n", CancellationToken.None);
        Assert.Contains(report.Issues, issue => issue.Code == "FIELD_REQUIRED" && issue.Path == "/name");
    }

    [Theory]
    [InlineData(null)]
    [InlineData("90.shared.progression_preset")]
    public async Task ListDerivesProgressionPresetIconsFromClassMasters(string? category)
    {
        const string classPath = "20.features.class/v1.adventurer.yml";
        Write(classPath, "id: adventurer\nicon: PLAYER_HEAD\niconTexture: texture\ncustomModelData: 12\n");
        Write("90.shared.progression_preset/v1.start_build.yml", "id: start_build\nclassId: adventurer\n");
        Write("90.shared.progression_preset/v1.missing_build.yml", "id: missing_build\nclassId: missing\n");

        var files = await _service.ListAsync(category, null, default);
        var build = Assert.Single(files, file => file.Id == "start_build");
        Assert.Equal("PLAYER_HEAD", build.Icon);
        Assert.Equal("texture", build.IconTexture);
        Assert.Equal(12, build.CustomModelData);
        Assert.Null(Assert.Single(files, file => file.Id == "missing_build").Icon);

        Write(classPath, "id: adventurer\nicon: COMPASS\n");
        var reloaded = await _service.ListAsync(category, null, default, reload: true);
        Assert.Equal("COMPASS", Assert.Single(reloaded, file => file.Id == "start_build").Icon);
    }

    [Fact]
    public async Task ListUsesGuideMaterialOrDefaultsToBook()
    {
        Write("09.features.guide/v3.configured.yml", "id: configured\niconMaterial: NETHER_STAR\n");
        Write("09.features.guide/v3.fallback.yml", "id: fallback\n");
        var files = await _service.ListAsync("09.features.guide", null, default);
        Assert.Equal("NETHER_STAR", Assert.Single(files, file => file.Id == "configured").Icon);
        Assert.Equal("WRITABLE_BOOK", Assert.Single(files, file => file.Id == "fallback").Icon);
    }

    [Theory]
    [InlineData("10.features.item/10.material/v1.10a00001.sample.yml", "id: 10a00001\nname: 素材\nicon: NETHER_STAR\n", "10a00001", "素材", "NETHER_STAR", "yaml")]
    [InlineData("35.features.skilltree/nodes/1000.json", "{\"nodeId\":\"1000\",\"name\":\"ノード\",\"icon\":\"minecraft:nether_star\"}", "1000", "ノード", "minecraft:nether_star", "json")]
    public async Task ListIncludesRootStringIconAndPreservesSummaryMetadata(string path, string raw, string id, string name, string icon, string format)
    {
        Write(path, raw);
        var document = await _service.ReadAsync(path, CancellationToken.None);
        var summary = Assert.Single(await _service.ListAsync(null, id, CancellationToken.None));
        var file = new FileInfo(_paths.Resolve(path));

        Assert.Equal(path, summary.Path);
        Assert.Equal(path[..path.LastIndexOf('/')], summary.Category);
        Assert.Equal(format, summary.Format);
        Assert.Equal(id, summary.Id);
        Assert.Equal(name, summary.Name);
        Assert.Equal(icon, summary.Icon);
        Assert.Equal(file.Length, summary.Size);
        Assert.Equal(file.LastWriteTimeUtc, summary.ModifiedUtc);
        Assert.Equal(document.Revision, summary.Revision);
        Assert.Null(summary.ParseError);
        Assert.False(summary.ReadOnly);
    }

    [Theory]
    [InlineData("yml", "id: sample\n")]
    [InlineData("json", "{\"id\":\"sample\"}")]
    [InlineData("yml", "id: sample\nicon: null\n")]
    [InlineData("json", "{\"id\":\"sample\",\"icon\":null}")]
    [InlineData("yml", "id: sample\nicon: 12\n")]
    [InlineData("json", "{\"id\":\"sample\",\"icon\":12}")]
    [InlineData("yml", "id: sample\nicon: false\n")]
    [InlineData("json", "{\"id\":\"sample\",\"icon\":false}")]
    [InlineData("yml", "id: sample\nicon: [NETHER_STAR]\n")]
    [InlineData("json", "{\"id\":\"sample\",\"icon\":[\"NETHER_STAR\"]}")]
    [InlineData("yml", "id: sample\nicon: {material: NETHER_STAR}\n")]
    [InlineData("json", "{\"id\":\"sample\",\"icon\":{\"material\":\"NETHER_STAR\"}}")]
    public async Task ListReturnsNullForAbsentOrNonStringIcon(string extension, string raw)
    {
        Write("test/sample." + extension, raw);
        var summary = Assert.Single(await _service.ListAsync("test", "", CancellationToken.None));

        Assert.Equal("sample", summary.Id);
        Assert.Null(summary.Icon);
        Assert.Null(summary.ParseError);
    }

    [Theory]
    [InlineData("")]
    [InlineData(" ")]
    [InlineData(null)]
    public async Task EmptyCategoryMeansAllFiles(string? category)
    {
        Write("test/v1.data.yml", "id: sample\n");
        Assert.Single(await _service.ListAsync(category, "", CancellationToken.None));
    }

    [Fact]
    public async Task WindowsCaseVariantsCannotBypassReferenceDeletionOrMetadataValidation()
    {
        if (!OperatingSystem.IsWindows()) return;
        const string itemPath = "10.features.item/10.material/v1.10a00001.sample.yml";
        Write(itemPath, "schemaVersion: 1\nid: 10a00001\ncategory: material\nname: sample\n");
        Write("30.features.skill/v1.skill.yml", "id: skill\nitemId:\n  ref: item:10a00001\n");
        var original = await _service.ReadAsync(itemPath, CancellationToken.None);
        var changedCase = "10.FEATURES.ITEM/10.MATERIAL/V1.10A00001.SAMPLE.YML";
        await Assert.ThrowsAsync<ArgumentException>(() => _service.DeleteAsync(changedCase, original.Revision, CancellationToken.None));
        await Assert.ThrowsAsync<ArgumentException>(() => _validation.ValidateAsync(changedCase, "name: null\n", CancellationToken.None));
        await Assert.ThrowsAsync<ArgumentException>(() => _catalog.GetAsync("10.FEATURES.ITEM/10.MATERIAL", CancellationToken.None));
        Assert.Equal(original.Raw, (await _service.ReadAsync(itemPath, CancellationToken.None)).Raw);
        Assert.Single(await _service.ReferencesAsync(itemPath, CancellationToken.None));
        Assert.Equal("item", MasterDataService.Kind(changedCase));
        Assert.Equal("tag", MasterDataService.Kind("76.SHARED.TAG/v1.tags.yml"));
        Assert.Equal("status", MasterDataService.Kind("75.SHARED.STATUS/v1.status_types.yml"));
    }

    [Fact]
    public async Task WindowsCaseVariantsCannotBypassNodeAllocationAndSemanticValidation()
    {
        if (!OperatingSystem.IsWindows()) return;
        const string nodePath = "35.features.skilltree/nodes/1000.json";
        Write(nodePath, "{\"nodeId\":\"1000\"}");
        const string changedCase = "35.FEATURES.SKILLTREE/NODES/1000.json";
        await Assert.ThrowsAsync<ArgumentException>(() => _service.CreateAsync(new("35.FEATURES.SKILLTREE/NODES/1001.json", "{\"nodeId\":\"1001\"}"), CancellationToken.None));
        await Assert.ThrowsAsync<ArgumentException>(() => _validation.ValidateAsync(changedCase, "{\"nodeId\":\"1000\"}", CancellationToken.None));
        await Assert.ThrowsAsync<UnauthorizedAccessException>(() => _service.CreateAsync(new("35.features.skilltree/nodes/1001.json", "{}"), CancellationToken.None));
        var report = await _validation.ValidateAsync(nodePath, "{\"nodeId\":\"1000\"}", CancellationToken.None);
        Assert.False(report.IsValid);
        Assert.Contains(report.Issues, issue => issue.Code == "SCHEMA_REFERENCE_REQUIRED");
    }

    [Fact]
    public async Task CanonicalCasingOfArbitraryFoldersIsPreserved()
    {
        const string path = "CustomFolder/MixedCase.yml";
        var created = await _service.CreateAsync(new(path, "id: custom\nname: test\n"), CancellationToken.None);
        Assert.Equal(path, created.Path);
        Assert.Equal("test", created.Content!["name"]!.ToString());
        if (OperatingSystem.IsWindows())
            await Assert.ThrowsAsync<ArgumentException>(() => _service.ReadAsync("customfolder/MixedCase.yml", CancellationToken.None));
    }

    [Fact]
    public void LinkedDirectoriesCannotEscapeFilebase()
    {
        var target = Path.Combine(_root, "outside");
        var link = Path.Combine(_paths.Root, "linked");
        Directory.CreateDirectory(target);
        if (OperatingSystem.IsWindows())
        {
            var start = new System.Diagnostics.ProcessStartInfo("cmd.exe") { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true };
            start.ArgumentList.Add("/c");
            start.ArgumentList.Add("mklink");
            start.ArgumentList.Add("/J");
            start.ArgumentList.Add(link);
            start.ArgumentList.Add(target);
            using var process = System.Diagnostics.Process.Start(start)!;
            process.WaitForExit();
            Assert.Equal(0, process.ExitCode);
        }
        else Directory.CreateSymbolicLink(link, target);
        try
        {
            Assert.Throws<UnauthorizedAccessException>(() => _paths.Resolve("linked/data.yml"));
            Assert.DoesNotContain(_paths.Enumerate(), entry => entry.Contains("linked", StringComparison.Ordinal));
        }
        finally { Directory.Delete(link); }
    }

    [Fact]
    public async Task RenumberedQuestCatalogValidatesItemsInBothRequirementAndRewardArrays()
    {
        const string category = "51.features.quest";
        Write(category + "/docs.quest.YAMLスキーマ定義.md", """
            # quest
            ## スキーマ定義
            | Field | Type | Required | Description |
            |---|---|---|---|
            | `acceptRequirements.items` | object[] | no | 受領アイテム |
            | `rewards.items` | object[] | no | 報酬アイテム |
            ### item
            | Field | Type | Required | Description |
            |---|---|---|---|
            | `amount` | number | yes | 数量 |
            """);
        var catalog = await _catalog.GetAsync(category, CancellationToken.None);
        Assert.Contains(catalog.Fields, field => field.Path == "/acceptRequirements/items/*/amount");
        Assert.Contains(catalog.Fields, field => field.Path == "/rewards/items/*/amount");
        Assert.DoesNotContain(catalog.Fields, field => field.Path == "/amount");
        var invalid = await _validation.ValidateAsync(category + "/v1.patrol.yml",
            "id: patrol\nacceptRequirements:\n  items: [{}]\nrewards:\n  items: [{}]\n", CancellationToken.None);
        Assert.Contains(invalid.Issues, issue => issue.Code == "FIELD_REQUIRED" && issue.Path == "/acceptRequirements/items/0/amount");
        Assert.Contains(invalid.Issues, issue => issue.Code == "FIELD_REQUIRED" && issue.Path == "/rewards/items/0/amount");
        var valid = await _validation.ValidateAsync(category + "/v1.patrol.yml",
            "id: patrol\nacceptRequirements:\n  items: [{amount: 1}]\nrewards:\n  items: [{amount: 2}]\n", CancellationToken.None);
        Assert.True(valid.IsValid);
    }

    [Theory]
    [InlineData("51.features.quest", "quest")]
    [InlineData("52.features.quest_board", "quest_board")]
    public async Task RenumberedQuestMastersPreserveIdentityCommentsAndUnknownFieldsOnSave(string category, string kind)
    {
        var path = category + "/v1.patrol.yml";
        const string raw = "# preserved\nid: patrol\nname: Patrol\nfutureField: retained\n";
        var created = await _service.CreateAsync(new(path, raw), CancellationToken.None);
        var updated = raw.Replace("name: Patrol", "name: Patrol updated", StringComparison.Ordinal);
        var saved = await _service.SaveAsync(new(path, updated, created.Revision), CancellationToken.None);
        Assert.Equal(updated, saved.Raw);
        Assert.Equal("patrol", saved.Content!["id"]!.ToString());
        Assert.Equal(kind, MasterDataService.Kind(path));
        Assert.Equal(category, Assert.Single(await _service.ListAsync(category, "", CancellationToken.None)).Category);
    }

    [Fact]
    public async Task FilterIndexCollectsSkillLearnableClassesFromClassesSkillTreeAndSkillBooks()
    {
        Write("76.shared.tag/v1.tags.yml", "schemaVersion: 1\ntags: []\n");
        Write("20.features.class/v1.12.hunter.yml", """
            id: hunter
            name: ハンター
            usableSkills: [skill:hunter_arrow_rain]
            """);
        Write("20.features.class/v1.23.sharpshooter.yml", """
            id: sharpshooter
            name: シャープシューター
            unlockClassLevel: [{ class: hunter, level: 50 }]
            usableSkills: []
            """);
        Write("20.features.class/v1.13.mage.yml", """
            id: mage
            name: メイジ
            usableSkills: []
            """);
        Write("30.features.skill/v1.hunter_arrow_rain.yml", "id: hunter_arrow_rain\nname: アローレイン\n");
        Write("30.features.skill/v1.hunter_build_up.yml", "id: hunter_build_up\nname: ビルドアップ\n");
        Write("30.features.skill/v1.common_meditation.yml", "id: common_meditation\nname: メディテーション\n");
        Write("30.features.skill/v1.book_skill.yml", "id: book_skill\nname: スキルブック技\n");
        Write("35.features.skilltree/nodes/1001.json", """
            {"nodeId":"1001","unlockCondition":{"classId":"hunter"},"effects":[{"type":"skill","skillId":"hunter_build_up"}]}
            """);
        Write("35.features.skilltree/nodes/1002.json", """
            {"nodeId":"1002","effects":[{"type":"skill","skillId":"common_meditation"}]}
            """);
        Write("10.features.item/20.equipment/v1.book.yml", """
            id: book
            equipment:
              slot: SKILLBOOK
              requiredClasses: [{ classId: mage, level: 1 }]
              usableSkills: [skill:book_skill]
            """);

        var index = await new MasterDataFilterIndexService(_paths, _codec, new MasterTagCatalog(_workspace)).ReadAsync(CancellationToken.None);
        var byPath = index.Entries.ToDictionary(entry => entry.Path);

        Assert.Equal(new[] { "hunter" }, byPath["30.features.skill/v1.hunter_arrow_rain.yml"].Facets["learnableClasses"]);
        Assert.Equal(new[] { "hunter", "sharpshooter" }, byPath["30.features.skill/v1.hunter_build_up.yml"].Facets["learnableClasses"]);
        Assert.Equal(new[] { "hunter", "mage", "sharpshooter" }, byPath["30.features.skill/v1.common_meditation.yml"].Facets["learnableClasses"]);
        Assert.Equal(new[] { "mage" }, byPath["30.features.skill/v1.book_skill.yml"].Facets["learnableClasses"]);
    }

    private void Write(string path, string raw)
    {
        var full = Path.Combine(_paths.Root, path.Replace('/', Path.DirectorySeparatorChar));
        Directory.CreateDirectory(Path.GetDirectoryName(full)!);
        File.WriteAllText(full, raw);
    }

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, recursive: true);
    }
}
