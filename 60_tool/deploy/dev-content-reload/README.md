# 開発環境 高速コンテンツ同期（TypeScript・関連 YAML・差分リソースパック）

Minestom Dev の稼働中に、TypeScript（スキル・モブ・ボス）、関連 YAML マスター（`30.features.skill` / `40.features.mob` / `41.features.mob.spawner` / `65.features.dungeon` / `70.shared.buff` / `90.shared.progression_preset`）、および Java 版差分オーバーレイリソースパックを **3 並列で高速同期**する開発用ツールです。

通常はゲーム内の `/content reload [all|skill|master|pack]` から自動実行されますが、CLI から直接実行することもできます。

```powershell
# すべてを並列同期（TS ビルド + 関連 YAML 差分同期＆Dev API 高速シード + Java 差分オーバーレイ生成＆配置）
.\60_tool\deploy\dev-content-reload\reload.bat

# スキル・モブ・ボスのロジックとパラメータのみ同期（リソースパック未変更時は最速）
.\60_tool\deploy\dev-content-reload\reload.bat -Scope skill

# Java 差分オーバーレイパックのみ生成・配置
.\60_tool\deploy\dev-content-reload\reload.bat -Scope pack
```

## 設定の解決元

新規の設定ファイルは不要で、既存の配置済み設定をそのまま参照します。

- `C:\server\AstralRecord-Dev\10_Dev\config\api.json`（Dev API `api_base` / `api_key`）
- `C:\server\AstralRecord-Dev\10_Dev\config\resource-pack.json`（公開 HTTPS `public_base`）
- `60_tool/deploy/minestom-dev/deploy-dev.local.json`（Filebase 配布先・リソースパック公開共有先）
