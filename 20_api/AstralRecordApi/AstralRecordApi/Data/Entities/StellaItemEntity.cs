namespace AstralRecordApi.Data.Entities;

/// <summary>ステラシードの固有アイテム個体（観測盤・ステラの種・結実の観測盤）。</summary>
public class StellaItemInstanceEntity
{
    public Guid InstanceId { get; set; }
    public Guid AccountId { get; set; }
    public string ItemId { get; set; } = "";
    public string ItemKind { get; set; } = "";
    public int GrowthLevel { get; set; }
    public string SourceType { get; set; } = "DROP";
    public string DetailsJson { get; set; } = "{}";
    public long Version { get; set; } = 1;
    public DateTime CreatedAt { get; set; }
    public DateTime UpdatedAt { get; set; }
    public Guid CreatedBy { get; set; }
    public Guid UpdatedBy { get; set; }
    public bool IsDeleted { get; set; }
    public DateTime? DeletedAt { get; set; }
}
