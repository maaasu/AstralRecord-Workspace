# AstralBuilderMod（ビルダー向け Fabric クライアント MOD）

`AstralRecordWeb` の BFF（`/api/builder-mod/*`）経由で建築チケットを取得し、ローカルのシングルプレイ（Void ワールド）へ元の座標のまま展開して Axiom で編集・ワンクリック送信するための Fabric クライアント MOD です。

## 特徴
- 内部 API の URL や API キーを一切持たず、公開 Web（HTTPS）＋ビルダー個人トークン（`X-Builder-Token`）のみで通信します。
- チケットの `min/max` 座標をワールド内の `astral-ticket.json` に保存するため、ビルダーが手動で範囲を再選択する必要がありません。

## 初期設定
1. Web の `/Builder/Token` 画面で自分用の MOD 連携トークンを発行します。
2. Minecraft インスタンスの `config/astral-builder.json` に、画面に表示された JSON を保存します。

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
