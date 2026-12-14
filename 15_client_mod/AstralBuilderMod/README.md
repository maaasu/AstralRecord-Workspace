# AstralBuilderMod（ビルダー向け Fabric クライアント MOD）

`AstralRecordWeb` の BFF（`/api/builder-mod/*`）経由で建築チケットを取得し、ローカルのシングルプレイ（Void ワールド）へ元の座標のまま展開して Axiom で編集・ワンクリック送信するための Fabric クライアント MOD です。

## ダウンロード（ビルド済み JAR）

GitHub Actions で自動ビルドされた最新版 JAR を以下からダウンロードできます。

- **最新版 JAR 直接ダウンロード**: [astral-builder-mod-latest.jar](https://github.com/maaasu/AstralRecord-Workspace/releases/download/builder-mod-latest/astral-builder-mod-latest.jar)
- **リリース一覧**: [GitHub Releases](https://github.com/maaasu/AstralRecord-Workspace/releases/tag/builder-mod-latest)
- **ビルド履歴 / Artifacts**: [Build AstralBuilderMod (GitHub Actions)](https://github.com/maaasu/AstralRecord-Workspace/actions/workflows/build-astral-builder-mod.yml)

> ※ 初めてダウンロードリンクを使う前に、`develop` を GitHub へプッシュして上記 GitHub Actions ワークフローを 1 回実行すると `builder-mod-latest` リリースが自動生成されます。

## 特徴
- 内部 API の URL や API キーを一切持たず、公開 Web（HTTPS）＋ビルダー個人トークン（`X-Builder-Token`）のみで通信します。
- サーバー上で `/build pos1` / `/build pos2`（`//pos1`, `//pos2`, `//1`, `//2`, ワンド選択）を実行すると、`astralrecord:build_selection` パケットを受信して選択範囲を 3D 枠線＋グリッドで自動可視化します（Pos1=緑、Pos2=水色、選択枠=金色）。解除は `/build clear`・`//sel`・`//desel`・`/astralbuild clear` で行えます。
- チケットの `min/max` 座標をワールド内の `astral-ticket.json` に保存するため、ビルダーが手動で範囲を再選択する必要がありません。

## 初期設定
1. 上記リンクから `astral-builder-mod-latest.jar` をダウンロードし、Fabric（Minecraft 26.3 / Fabric API / Axiom 導入済み）の `mods/` フォルダへ配置します。
2. Web の `/Builder/Token` 画面で自分用の MOD 連携トークンを発行します。
3. Minecraft インスタンスの `config/astral-builder.json` に、画面に表示された JSON を保存します。

```json
{
  "webBaseUrl": "https://astralrecord.com",
  "builderToken": "ab_..."
}
```

## 使い方
1. ゲーム内でチケット一覧画面を開き（既定キー: `B`）、対象チケットの **「取得して展開」** を押します。
2. `saves/astral-ticket-<shortId>/` に作業ワールドが用意されるので、シングルプレイで開いて Axiom で編集します。
3. 編集が終わったら、MOD 画面の **「このワールドを送信」** ボタン（または `/astralbuild submit [メモ]`）で自動エクスポート＆アップロードします。
4. 開発サーバーへ入り、`/build ticket apply <shortId>` を実行して反映します。
