namespace AstralRecordApi.Models;

public class ItemResponse
{
    public required int SchemaVersion { get; init; }

    public required string Id { get; init; }

    public required string Category { get; init; }

    public IReadOnlyList<string> Tags { get; init; } = [];

    public required string Name { get; init; }

    public required string Icon { get; init; }

    /// <summary>アイコンが <c>PLAYER_HEAD</c> の場合に使用する Base64 テクスチャ。</summary>
    public string? IconTexture { get; init; }

    public bool IconGlint { get; init; }

    public required string Rarity { get; init; }

    public int SaleValue { get; init; }

    public int? CustomModelData { get; init; }

    public ItemAppearanceResponse? Appearance { get; init; }

    public int MaxStack { get; init; } = 64;

    public IReadOnlyList<string> Lore { get; init; } = [];

    public bool UnTradeable { get; init; }

    public bool UnSellable { get; init; }

    public ItemConsumableResponse? Consumable { get; init; }

    public ItemEquipmentResponse? Equipment { get; init; }

    public ItemCurrencyResponse? Currency { get; init; }

    public ItemBundleResponse? Bundle { get; init; }

    public ItemRuneResponse? Rune { get; init; }

    public ItemSigilResponse? Sigil { get; init; }

    public ItemOrbResponse? Orb { get; init; }
}

public class ItemAppearanceResponse
{
    public string? Color { get; init; }

    public string? PotionType { get; init; }

    /// <summary>着用防具のレイヤー定義を参照する astralrecord 名前空間のアセットID。</summary>
    public string? EquipmentAsset { get; init; }
}

public class ItemSummaryResponse
{
    public required string Id { get; init; }

    public required string Category { get; init; }

    public IReadOnlyList<string> Tags { get; init; } = [];

    public string Name { get; init; } = string.Empty;
}

public class ItemConsumableResponse
{
    public ItemConsumableOnUseResponse? OnUse { get; init; }

    public IReadOnlyList<ItemConsumableEffectResponse> Effects { get; init; } = [];
}

public class ItemConsumableOnUseResponse
{
    public string? UsingSound { get; init; }

    public string? Sound { get; init; }

    public string? Effect { get; init; }

    public int Amount { get; init; } = 1;

    public long UseTimeTicks { get; init; } = 40;

    public long CooldownTicks { get; init; } = 40;
}

public class ItemConsumableEffectResponse
{
    public required string Type { get; init; }

    public double Rate { get; init; } = 100;

    public double? Value { get; init; }

    /// <summary>チャンネルブーストの有効期間（秒）。</summary>
    public int? DurationSeconds { get; init; }

    public string? Status { get; init; }

    public bool IsPercent { get; init; }

    public string? BuffId { get; init; }
}

public class ItemEquipmentResponse
{
    public required string Slot { get; init; }

    public string HandType { get; init; } = "ONE";

    public string? Tag { get; init; }

    public int RequiredLevel { get; init; }

    public IReadOnlyList<ItemEquipmentRequiredClassResponse> RequiredClasses { get; init; } = [];

    public IReadOnlyList<StatusRequirementResponse> RequiredStatuses { get; init; } = [];

    public IReadOnlyList<string> UsableSkills { get; init; } = [];

    public string? SetId { get; init; }

    public IReadOnlyList<ItemEquipmentStatResponse> Stats { get; init; } = [];

    public ItemEquipmentDurabilityResponse? Durability { get; init; }

    public ItemEquipmentEnhanceResponse? Enhance { get; init; }

    public ItemEquipmentEnchantResponse? Enchant { get; init; }

    public ItemEquipmentRuneResponse? Rune { get; init; }

    public IReadOnlyList<ItemEquipmentTranscendenceResponse> Transcendence { get; init; } = [];
}

public class ItemEquipmentEnhanceResponse
{
    public int MaxLevel { get; init; }

    public IReadOnlyList<ItemEquipmentEnhanceLevelResponse> Levels { get; init; } = [];
}

public class ItemEquipmentRequiredClassResponse
{
    public required string ClassId { get; init; }

    public int Level { get; init; } = 1;
}

public class ItemEquipmentEnhanceLevelResponse
{
    public int Level { get; init; }

    public IReadOnlyList<ItemEquipmentEnhanceStatIncreaseResponse> StatIncrease { get; init; } = [];

    public int? DurabilityBonus { get; init; }

    public float SuccessRate { get; init; } = 1.0f;

    public string FailAction { get; init; } = "NONE";

    public int? FailTargetLevel { get; init; }
}

public class ItemEquipmentEnhanceStatIncreaseResponse
{
    public required string Status { get; init; }

    public required string Type { get; init; }

    public required string Value { get; init; }
}

public class ItemEquipmentEnhanceMaterialResponse
{
    public required string ItemId { get; init; }

    public int Amount { get; init; }
}

public class ItemEquipmentStatResponse
{
    public string? Status { get; init; }

    public string? Type { get; init; }

    public ItemEquipmentStatValueResponse? Value { get; init; }

    public ItemEquipmentStatRandomResponse? Random { get; init; }
}

public class ItemEquipmentStatRandomResponse
{
    public double OffsetMin { get; init; }

    public double OffsetMax { get; init; }

    public double Step { get; init; }

