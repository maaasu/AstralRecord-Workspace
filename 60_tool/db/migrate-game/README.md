# ゲーム DB / HistoryDB Migration Tool

既存のゲーム DB（`AstralRecord`）または `HistoryDB` に対し、manifest に明示登録された本番 migration SQL だけを順番に非破壊適用し、適用後のテーブル・列・型・NULL 性・主キー・制約・索引キー順を検証するツールです。

## 実行

```powershell
.\60_tool\db\migrate-game\migrate.bat
.\60_tool\db\migrate-history\migrate.bat

# DB へ接続せず manifest と SQL ファイルの整合性のみ検証
.\60_tool\db\migrate-game\migrate.bat --validate-only
```

## 接続解決と安全制御

- **接続文字列の解決**: 設定の `connectionStrings.sqlServer` が空の場合は `sourceApiAppsettingsPath` の `ConnectionStrings:SqlServer` を使用します。`HistoryDB` 用 manifest は `connectionStringName: History` / `expectedDatabase: HistoryDB` を明示して解決します。接続文字列や秘密情報は標準出力へ表示しません。
- **排他と履歴管理**: 同一 DB への並行実行は `sp_getapplock`（最大 120 秒待機）で直列化します。適用済み ID と SQL 本文の SHA-256 を `dbo.schema_migration` へ記録し、適用済み SQL の再実行防止と内容改変の検出を行います。
- **改行コード（LF 固定）**: SQL 本文ハッシュに改行を含むため、各 DB の `migrations/*.sql` はルート `.gitattributes` で LF checkout に固定しています。環境差で不一致が発生した場合も、履歴ハッシュの書き換えや照合省略は行わず、Git 原本の LF 本文と差分を確認してください。
- **未登録 SQL 検出**: migration ディレクトリ内に manifest 未登録の SQL が存在する場合は終了コード `1` で停止します。過去適用済みで再実行しない SQL は `preExistingMigrationFileNames` へ明示します（未適用 SQL をここへ入れてはいけません）。
- **失敗時の挙動**: 本ツールは DB を削除しません。適用またはスキーマ検査に失敗した場合は終了コード `1` で停止します。各 SQL のトランザクション境界は migration ファイル自身の定義に従います。

## 新規 migration 追加時の手順

1. `00_docs/40_Database設計書/table-definitions/<DB名>/migrations/` へ LF 改行の SQL を追加する（DB 構造の正本は [Database 設計書](../../../00_docs/40_Database設計書/README.md) を参照）。
2. 対象 DB の manifest に実行順と `expectation` を登録する。
3. `--validate-only` で登録漏れ・構文・整合性を確認する。
