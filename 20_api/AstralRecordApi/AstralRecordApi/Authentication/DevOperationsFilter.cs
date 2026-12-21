using AstralRecordApi.Controllers;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.Controllers;
using Microsoft.AspNetCore.Mvc.Filters;

namespace AstralRecordApi.Authentication;

/// <summary>Dev はゲーム機能と本人確認コード発行に限定し、共有の管理・決済・公開処理を実行しない。</summary>
public sealed class DevOperationsFilter : IAuthorizationFilter
{
    public void OnAuthorization(AuthorizationFilterContext context)
    {
        if (context.ActionDescriptor is not ControllerActionDescriptor action) return;
        var controller = action.ControllerTypeInfo.AsType();
        var method = action.MethodInfo.Name;
        // Minestom の通常ログイン時の購入照会には、保留なしを返す。購入の確定処理は呼ばない。
        if (controller == typeof(AstraldShopController) && method is nameof(AstraldShopController.Pending) or nameof(AstraldShopController.PendingServerBoost)
            || controller == typeof(MarketWebPurchaseController) && method == nameof(MarketWebPurchaseController.Pending))
            context.Result = new OkObjectResult(Array.Empty<object>());
        else if (!Allows(controller, method))
            context.Result = new StatusCodeResult(StatusCodes.Status403Forbidden);
    }

    internal static bool Allows(Type controller, string method)
    {
        if (controller == typeof(WebAuthController))
            return method is nameof(WebAuthController.CreateChallenge) or nameof(WebAuthController.ResolveUserByMcid);
        if (controller == typeof(WebPlayerProfileController))
            return method == nameof(WebPlayerProfileController.GetMyProfile);
        if (controller == typeof(PlayerAdminController))
            return method is nameof(PlayerAdminController.RegisterServer) or nameof(PlayerAdminController.GetDrains)
                or nameof(PlayerAdminController.AcknowledgeDrain);
        if (controller == typeof(NetworkController))
            return method is not (nameof(NetworkController.Bootstrap) or nameof(NetworkController.UpdateRuntimeBan)
                or nameof(NetworkController.ReplaceAuthorities));
        return controller != typeof(NetworkManagementController) && controller != typeof(ReleaseNoteController)
            && controller != typeof(DonationController) && controller != typeof(AstraldShopController)
            && controller != typeof(MarketWebPurchaseController);
    }
}
