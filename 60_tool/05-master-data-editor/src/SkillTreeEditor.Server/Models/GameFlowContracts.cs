namespace SkillTreeEditor.Server.Models;

/// <summary>ショップの商品。<paramref name="Items"/> は接頭辞なしのアイテムIDを掲載順に重複なく並べる。</summary>
public sealed record GameFlowShop(string Id, string Path, IReadOnlyList<string> Items);

/// <summary>
/// マスター同士の進行上のつながり。<paramref name="From"/> / <paramref name="To"/> は `kind:id`
/// （kind は config.yml の正規の参照接頭辞）で、フロー図の矢印と同じ向き。
/// </summary>
public sealed record GameFlowLink(string From, string To, string Label);

public sealed record GameFlowBuiltin(string Ref, string Name, string Icon, string Description);

public sealed record GameFlowContentEntry(string Ref, string? Amount = null, double? Rate = null, IReadOnlyList<string>? Notes = null);

public sealed record GameFlowContentGroup(string Title, IReadOnlyList<GameFlowContentEntry> Entries,
    string? Source = null, string? Note = null);

/// <summary>ゲーム進行フローの編集補助。<paramref name="ItemClasses"/> は装備の requiredClasses（クラスID）。</summary>
public sealed record GameFlowContext(IReadOnlyList<GameFlowShop> Shops, IReadOnlyDictionary<string, IReadOnlyList<string>> ItemClasses,
    IReadOnlyList<GameFlowLink> Links, IReadOnlyList<GameFlowBuiltin> Builtins,
    IReadOnlyDictionary<string, IReadOnlyList<GameFlowContentGroup>> Contents);
