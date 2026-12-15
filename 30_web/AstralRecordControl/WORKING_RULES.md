# AstralRecordControl 作業ルール

対象は `30_web/AstralRecordControl/` です。管理 Web・Agent・Runner・CLI の実装、検証、配布を行うときに参照します。

## 基本方針

- 作業前に [AstralRecordControl README](README.md) と対象箇所の呼び出し元・テストを確認する。
- 既存 AstralRecordWeb / API の認証・DB・設定を共有しない（独立構成を維持する）。
- 技術スタックは .NET 10・専用 SQLite・Razor Pages・SignalR。`Contracts` プロジェクトに Web / Windows 依存を追加しない。
- 時刻は `TimeProvider` を使い、保存・通信は UTC に統一する（画面表示のみ JST）。
- 設定適用に失敗した変更を `applied` 扱いにしない。

## 機能フェーズと有効化ゲート

- **P1**: Java / Velocity の基本運転・ログ・共通 gate。Velocity には Host の `P1.Velocity` 能力が必要。Web `Control:EnableProcessControl`・Runner `EnableProcessControl` は既定 `false` とし、導入 marker（`managed-operations.enabled`）を確認するまで有効化しない。
- **P2**: Agent 経由のファイル操作・停止バックアップ・journal 復元。Web / Agent / Runner の `EnableFileControl` は既定 `false`。
- **P3**: 同一 Host の予約実行・監視・Webhook 通知。Web / Agent の `EnableSchedules` は既定 `false`。
- **P4 以降**: PC 横断・Environment Workflow や非対応 `ServerKind` は拒否する。

## セキュリティ・通信境界

- Agent / Runner は 1 PC につき各 1 サービス。Agent は Web へ outbound 接続のみ、Runner は ACL 付きローカル named pipe のみを使用する。
- 通信入力は `ControlJson` / `InventoryValidation` と各境界で厳密に検証する。
- 認証方式（Owner Cookie / CLI Bearer / Agent Bearer）を跨ぐ受入をしない。
- 秘密情報（トークン・パスワード・Webhook URL 等）を引数・URL・通常ログに出力しない。

## テスト・配布

- 自動テストは一時データルート・fixture のみを使い、実サービス登録・既存 Minecraft の起動停止・実 NAS 変更は行わない。
- 検証コマンド（`30_web/AstralRecordControl/` で実行）:
  ```powershell
  dotnet test AstralRecordControl.slnx -c Release
  ```
- 配布・サービス更新は [Control の配布手順](../../60_tool/dev/control-deploy/README.md) を参照する。
