# Minestom Dev のホットスワップ

DEV-01 で `60_tool\deploy\minestom-hotswap\hotswap.bat` を実行します。作業ツリーの `05_minestom` をビルド・テストした後、稼働中の Dev JVM にローカルの運転ラッパーを通じて変更を適用します。接続中のプレイヤーはそのまま遊べます。`-Offline` はローカルの Maven キャッシュを使い、`-BuildOnly` は配布前の検証まで実行します。

対象は、読み込み済みの `dev.astralrecord.server` クラスの通常メソッド本体です。Java の標準 HotSwap では、すでに実行中のメソッドは従来の本体で完了し、次の呼び出しから更新が有効になります。クラス・フィールド・メソッドの追加、初期化処理、依存ライブラリ、言語辞書、起動スクリプトを変更した場合や、初めてこの機能を導入する場合は [Minestom Dev 配布](../minestom-dev/README.md) を使います。

各操作の結果は `10_Dev\.minestom-hotswap\<操作ID>\result.json` に記録します。`APPLIED` は適用済み、`UNCHANGED` は同内容、`REJECTED` は拒否です。正常時は次回起動用の `server.jar` にも反映されます。結果待ちでタイムアウトした場合は表示されたファイルとサーバーログを確認してください。