    public double ZeroChance { get; init; }
}

public class ItemEquipmentStatValueResponse
{
    public string Min { get; init; } = string.Empty;

    public string Max { get; init; } = string.Empty;
}

public class ItemEquipmentDurabilityResponse
{
    public int? Max { get; init; }

    public int Consume { get; init; } = 1;
}

public class ItemEquipmentEnchantResponse
{
    public int MaxSlots { get; init; } = 1;
}

public class ItemEquipmentRuneResponse
{
    public string MaxSlots { get; init; } = "0";
}

public class ItemEquipmentTranscendenceResponse
{
    public string? Name { get; init; }

    public int Rank { get; init; }

    public int RequiredEnhanceLevel { get; init; }

    public IReadOnlyList<ItemEquipmentEnhanceMaterialResponse> RequiredMaterials { get; init; } = [];

    public int RequiredCurrency { get; init; }

    public ItemEquipmentTranscendenceOverridesResponse? Overrides { get; init; }
}

public class ItemEquipmentTranscendenceOverridesResponse
{
    public string? Name { get; init; }

    public ItemEquipmentTranscendenceOverridesEnhanceResponse? Enhance { get; init; }

    public ItemEquipmentTranscendenceOverridesEnchantResponse? Enchant { get; init; }

    public ItemEquipmentTranscendenceOverridesRuneResponse? Rune { get; init; }
}

public class ItemEquipmentTranscendenceOverridesEnhanceResponse
{
    public int MaxLevel { get; init; }
}

public class ItemEquipmentTranscendenceOverridesEnchantResponse
{
    public int MaxSlots { get; init; }
}

public class ItemEquipmentTranscendenceOverridesRuneResponse
{
    public string MaxSlots { get; init; } = "0";
}

public class ItemRuneResponse
{
    public IReadOnlyList<string> TargetSlots { get; init; } = [];

    public IReadOnlyList<string> TargetTags { get; init; } = [];

    public int RequiredEnhanceLevel { get; init; }

    public IReadOnlyList<ItemRuneStatResponse> Stats { get; init; } = [];

}

public class ItemSigilResponse
{
    public required string EquipGroupId { get; init; }

    public int Tier { get; init; } = 1;

    public string? TargetScope { get; init; }

    public IReadOnlyList<string> RequiredTags { get; init; } = [];

    public IReadOnlyList<string> TargetSkillIds { get; init; } = [];

    public IReadOnlyList<ItemSigilModifierResponse> Modifiers { get; init; } = [];

    public IReadOnlyList<ItemSigilBehaviorResponse> Behaviors { get; init; } = [];
}

public class ItemSigilModifierResponse
{
    public required string Status { get; init; }

    public double Value { get; init; }
}

public class ItemSigilBehaviorResponse
{
    public required string Id { get; init; }

    public IReadOnlyDictionary<string, object?> Params { get; init; } = new Dictionary<string, object?>();
}

public class ItemOrbResponse
{
    public required ItemOrbEffectResponse Effect { get; init; }
}

public class ItemOrbEffectResponse
{
    public required string Type { get; init; }

    public bool ChargeSaleValue { get; init; }

    public IReadOnlyList<string> TargetSlots { get; init; } = [];

    public int? Rank { get; init; }

    public string RankMode { get; init; } = "EXACT";

    public string RankBasis { get; init; } = "TARGET";

    public int? RepairAmount { get; init; }

    public bool RepairFull { get; init; }

    public string? EnchantMasterId { get; init; }

    public string? EnchantOperation { get; init; }
}

public class ItemRuneStatResponse
{
    public string? Status { get; init; }

    public string? Type { get; init; }

    public string? Value { get; init; }

    public string? Random { get; init; }
}

public class ItemCurrencyResponse
{
    public string? Type { get; init; }

    public string? Group { get; init; }

    public string? ExpiresAt { get; init; }
}

public class ItemBundleResponse
{
    public long OpenTimeTicks { get; init; } = 20;

    /// <summary>開封時に固定で付与するゴールド。未指定のマスターでは0。</summary>
    public long Gold { get; init; }

    public string? LootTableId { get; init; }

    public IReadOnlyList<ItemBundleItemResponse> Items { get; init; } = [];

    public ItemBundleOnUseResponse? OnUse { get; init; }
}

public class ItemBundleItemResponse
{
    public required string ItemId { get; init; }

    public string Amount { get; init; } = "1";

    public double Rate { get; init; } = 100.0;

    public bool LuckAffected { get; init; }

    public bool Hidden { get; init; }
}

public class ItemBundleOnUseResponse
{
    public ItemBundleSoundResponse? Sound { get; init; }

    public ItemBundleParticleResponse? Particle { get; init; }
}

public class ItemBundleSoundResponse
{
    public string? Sound { get; init; }

    public double? Volume { get; init; }

    public double? Pitch { get; init; }
}

public class ItemBundleParticleResponse
{
    public string? Particle { get; init; }

    public int? Count { get; init; }

    public double? OriginOffsetX { get; init; }

    public double? OriginOffsetY { get; init; }

    public double? OriginOffsetZ { get; init; }

    public double? OffsetX { get; init; }

    public double? OffsetY { get; init; }

    public double? OffsetZ { get; init; }

    public double? Extra { get; init; }
}
