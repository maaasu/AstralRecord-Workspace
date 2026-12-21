# 建築チケットと実行要求

共通 ManagementDB 上に [builder.sql](builder.sql) で作成する。空DBは先に `init.sql` を適用する。API の起動時にはテーブルを変更しない。

| テーブル | 内容と単位 |
|---|---|
| `build_tickets` | チケット ID ごとの選択範囲・担当者・状態・原本バイナリ・SHA-256・最新の版番号。短縮 ID は一意 |
| `build_ticket_revisions` | チケット ID と版番号ごとの提出者・候補バイナリ・SHA-256 |
| `builder_tokens` | プレイヤー UUID ごとに個人トークンのハッシュのみを保持 |
| `builder_runtime_servers` / `builder_online_presence` / `builder_world_snapshots` | Dev からのサーバー、オンライン中のビルダー、ロード済みワールドの状態 |
| `builder_teleport_requests` / `builder_world_teleport_requests` | ビルダーごとのチケット・ワールドへの移動要求 |
| `builder_apply_requests` / `builder_world_actions` | 版の反映・一時ワールド操作と完了報告 |

日時は既存 API と同じ UTC の Unix ミリ秒。UUID はハイフンを含む標準表記、バイナリは `varbinary(max)`。チケットは最終更新から7日で期限切れとなり、旧実装と同じく関連する提出版も削除される。処理記録は10分、移動要求は30秒、実行状態は15秒の既存期限を使う。

## 実行先の区別

- Web 経由の受付と Dev のゲーム処理は共通のチケットと版を参照する。API のゲーム DB は環境ごとに分離し、Prod のゲームサーバーには実行鍵を配置しない。
- 払い出しは Dev API、既存の専用鍵、サーバー ID `dev` の組み合わせに限定する。操作先列も `dev` に固定する。反映・ワールド操作は `PENDING` → `PROCESSING` → 完了の順に進め、処理前・完了済みの報告は拒否する。移動要求は配信時に削除する。
- 複数 API の更新は SQL Server のトランザクション内で `sp_getapplock` を使用する。両 API の SQL 接続主体に建築用テーブルの必要な読み書きとこのロックの取得を許可する。

## 保存と復旧

チケット内の原本・候補、認証記録、実行要求は ManagementDB のバックアップ対象。ゲームのリセットで初期化しない。個人アップロード専用の `BuilderSchematicRepository` は引き続き各 API の `BuilderSchematics:RootPath` 配下を利用する。アップロード保管とワールド自体は別途バックアップする。

[旧 SQLite の取り込み](../../../../60_tool/db/builder-migration/README.md) は両 API と Dev の建築操作を停止して行う。
