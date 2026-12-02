namespace AstralRecordApi.Models;

public class EquipmentInstanceResponse
{
    public Guid EquipmentInstanceId { get; init; }
    public Guid AccountId { get; init; }
    public string ItemId { get; init; } = string.Empty;
    public int EnhanceLevel { get; init; }
    public int RuneMaxSlots { get; init; }
    public int TranscendenceRank { get; init; }
    public int? DurabilityMax { get; init; }
    public int? DurabilityValue { get; init; }
    public bool IsProtected { get; init; }
    public DateTime CreatedAt { get; init; }
    public DateTime UpdatedAt { get; init; }
    public IReadOnlyList<EquipmentInstanceStatRollResponse> StatRolls { get; init; } = [];
    public IReadOnlyList<EquipmentInstanceEnchantResponse> Enchants { get; init; } = [];
    public IReadOnlyList<EquipmentInstanceRuneResponse> Runes { get; init; } = [];
    public IReadOnlyList<string> NexusOrigins { get; init; } = [];
    public IReadOnlyList<EquipmentNexusRegisteredBookResponse> NexusRegisteredBooks { get; init; } = [];
}

public sealed record EquipmentNexusRegisteredBookResponse(Guid EquipmentInstanceId, string ItemId);

public class EquipmentInstanceStatRollResponse
{
    public Guid StatRollId { get; init; }
    public string Status { get; init; } = string.Empty;
    public string Min { get; init; } = string.Empty;
    public string Max { get; init; } = string.Empty;
    public int SortOrder { get; init; }
}

public class EquipmentInstanceEnchantResponse
{
    public Guid EnchantId { get; init; }
    public Guid EquipmentInstanceId { get; init; }
    public int SlotIndex { get; init; }
    public string EnchantMasterId { get; init; } = string.Empty;
    public string EffectId { get; init; } = string.Empty;
    public string Status { get; init; } = string.Empty;
    public string Type { get; init; } = string.Empty;
    public bool IsLocked { get; init; }
    public decimal Value { get; init; }
    public DateTime CreatedAt { get; init; }
    public DateTime UpdatedAt { get; init; }
    public Guid CreatedBy { get; init; }
    public Guid UpdatedBy { get; init; }
}

public class EquipmentInstanceRuneResponse
{
    public Guid RuneId { get; init; }
    public Guid EquipmentInstanceId { get; init; }
    public int SlotIndex { get; init; }
    public string ItemId { get; init; } = string.Empty;
    public DateTime CreatedAt { get; init; }
    public DateTime UpdatedAt { get; init; }
    public Guid CreatedBy { get; init; }
    public Guid UpdatedBy { get; init; }
}
