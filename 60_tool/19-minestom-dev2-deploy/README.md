# Minestom Dev2 のビルドと配布

ビルド・配布・復旧は [01 番](../01-deploy-debug/README.md) の `60_tool\01-deploy-debug.bat` で実行します。配布・復旧は DEV-01 で行います。呼び出した作業ツリーの `05_minestom` を Maven の `clean verify` でビルドし、テスト成功件数、Minestom 26.3 の固定ハッシュ、JAR、言語辞書と起動スクリプトを確認します。

01・02 番のビルドが成功すると、テストの成功件数を表示します。テスト結果フォルダがない場合は、実行対象のテストなしとして成果物の確認を続けます。Maven の標準出力と標準エラーは実行のたびに `05_minestom/maven-verify.log` に保存し、Maven が失敗したときは終了コードとログの場所を表示します。

| 実行例 | 結果 |
| --- | --- |
| `01-deploy-debug.bat` | 稼働中の Dev2 が無人なら通常停止し、配布して再起動します。停止中なら配布後に起動します。 |
| `01-deploy-debug.bat -KeepStopped` | 配布前から停止していた Dev2 はファイル更新まで行います。稼働中で無人の場合は通常停止・配布・再起動します。 |
| `01-deploy-debug.bat -BuildOnly -Offline` | ローカルにある依存関係を使ってテスト・ビルドします。成果物は `05_minestom/target/server.jar` です。 |
| `01-deploy-debug.bat -KeepStopped -Offline` | オフラインでビルド・配布し、配布前から停止していた Dev2 は停止したままにします。 |
| `01-deploy-debug.bat -RecoverOnly` | 中断記録がある場合に、配布前のファイルと稼働状態を復旧します。 |

配布先は `C:\server\AstralRecord-Dev\99_Dev` 固定です。配布対象は `server.jar`、`Start-Minestom.ps1` と `config/lang` の日本語辞書（`ja.json`、`quest-ja.json`、`inventory-ja.json`、`login-ja.json`、`mail-ja.json`、`user-management-ja.json`、`account-ja.json`、`mob-ja.json`、`npc-ja.json`、`dummy-ja.json`、`gathering-ja.json`）です。接続先の確認にはローカルの Java Edition ステータス照会を使い、MOTD・プロトコル777・参加人数を確認します。稼働中は起動した Windows セッションから実行してください。配布中に別の起動操作を行わないでください。

JDK は Dev2 の `tools/jdk25`、次に `JAVA_HOME` を使います。Maven は `tools/maven/bin/mvn.cmd`、次に PATH 上の `mvn.cmd` を使います。依存関係は `tools/m2` があればそこを、ほかの環境ではユーザーの `.m2/repository` を使います。`-Offline` は必要な依存関係と Maven プラグインのキャッシュがそろった環境用です。

コピー前に配布対象ファイルの旧版を Dev2 直下の `.minestom-deploy` に退避し、ファイルごとに同一ボリュームで置換します。更新または起動確認が失敗すると自動復旧します。電源断などで処理自体が中断された場合、次回配布の最初または `-RecoverOnly` で復旧します。復旧処理も無人を確認します。復旧中にエラーが出た場合は退避ディレクトリを保持し、表示された原因を取り除いて再実行してください。単体起動ログは Dev2 の `logs/minestom-deploy-*.log` に残ります。

配布で Dev2 を起動する場合は、Minecraft の応答に続いて、待受プロセスの保存セッションが `.minestom-save-session.json` で `LIVE` になることを最大90秒待ちます。`LIVE` は Dev2 がハートビートのたびに書き直す有効期限（`expiresAtUtc`）までだけ有効と扱います。同じ成果物の再配布でも、登録を確認できなかった起動は停止して配布前の稼働状態に戻します。期限内に登録を確認できなければ旧版へ自動復旧し、旧版の起動時に登録が未確認の場合は警告を表示します。

中断後に第三者が変更したファイルを検出した場合、旧版・配布版のハッシュを照合して復旧処理を止めます。対象ファイルを別の場所へ保存して、意図した版を確認してください。別途起動した Dev2 は自動停止しません。起動確認に失敗した場合は、その配布で起動したラッパーの PID と開始時刻を照合して通常停止を試みます。Java の初期化自体が停止要求に応答しない場合は `logs/minestom-deploy-*.log` と `.minestom-deploy/owner` を照合し、該当ラッパー配下の Dev2 Java プロセスを運用者が確認して解消してから `-RecoverOnly` を実行してください。
