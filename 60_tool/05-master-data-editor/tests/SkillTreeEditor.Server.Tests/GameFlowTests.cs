using System.Globalization;
using System.Text.RegularExpressions;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Server.Tests;

public sealed class GameFlowTests : IDisposable
{
    private const string FlowPath = "95.design.game_flow/v1.sample.yml";
    private readonly string _root = Path.Combine(Path.GetTempPath(), "game-flow-tests-" + Guid.NewGuid().ToString("N"));
    private readonly MasterDataPaths _paths;
    private readonly MasterDataValidation _validation;
    private readonly MasterDataCatalog _catalog;

    public GameFlowTests()
    {
        Directory.CreateDirectory(Path.Combine(_root, "40_filebase"));
        Directory.CreateDirectory(Path.Combine(_root, "10_plugin"));
        Directory.CreateDirectory(Path.Combine(_root, "60_tool"));
        var workspace = new WorkspacePaths(_root);
        _paths = new(workspace);
        var backups = new BackupService(workspace);
        var skillTree = new ValidationService(workspace, new SchemaCatalog(workspace), new PluginConfigService(workspace, backups), new MasterTagCatalog(workspace));
        _catalog = new(_paths);
        _validation = new(_paths, new MasterDataCodec(), _catalog, skillTree);

        Write("config.yml", """
            referenceResolver:
              - prefix: "item:"
                database: item
              - prefix: "shop:"
                database: shop
                aliases: ["sh"]
              - prefix: "class:"
                database: class
            """);
        Write("10.features.item/20.equipment/v1.sword.yml", """
            id: sword
            name: "剣"
            equipment:
              slot: WEAPON
              requiredClasses:
                - { classId: swordsman, level: 1 }
                - { classId: swordsman, level: 5 }
            """);
        Write("10.features.item/20.equipment/v1.bow.yml", "id: bow\nname: \"弓\"\nequipment:\n  slot: WEAPON\n");
        Write("45.features.shop/v1.weapon.yml", """
            id: weapon
            items:
              - itemId: { ref: item:sword }
              - itemId: item:bow
              - itemId: { ref: item:sword }
            """);
        Write("20.features.class/v1.11.swordsman.yml", "id: swordsman\n");
        Write("95.design.game_flow/schemas/game-flow.v1.schema.json", File.ReadAllText(RepositorySchema()));
    }

