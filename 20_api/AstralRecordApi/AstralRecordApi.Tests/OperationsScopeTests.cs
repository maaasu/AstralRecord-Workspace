using AstralRecordApi.Authentication;
using AstralRecordApi.Controllers;
using AstralRecordApi.Data;
using Microsoft.Extensions.Configuration;
using Xunit;

namespace AstralRecordApi.Tests;

public sealed class OperationsScopeTests
{
    [Fact]
    public void RequiresMatchingSiteAndIsolatedGameDataWithSharedOperations()
    {
        var config = new ConfigurationBuilder().AddInMemoryCollection().Build();
        config["ConnectionStrings:SqlServer"] = "Server=fixture;Database=AstralRecord_Dev";
        config["ConnectionStrings:MasterData"] = "Server=fixture;Database=MasterDataDB_Dev";
        config["ConnectionStrings:History"] = "Server=fixture;Database=HistoryDB_Dev";
        config["ConnectionStrings:Management"] = "Server=fixture;Database=ManagementDB";
        Assert.True(new OperationsScope(config, "AstralRecordApiDev").IsDev);
        Assert.Throws<InvalidOperationException>(() => new OperationsScope(config, "AstralRecordApi"));
        config["ConnectionStrings:Management"] = "Server=another;Database=ManagementDB";
        Assert.Throws<InvalidOperationException>(() => new OperationsScope(config, "AstralRecordApiDev"));
        config["ConnectionStrings:Management"] = "Server=fixture;Database=ManagementDB_Dev";
        Assert.Throws<InvalidOperationException>(() => new OperationsScope(config, "AstralRecordApiDev"));
        config["ConnectionStrings:Management"] = "Server=fixture;Database=ManagementDB";
        config["ConnectionStrings:SqlServer"] = "Server=fixture;Database=AstralRecord";
        Assert.Throws<InvalidOperationException>(() => new OperationsScope(config, "AstralRecordApiDev"));
    }

    [Fact]
    public void DevDoesNotManageAccountsPaymentsOrPublish()
    {
        Assert.True(DevOperationsFilter.Allows(typeof(WebAuthController), nameof(WebAuthController.CreateChallenge)));
        Assert.False(DevOperationsFilter.Allows(typeof(WebAuthController), nameof(WebAuthController.ConsumeChallenge)));
        Assert.False(DevOperationsFilter.Allows(typeof(NetworkController), nameof(NetworkController.UpdateRuntimeBan)));
        Assert.False(DevOperationsFilter.Allows(typeof(WebPlayerProfileController), nameof(WebPlayerProfileController.UpdateVisibility)));
        foreach (var type in new[] {typeof(AstraldShopController), typeof(MarketWebPurchaseController),
            typeof(ReleaseNoteController), typeof(DonationController), typeof(NetworkManagementController)})
            Assert.False(DevOperationsFilter.Allows(type, "Write"));
    }
}
