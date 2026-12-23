using AstralRecordApi.Controllers;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using System.Data.Common;
using System.Security.Cryptography;
using System.Text;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Data.SqlClient;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Diagnostics;
using Microsoft.Extensions.Caching.Memory;
using Microsoft.Extensions.Configuration;
using Xunit;

namespace AstralRecordApi.Tests.Repositories;

public sealed class PaidServicesRepositoryTests
{
    [Fact]
    public async Task PendingShopSettlement_RequiresCapturedRuntimeProofWhileEditing_AndReplaysTerminalReceipt()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedOffer("30a00007", 500, "INSTANCE_PRIORITY", 5);
        await f.Master.SaveChangesAsync();
        var proof = await f.AddRuntimeSessionAsync();
        var repo = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var operationId = Guid.NewGuid();
        Assert.Equal("PENDING", (await repo.CreateAsync(f.UserId,
            new(operationId, f.AccountId, "30a00007", 500, null))).Status);
        await f.StartEditAsync();
        Assert.Null(await repo.ProcessAsync(operationId, new(f.AccountId, true)));
        Assert.Null(await repo.ProcessAsync(operationId, proof with { AccountLeaseToken = new string('0', 64) }));
        Assert.Equal("PENDING", (await f.Db.AstraldShopPurchases.AsNoTracking().SingleAsync()).Status);
        Assert.Equal("COMPLETED", (await repo.ProcessAsync(operationId, proof))!.Status);
        await f.Db.PlayerAdminEditSessions.ExecuteUpdateAsync(x => x.SetProperty(e => e.Status, "READY"));
        Assert.Equal("COMPLETED", (await repo.ProcessAsync(operationId, new(f.AccountId, true)))!.Status);
        Assert.Equal(500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Fact]
    public async Task PendingMailSettlement_RequiresCapturedRuntimeProofAndRejectsReady()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedMail("proof-mail", mixed: false);
        await f.Master.SaveChangesAsync();
        var shopProof = await f.AddRuntimeSessionAsync();
        var proof = new WebMailClaimProcessRequest(shopProof.AccountId, shopProof.PreparedOnline,
            shopProof.ServerId, shopProof.ServerSessionId, shopProof.AccountSessionId, shopProof.AccountLeaseToken);
        using var cache = new MemoryCache(new MemoryCacheOptions());
        var repo = new WebMailRepository(f.Db, new MailRepository(f.Db, f.Master, cache), f.Items, TimeProvider.System);
        var operationId = Guid.NewGuid();
        Assert.Equal("PENDING", (await repo.CreateAsync(f.UserId, "proof-mail",
            new(operationId, f.AccountId))).Status);
        await f.StartEditAsync();
        Assert.Null(await repo.ProcessAsync(operationId, new(f.AccountId, true)));
        await f.Db.PlayerAdminEditSessions.ExecuteUpdateAsync(x => x.SetProperty(e => e.Status, "READY"));
        Assert.Null(await repo.ProcessAsync(operationId, proof));
        Assert.Equal("PENDING", (await f.Db.WebMailCurrencyClaims.AsNoTracking().SingleAsync()).Status);
        await f.Db.PlayerAdminEditSessions.ExecuteUpdateAsync(x => x.SetProperty(e => e.Status, "RECOVERY_REQUIRED"));
        Assert.Equal("COMPLETED", (await repo.ProcessAsync(operationId, proof))!.Status);
        Assert.Equal("COMPLETED", (await repo.ProcessAsync(operationId, new(f.AccountId, true)))!.Status);
    }

    [Fact]
    public async Task WebBoostNeedsOptInButGameTicketAndLocalEffectRemainAvailable()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        Assert.Empty((await shop.GetCatalogAsync()).Channels);
        var rejected = await shop.CreateAsync(f.UserId, new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "ch1"));
        Assert.Equal("network_boost_disabled", rejected.Reason);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);

        var now = DateTime.UtcNow;
        var ticket = f.AddTicket("30a00014", "CHANNEL_EXP_BOOST", 1.1, now);
        await f.Db.SaveChangesAsync();
        var boosts = new ChannelBoostRepository(f.Db, f.Network, f.Items, TimeProvider.System);
        Assert.Equal("COMPLETED", (await boosts.ActivateAsync("ch1", new(Guid.NewGuid(), f.AccountId, ticket, now))).Status);
        var local = Assert.Single((await boosts.GetSnapshotAsync()).Channels);
        Assert.False(local.NetworkBoostEnabled);
        Assert.NotNull(local.Exp);
        Assert.Equal("CH1", local.DisplayName);
        f.Network.BoostEnabled = true;
        Assert.Single((await shop.GetCatalogAsync()).Channels);
        Assert.True(Assert.Single((await boosts.GetSnapshotAsync()).Channels).NetworkBoostEnabled);
    }

    [Fact]
    public async Task PendingWebBoostRechecksOptInWithoutChargingOrActivating()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        f.Db.SkillTreeAccountSessions.Add(new() { AccountSessionId = Guid.NewGuid(), AccountId = f.AccountId,
            ServerId = "ch1", DefinitionGenerationId = "g", LeaseTokenHash = "h", Closed = false,
            CreatedAtUtc = DateTime.UtcNow, ExpiresAtUtc = DateTime.UtcNow.AddMinutes(1) });
        await f.Db.SaveChangesAsync();
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var id = Guid.NewGuid();
        Assert.Equal("PENDING", (await shop.CreateAsync(f.UserId, new(id, f.AccountId, "30a00014", 500, "ch1"))).Status);
        f.Network.BoostEnabled = false;
        var result = await shop.ProcessAsync(id, new(f.AccountId, true));
        Assert.Equal("REJECTED", result!.Status);
        Assert.Equal("network_boost_disabled", result.Reason);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Empty(await f.Db.ChannelBoosts.ToArrayAsync());
        Assert.Empty(await f.Db.ChannelBoostEvents.ToArrayAsync());
    }

    [Fact]
    public async Task CompletedWebBoostReplaySurvivesLaterOptOutWithoutAnotherCharge()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var request = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00014", 500, "ch1");
        Assert.Equal("COMPLETED", (await shop.CreateAsync(f.UserId, request)).Status);
        f.Network.BoostEnabled = false;
        Assert.Equal("COMPLETED", (await shop.CreateAsync(f.UserId, request)).Status);
        Assert.Equal("COMPLETED", (await shop.ProcessAsync(request.OperationId, new(f.AccountId, true)))!.Status);
        Assert.Equal(500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Single(await f.Db.ChannelBoostEvents.ToArrayAsync());
    }

    [Fact]
    public async Task TicketActivationRejectsSameKindAndSpecialWithoutConsuming()
    {
        await using var f = await Fixture.CreateAsync();
        var repo = new ChannelBoostRepository(f.Db, f.Network, f.Items, TimeProvider.System);
        var now = DateTime.UtcNow;
        var exp = f.AddTicket("30a00014", "CHANNEL_EXP_BOOST", 1.1, now);
        var special = f.AddTicket("30a00024", "CHANNEL_SPECIAL_BOOST", 2, now);
        await f.Db.SaveChangesAsync();
        var first = await repo.ActivateAsync("CH1", new(Guid.NewGuid(), f.AccountId, exp, now));
        Assert.Equal("COMPLETED", first.Status);
        var rejected = await repo.ActivateAsync("ch1", new(Guid.NewGuid(), f.AccountId, special, now));
        Assert.Equal("boost_already_active", rejected.Reason);
        Assert.Equal(1, (await f.Db.InventoryEntries.SingleAsync(x => x.InventoryEntryId == special)).Quantity);
        Assert.Single(await repo.GetEventsAsync(0) is { Events: var events } ? events : []);
    }

    [Fact]
    public async Task PaidPurchaseChecksCurrentAccountPriceAndReplay()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedOffer("30a00007", 500, "INSTANCE_PRIORITY", 5);
        await f.Master.SaveChangesAsync();
        var repo = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var operation = Guid.NewGuid();
        var wrong = await repo.CreateAsync(f.UserId, new(operation, f.AccountId, "30a00007", 600, null));
        Assert.Equal("price_changed", wrong.Reason);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        var request = new AstraldShopPurchaseRequest(operation, f.AccountId, "30a00007", 500, null);
        var first = await repo.CreateAsync(f.UserId, request);
        Assert.Equal("COMPLETED", first.Status);
        Assert.Equal(500, first.PaidAstraldBalance);
        Assert.Equal(5, first.Benefits!.InstancePriorityUses);
        Assert.Equal("COMPLETED", (await repo.CreateAsync(f.UserId, request)).Status);
        Assert.Equal("operation_conflict", (await repo.CreateAsync(f.UserId,
            request with { ExpectedPricePaidAstrald = 600 })).Reason);
        var user = await f.Db.Users.SingleAsync();
        user.AccountId = Guid.NewGuid();
        await f.Db.SaveChangesAsync();
        Assert.Equal("COMPLETED", (await repo.CreateAsync(f.UserId, request)).Status);
        Assert.Equal("account_not_current", (await repo.CreateAsync(f.UserId,
            request with { OperationId = Guid.NewGuid() })).Reason);
        Assert.Equal(500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Fact]
    public async Task OnlinePurchaseStaysPendingUntilProcessAndReusesFrozenEffect()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedOffer("30a00007", 500, "INSTANCE_PRIORITY", 5);
        await f.Master.SaveChangesAsync();
        f.Db.SkillTreeAccountSessions.Add(new() { AccountSessionId = Guid.NewGuid(), AccountId = f.AccountId,
            ServerId = "ch1", DefinitionGenerationId = "g", LeaseTokenHash = "h", Closed = false,
            CreatedAtUtc = DateTime.UtcNow, ExpiresAtUtc = DateTime.UtcNow.AddMinutes(-1) });
        await f.Db.SaveChangesAsync();
        var repo = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var operationId = Guid.NewGuid();
        var accepted = await repo.CreateAsync(f.UserId, new(operationId, f.AccountId, "30a00007", 500, null));
        Assert.Equal("PENDING", accepted.Status);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        f.Master.Entries.Single().PayloadJson = f.ShopPayload("30a00007", 900);
        await f.Master.SaveChangesAsync();
        var done = await repo.ProcessAsync(operationId, new(f.AccountId, true));
        Assert.Equal("COMPLETED", done!.Status);
        Assert.Equal(500, done.PaidAstraldBalance);
        Assert.NotNull(done.InventorySnapshot);
        Assert.Equal(5, done.Benefits!.InstancePriorityUses);
        var paid = await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021");
        paid.Quantity = 400;
        await f.Db.SaveChangesAsync();
        var replay = await repo.ProcessAsync(operationId, new(f.AccountId, true));
        Assert.Equal(400, replay!.PaidAstraldBalance);
        Assert.Equal(400, Assert.Single(replay.InventorySnapshot!.CurrencyEntries).Quantity);
        Assert.Equal(5, (await f.Db.AccountBenefits.SingleAsync()).InstancePriorityUses);
    }

    [Fact]
    public async Task MixedMailWebClaimGrantsOnlyCurrencyAndLeavesItemForGame()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedMail("gift", mixed: true);
        await f.Master.SaveChangesAsync();
        using var cache = new MemoryCache(new MemoryCacheOptions());
        var mail = new MailRepository(f.Db, f.Master, cache);
        var repo = new WebMailRepository(f.Db, mail, f.Items, TimeProvider.System);
        var request = new WebMailCurrencyClaimRequest(Guid.NewGuid(), f.AccountId);
        var first = await repo.CreateAsync(f.UserId, "gift", request);
        Assert.Equal("COMPLETED", first.Status);
        Assert.Equal(1500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        var remaining = Assert.Single(await mail.GetAvailableByAccountIdAsync(f.AccountId, "unread"));
        Assert.True(remaining.CurrencyClaimed);
        Assert.False(remaining.CanClaimCurrency);
        Assert.False(remaining.IsRead);
        Assert.Equal("30a00007", Assert.Single(remaining.Rewards).ItemId);
        Assert.Equal("COMPLETED", (await repo.CreateAsync(f.UserId, "gift", request)).Status);
        Assert.Equal("already_claimed", (await repo.CreateAsync(f.UserId, "gift",
            new(Guid.NewGuid(), f.AccountId))).Reason);
        Assert.Equal(1500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task GuideRewardBuiltInGoldCanBeClaimedOnceAndLeavesThreeItems(bool online)
    {
        await using var f = await Fixture.CreateAsync();
        Assert.Null(f.Items.GetById("99a00001"));
        var mailId = $"guide-completion-{f.AccountId:N}";
        var now = DateTime.UtcNow;
        var rewardMail = new MailResponse
        {
            SchemaVersion = 1, Id = mailId, Icon = "WRITABLE_BOOK", Title = "Guide reward", Body = "Guide reward",
            PublishFrom = now.AddMinutes(-1), ReceiveOnRead = true,
            Rewards = [
                new() { ItemId = "99a00001", Category = "currency", Amount = 3000 },
                new() { ItemId = "40a00011", Category = "orb", Amount = 10 },
                new() { ItemId = "30a00032", Category = "consumable", Amount = 10 },
                new() { ItemId = "30a00035", Category = "consumable", Amount = 10 },
            ],
        };
        f.Db.PlayerMailDeliveries.Add(new()
        {
            PlayerMailDeliveryId = Guid.NewGuid(), AccountId = f.AccountId, MailId = mailId,
            PayloadJson = System.Text.Json.JsonSerializer.Serialize(rewardMail, MasterDataPayloadJson.Options),
            Version = 1, CreatedAt = now, UpdatedAt = now, CreatedBy = f.UserId, UpdatedBy = f.UserId,
        });
        await f.Db.SaveChangesAsync();
        if (online) await f.AddRuntimeSessionAsync();
        using var cache = new MemoryCache(new MemoryCacheOptions());
        var mail = new MailRepository(f.Db, f.Master, cache);
        var repo = new WebMailRepository(f.Db, mail, f.Items, TimeProvider.System);
        var request = new WebMailCurrencyClaimRequest(Guid.NewGuid(), f.AccountId);
        var response = await repo.CreateAsync(f.UserId, mailId, request);
        if (online)
        {
            Assert.Equal("PENDING", response.Status);
            Assert.False(await f.Db.InventoryEntries.AnyAsync(entry => entry.ItemId == "99a00001"));
            response = (await repo.ProcessAsync(request.OperationId, new(f.AccountId, true)))!;
        }
        Assert.Equal("COMPLETED", response.Status);
        Assert.Equal(3000, (await f.Db.InventoryEntries.SingleAsync(entry => entry.ItemId == "99a00001")).Quantity);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(entry => entry.ItemId == "99a00021")).Quantity);
        var remaining = Assert.Single(await mail.GetAvailableByAccountIdAsync(f.AccountId, "unread"));
        Assert.True(remaining.CurrencyClaimed);
        Assert.False(remaining.CanClaimCurrency);
        Assert.False(remaining.IsRead);
        Assert.Equal(new[] { ("40a00011", 10), ("30a00032", 10), ("30a00035", 10) },
            remaining.Rewards.Select(reward => (reward.ItemId, reward.Amount)));
        Assert.Equal("COMPLETED", (await repo.CreateAsync(f.UserId, mailId, request)).Status);
        Assert.Equal("COMPLETED", (await repo.ProcessAsync(request.OperationId, new(f.AccountId, true)))!.Status);
        Assert.Equal("already_claimed", (await repo.CreateAsync(f.UserId, mailId,
            new(Guid.NewGuid(), f.AccountId))).Reason);
        Assert.Equal(3000, (await f.Db.InventoryEntries.SingleAsync(entry => entry.ItemId == "99a00001")).Quantity);
        Assert.Single(await f.Db.WebMailCurrencyClaims.ToArrayAsync());
    }

    [Fact]
    public async Task CurrencyOnlyMailClaimMarksReadAndExpiredOpenSessionStillRequiresProcess()
    {
        await using var f = await Fixture.CreateAsync();
        f.SeedMail("paid", mixed: false);
        await f.Master.SaveChangesAsync();
        using var cache = new MemoryCache(new MemoryCacheOptions());
        var mail = new MailRepository(f.Db, f.Master, cache);
        var repo = new WebMailRepository(f.Db, mail, f.Items, TimeProvider.System);
        f.Db.SkillTreeAccountSessions.Add(new() { AccountSessionId = Guid.NewGuid(), AccountId = f.AccountId,
            ServerId = "ch1", DefinitionGenerationId = "g", LeaseTokenHash = "h", Closed = false,
            CreatedAtUtc = DateTime.UtcNow, ExpiresAtUtc = DateTime.UtcNow.AddMinutes(-1) });
        await f.Db.SaveChangesAsync();
        var opId = Guid.NewGuid();
        Assert.Equal("PENDING", (await repo.CreateAsync(f.UserId, "paid", new(opId, f.AccountId))).Status);
        Assert.Equal(1000, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        var done = await repo.ProcessAsync(opId, new(f.AccountId, true));
        Assert.Equal("COMPLETED", done!.Status);
        Assert.NotNull(done.InventorySnapshot);
        Assert.Equal(1500, (await f.Db.InventoryEntries.SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.True(Assert.Single(await mail.GetAvailableByAccountIdAsync(f.AccountId, "all")).IsRead);
    }

    [Fact]
    [Trait("Category", "SqlServerIntegration")]
    public async Task SqlServer_ConcurrentSameChannelActivationConsumesExactlyOneTicket()
    {
        if (Environment.GetEnvironmentVariable("ASTRALRECORD_RUN_SQLSERVER_INTEGRATION") != "1") return;
        const string prefix = "AstralRecordPaidServicesIntegration_";
        var databaseName = prefix + Guid.NewGuid().ToString("N");
        var master = new SqlConnectionStringBuilder
        {
            DataSource = @"localhost\SQLEXPRESS", InitialCatalog = "master",
            IntegratedSecurity = true, TrustServerCertificate = true,
        }.ConnectionString;
        var game = new SqlConnectionStringBuilder(master) { InitialCatalog = databaseName }.ConnectionString;
        static string Quote(string name) => "[" + name.Replace("]", "]]", StringComparison.Ordinal) + "]";
        async Task AdminSql(string sql)
        {
            await using var connection = new SqlConnection(master);
            await connection.OpenAsync();
            await using var command = new SqlCommand(sql, connection);
            await command.ExecuteNonQueryAsync();
        }
        try
        {
            await AdminSql($"CREATE DATABASE {Quote(databaseName)}");
            var options = new DbContextOptionsBuilder<AstralRecordDbContext>()
                .UseSqlServer(game, x => x.EnableRetryOnFailure()).Options;
            var now = DateTime.UtcNow;
            now = new DateTime(now.Ticks - now.Ticks % TimeSpan.TicksPerMillisecond, DateTimeKind.Utc);
            var accounts = new[] { Guid.NewGuid(), Guid.NewGuid() };
            var entries = new[] { Guid.NewGuid(), Guid.NewGuid() };
            await using (var setup = new AstralRecordDbContext(options))
            {
                await setup.Database.EnsureCreatedAsync();
                setup.ChannelBoostCursors.Add(new() { Id = 1 });
                for (var index = 0; index < 2; index++)
                {
                    var user = Guid.NewGuid(); var inventory = Guid.NewGuid();
                    setup.Users.Add(new() { Uuid = user, Mcid = "Buyer" + index,
                        AccountId = accounts[index], CreatedAt = now, UpdatedAt = now });
                    setup.Accounts.Add(new() { Uuid = accounts[index], UserId = user,
                        AccountName = "Buyer" + index, CreatedAt = now, UpdatedAt = now });
                    setup.Inventories.Add(new() { InventoryId = inventory, AccountId = accounts[index],
                        InventoryProfile = "GAME", InventoryType = "BAG", IsEnabled = true,
                        CreatedAt = now, UpdatedAt = now });
                    setup.InventoryEntries.Add(new() { InventoryEntryId = entries[index], InventoryId = inventory,
                        ItemCategory = "consumable", ItemId = "30a00014", Quantity = 1,
                        CreatedAt = now, UpdatedAt = now });
                }
                await setup.SaveChangesAsync();
            }
            var network = new FakeNetwork(); var items = new FakeItems();
            async Task<ChannelBoostActivateResponse> Activate(int index)
            {
                await using var context = new AstralRecordDbContext(options);
                return await new ChannelBoostRepository(context, network, items, TimeProvider.System)
                    .ActivateAsync("ch1", new(Guid.NewGuid(), accounts[index], entries[index], now));
            }
            var responses = await Task.WhenAll(Activate(0), Activate(1));
            Assert.Single(responses, x => x.Status == "COMPLETED");
            Assert.Single(responses, x => x.Reason == "boost_already_active");
            await using var verify = new AstralRecordDbContext(options);
            Assert.Equal(1, await verify.ChannelBoostEvents.CountAsync());
            Assert.Equal(1, await verify.ChannelBoostCursors.Select(x => x.LastEventCursor).SingleAsync());
            Assert.Equal(1, await verify.InventoryEntries.CountAsync(x => x.Quantity == 0));
            Assert.Equal(1, await verify.InventoryEntries.CountAsync(x => x.Quantity == 1));
        }
        finally
        {
            if (!databaseName.StartsWith(prefix, StringComparison.Ordinal) || databaseName.Length != prefix.Length + 32)
                throw new InvalidOperationException("Only the random integration database may be removed.");
            await AdminSql($"ALTER DATABASE {Quote(databaseName)} SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE {Quote(databaseName)}");
        }
    }


    [Fact]
    public async Task ConsolidatedSnapshotUsesEachActiveWindowAndNeverReadsUnrelatedEnvironment()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", DisplayName = "Game", IsGame = true, NetworkBoostEnabled = true },
            new() { ServerId = "dev", DisplayName = "Dev", IsGame = true, NetworkBoostEnabled = true },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var strong = Guid.NewGuid();
        var weak = Guid.NewGuid();
        var longest = Guid.NewGuid();
        f.Db.ChannelBoosts.AddRange(
            new() { ChannelId = "ch1", ExpMultiplier = 2, ExpExpiresAt = now.AddMinutes(5), ExpOperationId = strong,
                DropMultiplier = 1.5, DropExpiresAt = now.AddMinutes(20), DropOperationId = strong },
            new() { ChannelId = "ch2", ExpMultiplier = 1.2, ExpExpiresAt = now.AddMinutes(30), ExpOperationId = longest },
            new() { ChannelId = "ch3", ExpMultiplier = 1.2, ExpExpiresAt = now.AddMinutes(25), ExpOperationId = weak },
            new() { ChannelId = "ch4", ExpMultiplier = 3, ExpExpiresAt = now.AddMinutes(50), ExpOperationId = Guid.NewGuid() },
            new() { ChannelId = "dev", ExpMultiplier = 2, ExpExpiresAt = now.AddMinutes(60), ExpOperationId = Guid.NewGuid() });
        var eventSequence = await f.Db.ChannelBoostCursors.SingleAsync();
        eventSequence.LastEventCursor = 2;
        f.Db.ChannelBoostEvents.AddRange(
            new() { EventCursor = 1, ChannelId = "ch1", OperationId = strong, AccountId = f.AccountId,
                BoostKind = "EXP", Multiplier = 2, CreatedAt = now, ExpiresAt = now.AddMinutes(5) },
            new() { EventCursor = 2, ChannelId = "dev", OperationId = Guid.NewGuid(), AccountId = f.AccountId,
                BoostKind = "EXP", Multiplier = 2, CreatedAt = now, ExpiresAt = now.AddMinutes(60) });
        await f.Db.SaveChangesAsync();
        var repo = new ChannelBoostRepository(f.Db, f.Network, f.Items, clock,
            new ServerBoostScope("GAME.ONE", ["ch1", "ch2", "ch3", "ch4"]));

        var initial = await repo.GetSnapshotAsync();
        Assert.Equal(2, initial.EventCursor);
        var active = Assert.Single(initial.Channels);
        Assert.Equal("game.one", active.ChannelId);
        Assert.Equal("Game", active.DisplayName);
        Assert.True(active.NetworkBoostEnabled);
        Assert.Equal(strong, active.Exp!.OperationId);
        Assert.Equal(2, active.Exp.Multiplier);
        Assert.Equal(now.AddMinutes(5), active.Exp.ExpiresAt);
        Assert.Equal(1.5, active.Drop!.Multiplier);

        clock.UtcNow = now.AddMinutes(5);
        active = Assert.Single((await repo.GetSnapshotAsync()).Channels);
        Assert.Equal(longest, active.Exp!.OperationId);
        Assert.Equal(1.2, active.Exp.Multiplier);
        Assert.Equal(now.AddMinutes(30), active.Exp.ExpiresAt);
        clock.UtcNow = now.AddMinutes(30);
        active = Assert.Single((await repo.GetSnapshotAsync()).Channels);
        Assert.Null(active.Exp);
        Assert.Null(active.Drop);

        var events = await repo.GetEventsAsync(0);
        Assert.Equal("ch1", Assert.Single(events.Events).ChannelId);
        Assert.Equal(1, events.EventCursor);
        Assert.Empty((await repo.GetEventsAsync(1)).Events);
        Assert.Equal(5, await f.Db.ChannelBoosts.CountAsync()); // Projection never creates or rewrites rows.
        Assert.Equal(2, await f.Db.ChannelBoostEvents.CountAsync()); // Raw history remains intact.
    }

    [Fact]
    public async Task ConsolidatedTicketReplaysOldReceiptButCannotCreateAnOldOrDevTarget()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, DisplayName = "Game" },
            new() { ServerId = "dev", IsGame = true, DisplayName = "Dev" },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var originalId = f.AddTicket("30a00014", "CHANNEL_EXP_BOOST", 1.1, now);
        f.Db.InventoryEntries.Local.Single(x => x.InventoryEntryId == originalId).Quantity = 2;
        var secondId = originalId; // One stack per item/container.
        await f.Db.SaveChangesAsync();
        var request = new ChannelBoostActivateRequest(Guid.NewGuid(), f.AccountId, originalId, now);
        var legacy = new ChannelBoostRepository(f.Db, f.Network, f.Items, clock);
        var first = await legacy.ActivateAsync("ch1", request);
        Assert.Equal("COMPLETED", first.Status);

        var repo = new ChannelBoostRepository(f.Db, f.Network, f.Items, clock,
            new ServerBoostScope("game.one", ["ch1"]));
        var replay = await repo.ActivateAsync("ch1", request);
        Assert.Equal("COMPLETED", replay.Status);
        Assert.Equal("ch1", replay.Boost!.ChannelId);
        Assert.Equal(first.EventCursor, replay.EventCursor);
        Assert.Equal("operation_conflict", (await repo.ActivateAsync("game.one", request)).Reason);

        foreach (var old in new[] { "ch1", "dev" })
            Assert.Equal("unknown_channel", (await repo.ActivateAsync(old, new(Guid.NewGuid(), f.AccountId, secondId, now))).Reason);
        Assert.Equal("boost_already_active", (await repo.ActivateAsync(
            "game.one", new(Guid.NewGuid(), f.AccountId, secondId, now))).Reason);
        Assert.Equal(1, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.InventoryEntryId == secondId)).Quantity);
        Assert.Single(await f.Db.ChannelBoostEvents.ToArrayAsync());

        clock.UtcNow = now.AddHours(1);
        var laterRequest = new ChannelBoostActivateRequest(Guid.NewGuid(), f.AccountId, secondId, now);
        var later = await repo.ActivateAsync("game.one", laterRequest);
        Assert.Equal("COMPLETED", later.Status);
        Assert.Equal("game.one", later.Boost!.ChannelId);
        Assert.Equal(now.AddHours(2), later.Boost.Exp!.ExpiresAt);
        Assert.Equal(later.EventCursor, (await repo.ActivateAsync("game.one", laterRequest)).EventCursor);
        Assert.Equal(new[] { "ch1", "game.one" }, await f.Db.ChannelBoostEvents.AsNoTracking()
            .OrderBy(x => x.EventCursor).Select(x => x.ChannelId).ToArrayAsync());
    }

    [Fact]
    public async Task ConsolidatedQueueKeepsOriginalPurchaseReceiptAndBlocksSecondPathWithoutDebit()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, DisplayName = "Game", NetworkBoostEnabled = true },
            new() { ServerId = "dev", IsGame = true, DisplayName = "Dev", NetworkBoostEnabled = true },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var ticketId = f.AddTicket("30a00014", "CHANNEL_EXP_BOOST", 1.1, now);
        var caller = await f.AddRuntimeSessionAsync("game.one", now);
        var request = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00014", 500, "ch1");
        var legacy = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock);
        Assert.Equal("PENDING", (await legacy.CreateAsync(f.UserId, request)).Status);
        string oldHash = (await f.Db.AstraldShopPurchases.AsNoTracking().SingleAsync()).RequestHash;

        var scope = new ServerBoostScope("game.one", ["ch1"]);
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock, scope);
        Assert.Equal("game.one", Assert.Single((await shop.GetCatalogAsync()).Channels).ChannelId);
        foreach (var old in new[] { "ch1", "dev" })
            Assert.Equal("network_boost_disabled", (await shop.CreateAsync(f.UserId,
                request with { OperationId = Guid.NewGuid(), ChannelId = old })).Reason);
        var controller = new AstraldShopController(shop, new ConfigurationBuilder().Build());
        foreach (var invalid in new[]
        {
            caller with { ServerId = "dev" },
            caller with { ServerId = "ch1" },
            caller with { ServerSessionId = Guid.NewGuid() },
            caller with { AccountSessionId = Guid.NewGuid() },
            caller with { AccountLeaseToken = new string('b', 64) },
        })
            Assert.IsType<NotFoundResult>(await controller.Process(request.OperationId, invalid));
        Assert.Equal("PENDING", (await shop.GetAsync(f.UserId, request.OperationId))!.Status);
        Assert.Empty(await f.Db.ChannelBoostEvents.ToArrayAsync());
        Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        var completed = Assert.IsType<AstraldShopPurchaseResponse>(
            Assert.IsType<OkObjectResult>(await controller.Process(request.OperationId, caller)).Value);
        Assert.Equal("COMPLETED", completed.Status);
        Assert.Equal("ch1", completed.ChannelId);
        Assert.Equal("game.one", completed.Boost!.ChannelId);
        Assert.Equal(oldHash, (await f.Db.AstraldShopPurchases.AsNoTracking().SingleAsync()).RequestHash);
        Assert.Equal("COMPLETED", (await shop.CreateAsync(f.UserId, request)).Status);
        Assert.Equal("operation_conflict", (await shop.CreateAsync(f.UserId, request with { ChannelId = "game.one" })).Reason);
        Assert.Equal(completed.EventCursor, (await shop.ProcessAsync(request.OperationId, caller))!.EventCursor);

        var tickets = new ChannelBoostRepository(f.Db, f.Network, f.Items, clock, scope);
        var blocked = await tickets.ActivateAsync("game.one", new(Guid.NewGuid(), f.AccountId, ticketId, now));
        Assert.Equal("boost_already_active", blocked.Reason);
        Assert.Equal(1, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.InventoryEntryId == ticketId)).Quantity);
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Equal("game.one", Assert.Single(await f.Db.ChannelBoostEvents.ToArrayAsync()).ChannelId);
        Assert.Equal("game.one", Assert.Single(await f.Db.ChannelBoosts.ToArrayAsync()).ChannelId);
        var devPurchase = request with { OperationId = Guid.NewGuid(), ChannelId = "dev" };
        Assert.Equal("PENDING", (await legacy.CreateAsync(f.UserId, devPurchase)).Status);
        Assert.Empty(await shop.PendingAsync(f.AccountId));
        Assert.Null(await shop.ProcessAsync(devPurchase.OperationId, caller));
        Assert.Equal("PENDING", (await legacy.GetAsync(f.UserId, devPurchase.OperationId))!.Status);
        clock.UtcNow = now.AddMinutes(1);
        Assert.Null(await shop.ProcessAsync(request.OperationId, caller)); // A completed retry still needs the current owner.
        Assert.Equal("COMPLETED", (await shop.GetAsync(f.UserId, request.OperationId))!.Status);
    }


    [Theory]
    [InlineData(45000, "skilltree-operation-v1", true, true)]
    [InlineData(45001, "skilltree-operation-v1", true, false)]
    [InlineData(1000, "skilltree-operation-v2", true, true)]
    [InlineData(1000, "unsupported", true, false)]
    [InlineData(1000, "skilltree-operation-v2", false, false)]
    public async Task ConsolidatedOnlinePurchaseRequiresFreshCompatibleRuntimeAndPreservesPendingOnRejection(
        int runtimeAgeMs, string compatibility, bool ready, bool maySettle)
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, DisplayName = "Game", NetworkBoostEnabled = true },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var caller = await f.AddRuntimeSessionAsync("game.one", now);
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock,
            new ServerBoostScope("game.one", []));
        var request = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00014", 500, "game.one");
        Assert.Equal("PENDING", (await shop.CreateAsync(f.UserId, request)).Status);
        var originalHash = (await f.Db.AstraldShopPurchases.AsNoTracking().SingleAsync()).RequestHash;
        var runtime = await f.Db.SkillTreeServerRuntimes.SingleAsync();
        runtime.LastSeenUtc = now.AddMilliseconds(-runtimeAgeMs);
        runtime.CompatibilityVersion = compatibility;
        runtime.Ready = ready;
        await f.Db.SaveChangesAsync();
        // A fresh account lease does not make an expired runtime heartbeat current.
        Assert.True((await f.Db.SkillTreeAccountSessions.AsNoTracking().SingleAsync()).ExpiresAtUtc > now);

        var settlement = await shop.ProcessAsync(request.OperationId, caller);
        if (!maySettle)
        {
            Assert.Null(settlement);
            Assert.Equal("PENDING", (await shop.GetAsync(f.UserId, request.OperationId))!.Status);
            Assert.Empty(await f.Db.ChannelBoostEvents.ToArrayAsync());
            Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking()
                .SingleAsync(x => x.ItemId == "99a00021")).Quantity);
            runtime = await f.Db.SkillTreeServerRuntimes.SingleAsync();
            runtime.LastSeenUtc = now;
            runtime.Ready = true;
            runtime.CompatibilityVersion = "skilltree-operation-v2";
            await f.Db.SaveChangesAsync();
            settlement = await shop.ProcessAsync(request.OperationId, caller);
        }
        Assert.Equal("COMPLETED", settlement?.Status);
        Assert.Equal(settlement!.EventCursor, (await shop.ProcessAsync(request.OperationId, caller))!.EventCursor);
        Assert.Equal(originalHash, (await f.Db.AstraldShopPurchases.AsNoTracking().SingleAsync()).RequestHash);
        Assert.Single(await f.Db.ChannelBoostEvents.ToArrayAsync());
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking()
            .SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ConsolidatedOnlinePurchaseChecksBothExpiryWindowsAfterReadingFencedRows(bool expireRuntime)
    {
        var simulatedReadWait = new LeaseReadClockAdvance();
        await using var f = await Fixture.CreateAsync(interceptor: simulatedReadWait);
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, DisplayName = "Game", NetworkBoostEnabled = true },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var caller = await f.AddRuntimeSessionAsync("game.one", now);
        if (expireRuntime)
        {
            var lease = await f.Db.SkillTreeAccountSessions.SingleAsync();
            lease.ExpiresAtUtc = now.AddSeconds(80);
            await f.Db.SaveChangesAsync();
        }
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock,
            new ServerBoostScope("game.one", []));
        var request = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00014", 500, "game.one");
        Assert.Equal("PENDING", (await shop.CreateAsync(f.UserId, request)).Status);
        simulatedReadWait.OnNextLeaseRead = () => clock.UtcNow = now.AddSeconds(expireRuntime ? 46 : 40);

        Assert.Null(await shop.ProcessAsync(request.OperationId, caller));
        Assert.Null(simulatedReadWait.OnNextLeaseRead);
        Assert.Equal("PENDING", (await shop.GetAsync(f.UserId, request.OperationId))!.Status);
        Assert.Empty(await f.Db.ChannelBoostEvents.ToArrayAsync());
        Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking()
            .SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Fact]
    public async Task ConsolidatedSameScopeConcurrentTicketAndPurchaseHaveOnlyOneCommitAndDebit()
    {
        await using var f = await Fixture.CreateAsync(sharedGameDatabase: true);
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, NetworkBoostEnabled = true },
        ];
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var scope = new ServerBoostScope("game.one", ["ch1"]);
        var ticketId = f.AddTicket("30a00014", "CHANNEL_EXP_BOOST", 1.1, now);
        await f.AddRuntimeAsync("game.one", now, webServerBoostReady: true);
        await f.Db.SaveChangesAsync();

        var options = new DbContextOptionsBuilder<AstralRecordDbContext>()
            .UseSqlite(f.Db.Database.GetConnectionString()!).Options;
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var first = Task.Run(async () =>
        {
            await release.Task;
            await using var ticketDb = new AstralRecordDbContext(options);
            var ticket = new ChannelBoostRepository(ticketDb, f.Network, f.Items, clock, scope);
            return await ticket.ActivateAsync("game.one", new(Guid.NewGuid(), f.AccountId, ticketId, now));
        });
        var second = Task.Run(async () =>
        {
            await release.Task;
            await using var shopDb = new AstralRecordDbContext(options);
            var shop = new AstraldShopRepository(shopDb, f.Master, f.Network, f.Items, clock, scope);
            return await shop.CreateAsync(f.UserId, new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "game.one"));
        });
        release.SetResult();
        await Task.WhenAll(first, second);
        var ticketResult = await first;
        var shopResult = await second;
        Assert.Single(new[] { ticketResult.Status, shopResult.Status }, status => status == "COMPLETED");
        Assert.Single(new[] { ticketResult.Reason, shopResult.Reason }, reason => reason == "boost_already_active");
        Assert.Equal(1, (await f.Db.ChannelBoostCursors.AsNoTracking().SingleAsync()).LastEventCursor);
        Assert.Single(await f.Db.ChannelBoostEvents.AsNoTracking().ToArrayAsync());
        Assert.Equal(ticketResult.Status == "COMPLETED" ? 0 : 1,
            (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.InventoryEntryId == ticketId)).Quantity);
        Assert.Equal(shopResult.Status == "COMPLETED" ? 500 : 1000,
            (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }


    [Fact]
    public async Task DedicatedServerBoostRoutesDoNotProcessOrProjectNonboostPurchases()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.ExtraChannels = [
            new() { ServerId = "game.one", IsGame = true, DisplayName = "Game", NetworkBoostEnabled = true },
            new() { ServerId = "dev", IsGame = true, DisplayName = "Dev", NetworkBoostEnabled = true },
        ];
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var proof = await f.AddRuntimeSessionAsync("game.one", now);
        var first = Row("CHANNEL_EXP_BOOST", "game.one", 1.1, 3600, now);
        var migrated = Row("CHANNEL_DROP_BOOST", "ch1", 1.2, 3600, now.AddSeconds(1));
        var priority = Row("INSTANCE_PRIORITY", null, 1, null, now.AddSeconds(2));
        var doner = Row("VIP_DONER", null, 7, null, now.AddSeconds(3));
        var astralder = Row("VIP_ASTRALDER", null, 7, null, now.AddSeconds(4), "COMPLETED");
        var otherRealm = Row("CHANNEL_EXP_BOOST", "dev", 1.1, 3600, now.AddSeconds(5));
        var invalidTerms = Row("CHANNEL_SPECIAL_BOOST", "game.one", 1.5, 3600, now.AddSeconds(6));
        var invalidTarget = Row("CHANNEL_EXP_BOOST", null, 1.1, 3600, now.AddSeconds(7));
        var wrongEffectWithTarget = Row("VIP_ASTRALDER", "game.one", 7, null, now.AddSeconds(8));
        f.Db.AstraldShopPurchases.AddRange(first, migrated, priority, doner, astralder, otherRealm,
            invalidTerms, invalidTarget, wrongEffectWithTarget);
        await f.Db.SaveChangesAsync();

        var scope = new ServerBoostScope("game.one", ["ch1"]);
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock, scope);
        var controller = new AstraldShopController(shop, new ConfigurationBuilder().Build());
        var unconfigured = new AstraldShopController(new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock),
            new ConfigurationBuilder().Build());

        Assert.IsType<NotFoundResult>(await unconfigured.PendingServerBoost(f.AccountId));
        Assert.IsType<NotFoundResult>(await unconfigured.ProcessServerBoost(first.OperationId, proof));
        var broad = Assert.IsAssignableFrom<IReadOnlyList<AstraldShopPendingResponse>>(
            Assert.IsType<OkObjectResult>(await controller.Pending(f.AccountId)).Value);
        Assert.Contains(broad, x => x.OperationId == priority.OperationId);
        Assert.Contains(broad, x => x.OperationId == doner.OperationId);
        var onlyBoosts = Assert.IsAssignableFrom<IReadOnlyList<AstraldShopPendingResponse>>(
            Assert.IsType<OkObjectResult>(await controller.PendingServerBoost(f.AccountId)).Value);
        Assert.Equal(new[] { first.OperationId, migrated.OperationId }, onlyBoosts.Select(x => x.OperationId));

        foreach (var row in new[] { priority, doner, astralder, otherRealm, invalidTerms, invalidTarget, wrongEffectWithTarget })
            Assert.IsType<NotFoundResult>(await controller.ProcessServerBoost(row.OperationId, proof));
        Assert.IsType<NotFoundResult>(await controller.ProcessServerBoost(first.OperationId,
            proof with { AccountLeaseToken = new string('b', 64) }));
        Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Empty(await f.Db.ChannelBoostEvents.ToArrayAsync());
        Assert.Empty(await f.Db.AccountBenefits.ToArrayAsync());
        Assert.Equal(8, await f.Db.AstraldShopPurchases.AsNoTracking().CountAsync(x => x.Status == "PENDING"));
        Assert.Equal("COMPLETED", (await shop.GetAsync(f.UserId, astralder.OperationId))!.Status);

        var completed = Assert.IsType<AstraldShopPurchaseResponse>(Assert.IsType<OkObjectResult>(
            await controller.ProcessServerBoost(migrated.OperationId, proof)).Value);
        Assert.Equal("ch1", completed.ChannelId); // Original purchase and receipt identity are retained.
        Assert.Equal("game.one", completed.Boost!.ChannelId);
        Assert.Equal("COMPLETED", completed.Status);
        Assert.IsType<NotFoundResult>(await controller.ProcessServerBoost(migrated.OperationId,
            proof with { ServerSessionId = Guid.NewGuid() }));
        var replay = Assert.IsType<AstraldShopPurchaseResponse>(Assert.IsType<OkObjectResult>(
            await controller.ProcessServerBoost(migrated.OperationId, proof)).Value);
        Assert.Equal(completed.EventCursor, replay.EventCursor);
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Single(await f.Db.ChannelBoostEvents.ToArrayAsync());

        AstraldShopPurchaseEntity Row(string effect, string? channel, double value, int? seconds,
            DateTime created, string status = "PENDING") => new()
        {
            OperationId = Guid.NewGuid(), ActorUserUuid = f.UserId, AccountId = f.AccountId,
            ItemId = "fixture", ChannelId = channel, RequestHash = new string('a', 64),
            PricePaidAstrald = 500, Status = status, EffectType = effect, EffectValue = value,
            DurationSeconds = seconds, CreatedAt = created, UpdatedAt = created,
        };
    }

    [Fact]
    public void ConsolidationRequiresExplicitValidEnvironmentScopedIdentifiers()
    {
        Assert.Throws<ArgumentException>(() => new ServerBoostScope(null, ["ch1"]));
        Assert.Throws<ArgumentException>(() => new ServerBoostScope("game.one", ["GAME.ONE"]));
        Assert.Throws<ArgumentException>(() => new ServerBoostScope("game.one", ["old", "Old"]));
        Assert.Throws<ArgumentException>(() => new ServerBoostScope(" dev ", []));
        Assert.Throws<ArgumentException>(() => new ServerBoostScope("game.one", ["*"]));
    }

    [Fact]
    public async Task WebBoostPauseBlocksNewOrdersButPreservesExistingQueueAndReceipts()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var now = new DateTime(2026, 12, 7, 16, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var scope = new ServerBoostScope("ch1", []);
        var open = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock, scope);
        var proof = await f.AddRuntimeSessionAsync("ch1", now);
        var original = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00014", 500, "ch1");
        var pending = await open.CreateAsync(f.UserId, original);
        Assert.Equal("PENDING", pending.Status);
        Assert.Single((await open.GetCatalogAsync()).Channels);
        var activeOperation = Guid.NewGuid();
        f.Db.ChannelBoosts.Add(new() { ChannelId = "ch1", DropMultiplier = 1.3,
            DropExpiresAt = now.AddMinutes(8), DropOperationId = activeOperation });
        await f.Db.SaveChangesAsync();

        var paused = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock,
            new ServerBoostScope("ch1", [], pauseNewWebServerBoostPurchases: true));
        var catalog = await paused.GetCatalogAsync();
        Assert.Empty(catalog.Items);
        Assert.Empty(catalog.Channels);
        var denied = await paused.CreateAsync(f.UserId, original with { OperationId = Guid.NewGuid() });
        Assert.Equal("REJECTED", denied.Status);
        Assert.Equal("item_unavailable", denied.Reason);
        Assert.Single(await f.Db.AstraldShopPurchases.AsNoTracking().ToArrayAsync());
        Assert.Empty(await f.Db.ChannelBoostEvents.AsNoTracking().ToArrayAsync());
        Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Equal(activeOperation, (await f.Db.ChannelBoosts.AsNoTracking().SingleAsync()).DropOperationId);

        Assert.Equal(pending, await paused.GetAsync(f.UserId, original.OperationId));
        Assert.Equal(pending, await paused.CreateAsync(f.UserId, original));
        Assert.Equal(original.OperationId, Assert.Single((await paused.PendingServerBoostAsync(f.AccountId))!).OperationId);
        Assert.Null(await paused.ProcessServerBoostAsync(original.OperationId,
            proof with { AccountSessionId = Guid.NewGuid() }));
        var completed = await paused.ProcessServerBoostAsync(original.OperationId, proof);
        Assert.NotNull(completed);
        Assert.Equal("COMPLETED", completed.Status);
        Assert.Equal(500, completed.PaidAstraldBalance);
        Assert.Equal(activeOperation, completed.Boost!.Drop!.OperationId);
        Assert.Equal("COMPLETED", (await paused.CreateAsync(f.UserId, original)).Status);
        Assert.Equal("COMPLETED", (await paused.ProcessServerBoostAsync(original.OperationId, proof))!.Status);
        Assert.Single(await f.Db.AstraldShopPurchases.AsNoTracking().ToArrayAsync());
        Assert.Single(await f.Db.ChannelBoostEvents.AsNoTracking().ToArrayAsync());
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
    }

    [Fact]
    public async Task WebBoostPauseDoesNotChangeLegacyNonboostSalesUnlessAlreadyRestricted()
    {
        Assert.Throws<ArgumentException>(() => new ServerBoostScope(null, [], pauseNewWebServerBoostPurchases: true));
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.SeedOffer("30a00007", 500, "INSTANCE_PRIORITY", 5);
        await f.Master.SaveChangesAsync();
        var paused = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System,
            new ServerBoostScope("ch1", [], pauseNewWebServerBoostPurchases: true));
        var catalog = await paused.GetCatalogAsync();
        Assert.Equal("30a00007", Assert.Single(catalog.Items).ItemId);
        Assert.Empty(catalog.Channels);
        var confirmed = await paused.CreateAsync(f.UserId, new(Guid.NewGuid(), f.AccountId, "30a00007", 500, null));
        Assert.Equal("COMPLETED", confirmed.Status);
        var restricted = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System,
            new ServerBoostScope("ch1", [], restrictNewWebOffersToBoosts: true, pauseNewWebServerBoostPurchases: true));
        Assert.Empty((await restricted.GetCatalogAsync()).Items);
    }

    [Fact]
    public async Task MinestomBoostOnlySalesHideUnusableNewOffersAndKeepExistingReceipt()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.BoostEnabled = true;
        f.SeedOffer("30a00007", 500, "INSTANCE_PRIORITY", 5);
        var shopMaster = f.Master.Entries.Local.Single(x => x.MasterType == "shop");
        var shopItems = System.Text.Json.Nodes.JsonNode.Parse(shopMaster.PayloadJson)!.AsObject();
        var boostItems = System.Text.Json.Nodes.JsonNode.Parse(f.ShopPayload("30a00014", 500))!["items"]!.AsArray();
        shopItems["items"]!.AsArray().Add(boostItems[0]!.DeepClone());
        shopMaster.PayloadJson = shopItems.ToJsonString();
        await f.Master.SaveChangesAsync();
        var legacy = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System);
        var old = new AstraldShopPurchaseRequest(Guid.NewGuid(), f.AccountId, "30a00007", 500, null);
        var confirmed = await legacy.CreateAsync(f.UserId, old);
        Assert.Equal("COMPLETED", confirmed.Status);
        Assert.Throws<ArgumentException>(() => new ServerBoostScope(null, [], restrictNewWebOffersToBoosts: true));
        await f.AddRuntimeAsync("ch1", DateTime.UtcNow, webServerBoostReady: true);
        var restricted = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, TimeProvider.System,
            new ServerBoostScope("ch1", [], restrictNewWebOffersToBoosts: true));
        Assert.Equal("30a00014", Assert.Single((await restricted.GetCatalogAsync()).Items).ItemId);
        var denied = await restricted.CreateAsync(f.UserId, old with { OperationId = Guid.NewGuid() });
        Assert.Equal("item_unavailable", denied.Reason);
        Assert.Single(await f.Db.AstraldShopPurchases.AsNoTracking().ToArrayAsync());
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);
        Assert.Equal(confirmed.OperationId, (await restricted.CreateAsync(f.UserId, old)).OperationId);
        Assert.Equal("COMPLETED", (await restricted.GetAsync(f.UserId, old.OperationId))!.Status);
        var boost = await restricted.CreateAsync(f.UserId, new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "ch1"));
        Assert.Equal("COMPLETED", boost.Status);
        Assert.Equal(1.1, boost.Boost!.Exp!.Multiplier);
        Assert.Equal(5, (await f.Db.AccountBenefits.AsNoTracking().SingleAsync()).InstancePriorityUses);
    }

    [Fact]
    public async Task CanonicalWebBoostRequiresReadyLiveRuntimeForCatalogAndPurchase_AndClosesOnStopOrExpiry()
    {
        await using var f = await Fixture.CreateAsync();
        f.Network.ExtraChannels = [
            new() { ServerId = "prod", IsGame = true, DisplayName = "Prod", NetworkBoostEnabled = true },
            new() { ServerId = "dev", IsGame = true, DisplayName = "Dev", NetworkBoostEnabled = false },
        ];
        f.SeedOffer("30a00014", 500, "CHANNEL_EXP_BOOST", 1.1);
        await f.Master.SaveChangesAsync();
        var now = new DateTime(2026, 12, 18, 0, 0, 0, DateTimeKind.Utc);
        var clock = new FixedClock(now);
        var scope = new ServerBoostScope("prod", []);
        var shop = new AstraldShopRepository(f.Db, f.Master, f.Network, f.Items, clock, scope);

        // Dev だけ稼働している状態では Prod 販売を開かない。
        await f.AddRuntimeAsync("dev", now, webServerBoostReady: true);
        Assert.Empty((await shop.GetCatalogAsync()).Channels);
        Assert.Equal("network_boost_disabled", (await shop.CreateAsync(f.UserId,
            new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "dev"))).Reason);
        Assert.Equal("server_boost_unavailable", (await shop.CreateAsync(f.UserId,
            new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "prod"))).Reason);
        Assert.Empty(await f.Db.AstraldShopPurchases.AsNoTracking().ToArrayAsync());
        Assert.Equal(1000, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);

        // Prod が起動直後（購入処理未準備）の間も販売を開かない。
        await f.AddRuntimeAsync("prod", now, webServerBoostReady: false);
        Assert.Empty((await shop.GetCatalogAsync()).Channels);
        Assert.Equal("server_boost_unavailable", (await shop.CreateAsync(f.UserId,
            new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "prod"))).Reason);

        // Prod の購入処理準備完了で販売が開き、オフライン購入が1回だけ確定する。
        var prodRuntime = await f.Db.SkillTreeServerRuntimes.SingleAsync(x => x.ServerId == "prod");
        prodRuntime.WebServerBoostReady = true;
        await f.Db.SaveChangesAsync();
        var channel = Assert.Single((await shop.GetCatalogAsync()).Channels);
        Assert.Equal("prod", channel.ChannelId);
        Assert.Equal("Prod", channel.DisplayName);

        var opId = Guid.NewGuid();
        var offline = await shop.CreateAsync(f.UserId, new(opId, f.AccountId, "30a00014", 500, "prod"));
        Assert.Equal("COMPLETED", offline.Status);
        Assert.Equal("COMPLETED", (await shop.CreateAsync(f.UserId, new(opId, f.AccountId, "30a00014", 500, "prod"))).Status);
        Assert.Equal(500, (await f.Db.InventoryEntries.AsNoTracking().SingleAsync(x => x.ItemId == "99a00021")).Quantity);

        // 停止通知（WebServerBoostReady=false）で即座に閉じる。
        prodRuntime = await f.Db.SkillTreeServerRuntimes.SingleAsync(x => x.ServerId == "prod");
        prodRuntime.WebServerBoostReady = false;
        await f.Db.SaveChangesAsync();
        Assert.Empty((await shop.GetCatalogAsync()).Channels);
        Assert.Equal("server_boost_unavailable", (await shop.CreateAsync(f.UserId,
            new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "prod"))).Reason);

        // 稼働期限切れ（45秒超過）でも閉じる。
        prodRuntime = await f.Db.SkillTreeServerRuntimes.SingleAsync(x => x.ServerId == "prod");
        prodRuntime.WebServerBoostReady = true;
        await f.Db.SaveChangesAsync();
        clock.UtcNow = now.AddSeconds(46);
        Assert.Empty((await shop.GetCatalogAsync()).Channels);
        Assert.Equal("server_boost_unavailable", (await shop.CreateAsync(f.UserId,
            new(Guid.NewGuid(), f.AccountId, "30a00014", 500, "prod"))).Reason);
        // 同じ購入IDの再送は受付停止後でも既存結果を返す。
        Assert.Equal("COMPLETED", (await shop.CreateAsync(f.UserId, new(opId, f.AccountId, "30a00014", 500, "prod"))).Status);
    }

    [Fact]
    public async Task RuntimeRegisterAndHeartbeatExposeCanonicalIdAndResetBoostReadinessOnRestartOrLegacyClient()
    {
        await using var f = await Fixture.CreateAsync();
        var repo = new SkillTreeOperationRepository(f.Db, new AstralRecordApi.Services.NetworkRuntimeService(TimeProvider.System), new ServerBoostScope("prod", []));
        var snapshot = "{}";
        var generation = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(snapshot))).ToLowerInvariant();
        var boot1 = Guid.NewGuid();
        var started1 = DateTime.UtcNow.AddMinutes(-2);

        // 登録時は未準備で登録され、API 側の CanonicalGameServerId が返る。
        var registered = await repo.RegisterServerAsync("prod", new()
        {
            ServerSessionId = boot1,
            ServerStartedAtUtc = started1,
            PublicationRevision = 1,
            PluginVersion = "AstralRecord-Minestom",
            CompatibilityVersion = "skilltree-operation-v2",
            DefinitionGenerationId = generation,
            CanonicalSnapshotJson = snapshot,
            Ready = true,
            WebServerBoostReady = false,
        });
        Assert.NotNull(registered);
        Assert.False(registered.WebServerBoostReady);
        Assert.Equal("prod", registered.WebServerBoostCanonicalServerId);

        // 購入処理準備完了の heartbeat で true になる。
        var readyBeat = await repo.HeartbeatServerAsync("prod", new()
        {
            ServerSessionId = boot1,
            DefinitionGenerationId = generation,
            Ready = true,
            WebServerBoostReady = true,
        });
        Assert.NotNull(readyBeat);
        Assert.True(readyBeat.WebServerBoostReady);
        Assert.Equal("prod", readyBeat.WebServerBoostCanonicalServerId);

        // 古い版（WebServerBoostReady 省略 = null）からの heartbeat は未準備扱い。
        var legacyBeat = await repo.HeartbeatServerAsync("prod", new()
        {
            ServerSessionId = boot1,
            DefinitionGenerationId = generation,
            Ready = true,
            WebServerBoostReady = null,
        });
        Assert.NotNull(legacyBeat);
        Assert.False(legacyBeat.WebServerBoostReady);

        // 準備完了にした後、再起動（新 ServerSessionId）すると以前の準備完了を引き継がない。
        await repo.HeartbeatServerAsync("prod", new()
        {
            ServerSessionId = boot1,
            DefinitionGenerationId = generation,
            Ready = true,
            WebServerBoostReady = true,
        });
        var restarted = await repo.RegisterServerAsync("prod", new()
        {
            ServerSessionId = Guid.NewGuid(),
            ServerStartedAtUtc = started1.AddMinutes(1),
            PublicationRevision = 1,
            PluginVersion = "AstralRecord-Minestom",
            CompatibilityVersion = "skilltree-operation-v2",
            DefinitionGenerationId = generation,
            CanonicalSnapshotJson = snapshot,
            Ready = true,
        });
        Assert.NotNull(restarted);
        Assert.False(restarted.WebServerBoostReady);
    }

    private sealed class LeaseReadClockAdvance : DbCommandInterceptor
    {
        internal Action? OnNextLeaseRead { get; set; }

        public override ValueTask<DbDataReader> ReaderExecutedAsync(DbCommand command, CommandExecutedEventData eventData,
            DbDataReader result, CancellationToken cancellationToken = default)
        {
            if (OnNextLeaseRead is { } advance
                && command.CommandText.Contains("skilltree_account_session", StringComparison.Ordinal))
            {
                OnNextLeaseRead = null;
                advance();
            }
            return ValueTask.FromResult(result);
        }
    }

    private sealed class FixedClock(DateTimeOffset initial) : TimeProvider
    {
        public DateTimeOffset UtcNow { get; set; } = initial;
        public override DateTimeOffset GetUtcNow() => UtcNow;
    }

    private sealed class FakeNetwork : INetworkManagementRepository
    {
        public bool BoostEnabled { get; set; }
        public ManagedNetworkChannel[] ExtraChannels { get; set; } = [];
        public Task<ManagedNetworkSettings?> GetSettingsAsync(bool includePlayers = false) =>
            Task.FromResult<ManagedNetworkSettings?>(new() { Channels = [new() { ServerId = "ch1", IsGame = true,
                DisplayName = "CH1", NetworkBoostEnabled = BoostEnabled }, .. ExtraChannels] });
        public Task<(ManagedNetworkSettings Settings, bool Created)> BootstrapAsync(ManagedNetworkSettings request) => throw new NotSupportedException();
        public Task<ManagedNetworkSettings> UpdateSettingsAsync(ManagedNetworkSettings request, Guid actorUuid) => throw new NotSupportedException();
        public Task<IReadOnlyList<NetworkManagedPlayer>> SearchPlayersAsync(string? query) => throw new NotSupportedException();
        public Task<NetworkManagedPlayer?> ResolvePlayerByMcidAsync(string mcid) => throw new NotSupportedException();
        public Task<NetworkChannelAccessResponse> GetChannelAccessAsync(Guid userUuid, string serverId) => throw new NotSupportedException();
        public Task<NetworkBanStateResponse?> GetBanAsync(Guid userUuid) => throw new NotSupportedException();
        public Task<IReadOnlyList<NetworkBanStateResponse>> GetActiveBansAsync() => throw new NotSupportedException();
        public Task<NetworkBanStateResponse?> UpdateBanAsync(Guid userUuid, NetworkBanUpdateRequest request, Guid actorUuid) => throw new NotSupportedException();
        public Task<bool> CanManageBanFromGameAsync(Guid actorUuid) => throw new NotSupportedException();
    }
    private sealed class FakeItems : IItemRepository
    {
        public IReadOnlyList<ItemSummaryResponse> GetAllSummaries() => [];
        public ItemResponse? GetById(string id)
        {
            if (id == "99a00021") return new() { SchemaVersion = 1, Id = id, Name = "有償", Icon = "PAPER", Category = "currency", Rarity = "COMMON" };
            var effect = id switch
            {
                "30a00007" => ("INSTANCE_PRIORITY", 5.0),
                "30a00014" => ("CHANNEL_EXP_BOOST", 1.1),
                "30a00024" => ("CHANNEL_SPECIAL_BOOST", 2.0),
                _ => ("", 0.0),
            };
            return effect.Item1 == "" ? null : new()
            {
                SchemaVersion = 1, Id = id, Name = "&eTicket", Icon = "PAPER", Category = "consumable", Rarity = "RARE",
                UnTradeable = true, UnSellable = true,
                Consumable = new() { OnUse = new() { Amount = 1 }, Effects = [new()
                    { Type = effect.Item1, Value = effect.Item2,
                      DurationSeconds = effect.Item1.StartsWith("CHANNEL") ? 3600 : null }] },
            };
        }
    }
    private sealed class Fixture(SqliteConnection gameConnection, SqliteConnection masterConnection,
        AstralRecordDbContext db, MasterDataDbContext master) : IAsyncDisposable
    {
        public AstralRecordDbContext Db = db;
        public MasterDataDbContext Master = master;
        public FakeNetwork Network = new();
        public FakeItems Items = new();
        public Guid UserId = Guid.NewGuid();
        public Guid AccountId = Guid.NewGuid();
        public Guid BagId = Guid.NewGuid();
        private Guid bootId;
        private Guid accountSessionId;
        private const string LeaseToken = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        public async Task AddRuntimeAsync(string serverId, DateTime liveAt, bool webServerBoostReady = true)
        {
            if (!await Db.SkillTreeDefinitionGenerations.AnyAsync(x => x.DefinitionGenerationId == "g"))
                Db.SkillTreeDefinitionGenerations.Add(new() { DefinitionGenerationId = "g", CanonicalSnapshotJson = "{}", CreatedAtUtc = liveAt });
            var existing = await Db.SkillTreeServerRuntimes.FindAsync(serverId);
            if (existing is null)
            {
                Db.SkillTreeServerRuntimes.Add(new()
                {
                    ServerId = serverId, ServerSessionId = Guid.NewGuid(), ServerStartedAtUtc = liveAt,
                    Ready = true, WebServerBoostReady = webServerBoostReady, LastSeenUtc = liveAt,
                    DefinitionGenerationId = "g", CompatibilityVersion = "skilltree-operation-v2",
                });
            }
            else
            {
                existing.Ready = true;
                existing.WebServerBoostReady = webServerBoostReady;
                existing.LastSeenUtc = liveAt;
            }
            await Db.SaveChangesAsync();
        }
        public async Task<AstraldShopProcessRequest> AddRuntimeSessionAsync(string serverId = "rpg-1", DateTime? liveAt = null, bool webServerBoostReady = true)
        {
            bootId = Guid.NewGuid(); accountSessionId = Guid.NewGuid();
            var now = liveAt ?? DateTime.UtcNow.AddMinutes(-1);
            Db.PlayerAdminServerRuntimes.Add(new() { ServerId = serverId, ServerSessionId = bootId,
                Role = "RPG", Enabled = true, RegisteredAtUtc = now, LastSeenUtc = now });
            if (liveAt is not null)
            {
                if (!await Db.SkillTreeDefinitionGenerations.AnyAsync(x => x.DefinitionGenerationId == "g"))
                    Db.SkillTreeDefinitionGenerations.Add(new() { DefinitionGenerationId = "g", CanonicalSnapshotJson = "{}", CreatedAtUtc = now });
                Db.SkillTreeServerRuntimes.Add(new() { ServerId = serverId, ServerSessionId = bootId,
                    Ready = true, WebServerBoostReady = webServerBoostReady, LastSeenUtc = now,
                    DefinitionGenerationId = "g", CompatibilityVersion = "skilltree-operation-v1" });
            }
            Db.SkillTreeAccountSessions.Add(new() { AccountSessionId = accountSessionId, AccountId = AccountId,
                ServerId = serverId, ServerSessionId = bootId, DefinitionGenerationId = "g",
                LeaseTokenHash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(LeaseToken))).ToLowerInvariant(),
                CreatedAtUtc = now, ExpiresAtUtc = now.AddSeconds(liveAt is null ? 1 : 40) });
            await Db.SaveChangesAsync();
            return new(AccountId, true, serverId, bootId, accountSessionId, LeaseToken);
        }
        public async Task<PlayerAdminEditSessionEntity> StartEditAsync()
        {
            var now = DateTime.UtcNow;
            var edit = new PlayerAdminEditSessionEntity { EditSessionId = Guid.NewGuid(), AccountId = AccountId,
                UserUuid = UserId, ActorUserUuid = UserId, Reason = "test", Status = "DRAINING",
                ExpectedServerCount = 1, CreatedAtUtc = now, UpdatedAtUtc = now, ExpiresAtUtc = now.AddMinutes(30) };
            Db.PlayerAdminEditSessions.Add(edit);
            Db.PlayerAdminEditDrains.Add(new() { EditSessionId = edit.EditSessionId,
                ServerId = "rpg-1", ServerSessionId = bootId });
            await Db.SaveChangesAsync();
            return edit;
        }
        public static async Task<Fixture> CreateAsync(bool sharedGameDatabase = false, DbCommandInterceptor? interceptor = null)
        {
            var configuration = sharedGameDatabase ? new SqliteConnectionStringBuilder
            {
                DataSource = "AstralRecordBoostTest_" + Guid.NewGuid().ToString("N"),
                Cache = SqliteCacheMode.Shared,
                Mode = SqliteOpenMode.Memory,
                Pooling = false,
                DefaultTimeout = 10,
            }.ToString() : "Data Source=:memory:";
            var gameConnection = new SqliteConnection(configuration);
            var masterConnection = new SqliteConnection("Data Source=:memory:");
            await gameConnection.OpenAsync(); await masterConnection.OpenAsync();
            var gameOptions = new DbContextOptionsBuilder<AstralRecordDbContext>().UseSqlite(gameConnection);
            if (interceptor is not null) gameOptions.AddInterceptors(interceptor);
            var db = new AstralRecordDbContext(gameOptions.Options);
            var master = new MasterDataDbContext(new DbContextOptionsBuilder<MasterDataDbContext>().UseSqlite(masterConnection).Options);
            await db.Database.EnsureCreatedAsync(); await master.Database.EnsureCreatedAsync();
            var f = new Fixture(gameConnection, masterConnection, db, master);
            var now = DateTime.UtcNow;
            db.Users.Add(new() { Uuid = f.UserId, AccountId = f.AccountId, Mcid = "Buyer", CreatedAt = now, UpdatedAt = now });
            db.Accounts.Add(new() { Uuid = f.AccountId, UserId = f.UserId, AccountName = "Buyer", CreatedAt = now, UpdatedAt = now });
            db.Inventories.Add(new() { InventoryId = f.BagId, AccountId = f.AccountId,
                InventoryType = "BAG", InventoryProfile = "GAME", IsEnabled = true, CreatedAt = now, UpdatedAt = now });
            var currencyId = Guid.NewGuid();
            db.Inventories.Add(new() { InventoryId = currencyId, AccountId = f.AccountId,
                InventoryType = "CURRENCY", InventoryProfile = "GAME", IsEnabled = true, CreatedAt = now, UpdatedAt = now });
            db.InventoryEntries.Add(new() { InventoryEntryId = Guid.NewGuid(), InventoryId = currencyId,
                ItemCategory = "currency", ItemId = "99a00021", Quantity = 1000, CreatedAt = now, UpdatedAt = now });
            db.ChannelBoostCursors.Add(new() { Id = 1, LastEventCursor = 0 });
            await db.SaveChangesAsync();
            return f;
        }
        public Guid AddTicket(string id, string kind, double multiplier, DateTime now)
        {
            var entryId = Guid.NewGuid();
            Db.InventoryEntries.Add(new() { InventoryEntryId = entryId, InventoryId = BagId,
                ItemCategory = "consumable", ItemId = id, Quantity = 1, CreatedAt = now, UpdatedAt = now });
            return entryId;
        }
        public void SeedOffer(string id, int price, string kind, double value)
        {
            Master.Entries.Add(new() { EntryId = Guid.NewGuid(), MasterType = "shop", MasterId = "astrald_shop",
                PayloadJson = ShopPayload(id, price), SourceFileHash = new string('0', 64) });
        }
        public void SeedMail(string id, bool mixed)
        {
            var rewards = mixed
                ? """[{"itemId":"99a00021","category":"CURRENCY","amount":500},{"itemId":"30a00007","category":"consumable","amount":1}]"""
                : """[{"itemId":"99a00021","category":"CURRENCY","amount":500}]""";
            Master.Entries.Add(new() { EntryId = Guid.NewGuid(), MasterType = "mail", MasterId = id,
                SourceFileHash = new string('0', 64), PayloadJson = $$"""
                    {"schemaVersion":1,"id":"{{id}}","icon":"CHEST","title":"Gift","body":"Gift",
                    "publishFrom":"{{DateTime.UtcNow.AddMinutes(-1):O}}","rewards":{{rewards}}}
                    """ });
        }
        public string ShopPayload(string id, int price) => $$"""
            {"items":[{"itemId":{"ref":"item:{{id}}"},"amount":1,"priceGold":0,
            "requiredItems":[{"itemId":{"ref":"item:99a00021"},"amount":{{price}}}]}]}
            """;
        public async ValueTask DisposeAsync()
        { await Db.DisposeAsync(); await Master.DisposeAsync(); await gameConnection.DisposeAsync(); await masterConnection.DisposeAsync(); }
    }
}
