using AstralRecordApi.Models;

namespace AstralRecordApi.Repositories;

public interface IEquipmentNexusOperationRepository
{
    Task<EquipmentNexusOperationResponse> ExecuteAsync(EquipmentNexusOperationRequest request);
    Task<EquipmentNexusOperationResponse?> FindAsync(Guid operationId, Guid accountId);
}