    private static string RepositorySchema()
    {
        var root = WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory);
        return Path.Combine(root, "40_filebase", "95.design.game_flow", "schemas", "game-flow.v1.schema.json");
    }

    private const string Valid = """
        schemaVersion: 1
        type: GAME_FLOW
        id: sample
        name: "サンプル"
        classes: [class:swordsman]
        nodes:
          - { id: shop, ref: sh:weapon, x: 0, y: 0 }
          - { id: sword, ref: item:sword, classes: [class:swordsman], x: 300, y: 0 }
          - { id: memo, label: "Lv10", x: 0, y: 100 }
        edges:
          - { from: shop, to: sword, label: "購入", classes: [class:swordsman] }
          - { from: memo, to: shop }
        """;

    [Fact]
    public async Task ValidFlowPassesSchemaReferencesAndStructure()
    {
        var report = await _validation.ValidateAsync(FlowPath, Valid, CancellationToken.None);
        Assert.True(report.IsValid, string.Join("\n", report.Issues.Select(issue => $"{issue.Code} {issue.Path} {issue.Message}")));
    }

    [Fact]
    public async Task PluginReferencesResolveOnlyInGameFlows()
    {
        var builtins = Valid.Replace("edges:", """
              - { id: gold, ref: 'currency:gold' }
              - { id: login_bonus, ref: 'plugin:login_bonus' }
              - { id: astrald, ref: 'item:99a00008' }
            edges:
            """);
        var valid = await _validation.ValidateAsync(FlowPath, builtins, CancellationToken.None);
        Assert.True(valid.IsValid);
        Assert.DoesNotContain(valid.Issues, issue => issue.Code.StartsWith("REFERENCE_", StringComparison.Ordinal));

        var invalid = await _validation.ValidateAsync(FlowPath,
            builtins.Replace("plugin:login_bonus", "plugin:unknown").Replace("currency:gold", "currency:unknown"),
            CancellationToken.None);
        Assert.False(invalid.IsValid);
        Assert.Equal(["/nodes/3/ref", "/nodes/4/ref"],
            invalid.Issues.Where(issue => issue.Code == "REFERENCE_NOT_FOUND").Select(issue => issue.Path));

        var nonFlowPrefixes = await MasterReferencePrefixes.ReadAsync(_paths, new MasterDataCodec(), CancellationToken.None);
        Assert.NotNull(nonFlowPrefixes);
        Assert.DoesNotContain("currency", nonFlowPrefixes.Keys);
        Assert.DoesNotContain("plugin", nonFlowPrefixes.Keys);
        var master = await _validation.ValidateAsync("45.features.shop/v1.weapon.yml",
            "id: weapon\nitems:\n  - itemId: { ref: 'item:99a00008' }\n", CancellationToken.None);
        Assert.Contains(master.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND" && issue.Path == "/items/0/itemId/ref");
    }

    [Fact]
    public void BuiltinsMatchPluginCurrencyAndLoginBonusDefinitions()
    {
        var root = WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory);
        var feature = Path.Combine(root, "10_plugin", "AstralRecord", "src", "main", "java", "io", "github", "maaasu", "astralRecord", "feature");
        var gold = File.ReadAllText(Path.Combine(feature, "currency", "model", "GoldDenomination.java"));
        var denominations = Regex.Matches(gold, """(?m)^\s*[A-Z_]+\("(99a\d+)", "([^"]+)", "([A-Z_]+)", ([\d_]+)L,""");
        Assert.Equal(7, denominations.Count);
        foreach (Match row in denominations)
        {
            var entry = Assert.Single(PluginBuiltinReferences.All, entry => entry.Ref == "item:" + row.Groups[1].Value);
            Assert.Equal(row.Groups[2].Value, entry.Name);
            Assert.Equal(row.Groups[3].Value, entry.Icon);
            var amount = long.Parse(row.Groups[4].Value.Replace("_", ""), CultureInfo.InvariantCulture);
            Assert.Equal($"Plugin が定義する通貨アイテム（{amount.ToString("N0", CultureInfo.InvariantCulture)}ゴールド相当）", entry.Description);
        }
        Assert.Equal(denominations[0].Groups[3].Value,
            Assert.Single(PluginBuiltinReferences.All, entry => entry.Ref == PluginBuiltinReferences.Gold).Icon);

        var items = File.ReadAllText(Path.Combine(feature, "item", "service", "ItemService.java"));
        var astraldId = MatchValue(items, """ASTRALD_CURRENCY_ITEM_ID\s*=\s*"([^"]+)";""");
        var astraldMaterial = MatchValue(items,
            """createAstraldCurrencyItem\(\)\s*\{\s*return new ItemModel\(\s*1,\s*ASTRALD_CURRENCY_ITEM_ID,\s*ItemCategory\.CURRENCY\.getApiValue\(\),\s*"[^"]+",\s*"([^"]+)",""");
        var astrald = Assert.Single(PluginBuiltinReferences.All, entry => entry.Ref == "item:" + astraldId);
        Assert.Equal(PluginBuiltinReferences.Astrald, astrald.Ref);
        Assert.Equal(astraldMaterial, astrald.Icon);

        var login = File.ReadAllText(Path.Combine(feature, "loginbonus", "service", "LoginBonusService.java"));
        Assert.Equal(PluginBuiltinReferences.DailyLoginBonusGold, ReadInt("DAILY_LOGIN_BONUS_GOLD"));
        Assert.Equal(PluginBuiltinReferences.HolidayLoginBonusAstrald, ReadInt("HOLIDAY_LOGIN_BONUS_ASTRALD"));
        Assert.Equal(PluginBuiltinReferences.FreyaOrbItemId, MatchValue(login, """FREYA_ORB_ITEM_ID\s*=\s*"([^"]+)";"""));
        return;

        int ReadInt(string key) => int.Parse(MatchValue(login, key + @"\s*=\s*([\d_]+);").Replace("_", ""), CultureInfo.InvariantCulture);
        static string MatchValue(string code, string pattern)
        {
            var match = Regex.Match(code, pattern);
            Assert.True(match.Success, pattern);
            return match.Groups[1].Value;
        }
    }

    [Theory]
    [InlineData("label: \"Lv10\", width: 96", true)]
    [InlineData("label: \"Lv10\", height: 48", true)]
    [InlineData("label: \"Lv10\", width: 240, height: 128", true)]
    [InlineData("label: \"Lv10\", width: 95", false)]
    [InlineData("label: \"Lv10\", height: 47", false)]
    [InlineData("label: \"Lv10\", width: 240.5", false)]
    [InlineData("label: \"Lv10\", height: \"80\"", false)]
    [InlineData("label: \"Lv10\", ref: item:sword, width: 240", false)]
    [InlineData("label: \"Lv10\", role: action, height: 80", false)]
    public async Task ValidatesOptionalNoteDimensions(string nodeFields, bool valid)
    {
        var report = await _validation.ValidateAsync(FlowPath, Valid.Replace("label: \"Lv10\"", nodeFields), CancellationToken.None);
        Assert.Equal(valid, report.IsValid);
        if (!valid) Assert.Contains(report.Issues, issue => issue.Code == "JSON_SCHEMA");
    }

    [Fact]
    public async Task ActionAndExplicitPortsPassAlongsideLegacyNotesAndEdges()
    {
        var raw = Valid.Replace("edges:", "  - { id: equip, role: action, label: 装備する }\nedges:")
            .Replace("  - { from: memo, to: shop }", "  - { from: memo, to: shop }\n  - { from: sword, to: equip, fromPort: bottom, toPort: left }");
        var report = await _validation.ValidateAsync(FlowPath, raw, CancellationToken.None);
        Assert.True(report.IsValid, string.Join("\n", report.Issues.Select(issue => $"{issue.Code} {issue.Path} {issue.Message}")));
    }

    [Theory]
    [InlineData("from: memo, to: shop", "from: memo, to: shop, fromPort: diagonal")]
    [InlineData("from: memo, to: shop", "from: memo, to: shop, toPort: auto")]
    [InlineData("id: memo, label", "id: memo, role: annotation, label")]
    [InlineData("id: sword, ref: item:sword", "id: sword, ref: item:sword, role: action, label: 装備する")]
    public async Task RejectsUnknownPortsAndInvalidActionRoles(string from, string to)
    {
        Assert.Contains(from, Valid);
        var report = await _validation.ValidateAsync(FlowPath, Valid.Replace(from, to), CancellationToken.None);
        Assert.False(report.IsValid);
        Assert.Contains(report.Issues, issue => issue.Code == "JSON_SCHEMA");
    }

    [Theory]
    [InlineData("- { from: memo, to: shop }", "- { from: memo, to: missing }", "GAME_FLOW_EDGE_NODE", "/edges/1/to")]
    [InlineData("- { from: memo, to: shop }", "- { from: memo, to: memo }", "GAME_FLOW_EDGE_SELF", "/edges/1")]
    [InlineData("- { from: memo, to: shop }", "- { from: shop, to: sword }", "GAME_FLOW_EDGE_DUPLICATE", "/edges/1")]
    [InlineData("{ id: memo, label: \"Lv10\"", "{ id: shop, label: \"Lv10\"", "GAME_FLOW_DUPLICATE_NODE", "/nodes/2/id")]
    [InlineData("classes: [class:swordsman] }", "classes: [class:mage] }", "REFERENCE_NOT_FOUND", "/edges/0/classes/0")]
    [InlineData("ref: item:sword", "ref: item:missing", "REFERENCE_NOT_FOUND", "/nodes/1/ref")]
    public async Task StructuralAndReferenceErrorsPointAtTheEntry(string from, string to, string code, string pointer)
    {
        Assert.Contains(from, Valid);
        var report = await _validation.ValidateAsync(FlowPath, Valid.Replace(from, to), CancellationToken.None);
        Assert.False(report.IsValid);
        Assert.Contains(report.Issues, issue => issue.Code == code && issue.Path == pointer);
    }

    [Theory]
    [InlineData("game_flow", "95.design.game_flow/v1.chapter.yml")]
    [InlineData("progression_preset", "90.shared.progression_preset/v1.chapter.yml")]
    public async Task DesignNodeReferencesAreValidatedAndProtectTargets(string kind, string targetPath)
    {
        var reference = kind + ":chapter";
        var raw = Valid.Replace("item:sword", reference);
        var missing = await _validation.ValidateAsync(FlowPath, raw, CancellationToken.None);
        Assert.Contains(missing.Issues, issue => issue.Code == "REFERENCE_NOT_FOUND" && issue.Path == "/nodes/1/ref");

        Write(targetPath, "id: chapter\nname: 第1章\n");
        Write(FlowPath, raw);
        var report = await _validation.ValidateAsync(FlowPath, raw, CancellationToken.None);
        Assert.Empty(report.Issues);

        var workspace = new WorkspacePaths(_root);
        var masters = new MasterDataService(_paths, workspace, new MasterDataCodec(), _validation,
            new WorkspaceMutationGate(workspace), new BackupService(workspace));
        var target = await masters.ReadAsync(targetPath, CancellationToken.None);
        var rejected = await Assert.ThrowsAsync<InvalidOperationException>(() => masters.DeleteAsync(targetPath, target.Revision, CancellationToken.None));
        Assert.Contains(FlowPath, rejected.Message);
    }

    [Fact]
    public async Task NodeWithoutReferenceOrLabelAndMismatchedFileNameAreRejected()
    {
        var report = await _validation.ValidateAsync("95.design.game_flow/v1.other.yml",
            Valid.Replace("{ id: memo, label: \"Lv10\", x: 0, y: 100 }", "{ id: memo, x: 0, y: 100 }"), CancellationToken.None);
        Assert.Contains(report.Issues, issue => issue.Code == "GAME_FLOW_NODE_EMPTY" && issue.Path == "/nodes/2");
        Assert.Contains(report.Issues, issue => issue.Code == "GAME_FLOW_FILENAME");
    }

    [Fact]
    public async Task CatalogLabelsCategoryAndUsesSchemaFields()
    {
        Write(FlowPath, Valid);
        var category = await _catalog.GetAsync("95.design.game_flow", CancellationToken.None);
        Assert.Equal("ゲーム進行フロー", category.Label);
        Assert.Contains(category.Fields, field => field.Path == "/nodes/*/ref");
    }

    private GameFlowService CreateService()
    {
        var cache = new FilebaseSnapshotCache(_paths, new MasterDataCodec());
        return new GameFlowService(cache, new ProgressionDesignService(cache, _paths));
    }

    [Fact]
    public async Task ContextLinksMastersInFlowDirection()
    {
        Write("09.features.guide/v3.beginner.yml", """
            id: beginner
            rewards:
              gold: 75
              items:
                - { itemId: { ref: item:sword }, category: equipment, amount: 1 }
            """);
        Write("10.features.item/10.material/v1.pelt.yml", "id: pelt\nname: \"毛皮\"\ncategory: material\n");
        Write("40.features.mob/enemy/v1.boar.yml", """
            id: boar
            name: "イノシシ"
            drops:
              items:
                - { itemId: { ref: item:pelt }, amount: 1, rate: 50 }
            """);
        Write("40.features.mob/boss/v1.king.yml", "id: king\nname: \"王\"\n");
        Write("60.features.world/v1.field.yml", "id: field\ndisplayName: \"草原\"\nrequiredItemId:\n  ref: \"item:pelt\"\n");
        Write("65.features.dungeon/v1.cave.yml", """
            id: cave
            displayName: "洞窟"
            entry: { worldRef: world:field }
            encounter:
              normalMobPool:
                - { mobId: mob:boar, level: 5 }
              bossMobId: mob:king
            clearRewards:
              items:
                - { itemId: item:sword, rate: 5, amount: 1 }
            """);
        Write("45.features.shop/v1.weapon.yml", """
            id: weapon
            items:
              - itemId: { ref: item:sword }
                requiredItems:
                  - { itemId: { ref: item:pelt }, amount: 2 }
              - itemId: item:bow
            """);

        var links = (await CreateService().ReadContextAsync(CancellationToken.None)).Links
            .Select(link => $"{link.From} -> {link.To} {link.Label}").ToArray();

        Assert.Contains("guide:beginner -> item:sword ガイド達成報酬", links);
        Assert.Contains("mob:boar -> item:pelt ドロップ", links);
        Assert.Contains("world:field -> dungeon:cave 入場", links);
        Assert.Contains("dungeon:cave -> mob:boar 出現", links);
        Assert.Contains("dungeon:cave -> mob:king ボス", links);
        Assert.Contains("dungeon:cave -> item:sword クリア報酬", links);
        Assert.Contains("shop:weapon -> item:sword 購入", links);
        Assert.Contains("item:pelt -> shop:weapon 素材", links);
        Assert.Contains("item:pelt -> world:field 入場条件", links);
        Assert.Equal(links.Length, links.Distinct().Count());
    }

    [Fact]
    public async Task RecipeBackedShopMaterialsPointToTheShop()
    {
        Write("10.features.item/10.material/v1.gear.yml", "id: gear\nname: \"歯車\"\ncategory: material\n");
        Write("85.shared.recipe/v1.watch_exchange.yml", """
            id: watch_exchange
            type: RECIPE
            category: SHOP
            result: { itemId: { ref: item:sword }, amount: 1 }
            ingredients:
              - { itemId: { ref: item:gear }, amount: 4 }
            """);
        Write("45.features.shop/v1.clock.yml", """
            id: clock
            mode: EXCHANGE
            items:
              - itemId: { ref: item:sword }
                recipeId: { ref: recipe:watch_exchange }
            """);

        var links = (await CreateService().ReadContextAsync(CancellationToken.None)).Links
            .Select(link => $"{link.From} -> {link.To} {link.Label}").ToArray();

        Assert.Contains("item:gear -> shop:clock 素材", links);
        Assert.Contains("shop:clock -> item:sword 購入", links);
    }

    [Fact]
    public async Task ContextListsShopItemsOnceAndEquipmentClasses()
    {
        var context = await CreateService().ReadContextAsync(CancellationToken.None);
        var shop = Assert.Single(context.Shops);
        Assert.Equal("weapon", shop.Id);
        Assert.Equal(["sword", "bow"], shop.Items);
        Assert.Equal(["swordsman"], context.ItemClasses["sword"]);
        Assert.False(context.ItemClasses.ContainsKey("bow"));
    }

    [Fact]
    public async Task BundleLinksResolveDirectAndRolledItemsWithoutDuplicates()
    {
        foreach (var item in new[] { "pelt", "staff", "axe", "shield" })
            Write($"10.features.item/10.material/v1.{item}.yml", $"id: {item}\n");
        Write("10.features.item/50.bundle/v1.starter.yml", """
            id: starter
            category: bundle
            bundle:
              gold: 1500
              items:
                - { itemId: sword }
                - { itemId: item:bow }
                - { itemId: { ref: "im:pelt " } }
                - { itemId: { ref: item:sword } }
                - { itemId: missing }
                - { itemId: 99a00001 }
                - { itemId: starter }
              lootTableId: { ref: "lt:starter " }
            """);
        Write("80.shared.loot/table/v1.starter.yml", """
            id: starter
            rolls: 1
            pools: [{ ref: loot_pool:starter }]
            """);
        Write("80.shared.loot/pool/v1.starter.yml", """
            id: starter
            pick: 1
            contents:
              - { itemId: { ref: item:sword }, rate: 100 }
              - { itemId: item:staff, rate: 50 }
              - { itemId: staff, rate: 25 }
              - { itemId: item:axe, rate: 0 }
              - { itemId: item:shield, amount: "0" }
              - { itemId: missing, rate: 100 }
            """);
        var context = await CreateService().ReadContextAsync(CancellationToken.None);
        var rewards = context.Links.Where(link => link.From == "item:starter")
            .Select(link => (link.To, link.Label)).ToArray();

        Assert.Equal([
            ("item:sword", "開封"), ("item:bow", "開封"), ("item:pelt", "開封"), ("item:staff", "開封（抽選）")
        ], rewards);
        Assert.Equal(["swordsman"], context.ItemClasses["sword"]);
        Assert.Contains(context.Links, link => link is { From: "loot_table:starter", To: "item:staff", Label: "ドロップ" });
    }

    [Fact]
    public async Task CommittedStarterBundleOffersItsActualItemsInBothDirections()
    {
        var workspace = new WorkspacePaths(WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory));
        var paths = new MasterDataPaths(workspace);
        var cache = new FilebaseSnapshotCache(paths, new MasterDataCodec());
        var service = new GameFlowService(cache, new ProgressionDesignService(cache, paths));
        var context = await service.ReadContextAsync(CancellationToken.None);
        const string bundle = "item:50a00001";
        string[] rewards = ["item:10a00019", "item:40a00003", "item:40a00001", "item:40a00002", "item:40a00011"];
        Assert.Equal(rewards, context.Links.Where(link => link.From == bundle).Select(link => link.To));
        foreach (var reward in rewards)
            Assert.Single(context.Links, link => link.From == bundle && link.To == reward && link.Label == "開封");
    }

    [Fact]
    public async Task CommittedContentsExpandMobPoolsAndAllBeginnerRewards()
    {
        var workspace = new WorkspacePaths(WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory));
        var paths = new MasterDataPaths(workspace);
        var cache = new FilebaseSnapshotCache(paths, new MasterDataCodec());
        var service = new GameFlowService(cache, new ProgressionDesignService(cache, paths));
        var context = await service.ReadContextAsync(CancellationToken.None);

        Assert.Equal(10, context.Builtins.Count);
        var mob = context.Contents["mob:midgard_grassboar"];
        Assert.Equal(3, mob.Count);
        Assert.Contains("Lv.1 8 / Lv.2 16 / Lv.3 24", mob[0].Note);
        Assert.Equal<(string Ref, string? Amount, double? Rate)>([("item:10a00002", "1", 35), ("item:10a00001", "2~3", 80), ("item:10a00311", "1", 35)],
            mob[0].Entries.Select(entry => (entry.Ref, entry.Amount, entry.Rate)));
        Assert.All(mob[0].Entries, entry => Assert.Contains("幸運補正", entry.Notes!));
        Assert.Equal("loot_pool:normal_enemy_enhancement_orb_pool_tier_1", mob[1].Source);
        Assert.Equal("loot_pool:normal_enemy_support_pool_tier_1", mob[2].Source);
        Assert.Equal(3, mob[1].Entries.Count);
        Assert.Equal(2, mob[2].Entries.Count);
        Assert.Equal(2, context.Contents["loot_table:normal_enemy_common_table_tier_1"].Count);
        Assert.Equal(3, Assert.Single(context.Contents[mob[1].Source!]).Entries.Count);

        var bundle = Assert.Single(context.Contents["item:50a00001"]).Entries;
        Assert.Equal(["currency:gold", "item:10a00019", "item:40a00003", "item:40a00001", "item:40a00002", "item:40a00011"], bundle.Select(entry => entry.Ref));
        Assert.Equal("1,500", bundle[0].Amount);
        Assert.All(bundle, entry => Assert.Null(entry.Rate));
        var guide = Assert.Single(context.Contents["guide:beginner_onboarding"]).Entries;
        Assert.Equal(4, guide.Count);
        Assert.Equal("currency:gold", guide[0].Ref);
        Assert.Equal("1,500", guide[0].Amount);

        var login = context.Contents["plugin:login_bonus"].Select(group => Assert.Single(group.Entries)).ToArray();
        Assert.Equal(["currency:gold", "item:99a00008", "item:40a00002"], login.Select(entry => entry.Ref));
        Assert.Equal(["1,000", "10", "アカウントLv.と同数（最低1）"], login.Select(entry => entry.Amount));
    }

    [Fact]
    public async Task ContentsKeepBaseDropsAndShowMailAndShopCosts()
    {
        Write("40.features.mob/enemy/v1.test.yml", """
            id: test
            drops:
              exp: 8
              gold: 5
              items:
                - { itemId: 'im:sword', rate: 0.1, amount: '2~3', hidden: true }
                - { itemId: 'item:bow', rate: broken }
            levels:
              - level: 1
              - level: 2
                drops:
                  items: [{ itemId: 'item:bow', rate: 100 }]
            """);
        Write("40.features.mob/enemy/v1.broken.yml", "id: broken\ndrops: [");
        Write("05.features.mail/v1.attachments.yml", "id: attachments\nrewards: [{ itemId: bow, category: equipment, amount: 2 }]\n");
        Write("45.features.shop/v1.weapon.yml", """
            id: weapon
            items:
              - itemId: { ref: 'item:sword' }
                amount: 2
                priceGold: 150
                requiredItems: [{ itemId: 'item:99a00008', category: currency, amount: 1 }]
            """);
        var cache = new FilebaseSnapshotCache(_paths, new MasterDataCodec());
        var service = new GameFlowService(cache, new ProgressionDesignService(cache, _paths));
        var context = await service.ReadContextAsync(CancellationToken.None);
        var drops = Assert.Single(context.Contents["mob:test"]);
        Assert.Contains("Lv.1 8 / Lv.2 8", drops.Note);
        Assert.Contains("レベル別のドロップ設定あり", drops.Note);
        Assert.Equal(2, drops.Entries.Count);
        Assert.Equal("5", drops.Entries[0].Amount);
        Assert.Equal("item:sword", drops.Entries[1].Ref);
        Assert.Equal(0.1, drops.Entries[1].Rate);
        Assert.Equal(["図鑑に表示されない"], drops.Entries[1].Notes);
        Assert.DoesNotContain("mob:broken", context.Contents.Keys);
        var attachment = Assert.Single(Assert.Single(context.Contents["mail:attachments"]).Entries);
        Assert.Equal("item:bow", attachment.Ref);
        Assert.Equal("2", attachment.Amount);
        var product = Assert.Single(Assert.Single(context.Contents["shop:weapon"]).Entries);
        Assert.Equal("2", product.Amount);
        Assert.Equal(["150ゴールド", "無償アストラルド ×1"], product.Notes);
    }

    [Fact]
    public async Task CommittedFlowsPassValidation()
    {
        var root = WorkspacePaths.ResolveWorkspaceRoot(null, AppContext.BaseDirectory);
        var workspace = new WorkspacePaths(root);
        var paths = new MasterDataPaths(workspace);
        var backups = new BackupService(workspace);
        var skillTree = new ValidationService(workspace, new SchemaCatalog(workspace), new PluginConfigService(workspace, backups), new MasterTagCatalog(workspace));
        var validation = new MasterDataValidation(paths, new MasterDataCodec(), new MasterDataCatalog(paths), skillTree);
        var flows = paths.Enumerate("95.design.game_flow").Where(MasterDataPaths.IsData).Select(paths.Relative).Where(GameFlowValidation.IsFlow).ToArray();
        Assert.NotEmpty(flows);
        foreach (var flow in flows)
        {
            var report = await validation.ValidateAsync(flow, await File.ReadAllTextAsync(paths.Resolve(flow)), CancellationToken.None);
            Assert.True(report.IsValid, flow + "\n" + string.Join("\n", report.Issues.Select(issue => $"{issue.Code} {issue.Path} {issue.Message}")));
        }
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
