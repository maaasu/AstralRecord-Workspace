namespace AstralRecordApi.Models;

public sealed class EquipmentNexusOperationRequest
{
    public Guid OperationId { get; init; }
    public Guid AccountId { get; init; }
    public Guid EquipmentInstanceId { get; init; }
    public Guid BookInstanceId { get; init; }
    public string OperationType { get; init; } = string.Empty;
    public Guid? ReturnInventoryId { get; init; }
    public int? ReturnSlotIndex { get; init; }
}

public sealed class EquipmentNexusOperationResponse
{
    public Guid OperationId { get; init; }
    public required string Result { get; init; }
    public required string OperationType { get; init; }
    public EquipmentInstanceResponse? Equipment { get; init; }
    public bool TargetAvailable { get; init; }
    public IReadOnlyList<Guid> AffectedInventoryEntryIds { get; init; } = [];
    public InventoryOperationSnapshotResponse? InventorySnapshot { get; init; }
    public bool PaymentConsumed { get; init; }
}
