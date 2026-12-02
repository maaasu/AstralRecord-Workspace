using AstralRecordApi.Models;
using AstralRecordApi.Repositories;
using Microsoft.AspNetCore.Mvc;

namespace AstralRecordApi.Controllers;

[ApiController]
[Route("api/equipment/nexus-operations")]
public class EquipmentNexusOperationsController(IEquipmentNexusOperationRepository operations) : ControllerBase
{
    /// <summary>通常本の登録・解除、または聖典の合成を原子的に確定する。</summary>
    /// <response code="200">確定済みの業務結果と、現在の装備・所持品。</response>
    /// <response code="400">識別子または操作種別が不正。</response>
    /// <response code="409">同じ操作 ID が別の要求に使用済み、または管理編集中。</response>
    [HttpPost]
    [ProducesResponseType(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status400BadRequest)]
    [ProducesResponseType(StatusCodes.Status409Conflict)]
    public async Task<IActionResult> Apply(EquipmentNexusOperationRequest request)
    {
        if (request.OperationId == Guid.Empty || request.AccountId == Guid.Empty
            || request.EquipmentInstanceId == Guid.Empty || request.BookInstanceId == Guid.Empty
            || request.EquipmentInstanceId == request.BookInstanceId
            || request.OperationType is not ("REGISTER" or "UNREGISTER" or "FUSE")
            || (request.OperationType == "UNREGISTER"
                ? !request.ReturnInventoryId.HasValue || request.ReturnInventoryId.Value == Guid.Empty
                    || request.ReturnSlotIndex is null or < 1
                : request.ReturnInventoryId.HasValue || request.ReturnSlotIndex.HasValue))
            return BadRequest();

        var result = await operations.ExecuteAsync(request);
        return result.Result == "OPERATION_CONFLICT" ? Conflict(result) : Ok(result);
    }

    /// <summary>通信結果が不明な操作の確定結果と、現在の装備・所持品を取得する。</summary>
    [HttpGet("{operationId:guid}")]
    [ProducesResponseType(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status400BadRequest)]
    [ProducesResponseType(StatusCodes.Status404NotFound)]
    public async Task<IActionResult> Get(Guid operationId, [FromQuery(Name = "account_id")] Guid accountId)
    {
        if (operationId == Guid.Empty || accountId == Guid.Empty)
            return BadRequest();
        var result = await operations.FindAsync(operationId, accountId);
        return result is null ? NotFound() : Ok(result);
    }
}
