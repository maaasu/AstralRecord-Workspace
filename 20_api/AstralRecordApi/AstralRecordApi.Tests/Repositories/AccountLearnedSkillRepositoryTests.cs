using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using AstralRecordApi.Tests.TestSupport;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Storage;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public class AccountLearnedSkillRepositoryTests
{
    /// <summary>
    /// 検証契約: 同じ operationId の再送は個体作成・素材消費を再実行せず、現在の所有entry snapshotだけを再取得して返す。
    /// </summary>
    [Fact]
    public async Task LearnAsync_ReplaysOperationWithoutDuplicatingMutation()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var master = await fixture.MasterDb.Entries.SingleAsync(entry => entry.MasterId == "adventurer_smash");
        master.PayloadJson = master.PayloadJson.Replace(
            "\"maxLevel\":5,",
            "\"maxLevel\":5,\"learnRequiredItems\":[{\"itemId\":\"skill_gem_raw\",\"amount\":1}],");
        await fixture.MasterDb.SaveChangesAsync();
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var materialEntryId = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 2);
        var operationId = Guid.NewGuid();
        var request = new AccountLearnedSkillLearnRequest
        {
            SkillId = "adventurer_smash",
            OperationId = operationId,
            UpdatedBy = accountId,
        };

        AccountLearnedSkillMutationResult first;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            first = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, request);
        }

        var currentEntry = await fixture.PlayerDb.InventoryEntries
            .SingleAsync(entry => entry.InventoryEntryId == materialEntryId);
        currentEntry.Quantity = 7;
        currentEntry.UpdatedAt = DateTime.UtcNow;
        await fixture.PlayerDb.SaveChangesAsync();

        AccountLearnedSkillMutationResult replay;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            replay = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, request);
        }

        Assert.True(first.Succeeded);
        Assert.True(replay.Succeeded);
        Assert.Equal(first.Skill!.LearnedSkillId, replay.Skill!.LearnedSkillId);
        Assert.NotNull(first.InventorySnapshot);
        Assert.Equal(1, Assert.Single(first.InventorySnapshot!.Entries).Quantity);
        Assert.NotNull(replay.InventorySnapshot);
        Assert.Contains(materialEntryId, replay.InventorySnapshot!.CoveredEntryIds);
        Assert.Equal(7, Assert.Single(replay.InventorySnapshot.Entries).Quantity);
        Assert.Equal(1, await fixture.PlayerDb.AccountLearnedSkills.CountAsync(skill => !skill.IsDeleted));
        Assert.Equal(1, await fixture.PlayerDb.AccountLearnedSkillOperations.CountAsync());
    }

    /// <summary>
    /// 検証契約: operationId を異なる要求で再利用した場合は、二つ目の mutation を実行せず409相当の failure を返す。
    /// </summary>
    [Fact]
    public async Task LearnAsync_RejectsOperationIdReuseForDifferentRequest()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var operationId = Guid.NewGuid();
        var first = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
            {
                SkillId = "adventurer_smash",
                OperationId = operationId,
                UpdatedBy = accountId,
            });
        var conflict = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
            {
                SkillId = "adventurer_smash",
                OperationId = operationId,
                UpdatedBy = Guid.NewGuid(),
            });

        Assert.True(first.Succeeded);
        Assert.Equal(AccountLearnedSkillMutationFailure.IdempotencyConflict, conflict.Failure);
        Assert.Equal(1, await fixture.PlayerDb.AccountLearnedSkills.CountAsync(skill => !skill.IsDeleted));
        Assert.Equal(1, await fixture.PlayerDb.AccountLearnedSkillOperations.CountAsync());
    }

    /// <summary>
    /// 検証契約: 無条件習得では、同一skillIdを別UUIDの個体として何個でも習得できる。
    /// </summary>
    [Fact]
    public async Task LearnAsync_CreatesIndependentDuplicateInstances()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var repository = new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb);

        var first = await repository.LearnAsync(accountId, new AccountLearnedSkillLearnRequest
        {
            SkillId = "adventurer_smash",
            UpdatedBy = accountId,
        });
        var second = await repository.LearnAsync(accountId, new AccountLearnedSkillLearnRequest
        {
            SkillId = "adventurer_smash",
            UpdatedBy = accountId,
        });

        Assert.True(first.Succeeded);
        Assert.True(second.Succeeded);
        Assert.NotEqual(first.Skill!.LearnedSkillId, second.Skill!.LearnedSkillId);
        Assert.All([first.Skill, second.Skill], learned =>
        {
            Assert.Equal("adventurer_smash", learned.SkillId);
            Assert.Equal(1, learned.Level);
        });
        Assert.Equal(2, await fixture.PlayerDb.AccountLearnedSkills.CountAsync(skill => !skill.IsDeleted));
        Assert.Empty(await fixture.PlayerDb.InventoryEntries.ToListAsync());
    }

    /// <summary>
    /// 検証契約: required items は複数stackから原子的に消費し、不足時は習得も消費もしない。
    /// </summary>
    [Fact]
    public async Task LearnAsync_ConsumesRequiredItemsAcrossMultipleStacksAndRejectsShortage()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var master = await fixture.MasterDb.Entries.SingleAsync(entry => entry.MasterId == "adventurer_smash");
        master.PayloadJson = master.PayloadJson.Replace(
            "\"maxLevel\":5,",
            "\"maxLevel\":5,\"learnRequiredItems\":[{\"itemId\":\"skill_gem_raw\",\"amount\":3}],");
        await fixture.MasterDb.SaveChangesAsync();
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var first = await fixture.AddInventoryEntryAsync(accountId, "material", "skill_gem_raw", 1);
        var second = await fixture.AddInventoryEntryAsync(accountId, "material", "skill_gem_raw", 2);

        var learned = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .LearnAsync(accountId, new AccountLearnedSkillLearnRequest { SkillId = "adventurer_smash", UpdatedBy = accountId });

        Assert.True(learned.Succeeded);
        Assert.True((await fixture.PlayerDb.InventoryEntries.SingleAsync(entry => entry.InventoryEntryId == first)).IsDeleted);
        Assert.True((await fixture.PlayerDb.InventoryEntries.SingleAsync(entry => entry.InventoryEntryId == second)).IsDeleted);

        var rejected = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .LearnAsync(accountId, new AccountLearnedSkillLearnRequest { SkillId = "adventurer_smash", UpdatedBy = accountId });
        Assert.Equal(AccountLearnedSkillMutationFailure.InvalidMaterial, rejected.Failure);
    }

    /// <summary>
    /// 検証契約: required items は通常アイテム共通消費順でBAGのslot降順から使い、HOTBARよりBAGを優先し、STORAGEとinstance itemを除外する。
    /// </summary>
    [Fact]
    public async Task LearnAsync_UsesCommonNormalItemConsumptionOrder()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var master = await fixture.MasterDb.Entries.SingleAsync(entry => entry.MasterId == "adventurer_smash");
        master.PayloadJson = master.PayloadJson.Replace(
            "\"maxLevel\":5,",
            "\"maxLevel\":5,\"learnRequiredItems\":[{\"itemId\":\"skill_gem_raw\",\"amount\":1}],");
        await fixture.MasterDb.SaveChangesAsync();
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var storage = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 1, "STORAGE", 20,
            Guid.Parse("00000000-0000-0000-0000-000000000001"));
        var hotbar = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 1, "HOTBAR", 8,
            Guid.Parse("00000000-0000-0000-0000-000000000002"));
        var instance = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 1, "BAG", 9,
            Guid.Parse("00000000-0000-0000-0000-000000000003"), "ITEM_INSTANCE", Guid.NewGuid());
        var bagLowSlot = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 1, "BAG", 1,
            Guid.Parse("00000000-0000-0000-0000-000000000004"));
        var bagHighSlot = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 2, "BAG", 5,
            Guid.Parse("00000000-0000-0000-0000-000000000005"));

        var learned = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
            {
                SkillId = "adventurer_smash",
                UpdatedBy = accountId,
            });

        Assert.True(learned.Succeeded);
        var consumedEntry = await fixture.PlayerDb.InventoryEntries.SingleAsync(
            entry => entry.InventoryEntryId == bagHighSlot);
        Assert.False(consumedEntry.IsDeleted);
        Assert.Equal(1, consumedEntry.Quantity);
        Assert.Collection(
            learned.ConsumedMaterials!,
            material =>
            {
                Assert.Equal(bagHighSlot, material.InventoryEntryId);
                Assert.Equal(1, material.ConsumedAmount);
            });
        Assert.All([storage, hotbar, instance, bagLowSlot], entryId =>
        {
            var entry = fixture.PlayerDb.InventoryEntries.Single(candidate => candidate.InventoryEntryId == entryId);
            Assert.False(entry.IsDeleted);
            Assert.Equal(1, entry.Quantity);
        });
    }

    /// <summary>
    /// 検証契約: 指定個体だけを1レベル上げ、同じequipGroupIdのシジルを重複装着しない。
    /// </summary>
    [Fact]
    public async Task UpgradeAndAttachSigil_UseSelectedInstanceAndRejectDuplicateGroup()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        await fixture.SeedMasterAsync("cooldown_sigil", "item", "sigil");
        await fixture.SeedMasterAsync("cooldown_sigil_ii", "item", "sigil");
        await fixture.SeedMasterAsync("bragi_orb", "item", "orb");
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var firstSigil = await fixture.AddInventoryEntryAsync(accountId, "sigil", "cooldown_sigil", 2);
        var secondSigil = await fixture.AddInventoryEntryAsync(accountId, "sigil", "cooldown_sigil_ii", 1);
        var bragiOrb = await fixture.AddInventoryEntryAsync(accountId, "orb", "bragi_orb", 2);
        AccountLearnedSkillResponse learned;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
                {
                    SkillId = "adventurer_smash",
                    UpdatedBy = accountId,
                })).Skill!;
        }
        AccountLearnedSkillMutationResult upgraded;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            upgraded = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LevelUpAsync(accountId, learned.LearnedSkillId, new AccountLearnedSkillLevelUpRequest
                {
                    UpdatedBy = accountId,
                });
        }
        AccountLearnedSkillMutationResult attached;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            attached = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest
                {
                    SigilId = "cooldown_sigil",
                    SigilInventoryEntryId = firstSigil,
                    OrbInventoryEntryId = bragiOrb,
                    UpdatedBy = accountId,
                });
        }
        AccountLearnedSkillMutationResult duplicate;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            duplicate = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest
                {
                    SigilId = "cooldown_sigil_ii",
                    SigilInventoryEntryId = secondSigil,
                    OrbInventoryEntryId = bragiOrb,
                    UpdatedBy = accountId,
                });
        }

        Assert.True(upgraded.Succeeded);
        Assert.Equal(2, upgraded.Skill!.Level);
        Assert.True(attached.Succeeded);
        Assert.Single(attached.Skill!.Sigils);
        Assert.Equal(AccountLearnedSkillMutationFailure.DuplicateSigilGroup, duplicate.Failure);
        Assert.Equal(1, (await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == firstSigil)).Quantity);
        Assert.False((await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == secondSigil)).IsDeleted);
        Assert.Equal(1, (await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == bragiOrb)).Quantity);
    }

    /// <summary>
    /// 検証契約: Pluginが選択したentry・数量・レベル・versionをAPIが再検証し、指定entryだけを消費する。
    /// </summary>
    [Fact]
    public async Task LevelUpAsync_AcceptsExactPluginPaymentAndState()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var master = await fixture.MasterDb.Entries.SingleAsync(entry => entry.MasterId == "adventurer_smash");
        master.PayloadJson = master.PayloadJson.Replace(
            "\"maxLevel\":5,",
            "\"maxLevel\":5,\"levelUpRequiredItems\":[{\"itemId\":\"skill_gem_raw\",\"amount\":2}],");
        await fixture.MasterDb.SaveChangesAsync();
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var materialEntryId = await fixture.AddInventoryEntryAsync(
            accountId, "material", "skill_gem_raw", 2);
        AccountLearnedSkillResponse learned;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
                {
                    SkillId = "adventurer_smash",
                    UpdatedBy = accountId,
                })).Skill!;
        }

        AccountLearnedSkillMutationResult result;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            result = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LevelUpAsync(accountId, learned.LearnedSkillId, new AccountLearnedSkillLevelUpRequest
                {
                    UpdatedBy = accountId,
                    ExpectedLevel = 1,
                    TargetLevel = 2,
                    ExpectedVersion = 1,
                    TargetVersion = 2,
                    MaterialPayments =
                    [
                        new AccountLearnedSkillMaterialPaymentRequest
                        {
                            InventoryEntryId = materialEntryId,
                            Amount = 2,
                        },
                    ],
                });
        }

        Assert.True(result.Succeeded);
        Assert.Equal(2, result.Skill!.Level);
        Assert.Equal(2, result.Skill.Version);
        Assert.Collection(result.ConsumedMaterials!, payment =>
        {
            Assert.Equal(materialEntryId, payment.InventoryEntryId);
            Assert.Equal(2, payment.ConsumedAmount);
        });
        Assert.True((await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == materialEntryId)).IsDeleted);
    }

    /// <summary>
    /// 検証契約: シジルは装着後に取り外し不可のため、DetachSigilAsync は SigilDetachDisabled で拒否し、
    /// 装着済みシジルとオーブを一切変更しない。
    /// </summary>
    [Fact]
    public async Task DetachSigilAsync_RejectsDetachAndKeepsSigilAndOrbIntact()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        await fixture.SeedMasterAsync("cooldown_sigil", "item", "sigil");
        await fixture.SeedMasterAsync("bragi_orb", "item", "orb");
        await fixture.SeedMasterAsync("mimir_orb", "item", "orb");
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var sigilEntryId = await fixture.AddInventoryEntryAsync(accountId, "sigil", "cooldown_sigil", 1);
        var bragiOrb = await fixture.AddInventoryEntryAsync(accountId, "orb", "bragi_orb", 2);
        var mimirOrb = await fixture.AddInventoryEntryAsync(accountId, "orb", "mimir_orb", 2);

        AccountLearnedSkillResponse learned;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
                {
                    SkillId = "adventurer_smash",
                    UpdatedBy = accountId,
                })).Skill!;
        }
        AccountLearnedSkillMutationResult attachedResult;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            attachedResult = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .AttachSigilAsync(accountId, learned.LearnedSkillId, new AccountLearnedSkillAttachSigilRequest
                {
                    SigilId = "cooldown_sigil",
                    SigilInventoryEntryId = sigilEntryId,
                    OrbInventoryEntryId = bragiOrb,
                    UpdatedBy = accountId,
                });
        }
        var attached = attachedResult.Skill!;

        AccountLearnedSkillMutationResult detached;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            detached = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .DetachSigilAsync(
                    accountId,
                    learned.LearnedSkillId,
                    attached.Sigils.Single().LearnedSkillSigilId,
                    new AccountLearnedSkillDetachSigilRequest
                    {
                        OrbInventoryEntryId = mimirOrb,
                        UpdatedBy = accountId,
                    });
        }

        Assert.False(detached.Succeeded);
        Assert.Equal(AccountLearnedSkillMutationFailure.SigilDetachDisabled, detached.Failure);
        Assert.False((await fixture.PlayerDb.AccountLearnedSkillSigils.AsNoTracking()
            .SingleAsync(sigil => sigil.LearnedSkillSigilId == attached.Sigils.Single().LearnedSkillSigilId)).IsDeleted);
        Assert.Equal(1, (await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == bragiOrb)).Quantity);
        Assert.Equal(2, (await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == mimirOrb)).Quantity);
    }

    /// <summary>
    /// 検証契約: シジルの3階層適用範囲（ALL / TAG / SKILL）に応じて装着可否を判定する。
    /// </summary>
    [Fact]
    public async Task AttachSigilAsync_EvaluatesThreeTierTargetScopes()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedCustomMasterAsync("mage_fireball", "skill", null, """
            {
              "schemaVersion": 1,
              "id": "mage_fireball",
              "type": "SKILL",
              "implementationId": "mage_fireball",
              "name": "ファイアボール",
              "maxLevel": 5,
              "tags": ["fire", "projectile"],
              "sigilSlotsByLevel": [
                { "level": 1, "slots": 3 }
              ],
              "allowedSigilIds": []
            }
            """);
        await fixture.SeedCustomMasterAsync("sigil_all", "item", "sigil", """
            {
              "schemaVersion": 1,
              "id": "sigil_all",
              "category": "sigil",
              "name": "汎用シジル",
              "icon": "LINGERING_POTION",
              "rarity": "COMMON",
              "sigil": { "equipGroupId": "power", "tier": 1, "targetScope": "ALL", "modifiers": [{ "status": "SKILL_DAMAGE_INCREASE", "value": 5 }] }
            }
            """);
        await fixture.SeedCustomMasterAsync("sigil_tag_match", "item", "sigil", """
            {
              "schemaVersion": 1,
              "id": "sigil_tag_match",
              "category": "sigil",
              "name": "追尾シジル",
              "icon": "LINGERING_POTION",
              "rarity": "RARE",
              "sigil": { "equipGroupId": "trajectory", "tier": 3, "targetScope": "TAG", "requiredTags": ["projectile"], "behaviors": [{ "id": "homing" }] }
            }
            """);
        await fixture.SeedCustomMasterAsync("sigil_tag_miss", "item", "sigil", """
            {
              "schemaVersion": 1,
              "id": "sigil_tag_miss",
              "category": "sigil",
              "name": "氷専用シジル",
              "icon": "LINGERING_POTION",
              "rarity": "RARE",
              "sigil": { "equipGroupId": "ice_special", "tier": 3, "targetScope": "TAG", "requiredTags": ["ice"] }
            }
            """);
        await fixture.SeedCustomMasterAsync("sigil_skill_match", "item", "sigil", """
            {
              "schemaVersion": 1,
              "id": "sigil_skill_match",
              "category": "sigil",
              "name": "火球特化シジル",
              "icon": "LINGERING_POTION",
              "rarity": "EPIC",
              "sigil": { "equipGroupId": "fireball_special", "tier": 5, "targetScope": "SKILL", "targetSkillIds": ["skill:mage_fireball"] }
            }
            """);
        await fixture.SeedMasterAsync("bragi_orb", "item", "orb");

        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var eAll = await fixture.AddInventoryEntryAsync(accountId, "sigil", "sigil_all", 1);
        var eTagMatch = await fixture.AddInventoryEntryAsync(accountId, "sigil", "sigil_tag_match", 1);
        var eTagMiss = await fixture.AddInventoryEntryAsync(accountId, "sigil", "sigil_tag_miss", 1);
        var eSkillMatch = await fixture.AddInventoryEntryAsync(accountId, "sigil", "sigil_skill_match", 1);
        var orb = await fixture.AddInventoryEntryAsync(accountId, "orb", "bragi_orb", 5);

        AccountLearnedSkillResponse learned;
        await using (var db = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(db, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest { SkillId = "mage_fireball", UpdatedBy = accountId })).Skill!;
        }

        await using (var db = fixture.CreatePlayerDb())
        {
            var repo = new AccountLearnedSkillRepository(db, fixture.MasterDb);
            var rAll = await repo.AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest { SigilId = "sigil_all", SigilInventoryEntryId = eAll, OrbInventoryEntryId = orb, UpdatedBy = accountId });
            Assert.True(rAll.Succeeded);
        }
        await using (var db = fixture.CreatePlayerDb())
        {
            var repo = new AccountLearnedSkillRepository(db, fixture.MasterDb);
            var rTag = await repo.AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest { SigilId = "sigil_tag_match", SigilInventoryEntryId = eTagMatch, OrbInventoryEntryId = orb, UpdatedBy = accountId });
            Assert.True(rTag.Succeeded);
        }
        await using (var db = fixture.CreatePlayerDb())
        {
            var repo = new AccountLearnedSkillRepository(db, fixture.MasterDb);
            var rMiss = await repo.AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest { SigilId = "sigil_tag_miss", SigilInventoryEntryId = eTagMiss, OrbInventoryEntryId = orb, UpdatedBy = accountId });
            Assert.False(rMiss.Succeeded);
            Assert.Equal(AccountLearnedSkillMutationFailure.SigilNotAllowed, rMiss.Failure);
        }
        await using (var db = fixture.CreatePlayerDb())
        {
            var repo = new AccountLearnedSkillRepository(db, fixture.MasterDb);
            var rSkill = await repo.AttachSigilAsync(accountId, learned.LearnedSkillId,
                new AccountLearnedSkillAttachSigilRequest { SigilId = "sigil_skill_match", SigilInventoryEntryId = eSkillMatch, OrbInventoryEntryId = orb, UpdatedBy = accountId });
            Assert.True(rSkill.Succeeded);
            Assert.Equal(3, rSkill.Skill!.Sigils.Count);
        }
    }

    /// <summary>
    /// 検証契約: 許可されていないシジルは消費せず、素材選択段階の拒否と同じ理由で API も拒否する。
    /// </summary>
    [Fact]
    public async Task AttachSigilAsync_RejectsUnsupportedSigilWithoutConsumingIt()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        await fixture.SeedMasterAsync("homing_fireball_sigil", "item", "sigil");
        await fixture.SeedMasterAsync("bragi_orb", "item", "orb");
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var sigilEntryId = await fixture.AddInventoryEntryAsync(
            accountId, "sigil", "homing_fireball_sigil", 1);
        var bragiOrb = await fixture.AddInventoryEntryAsync(accountId, "orb", "bragi_orb", 1);

        AccountLearnedSkillResponse learned;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
                {
                    SkillId = "adventurer_smash",
                    UpdatedBy = accountId,
                })).Skill!;
        }
        AccountLearnedSkillMutationResult rejected;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            rejected = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .AttachSigilAsync(accountId, learned.LearnedSkillId, new AccountLearnedSkillAttachSigilRequest
                {
                    SigilId = "homing_fireball_sigil",
                    SigilInventoryEntryId = sigilEntryId,
                    OrbInventoryEntryId = bragiOrb,
                    UpdatedBy = accountId,
                });
        }

        Assert.False(rejected.Succeeded);
        Assert.Equal(AccountLearnedSkillMutationFailure.SigilNotAllowed, rejected.Failure);
        var sigilEntry = await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == sigilEntryId);
        Assert.Equal(1, sigilEntry.Quantity);
        Assert.False(sigilEntry.IsDeleted);
        var orbEntry = await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == bragiOrb);
        Assert.Equal(1, orbEntry.Quantity);
        Assert.False(orbEntry.IsDeleted);
    }

    /// <summary>
    /// 検証契約: シジル装着では SIGIL_ATTACH 以外のオーブを受け付けず、シジルとオーブを消費しない。
    /// </summary>
    [Fact]
    public async Task AttachSigilAsync_RejectsWrongOrbWithoutConsumingMaterials()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        await fixture.SeedMasterAsync("cooldown_sigil", "item", "sigil");
        await fixture.SeedMasterAsync("mimir_orb", "item", "orb");
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var sigilEntryId = await fixture.AddInventoryEntryAsync(accountId, "sigil", "cooldown_sigil", 1);
        var mimirOrb = await fixture.AddInventoryEntryAsync(accountId, "orb", "mimir_orb", 1);

        AccountLearnedSkillResponse learned;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            learned = (await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .LearnAsync(accountId, new AccountLearnedSkillLearnRequest
                {
                    SkillId = "adventurer_smash",
                    UpdatedBy = accountId,
                })).Skill!;
        }

        AccountLearnedSkillMutationResult rejected;
        await using (var requestDb = fixture.CreatePlayerDb())
        {
            rejected = await new AccountLearnedSkillRepository(requestDb, fixture.MasterDb)
                .AttachSigilAsync(accountId, learned.LearnedSkillId, new AccountLearnedSkillAttachSigilRequest
                {
                    SigilId = "cooldown_sigil",
                    SigilInventoryEntryId = sigilEntryId,
                    OrbInventoryEntryId = mimirOrb,
                    UpdatedBy = accountId,
                });
        }

        Assert.False(rejected.Succeeded);
        Assert.Equal(AccountLearnedSkillMutationFailure.InvalidMaterial, rejected.Failure);
        var sigilEntry = await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == sigilEntryId);
        Assert.Equal(1, sigilEntry.Quantity);
        Assert.False(sigilEntry.IsDeleted);
        var orbEntry = await fixture.PlayerDb.InventoryEntries.AsNoTracking()
            .SingleAsync(entry => entry.InventoryEntryId == mimirOrb);
        Assert.Equal(1, orbEntry.Quantity);
        Assert.False(orbEntry.IsDeleted);
    }

    /// <summary>
    /// 設計入力: 00_docs/40_Database設計書/table-definitions/AstralRecord/dbo.player_mail_delivery.md
    /// 検証契約: ロード時にマスタ上無効な装着シジルを削除し、同じシジルを動的お詫びメールで返却する。
    /// </summary>
    [Fact]
    public async Task GetByAccountIdAsync_ReconcilesInvalidSigilAndCreatesCompensationMail()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        await fixture.SeedMasterAsync("homing_fireball_sigil", "item", "sigil");
        var accountId = Guid.NewGuid();
        var userId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId, userId);
        var now = DateTime.UtcNow;
        var learned = new AccountLearnedSkillEntity
        {
            LearnedSkillId = Guid.NewGuid(),
            AccountId = accountId,
            SkillId = "adventurer_smash",
            Level = 1,
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        };
        learned.Sigils.Add(new AccountLearnedSkillSigilEntity
        {
            LearnedSkillSigilId = Guid.NewGuid(),
            LearnedSkillId = learned.LearnedSkillId,
            SigilId = "homing_fireball_sigil",
            EquipGroupId = "fireball_trajectory",
            SlotIndex = 0,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        });
        fixture.PlayerDb.AccountLearnedSkills.Add(learned);
        await fixture.PlayerDb.SaveChangesAsync();
        var sigilMaster = await fixture.MasterDb.Entries
            .SingleAsync(entry => entry.MasterId == "homing_fireball_sigil");
        sigilMaster.IsDeleted = true;
        await fixture.MasterDb.SaveChangesAsync();

        var repository = new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb);
        var result = await repository.GetByAccountIdAsync(accountId);

        Assert.Empty(Assert.Single(result).Sigils);
        Assert.True(await fixture.PlayerDb.AccountLearnedSkillSigils
            .AnyAsync(sigil => sigil.SigilId == "homing_fireball_sigil" && sigil.IsDeleted));
        var delivery = await fixture.PlayerDb.PlayerMailDeliveries.AsNoTracking().SingleAsync();
        var mail = JsonSerializer.Deserialize<MailResponse>(delivery.PayloadJson,
            new JsonSerializerOptions { PropertyNameCaseInsensitive = true });
        Assert.NotNull(mail);
        var reward = Assert.Single(mail.Rewards);
        Assert.Equal("homing_fireball_sigil", reward.ItemId);
        Assert.Equal("sigil", reward.Category);
        Assert.Equal(1, reward.Amount);
        Assert.NotNull(new ItemRepository(fixture.MasterDb).GetById("homing_fireball_sigil"));
    }

    /// <summary>
    /// 検証契約: skill master削除時は習得個体とそのbindをロード時に無効化する。
    /// </summary>
    [Fact]
    public async Task GetByAccountIdAsync_RemovesDeletedSkillLearnedInstanceAndBindings()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var now = DateTime.UtcNow;
        var learnedSkillId = Guid.NewGuid();
        fixture.PlayerDb.AccountLearnedSkills.Add(new AccountLearnedSkillEntity
        {
            LearnedSkillId = learnedSkillId,
            AccountId = accountId,
            SkillId = "adventurer_smash",
            Level = 3,
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        });
        fixture.PlayerDb.SkillBindPresets.Add(new SkillBindPresetEntity
        {
            SkillBindPresetId = Guid.NewGuid(),
            AccountId = accountId,
            PresetIndex = 1,
            ActiveSkillSlotsJson = JsonSerializer.Serialize(new string?[] { learnedSkillId.ToString() }),
            LeftClickSkillId = learnedSkillId.ToString(),
            PassiveSkillSlotsJson = JsonSerializer.Serialize(new string?[] { null, learnedSkillId.ToString() }),
            IsUnlocked = true,
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        });
        await fixture.PlayerDb.SaveChangesAsync();
        var skillMaster = await fixture.MasterDb.Entries.SingleAsync(entry => entry.MasterId == "adventurer_smash");
        skillMaster.IsDeleted = true;
        await fixture.MasterDb.SaveChangesAsync();

        var result = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .GetByAccountIdAsync(accountId);

        Assert.Empty(result);
        Assert.True((await fixture.PlayerDb.AccountLearnedSkills.AsNoTracking()
            .SingleAsync(skill => skill.LearnedSkillId == learnedSkillId)).IsDeleted);
        var preset = await fixture.PlayerDb.SkillBindPresets.AsNoTracking().SingleAsync();
        Assert.DoesNotContain(learnedSkillId.ToString(), preset.ActiveSkillSlotsJson, StringComparison.OrdinalIgnoreCase);
        Assert.DoesNotContain(learnedSkillId.ToString(), preset.PassiveSkillSlotsJson, StringComparison.OrdinalIgnoreCase);
        Assert.Equal("__weapon_normal_attack__", preset.LeftClickSkillId);
    }

    /// <summary>
    /// 検証契約: SQL Server のリトライ実行戦略が有効でも、ログイン時の習得済みスキル照合は
    /// 実行戦略のスコープ内で Serializable transaction を開始して500にならない。
    /// </summary>
    [Fact]
    public async Task GetByAccountIdAsync_ReconcilesInsideRetryExecutionStrategy()
    {
        await using var fixture = await TestDatabase.CreateAsync(useRetryingExecutionStrategy: true);
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);

        var result = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .GetByAccountIdAsync(accountId);

        Assert.Empty(result);
    }

    /// <summary>
    /// 検証契約: 忘却は指定個体と装着シジルだけを論理削除し、全プリセットの同UUIDバインドを保持する。同じ operationId の再送は削除を再実行せず保存済み結果を返す。
    /// </summary>
    [Fact]
    public async Task ForgetAsync_DeletesInstanceAndSigilsButKeepsBindings()
    {
        await using var fixture = await TestDatabase.CreateAsync();
        await fixture.SeedMasterAsync("adventurer_smash", "skill", null);
        var accountId = Guid.NewGuid();
        await fixture.AddAccountAsync(accountId);
        var learnedSkillId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
        var now = DateTime.UtcNow;
        var learned = new AccountLearnedSkillEntity
        {
            LearnedSkillId = learnedSkillId,
            AccountId = accountId,
            SkillId = "adventurer_smash",
            Level = 1,
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        };
        learned.Sigils.Add(new AccountLearnedSkillSigilEntity
        {
            LearnedSkillSigilId = Guid.NewGuid(),
            LearnedSkillId = learnedSkillId,
            SigilId = "cooldown_sigil",
            EquipGroupId = "cooldown",
            SlotIndex = 0,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        });
        fixture.PlayerDb.AccountLearnedSkills.Add(learned);
        fixture.PlayerDb.SkillBindPresets.Add(new SkillBindPresetEntity
        {
            SkillBindPresetId = Guid.NewGuid(),
            AccountId = accountId,
            PresetIndex = 1,
            ActiveSkillSlotsJson = JsonSerializer.Serialize(new string?[] { learnedSkillId.ToString() }),
            LeftClickSkillId = learnedSkillId.ToString(),
            PassiveSkillSlotsJson = JsonSerializer.Serialize(new string?[] { learnedSkillId.ToString() }),
            IsUnlocked = true,
            Version = 1,
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        });
        await fixture.PlayerDb.SaveChangesAsync();

        var result = await new AccountLearnedSkillRepository(fixture.PlayerDb, fixture.MasterDb)
            .ForgetAsync(accountId, learnedSkillId, new AccountLearnedSkillForgetRequest
            {
                OperationId = operationId,
                UpdatedBy = accountId,
            });

        Assert.True(result.Succeeded);
        Assert.True((await fixture.PlayerDb.AccountLearnedSkills.AsNoTracking()
            .SingleAsync(skill => skill.LearnedSkillId == learnedSkillId)).IsDeleted);
        Assert.True(await fixture.PlayerDb.AccountLearnedSkillSigils.AsNoTracking()
            .AllAsync(sigil => sigil.IsDeleted));
        var preset = await fixture.PlayerDb.SkillBindPresets.AsNoTracking().SingleAsync();
        Assert.Contains(learnedSkillId.ToString(), preset.ActiveSkillSlotsJson, StringComparison.OrdinalIgnoreCase);
        Assert.Contains(learnedSkillId.ToString(), preset.PassiveSkillSlotsJson, StringComparison.OrdinalIgnoreCase);
        Assert.Equal(learnedSkillId.ToString(), preset.LeftClickSkillId);

        await using var replayDb = fixture.CreatePlayerDb();
        var replay = await new AccountLearnedSkillRepository(replayDb, fixture.MasterDb)
            .ForgetAsync(accountId, learnedSkillId, new AccountLearnedSkillForgetRequest
            {
                OperationId = operationId,
                UpdatedBy = accountId,
            });

        Assert.True(replay.Succeeded);
        Assert.Equal(result.Skill!.LearnedSkillId, replay.Skill!.LearnedSkillId);
        Assert.Equal(result.Skill.Version, replay.Skill.Version);
        Assert.Equal(1, await fixture.PlayerDb.AccountLearnedSkillOperations.CountAsync());
    }

    private sealed class TestDatabase : IAsyncDisposable
    {
        private readonly SqliteConnection playerConnection;
        private readonly SqliteConnection masterConnection;
        public AstralRecordDbContext PlayerDb { get; }
        public MasterDataDbContext MasterDb { get; }

        private TestDatabase(
            SqliteConnection playerConnection,
            SqliteConnection masterConnection,
            AstralRecordDbContext playerDb,
            MasterDataDbContext masterDb)
        {
            this.playerConnection = playerConnection;
            this.masterConnection = masterConnection;
            PlayerDb = playerDb;
            MasterDb = masterDb;
        }

        public static async Task<TestDatabase> CreateAsync(bool useRetryingExecutionStrategy = false)
        {
            var playerConnection = new SqliteConnection("Data Source=:memory:");
            var masterConnection = new SqliteConnection("Data Source=:memory:");
            await playerConnection.OpenAsync();
            await masterConnection.OpenAsync();
            var playerOptions = new DbContextOptionsBuilder<AstralRecordDbContext>();
            if (useRetryingExecutionStrategy)
            {
                playerOptions.UseSqlite(playerConnection, sqlite => sqlite.ExecutionStrategy(
                    dependencies => new RetryingTestExecutionStrategy(dependencies)));
            }
            else
            {
                playerOptions.UseSqlite(playerConnection);
            }
            var playerDb = new AstralRecordDbContext(playerOptions.Options);
            var masterDb = new MasterDataDbContext(
                new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(masterConnection).Options);
            await CreatePlayerSchemaAsync(playerDb);
            await MasterDataTestSeed.CreateSchemaAsync(masterDb);
            return new TestDatabase(playerConnection, masterConnection, playerDb, masterDb);
        }

        private sealed class RetryingTestExecutionStrategy(ExecutionStrategyDependencies dependencies)
            : ExecutionStrategy(dependencies, maxRetryCount: 1, maxRetryDelay: TimeSpan.Zero)
        {
            protected override bool ShouldRetryOn(Exception exception) => false;
        }

        public async Task SeedMasterAsync(string masterId, string masterType, string? category)
            => await MasterDataTestSeed.SeedInlinePayloadAsync(
                MasterDb,
                MasterDataTestFixtures.Get(masterId),
                masterType,
                category);

        public async Task SeedCustomMasterAsync(string masterId, string masterType, string? category, string payloadJson)
            => await MasterDataTestSeed.SeedInlinePayloadAsync(
                MasterDb,
                payloadJson,
                masterType,
                category);

        public AstralRecordDbContext CreatePlayerDb()
            => new(new DbContextOptionsBuilder<AstralRecordDbContext>()
                .UseSqlite(playerConnection)
                .Options);

        public async Task AddAccountAsync(Guid accountId, Guid? userId = null)
            => await PlayerDb.Database.ExecuteSqlInterpolatedAsync(
                $"INSERT INTO account (uuid, user_id, is_deleted) VALUES ({accountId}, {userId ?? Guid.NewGuid()}, {false})");

        public async Task<Guid> AddInventoryEntryAsync(
            Guid accountId,
            string category,
            string itemId,
            long quantity,
            string inventoryType = "BAG",
            int? slotIndex = null,
            Guid? inventoryEntryId = null,
            string? instanceType = null,
            Guid? instanceId = null)
        {
            var now = DateTime.UtcNow;
            var inventory = await PlayerDb.Inventories.FirstOrDefaultAsync(candidate =>
                candidate.AccountId == accountId && candidate.InventoryType == inventoryType);
            if (inventory is null)
            {
                inventory = new InventoryEntity
                {
                    InventoryId = Guid.NewGuid(),
                    AccountId = accountId,
                    InventoryType = inventoryType,
                    InventoryProfile = "GAME",
                    IsEnabled = true,
                    CreatedAt = now,
                    UpdatedAt = now,
                    CreatedBy = accountId,
                    UpdatedBy = accountId,
                };
                PlayerDb.Inventories.Add(inventory);
            }
            var entry = new InventoryEntryEntity
            {
                InventoryEntryId = inventoryEntryId ?? Guid.NewGuid(),
                InventoryId = inventory.InventoryId,
                SlotIndex = slotIndex,
                ItemCategory = category,
                ItemId = itemId,
                InstanceType = instanceType,
                InstanceId = instanceId,
                Quantity = quantity,
                CreatedAt = now,
                UpdatedAt = now,
                CreatedBy = accountId,
                UpdatedBy = accountId,
            };
            PlayerDb.InventoryEntries.Add(entry);
            await PlayerDb.SaveChangesAsync();
            return entry.InventoryEntryId;
        }

        public async ValueTask DisposeAsync()
        {
            await PlayerDb.DisposeAsync();
            await MasterDb.DisposeAsync();
            await playerConnection.DisposeAsync();
            await masterConnection.DisposeAsync();
        }

        private static async Task CreatePlayerSchemaAsync(AstralRecordDbContext db)
        {
            await db.Database.ExecuteSqlRawAsync(@"
                CREATE TABLE account (uuid TEXT NOT NULL PRIMARY KEY, user_id TEXT NOT NULL, is_deleted INTEGER NOT NULL);
                CREATE TABLE inventory (
                    inventory_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL, inventory_type TEXT NOT NULL,
                    inventory_profile TEXT NOT NULL, slot_capacity INTEGER NULL, is_enabled INTEGER NOT NULL,
                    metadata_json TEXT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
                    created_by TEXT NOT NULL, updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL);
                CREATE TABLE inventory_entry (
                    inventory_entry_id TEXT NOT NULL PRIMARY KEY, inventory_id TEXT NOT NULL, slot_index INTEGER NULL,
                    item_category TEXT NOT NULL, item_id TEXT NULL, instance_type TEXT NULL, instance_id TEXT NULL,
                    quantity INTEGER NOT NULL, metadata_json TEXT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
                    created_by TEXT NOT NULL, updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL, deleted_at TEXT NULL);
                CREATE TABLE account_learned_skill (
                    learned_skill_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL, skill_id TEXT NOT NULL,
                    level INTEGER NOT NULL, version INTEGER NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
                    created_by TEXT NOT NULL, updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL);
                CREATE TABLE account_learned_skill_sigil (
                    learned_skill_sigil_id TEXT NOT NULL PRIMARY KEY, learned_skill_id TEXT NOT NULL,
                    sigil_id TEXT NOT NULL, equip_group_id TEXT NOT NULL, slot_index INTEGER NOT NULL,
                    created_at TEXT NOT NULL, updated_at TEXT NOT NULL, created_by TEXT NOT NULL,
                    updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL);
                CREATE TABLE account_learned_skill_operation (
                    operation_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL,
                    operation_type TEXT NOT NULL, request_hash TEXT NOT NULL,
                    result_payload_json TEXT NOT NULL, created_at TEXT NOT NULL,
                    completed_at TEXT NOT NULL, created_by TEXT NOT NULL);
                CREATE TABLE skill_bind_preset (
                    skill_bind_preset_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL, preset_index INTEGER NOT NULL,
                    active_skill_slots_json TEXT NOT NULL, left_click_skill_id TEXT NULL,
                    passive_skill_slots_json TEXT NOT NULL, is_unlocked INTEGER NOT NULL, is_selected INTEGER NOT NULL,
                    version INTEGER NOT NULL,
                    created_at TEXT NOT NULL, updated_at TEXT NOT NULL, created_by TEXT NOT NULL,
                    updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL);
                CREATE TABLE player_mail_delivery (
                    player_mail_delivery_id TEXT NOT NULL PRIMARY KEY, account_id TEXT NOT NULL, mail_id TEXT NOT NULL,
                    payload_json TEXT NOT NULL, version INTEGER NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
                    created_by TEXT NOT NULL, updated_by TEXT NOT NULL, is_deleted INTEGER NOT NULL);");
        }
    }

}
