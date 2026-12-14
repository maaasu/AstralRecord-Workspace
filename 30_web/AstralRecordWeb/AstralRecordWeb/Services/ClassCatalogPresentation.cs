using AstralRecordWeb.Models;

namespace AstralRecordWeb.Services;

/// <summary>クラスの成長記録を 初期 → 一次職 → 二次職 → 三次職 の順と最大レベル情報へ整えます。</summary>
public static class ClassCatalogPresentation
{
    public sealed record ClassMeta(double Order, int Tier, int MaxLevel, string Branch);

    public sealed record ResolvedClassProgress(
        WebPlayerClassProgressResponse Source,
        double Order,
        int Tier,
        int MaxLevel,
        string Branch)
    {
        public string TierLabel => Tier switch
        {
            0 => "初期職",
            1 => "一次職",
            2 => "二次職",
            3 => "三次職",
            _ => $"{Tier}次職",
        };

        public bool IsMaxed => MaxLevel > 0 && Source.Level >= MaxLevel;

        public int Percent => MaxLevel <= 0
            ? 0
            : (int)Math.Clamp(Math.Round((double)Source.Level / MaxLevel * 100.0), 0, 100);
    }

    // 40_filebase/20.features.class/ の正本オーダーと maxLevel（API 未提供時のフォールバック）
    private static readonly Dictionary<string, ClassMeta> KnownClasses = new(StringComparer.OrdinalIgnoreCase)
    {
        ["adventurer"] = new(0.0, 0, 30, "starter"),
        ["swordsman"] = new(1.1, 1, 60, "sword"),
        ["hunter"] = new(1.2, 1, 60, "bow"),
        ["mage"] = new(1.3, 1, 60, "magic"),
        ["paladin"] = new(2.1, 2, 125, "sword"),
        ["swordmaster"] = new(2.2, 2, 125, "sword"),
        ["sharpshooter"] = new(2.3, 2, 125, "bow"),
        ["phantom_archer"] = new(2.4, 2, 125, "bow"),
        ["wizard"] = new(2.5, 2, 125, "magic"),
        ["archmage"] = new(2.6, 2, 125, "magic"),
        ["royal_crusader"] = new(3.1, 3, 150, "sword"),
        ["grandmaster"] = new(3.2, 3, 150, "sword"),
        ["elemental_shooter"] = new(3.3, 3, 150, "bow"),
        ["spectral_archer"] = new(3.4, 3, 150, "bow"),
        ["astral_wizard"] = new(3.5, 3, 150, "magic"),
        ["arc_sage"] = new(3.6, 3, 150, "magic"),
    };

    public static IReadOnlyList<ResolvedClassProgress> SortAndResolve(IEnumerable<WebPlayerClassProgressResponse> progresses)
    {
        return progresses
            .Select(Resolve)
            .OrderBy(item => item.Tier)
            .ThenBy(item => item.Order)
            .ThenBy(item => item.Source.ClassId, StringComparer.OrdinalIgnoreCase)
            .ToList();
    }

    public static ResolvedClassProgress Resolve(WebPlayerClassProgressResponse progress)
    {
        var hasKnown = KnownClasses.TryGetValue(progress.ClassId.Trim(), out var known);
        var order = progress.Order ?? known?.Order ?? 99.0;
        var tier = progress.Tier ?? known?.Tier ?? (order < 1.0 ? 0 : (int)Math.Floor(order));
        var maxLevel = progress.MaxLevel is > 0 ? progress.MaxLevel.Value
            : known?.MaxLevel ?? tier switch
            {
                0 => 30,
                1 => 60,
                2 => 125,
                3 => 150,
                _ => 100,
            };
        var branch = known?.Branch ?? (tier == 0 ? "starter" : "other");
        return new ResolvedClassProgress(progress, order, tier, maxLevel, branch);
    }
}
