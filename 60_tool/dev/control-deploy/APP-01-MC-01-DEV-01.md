# APP-01 / MC-01 / DEV-01 配置メモ

実機 3 台の役割・共有パス・配置先・ポート一覧です。秘密情報や接続文字列はリポジトリに含めず、各 PC のローカル設定で管理します。

## PC 構成

| PC | 共有パス | 役割 | Control サービス |
|---|---|---|---|
| `APP-01` | `\\APP-01\app-01`（ローカル `C:\app-01`） | Web・API・Control Web・Filebase | Web / Agent / Runner（配布資源保護用） |
| `MC-01` | `\\MC-01\mc-01`（ローカル `E:\mc-01`） | 本番 MC サーバー（Proxy / Lobby / Channel / Build） | Agent / Runner |
| `DEV-01` | `\\DEV-01\AstralRecord-Dev` | 開発作業・Minestom Dev サーバー | Agent / Runner / Dev 操作受付 |

## 配置パス一覧

| 用途 | PC 内ローカルパス | DEV-01 からのパス |
|---|---|---|
| リポジトリ・ツール | DEV-01 `C:\AstralRecord-Workspace` | 同左 |
| Minestom Dev | DEV-01 `C:\server\AstralRecord-Dev\10_Dev` | 同左 |
| API | APP-01 `C:\app-01\AstralRecordApi` | `\\APP-01\app-01\AstralRecordApi` |
| 公開 Web | APP-01 `C:\app-01\AstralRecordWeb` | `\\APP-01\app-01\AstralRecordWeb` |
| API 用 Filebase | APP-01 `C:\app-01\workspace\40_filebase` | `\\APP-01\app-01\workspace\40_filebase` |
| Proxy | MC-01 `E:\mc-01\00_Proxy` | `\\MC-01\mc-01\00_Proxy` |
| Lobby | MC-01 `E:\mc-01\01_Lobby` | `\\MC-01\mc-01\01_Lobby` |
| Channel1 | MC-01 `E:\mc-01\11_Channel1` | `\\MC-01\mc-01\11_Channel1` |
| Channel2 | MC-01 `E:\mc-01\12_Channel2` | `\\MC-01\mc-01\12_Channel2` |
| Build | MC-01 `E:\mc-01\20_Build` | `\\MC-01\mc-01\20_Build` |
| Minecraft バックアップ | MC-01 `E:\mc-01\90_Backup` | `\\MC-01\mc-01\90_Backup` |

## サーバー・ポート一覧

| サーバー | 配置 PC | 種別 | 待受ポート | 備考 |
|---|---|---|---|---|
| Minestom Dev | DEV-01 | Minestom 26.3（Java 25） | `25574` | ローカル起動＋Control から状態監視・操作・ログ閲覧 |
| Proxy | MC-01 | Velocity | `25565` | 停止コマンド `shutdown` |
| Lobby | MC-01 | Java | `25569` | `runtimeServerId`: `Lobby` |
| Channel1 | MC-01 | Java | `25570` | `runtimeServerId`: `Channel1` |
| Channel2 | MC-01 | Java | `25571` | `runtimeServerId`: `Channel2` |
| Build | MC-01 | Java | `25568` | `runtimeServerId`: `Build` |

## 運用上の注意点

- 共有パスは配布用途のみに使用し、Control の管理ディレクトリ（`localResources`）には各 PC 内のローカル絶対パスを登録します（バックアップ専用 root のみ UNC 許可）。
- Control のバックアップ対象は対象サーバーのファイル（ServerFiles）のみで、APP-01 の SQL Server や公開 Web は含みません。
- Minestom Dev のビルド・配布・運転手順は [minestom-dev README](../../deploy/minestom-dev/README.md) と [Minestom README](../../../05_minestom/README.md) を参照してください。
- DEV-01 からの管理者 SSH 実行手順は [AstralRecordControl README](../../../30_web/AstralRecordControl/README.md#ローカル-pc-への管理者-ssh-リモート実行セットアップ手順) を参照してください。
