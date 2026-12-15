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
        Denomination("99a00001", "ルーンの金片", "GOLD_NUGGET", 1),
        Denomination("99a00002", "ヴァルハラの金貨", "RAW_GOLD", 10),
        Denomination("99a00003", "ミズガルズの黄金インゴット", "GOLD_INGOT", 100),
        Denomination("99a00004", "アースガルズの黄金ブロック", "GOLD_BLOCK", 1_000),
        Denomination("99a00005", "ビフレストのダイヤ", "DIAMOND", 10_000),
        Denomination("99a00006", "神域のダイヤ結晶", "DIAMOND_BLOCK", 100_000),
        Denomination("99a00007", "ユグドラシルの星核", "NETHER_STAR", 1_000_000),
        new(Astrald, "無償アストラルド", "AMETHYST_SHARD", "Plugin が定義する無償のアストラルド（ゲーム内表示名はアストラルド）"),
        new(Gold, "ゴールド", "GOLD_NUGGET", "取引通貨。Plugin が額面アイテム（ルーンの金片など）で付与する"),
        new(LoginBonus, "ログインボーナス", "CHEST", "Plugin が定義する1日1回の受取報酬"),
    ];

    internal static readonly IReadOnlyList<GameFlowContentGroup> LoginBonusContents =
    [
        new("毎日（1日1回）", [new(Gold, FormatAmount(DailyLoginBonusGold))]),
        new("土日・日本の祝日の追加", [new(Astrald, FormatAmount(HolidayLoginBonusAstrald))]),
        new("金曜の追加", [new("item:" + FreyaOrbItemId, "アカウントLv.と同数（最低1）")]),
    ];

    internal static string FormatAmount(long amount) => amount.ToString("N0", CultureInfo.InvariantCulture);

    private static GameFlowBuiltin Denomination(string id, string name, string icon, long value) =>
        new("item:" + id, name, icon, $"Plugin が定義する通貨アイテム（{FormatAmount(value)}ゴールド相当）");
}
