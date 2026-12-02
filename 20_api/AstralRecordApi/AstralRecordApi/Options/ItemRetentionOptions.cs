namespace AstralRecordApi.Options;

/// <summary>削除確定済みの個体・所持品と、期限切れのログインコードの保持設定です。</summary>
public sealed class ItemRetentionOptions
{
    public const string SectionName = "ItemRetention";

    public bool Enabled { get; set; } = true;
    public int RetentionDays { get; set; } = 30;
    public int SweepIntervalMinutes { get; set; } = 60;
    public int BatchSize { get; set; } = 200;
    public int MaxBatchesPerSweep { get; set; } = 10;
}
