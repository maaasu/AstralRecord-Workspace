# Dev2 の設計目次

各機能の内部方式は、Minestomでの処理コストと整合性に応じて選びます。改善候補の評価方法と高性能モデルへ回す境界は[引き継ぎの共通方針](../handoff/README.md#共通の設計判断)を参照してください。

Dev2 のエントリーポイントは `dev.astralrecord.dev2.Main` です。起動処理が Minestom のイベントとコマンドを登録し、各機能へ接続セッションを渡します。[起動入口](../src/main/java/dev/astralrecord/dev2/Main.java) · [サーバーの組み立て](../src/main/java/dev/astralrecord/dev2/core/)

| 変更したい機能 | 実装の場所 | 管理する内容 |
| --- | --- | --- |
| 参加・退出、コマンド・イベントの接続 | [core](../src/main/java/dev/astralrecord/dev2/core/) | 接続別の処理順序、非同期読込後の本人・セッション照合、ロビー移動前の保存 |
| キャラクター | [feature/character](../src/main/java/dev/astralrecord/dev2/feature/character/) | 選択結果、レベル・職業・経験値、スロットと装備のゲーム内反映 |
| バッグ・装備の画面 | [feature/inventory/gui](../src/main/java/dev/astralrecord/dev2/feature/inventory/gui/) | Paperに合わせたスロット配置、操作の受付、GUI素材のモデル番号 |
| 所持品・装備の保存 | [feature/inventory/persistence](../src/main/java/dev/astralrecord/dev2/feature/inventory/persistence/) | 接続ごとの所持状態と保存済みの版、所有行・装備個体ID、交換・着替えの保存計画、旧Paperの補助データ |
| 個人倉庫 | [feature/storage](../src/main/java/dev/astralrecord/dev2/feature/storage/)・[core/StorageActions](../src/main/java/dev/astralrecord/dev2/core/StorageActions.java) | 倉庫NPCからの入出庫、表示時点の所持行の版、移動元と移動先の一括保存 |
| クエスト | [feature/quest/gui](../src/main/java/dev/astralrecord/dev2/feature/quest/gui/)・[feature/quest/service](../src/main/java/dev/astralrecord/dev2/feature/quest/service/) | 受付画面、受注条件、キャラクター別の進行と版付き保存 |
| ログイン時の案内、言語設定 | [feature/login](../src/main/java/dev/astralrecord/dev2/feature/login/)・[feature/playersetting](../src/main/java/dev/astralrecord/dev2/feature/playersetting/) | 参加案内、ユーザー設定29キーの即時反映と版付き保存（不明な結果は同じIDで照会、版競合は最新の全行へ編集分を重ねて再送）、表示言語・ランキング会場の帰還位置をユーザー単位で共有APIに保存 |
| ワールド・NPC | [feature/world](../src/main/java/dev/astralrecord/dev2/feature/world/) | マスターのワールドID、スポーン・移動、地形形式の変換、通常NPCの配置 |
| 既存REST APIとの通信 | [infrastructure/api](../src/main/java/dev/astralrecord/dev2/infrastructure/api/) | 内部CAと認証、所有者と選択キャラクターの照合、Dev2の保存権限、保存結果の確認 |
| 配信マスター | [infrastructure/master](../src/main/java/dev/astralrecord/dev2/infrastructure/master/) | 世代を照合したマスター集合の読込と切り替え |
| Javaエージェント | [infrastructure/hotswap](../src/main/java/dev/astralrecord/dev2/infrastructure/hotswap/) | 稼働中クラスの差分判定・適用と、結果の記録 |
| 共通表示 | [shared/gui](../src/main/java/dev/astralrecord/dev2/shared/gui/)・[shared/item](../src/main/java/dev/astralrecord/dev2/shared/item/)・[shared/text](../src/main/java/dev/astralrecord/dev2/shared/text/) | 表示専用スロットの保護、統合版の物理チェスト、マスター由来のアイテム外観、辞書と日本語フォールバック |

追加するゲーム機能は `feature/<機能名>` に置きます。画面と状態遷移を別々に扱う例は `feature/quest/gui` と `feature/quest/service` にあります。イベントの登録と解除、接続中の本人への結果反映は `core` に接続します。APIの接続情報と保存セッションは `infrastructure/api` が管理します。旧機能の操作や保存契約を引き継ぐときは [Paperからの移行項目](../PAPER_MIGRATION.md) を確認します。

今後のワールド、ダンジョン、ボス、モブは、既存のゲーム仕様とデータとの互換性を保ち、Minestomのインスタンス・エンティティ・イベントに合わせて個別に設計します。

## バッグの操作から保存まで

1. 画面は所持品の表示に使った行を照合し、交換・着替え・倉庫への入出庫を接続のメモリへ反映します。バッグから品が移動すると空いた枠を詰めます。
2. 保存は接続のキューで行います。定期保存、倉庫を閉じたとき、キャラクターの再読み込み・退出前に、保存済みの版を基準に変更をまとめます。
3. API連携はキャラクターと参加セッションの保存権限を確認します。応答が途切れたときは同じスナップショットIDの確定結果を照会します。
4. 保存応答の版を次回の基準に使い、応答待ちの間に行った操作は次回の保存に含めます。

退出時は入力を止めて設定の下書きと所持品を回収し、接続の最後に共有APIへ保存します。再参加時はSQLで確定した状態を読みます。APIに届かなかった通常進行は巻き戻る場合があります。正常停止では最終保存を期限付きで待ちます。購入や取引の応答が失われたときは、発行済みの操作IDでAPIの確定結果を照合します。

表示と操作判定には所持品を取得したときのマスターの版を使います。キャラクター再読み込み時に両方を揃えて更新します。

GUIの役割・素材別モデル番号とアイテム名に添える画像は、リソースパックの [GUIアイコン台帳](../../50_resourcepack/gui-icons.json) と [アイテムモデル台帳](../../50_resourcepack/item-models.json) をJARに同梱して参照します。パック未適用時のナビゲーション用ヘッドには[ヘッドのテクスチャ表](../src/main/resources/dev/astralrecord/dev2/feature/inventory/gui/inventory-navigation-heads.tsv)を使います。プレイヤー向けの文言は `config/lang` で管理します。Paper から引き継いだ通知は同じメッセージID・書式・共通タグを使います。[日本語辞書](../config/lang/)

## ビルドと配布で確認する箇所

テストは `src/test/java` の対応パッケージに置きます。所持品の通信試験は模擬APIで版競合と応答喪失を再現し、HotSwap試験は別のJVMを起動してクラス更新と拒否時の動作を確認します。[テスト](../src/test/java/dev/astralrecord/dev2/)

配布JARの `Main-Class` は起動入口を、`Premain-Class` はHotSwapエージェントを指定します。クラス名やJARリソースの移動を含む変更は01番の再起動付き配布で反映します。稼働中クラスのメソッド本体だけの変更には02番を使えます。[Maven設定](../pom.xml) · [01番の配布](../../60_tool/01-deploy-debug/README.md) · [02番の配布](../../60_tool/02-deploy-debug-plugin-only/README.md)
