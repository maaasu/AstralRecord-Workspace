namespace AstralRecordApi.Data.Entities;

public class EquipmentNexusOperationEntity
{
    public Guid OperationId { get; set; }
    public Guid AccountId { get; set; }
    public Guid EquipmentInstanceId { get; set; }
    public string RequestHash { get; set; } = string.Empty;
    public string ResultPayloadJson { get; set; } = string.Empty;
    public DateTime CreatedAt { get; set; }
}
