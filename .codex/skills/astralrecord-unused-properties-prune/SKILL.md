---
name: astralrecord-unused-properties-prune
description: '移行元の旧 Paper 版で `player.properties` と `logger.properties` の照合が明示された場合に使う。`PlayerMsgId.java` / `LogId.java` と Java・Kotlin ソースを照合し、未使用定義の候補を一覧化する。'
---

# AstralRecord 旧 Paper 版のプロパティ照合

移行元の `player.properties` と `logger.properties` の照合を明示された場合に使う。対象を同梱スクリプトで確認し、旧版での削除は依頼に含まれる場合に該当キーだけを扱う。Minestom の辞書は [Minestom の実装手順](../astralrecord-code/references/minestom-code.md) を参照する。

## 対象

- `10_plugin\AstralRecord`
- `src/main/resources/player.properties`
- `src/main/resources/logger.properties`
- `src/main/java/io/github/maaasu/astralRecord/feature/player/PlayerMsgId.java`
- `src/main/java/io/github/maaasu/astralRecord/infrastructure/logging/LogId.java`

## 手順

1. `AGENTS.md` と `10_plugin/AstralRecord/LEGACY_GUIDE.md` を読む。
2. 作業ルートから次のスクリプトを実行して未使用候補を取得する。

```powershell
python .codex\skills\astralrecord-unused-properties-prune\scripts\find_unused_properties.py --root 10_plugin\AstralRecord
```

3. レポートを次の 3 区分で確認する。
   - `properties のみに存在`
   - `enum のみに存在`
   - `enum だけが接続点になっている定義`
4. 削除の依頼もある場合は対応をそろえる。
   - `properties のみに存在`: `*.properties` から削除する。
   - `enum のみに存在`: `PlayerMsgId.java` または `LogId.java` から削除する。
   - `enum だけが接続点になっている定義`: `*.properties` と列挙型の両方から同じキーを削除する。
5. 削除後に同じスクリプトを再実行し、対象キーがレポートから消えたことを確認する。

## 注意

- 一覧取得のために広い grep を手で繰り返さない。まずスクリプトを使う。
- 参照判定は `src/main/java` / `src/main/kotlin` を対象にしたキー文字列照合で行う。結果に違和感がある場合だけ周辺コードを追加確認する。
- 既存の番号帯コメントや並びは不用意に崩さない。
- このスキルは削除対象の洗い出しと削除に集中し、無関係なメッセージ整理やリネームはしない。

## 出力

最終報告は日本語で行い、少なくとも次を含める。

- 削除対象キーの一覧
- 実際に削除したキーの一覧
- 再実行結果
- 実行した確認コマンド

## 追加オプション

- JSON が必要な場合:

```powershell
python .codex\skills\astralrecord-unused-properties-prune\scripts\find_unused_properties.py --root 10_plugin\AstralRecord --format json
```

- レポートを保存したい場合:

```powershell
python .codex\skills\astralrecord-unused-properties-prune\scripts\find_unused_properties.py --root 10_plugin\AstralRecord --write "<レポートの出力先>"
```
