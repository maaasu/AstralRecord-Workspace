using System.Globalization;
using SkillTreeEditor.Server.Models;

namespace SkillTreeEditor.Server.Services;

internal static class PluginBuiltinReferences
{
    internal const string Gold = "currency:gold";
    internal const string Astrald = "item:99a00008";
    internal const string LoginBonus = "plugin:login_bonus";

    internal const int DailyLoginBonusGold = 1_000;
    internal const int HolidayLoginBonusAstrald = 10;
    internal const string FreyaOrbItemId = "40a00002";

    internal static readonly IReadOnlyList<GameFlowBuiltin> All =
    [
        new(Astrald, "無償アストラルド", "AMETHYST_SHARD", "Plugin が定義する無償のアストラルド（ゲーム内表示名はアストラルド）"),
        new(Gold, "ゴールド", "GOLD_NUGGET", "取引通貨。ルーンの金片（item:99a00001）で付与する"),
        new(LoginBonus, "ログインボーナス", "CHEST", "Plugin が定義する1日1回の受取報酬"),
    ];

    internal static readonly IReadOnlyList<GameFlowContentGroup> LoginBonusContents =
    [
        new("毎日（1日1回）", [new(Gold, FormatAmount(DailyLoginBonusGold))]),
        new("土日・日本の祝日の追加", [new(Astrald, FormatAmount(HolidayLoginBonusAstrald))]),
        new("金曜の追加", [new("item:" + FreyaOrbItemId, "アカウントLv.と同数（最低1）")]),
    ];

    internal static string FormatAmount(long amount) => amount.ToString("N0", CultureInfo.InvariantCulture);
}
