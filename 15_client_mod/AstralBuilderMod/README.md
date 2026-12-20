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
- Sponge Schematic v3 のブロック・BlockEntity に加え、建築装飾エンティティ（クッション・防具立て・額縁・絵画・ディスプレイ）のフル NBT 入出力に対応します。
- 開発サーバー接続中のみ、チケット画面の **「＋ 新規テンポラリワールド作成」** または `/astralbuild newworld` から、バニラ新規作成風の 3 タブ GUI で Dev サーバー専用のテンポラリワールドを作成できます（エンティティ自然スポーン項目は除外）。

## 初期設定
1. 上記リンクから `astral-builder-mod-latest.jar` をダウンロードし、Fabric（Minecraft 26.3 / Fabric API / Axiom 導入済み）の `mods/` フォルダへ配置します（軽量なネイティブ GUI で完結するため、MCEF 等のブラウザ MOD は不要です）。
2. Web の `/Builder/Token` 画面で自分用の MOD 連携トークンを発行します。
3. Minecraft インスタンスの `config/astral-builder.json` に、画面に表示された JSON を保存します。

```json
{
  "webBaseUrl": "https://astralrecord.com",
  "builderToken": "ab_..."
}
```

## 使い方
1. 開発サーバーで `//pos1`・`//pos2`（または `//1`・`//2`・`/build wand`）で範囲を選択します（MOD 導入時は自動で 3D 枠線が表示されます）。
2. `/build ticket create [名称]` を実行すると、MOD 内の軽量チケット GUI が自動で開き、作成されたチケットの **「作業ワールドへ移動（1クリック）」** ボタンが表示されます（`/build ui` または `B` キーでいつでもチケット一覧 GUI を開けます）。
3. **「作業ワールドへ移動」** を 1 クリックすると、プロキシを正常切断してから `saves/astral-ticket-<shortId>/` にスーパーフラット（Void）作業ワールドを生成してそのままシングルプレイへ移動します。元地形は元の座標そのままの位置に自動貼り付けされます。
4. Axiom 等で編集が終わったら、そのシングルプレイワールド内で **`B` キー**（または `/astralbuild ui`）を押して GUI を開き、**「提出してサーバーへ戻る（自動反映）」** を 1 クリックすると、自動書き出し＆提出のうえ元のサーバーへ再接続し、Dev 復帰直後に自動で `/build ticket apply` を実行して反映します（クリエイティブモード・退出座標・飛行速度も DB から自動復元されます）。
   - ※ 対応するチケット作業ワールド以外の通常シングルプレイワールドでは、サーバー誘導 UI は一切表示されません。
- その他のコマンド: `/astralbuild list`、`/astralbuild stage <shortId>`、`/astralbuild submit [メモ]`、`/astralbuild clear`。
