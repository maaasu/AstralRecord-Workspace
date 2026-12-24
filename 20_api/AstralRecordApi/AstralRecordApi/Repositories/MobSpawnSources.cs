using AstralRecordApi.Data;
using AstralRecordApi.Models;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>ゲーム内の冒険記録とWeb図鑑で同じ出現元を表示するため、対象モブへの参照を一括で取得する。</summary>
internal sealed class MobSpawnSources
{
    private static readonly string[] MasterTypes = ["mob_spawner", "dungeon"];
    private sealed record SpawnReference(string FromMasterType, string MobId);

    private readonly HashSet<string> fieldIds = new(StringComparer.Ordinal);
    private readonly HashSet<string> dungeonIds = new(StringComparer.Ordinal);

    private MobSpawnSources(IEnumerable<SpawnReference> references)
    {
        foreach (var reference in references)
        {
            if (string.Equals(reference.FromMasterType, "mob_spawner", StringComparison.OrdinalIgnoreCase))
                fieldIds.Add(reference.MobId);
            else if (string.Equals(reference.FromMasterType, "dungeon", StringComparison.OrdinalIgnoreCase))
                dungeonIds.Add(reference.MobId);
        }
    }

    public static MobSpawnSources Load(MasterDataDbContext db, string[] mobIds) =>
        new(mobIds.Length == 0 ? [] : Query(db, mobIds).AsEnumerable());

    public static async Task<MobSpawnSources> LoadAsync(MasterDataDbContext db, string[] mobIds) =>
        new(mobIds.Length == 0 ? [] : await Query(db, mobIds).ToListAsync());

    private static IQueryable<SpawnReference> Query(MasterDataDbContext db, string[] mobIds) =>
        db.References.AsNoTracking()
            .Where(reference => !reference.IsDeleted
                && reference.ReferenceType == "mob"
                && MasterTypes.Contains(reference.FromMasterType)
                && mobIds.Contains(reference.ReferenceIdValue))
            .Select(reference => new SpawnReference(reference.FromMasterType, reference.ReferenceIdValue));

    public IReadOnlyList<string> Resolve(MobResponse mob)
    {
        var sources = new List<string>(3);
        if (fieldIds.Contains(mob.Id))
            sources.Add("FIELD");
        if (dungeonIds.Contains(mob.Id)
            || mob.Tags.Any(tag => string.Equals(tag, "dungeon", StringComparison.OrdinalIgnoreCase)))
            sources.Add("DUNGEON");
        if (mob.Challenge is not null)
            sources.Add("BOSS_INSTANCE");
        return sources;
    }
}
