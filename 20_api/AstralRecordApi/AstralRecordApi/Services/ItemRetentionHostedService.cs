using AstralRecordApi.Options;
using AstralRecordApi.Repositories;
using Microsoft.Extensions.Options;

namespace AstralRecordApi.Services;

/// <summary>API起動後に一度、その後は設定間隔で、保持期間を過ぎた行を整理します。</summary>
public sealed class ItemRetentionHostedService(
    IServiceScopeFactory scopes,
    IOptions<ItemRetentionOptions> options,
    TimeProvider timeProvider,
    ILogger<ItemRetentionHostedService> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        var settings = options.Value;
        if (!settings.Enabled)
            return;

        using var timer = new PeriodicTimer(TimeSpan.FromMinutes(settings.SweepIntervalMinutes), timeProvider);
        var cursor = default(ItemRetentionSweepCursor);
        try
        {
            do
            {
                try
                {
                    var utcNow = timeProvider.GetUtcNow().UtcDateTime;
                    var cutoffUtc = utcNow.AddDays(-settings.RetentionDays);
                    for (var batch = 0; batch < settings.MaxBatchesPerSweep; batch++)
                    {
                        stoppingToken.ThrowIfCancellationRequested();
                        await using var scope = scopes.CreateAsyncScope();
                        var repository = scope.ServiceProvider.GetRequiredService<IItemRetentionRepository>();
                        var result = await repository.SweepAsync(
                            utcNow, cutoffUtc, settings.BatchSize, cursor, stoppingToken);
                        cursor = result.Cursor;
                        if (result.Total > 0)
                        {
                            logger.LogInformation(
                                "保持期間を超えたデータを整理しました。装備={EquipmentCount} ペット={PetCount} ステラアイテム={StellaItemCount} 所持品行={InventoryCount} プリセット枠={LoadoutCount} ログインコード={ChallengeCount}",
                                result.Equipment, result.Pets, result.StellaItems, result.InventoryEntries, result.LoadoutSlots,
                                result.LoginChallenges);
                        }

                        if (!result.HasMore)
                            break;
                    }
                }
                catch (Exception error) when (!stoppingToken.IsCancellationRequested)
                {
                    logger.LogWarning(error, "期限切れデータの整理に失敗しました。次回再試行します。");
                }
            } while (await timer.WaitForNextTickAsync(stoppingToken));
        }
        catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested) { }
    }
}
