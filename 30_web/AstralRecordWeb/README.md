# AstralRecordWeb

ASP.NET Core Razor Pages による AstralRecord の公開・管理用 Web UI（`30_web/AstralRecordWeb/`）です。

## 1. 構成・起動確認・配布

| 配置 | 役割 |
|:--|:--|
| [Pages](AstralRecordWeb/Pages) | Razor Pages（`.cshtml` / `.cshtml.cs`） |
| [Services](AstralRecordWeb/Services) | 内部 API クライアント・認証・参照先解決（`GameReference` 等） |
| [Program.cs](AstralRecordWeb/Program.cs) | 認証・DI・ミドルウェア・エンドポイント設定 |
| [wwwroot/images](AstralRecordWeb/wwwroot/images) | 配信用静的画像と素材出典・再生成方針 |

- ビルド・テストは `30_web/AstralRecordWeb/` で `dotnet build` / `dotnet test` を実行します（API 連携・認証設定は `appsettings.json` 等を確認）。
- Web サイトのビルド・単独配布は [Web ビルド・配布](../../60_tool/deploy/web/README.md)、Web ログインや ManagementDB 変更を伴う配置は [ManagementDB 移行手順](../../60_tool/db/migrate-management/README.md) を参照してください。

## 2. ページ作業ルール

Razor Page の追加、UI・導線・データ取得の変更時に適用します。

- `.cshtml` と `.cshtml.cs` をセットで扱い、ページ固有の責務はそのページに閉じる（他ページのロジックを直接流用して責務を曖昧にしない）。
- 既存のレイアウト、命名、導線と大きくずらさない。
- API 呼び出しがある場合は契約・認証への影響を確認し、API 契約変更を前提にした画面変更を片側だけで進めない。
- 導線変更時はメニューや遷移元も合わせて見直し、必要に応じて運用資料を更新する。

## 3. ゲームの参照先切替

デスクトップ版の「共通 → Web の参照先設定」から、同一サイトの全利用者の参照先（Prod / Dev）を一括変更します。初回導入と切り戻しは [ゲームの参照先の切替](../../60_tool/deploy/web/README.md#ゲームの参照先の切替) を参照してください。

- [GameReference](AstralRecordWeb/Services/GameReference.cs) がリクエスト単位で参照先を確定する。設定未作成時は従来の Prod を使い、設定不正や Dev 接続失敗時に自動で別環境へフォールバックしない。
- **切替対象**: マイページの本人のゲーム進行、モブ図鑑、スキルツリーの表示・クラス切替・習得・解除・結果照会・取消。ログイン中の UUID を選択先 API に渡して対象環境のアカウントを使用する（ツリー操作では API 側でも所有者と世代を照合）。
- **常に Prod 固定**: Web 認証、管理権限、建築、公開プロフィール・公開設定、アカウント特典、決済、メール、マーケット、お知らせ。Dev のアカウント ID を Prod の特典照会に渡さない。
- スキルツリー操作時に画面を開いた時点と参照先の版が異なる場合は HTTP 409 で拒否する（切替前に受理した処理と保存済みデータは元の環境に残る）。
