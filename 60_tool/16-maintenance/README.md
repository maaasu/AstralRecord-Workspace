# メンテナンス配布とパッチ公開

Control管理を有効にしたPCで16を実行するときは、[既存ツールgate](../control-gate/README.md)の`controlGate`をmaintenance設定に追加し、事前にControl CLIへ対話ログインしてください。`maintenance.ps1`の直接実行と子Deploy/Restoreも同じ予約を使用します。全対象の停止はRunner snapshotで検証し、`-ServersStopped`宣言だけでは開始できません。

`../16-maintenance.bat` は、現行の Paper 系 Dev/Build からのファイル配布と、Lobby・Proxy・Geyser 拡張の配布に使います。Minestom Dev2 を更新する場合は [通常の 01 番](../01-deploy-debug/README.md) を参照してください。PowerShell 7 (`pwsh`) が必要です。既定の `Workflow` は配布・seed・手動起動の案内と待機・現在のパッチ公開まで進めます。プレイヤーの一括更新は含みません。通常はログイン時に各プレイヤーを更新し、大きな仕様変更・復旧時の一括更新は [17の専用入口](../17-player-patch-migration/README.md) を使用します。停止・起動と入場制限の解除は運用者が行います。変更なしで確認する場合だけ `-Phase Plan` を使用します。

## 初回設定

`maintenance.example.json` を `maintenance.local.json` としてコピーし、配布元・配布先の **Minecraftサーバールート** の絶対パスを設定してください。UNCパスも使用できます。ローカル設定はGit管理対象外です。サンプルは全機能無効です。

- `servers[].enabled`: 配布対象に含めるサーバー。有効なら `rootPath` は必須です。
- `distributions[].enabled`: 個々の配布を有効化します。無効な配布先サーバーは明示的にSKIP表示します。有効な配布のsourceが無効ならエラーです。
- `source` / `targets`: `servers[].id`。Dev→Build/Channel と Build→Dev/Channel を設定できます。
- `relativePath` はサーバールートからの相対パスです。JAR は `plugins/<ファイル名>`、プラグインデータは `plugins/AstralRecord/...` と指定します。PatchBukkit 環境では、JAR は `plugins/data/patchbukkit/patchbukkit-plugins/`、配置ファイルは `plugins/data/patchbukkit/paper-runtime/plugins/` を使用します。ワイルドカード、親への遡り、リンク・ジャンクションは拒否します。

| kind | relativePath | 動作 |
|---|---|---|
| Jar | `plugins/AstralRecord.jar` など単一JAR | Devのビルド済みJARを全配布先へ同一内容で配置 |
| Placement | `plugins/AstralRecord/mob_spawners.yml` | Mobスポナー配置を置換 |
| Placement | `plugins/AstralRecord/gathering_spawners.yml` | 採集スポナー配置を置換 |
| Placement | `plugins/AstralRecord/npc_locations.yml` | NPC配置を置換 |
| Placement | `plugins/AstralRecord/waystones.yml` | Waystone/Teleporter定義を置換 |
| Filebase | `filebase` | スキルツリーJSONを含む専用Filebaseディレクトリを置換 |
| World | `plugins/AstralRecord/worlds/hub/skill_tree` など | Buildのワールドをディレクトリ単位で置換 |

配置ファイルはPluginの `getDataFolder()` 直下が保存先です。`config.yml`、APIキー、server ID、ログ、プレイヤーDB、その他のPluginデータは一括配布しません。JAR名は安定した配置名に揃え、古い別名JARをpluginsに残さないでください。配置ファイル内のワールド名・座標が配布先と一致する必要があります。

Worldは `level.dat` のある実ワールドだけを指定します。Buildを正本とするワールドだけを列挙してください。配布先の地形・建築・エンティティはBuildの内容に置換されます。`uid.dat`、26 系の `players/`、旧形式の `playerdata` / `stats` / `advancements` は配布先のものを保持し、Buildからはコピーしません。`session.lock` はコピーせず、起動時に生成させます。新しい配布先はワールドUUIDも新規生成させます。一時ダンジョンなどは対象にしません。

PumpkinMC の `plugins/AstralRecord/worlds/...` は、ゲームで編集したワールドを `<default_level_name>/plugins/AstralRecord/worlds/...` から取得します。`default_level_name` は `pumpkin.toml` 先頭の設定で、既定値は `world` です。ネイティブ側に保存済みワールドがないテンプレートは PatchBukkit の `paper-runtime/plugins/AstralRecord/worlds/...` から取得します。配布先が PumpkinMC の場合、Plan にこの2箇所が表示されます。1つの配布・復旧記録で両方を更新し、それぞれの既存 UUID と個人データを保持します。片方の更新で停止した場合も、同じ実行フォルダーで Restore してください。

Minecraft 26.3 以降の PumpkinMC にこれらのワールドを配布するとき、旧階層（ワールド直下、`DIM-1/`、`DIM1/` の `region/`、`entities/`、`poi/`）に `r.<x>.<z>.mca` が残っていると Plan と Deploy は変換を求めます。旧版を保持したままコピーを対象版でアップグレードし、`dimensions/minecraft/overworld/` などに変換済みチャンクがあることを確認してから配布してください。

Filebase配布は各serverのローカル配置が対象です。APIが別の共有Filebaseを参照する場合は、その配置先も同じリリースに揃えてください。Workflowは `seedMasterData=true` なら配置後にAPIのseedも実行します。共有APIをDevとChannelで使う場合、APIのマスタ更新自体も影響を共有します。Channelをメンテナンスまで固定するには、その `masterData.autoReload.enabled` とFilebase/APIの分離方針も合わせて設定します。このツールは各serverの設定を書き換えません。

## メンテナンス運用

1. 入場制限をかけ、保存完了後に対象チャンネルを停止します。コピー元のDev/Build、更新対象のLobby/Proxyも必要に応じ停止し、自動ビルド配置などの書込みを止めます。
2. `16-maintenance.bat` を実行し、`1`でネットワークのみ、`2`またはEnterで全件、`3`で配布先を個別に選びます。個別選択では配布ファイルと配布先の組に付いた番号をカンマ区切りで入力します。`0`で中止できます。その後、停止・入場制限の確認に応答します。
3. 設定した配布とseedが完了すると、バッチが起動案内を表示して自動待機します。
4. サーバーを起動します。入場制限は維持します。
5. 対象チャンネルが新しい起動sessionでreadyかつ同一世代になったことを確認し、バッチが現在の設定をパッチとして公開します。全員分のプレイヤーデータ更新は待ちません。
6. バッチの完了表示後に接続制限を解除します。Lobby/Proxy自体の起動確認は管理画面で行ってください。

```powershell
# 設定済みの Lobby・Proxy・Geyser 拡張だけの配布計画を確認
.\60_tool\16-maintenance.bat -Phase Plan -NetworkOnly
# ネットワークだけ配布して通常のメンテナンスフローを実行
.\60_tool\16-maintenance.bat -NetworkOnly
# 設定済みの配布対象IDと設定のSHA-256を表示
.\60_tool\16-maintenance.bat -Phase Plan -ListDistributionOptions
# 選んだ配布対象の実行計画を確認（IDは一覧に表示されたものを指定）
.\60_tool\16-maintenance.bat -Phase Plan -DistributionSelection d1-t1,n2
# 同じ配布先に絞って実行（停止・入場制限は別途確認）
$digest = '一覧に表示されたSHA-256をここに貼り付け'
.\60_tool\16-maintenance.bat -DistributionSelection d1-t1,n2 -DistributionConfigurationDigest $digest
# 従来の全件計画を確認（変更なし）
.\60_tool\16-maintenance.bat -Phase Plan
# 通常の実行
.\60_tool\16-maintenance.bat
# 対話なしで配布対象を指定（停止・入場制限は別途確認）
.\60_tool\16-maintenance.bat -WorldCopy Skip -NetworkPlugins Include
# ワールド・ネットワークを除いたプランの確認
.\60_tool\16-maintenance.bat -Phase Plan -WorldCopy Skip -NetworkPlugins Skip
```

詳細選択では、通常プラグインJAR、各配置ファイル、Filebase、ワールド、Lobby・Proxy・Geyser拡張を配布先ごとに選べます。対象は既存の設定で有効な項目に限ります。詳細IDは設定内の位置に対応します。詳細IDを指定して実行する際は、一覧に表示されたSHA-256を `-DistributionConfigurationDigest` に指定してください。設定を変更したら一覧を取得し直します。`-WorldCopy Skip` や `-NetworkPlugins Skip` を併用した場合は、その種類のIDを指定できません。

`-NetworkOnly` は `networkPlugins.destinations` に設定した配布先だけを選びます。配布先が空なら処理を開始できません。同じ設定の読み取りから対象IDとSHA-256を取得するため、ダイジェストの入力は不要です。`-WorldCopy`、`-NetworkPlugins`、`-DistributionSelection` とは併用できません。

`-NetworkOnly` や `-DistributionSelection` 等でネットワークプラグイン（Lobby・Proxy・Geyser拡張）のみを更新する場合は、選択した配布先に対応するサーバー（`Lobby`・`Proxy`）とパスだけを停止確認・Control予約し、配布後にチャンネルの起動確認やパッチ公開は行わず完了します（`migration.enabled=false` のままでも実行できます）。通常配布でネットワークプラグインを選択しない場合は、`Lobby`・`Proxy` を予約・停止対象に含めません。

マスタデータエディタでは「ビルド・反映」から「メンテナンス配布」を開き、配布範囲を選びます。「ネットワークのみ」は Lobby・Proxy・Geyser 拡張の配布先を初期選択します。「配布先ごとに選ぶ」では全種類から個別に選択でき、未完了runの選択も「前回の選択を適用」で読み込めます。「実行計画を確認」で配布先と運用条件を確認してください。

選択は実行フォルダーの `deployment-selection.json` に保存され、子Deployへ渡ります。途中再開では保存済みの選択を使用し、同じrunでの選択変更を拒否します。選択記録のない旧runは全配布の設定を使用します。個別選択でネットワークの一部を配布したrunは、配布対象を指定せずに再開するか、同じIDを指定してください。Restoreは実際の配布journalを読み取ります。設定JSONや実行記録は手で書き換えないでください。

無人の新規Workflowでは `-NetworkOnly`、詳細IDと設定のSHA-256、または `-WorldCopy Include|Skip` と `-NetworkPlugins Include|Skip` の両方を指定します。グループ指定では通常プラグインJAR・配置ファイル・Filebaseは設定どおり対象となります。`-Phase Plan` と `-Phase Deploy` は新規時の選択未指定をIncludeとして扱います。停止・入場制限・自動書込み停止・seed・起動確認・パッチ公開は従来の運用設定に従います。

`workflow.runRoot` が空なら `60_tool/16-maintenance/runs/` へ実行記録を自動作成します。`startupTimeoutSeconds` / `pollIntervalSeconds` は起動待ち時間と確認間隔、`seedMasterData` は配布後のAPI diff seedです。起動案内はseed成功後に表示します。共有API側のFilebaseが今回のリリースと一致していることが前提です。起動確認対象は `migration.serverIds` なので、今回更新する全チャンネルの実server IDを列挙してください。

配置完了後の失敗は同じバッチで続きから再開します。設定・対象を変更しないでください。公開要求の応答が失われても同じ設定世代を再送でき、同じパッチ番号が返ります。配布失敗時は再実行時の自己復旧判定へ進みます。実行記録を直接削除・編集する必要はありません。部分配布は復旧成功前に新規実行へ進みません。

手順16で起動確認APIの読み取りが一時的に失敗した場合は、起動待ちの期限内で再確認します。認証失敗、不正応答、配布・公開要求の失敗は中断します。手順16の保守予約は公開と解放が完了するまで保持されるため、重なる対象の通常停止や01は保守の完了後に実行してください。

### 失敗時の自己復旧

ManagedのDevビルド再試行では、旧状態・進行記録・ログを同じrun内の `build-retries/attempt-<ID>` にハッシュ照合して保全し、同じControl予約の停止条件を再検証します。`ReadyToDeploy`を保存してから旧進行記録を除去するため、その間に中断しても同じrunで準備を再開できます。以下のactive-run退避と新規実行への切替は、このManaged再試行には適用しません。

Control 管理下の旧 Paper Dev 更新が `Database/Failed` になった場合は、[Paper 更新の復旧手順](../01-deploy-debug/Paper.md#失敗時)に従います。明示確認・同一のPrepared予約と実行記録・Devの正常停止・seed/配置/公開未着手を再検証し、旧記録を `database-retries/attempt-<ID>` へ保全して同じrunで再試行します。この経路もactive-runを新規実行へ切り替えません。Files段階や不明な中断を自動再試行する機能ではありません。

01/16を再実行すると、排他ロックを取得し、前回の記録から次を判定します。

| 状態 | 動作 |
|---|---|
| 01の新形式記録で、隔離されたBuild段階の失敗をbackendが記録済み | Managedは設定・予約・runの一致、停止条件、seed/配置/公開未着手を確認し、旧記録を保全して同じ予約・runで再試行。Legacyは旧記録を保全して新規実行 |
| 16の全項目がPending/Prepared/Unchangedで退避先も未使用 | 元の配置先は未置換。準備データを残し自動で新規実行 |
| 配置完了の証拠あり | 再配布せずseed・起動待ち・パッチ公開から再開 |
| 16が部分配布済み | `1: バックアップから復旧して新規実行 / 2: 中止` を表示。全対象停止・入場制限の確認後に既存Restoreを実行し、成功時だけ新規実行 |
| 16のRestore完了済み | 旧記録を保全して自動で新規実行 |
| Legacyの01でDatabase/Files段階・Build隔離未確認・実行中のまま中断、旧形式・欠損した進行記録 | 自動でやり直さない。DB・配置先の適用状況と必要な外部復旧、前回の子プロセス終了を運用者が確認後、`1`と`RECOVERY-CHECKED`の入力で新規実行へ切替 |
| 旧版で開始した世代移行のmarker/state/result/対象記録あり | 記録を破棄しない。17で同じ設定・同じrunの更新を確認・再開する。16はプレイヤー更新を実行しない |

旧runフォルダー・ログ・バックアップ・準備データは削除しません。`active-run.json`だけを旧run内の `active-run.before-recovery-<ID>.json` へ退避し、理由を隣接JSONに保存します。新しいrunには通常の停止・入場制限確認と配布対象選択を適用します。新規実行への切替は、失敗原因の自動修正を意味しません。

無人実行では、不明な状態を勝手に確認済みにしません。`-ServersStopped -AdmissionClosed`を両方指定した呼出しも、未承認の復旧については対話待ちせず、必要な引数を表示して停止します。運用者が確認済みの場合だけ、次の引数を明示します。

```powershell
# 01: DB・配置先の整合/必要な外部復旧・子プロセス終了を確認済みの場合だけ
.\60_tool\paper-deploy-debug.bat -Recovery Restart -RecoveryChecked -ServersStopped -AdmissionClosed
# 16: 部分配布をバックアップから復元して新規実行（全対象停止が前提）
.\60_tool\16-maintenance.bat -Recovery Restore -ServersStopped -AdmissionClosed -WorldCopy Include -NetworkPlugins Include
```

`-RecoveryChecked`は検証を自動で代行するスイッチではなく、運用者の確認宣言です。DB処理の一部はSQL確定後に履歴・スキーマ検査を行うため、失敗ログだけで未適用と判断しないでください。設定が変わった状態のファイル復元は元の設定へ戻してから行います。復旧が失敗した場合や未知のjournal形式では停止し、旧runを保持します。

公開待ちでサーバーを再起動した場合は、確認済みの設定世代と同じ状態で全対象がreadyなら新しい起動sessionを使って公開を再試行します。設定世代が変わった場合は停止します。公開前後の両方で全対象の起動情報を再確認します。

旧版の一括更新が未完了のrunは17で完了させてから01/16を再開します。要求IDやCommit開始マーカーはそのまま保持してください。新しい通常runではプレイヤー更新の要求やCommit開始マーカーを作りません。

`-ServersStopped` / `-AdmissionClosed` は運用者による確認宣言です。プロセス停止や入場制御の自動検知ではありません。全員オフラインでもワールドは書込みされるため、配布時はサーバーを停止してください。JARを読むDevも、配置ファイルを書き込むPluginも配布元の一貫性確保の対象です。

配布時は全ソースを実行記録先へ先に固定し、SHA-256でコピー中の変更を検査します。各配布先へ準備後、旧ファイル/ディレクトリを各サーバーの `.astral-maintenance/<run ID>/<index>/backup` に移動して新しい内容へ交換します。古いJSONやregionが残らない置換方式です。全ソース・新旧ワールドを保持する空き容量が必要です。実行途中に失敗した場合は非0終了し、`deployment.json` に途中状態を残します。失敗時に入場再開してはいけません。

同じ実行記録先でDeployを繰り返すことは拒否します。部分配布はRestoreで戻してから別の記録先でやり直します。サーバーごとの排他ファイルにより、このツール同士の同時配布を拒否します。01/02 の本体 JAR 配布もサーバールート単位の同じ排他を取得します。これらの排他を共有しない自動書込みは停止してください。

同じRunDirectoryでは設定ファイルのSHA-256も固定します。配布後に設定を変えず、最初から今回の配布・公開の設定を揃えてください。設定を変更した場合は元の内容へ戻して再試行します。

配布先が既に同じ内容なら、SHA-256とファイル/ディレクトリ一覧で一致を確認し、`UNCHANGED` と表示してステージ作成・コピー・バックアップ・置換を省略します。Worldの比較からはサーバー固有の `uid.dat` / `session.lock` / `players` / `playerdata` / `stats` / `advancements` を除き、そのまま保持します。日時やサイズだけの判定ではありません。適用段階でも共有内容のSHA-256を再検査し、途中で変化したら停止します。全体の `Deployed` は変更項目の適用と変更なし項目の再検証がすべて成功した場合だけ保存します。Restoreは `Unchanged` 項目に手を加えません。

変更されたWorldも、プレイヤーデータ保持前の重複した全体ハッシュ検査を、リンク/ジャンクションのメタデータ検査に置き換えています。置換直前の元データ検査・ステージ検査・配置後検査・復旧時のバックアップ検査は維持します。追加設定は不要です。配布元のスナップショット作成は従来どおり行うため、未変更項目が多い更新で特に転送量を削減できます。初回や全ワールド変更時の所要時間短縮は限定的で、実環境の時間はネットワークとデータ量に依存します。

## パッチ公開の接続設定

既存設定との互換性のため接続項目名は `migration` のまま使用します。通常更新では `scope`、`accountIds`、`accountUserIds` は不要で、旧設定に残っていてもプレイヤー一括更新を実行しません。

`migration.enabled=true` にして、次を設定します。

- `baseUrl`: APIのHTTPS URL。ローカル試験のloopbackのみHTTPを許可します。既定では通常の証明書検証を維持します。
- `allowPrivateApiInsecureTls`（既定false）: 閉域APIで証明書検証を省略する明示設定。true時はHTTPSのRFC1918 IPv4またはループバックIP直指定だけを許可し、DNS名・公開IP・リンクローカル・HTTPは拒否します。設定した同一origin以外への適用も拒否し、プロキシとリダイレクトを使いません。OSの信頼ストアは変更しません。
- `apiKeyEnvironmentVariable` / `migrationKeyEnvironmentVariable`: 共通APIキーと専用migrationキーを格納した環境変数名。公開登録も両方を使用します。
- `apiSettingsPath`（任意）: 既存APIの `appsettings.json` の絶対パス。指定時は環境変数より優先して毎回読み取り、実値を実行記録に保存しません。
- `serverIds`: 今回更新する全チャンネルの実際の `api.serverId` 一覧。全てreadyで同じ設定世代でなければ公開しません。配布用IDと同名である必要はありません。

公開登録は `POST /api/skilltree/runtime/servers/{serverId}/patches/publish?server_session_id={guid}` に確認済みの `definitionGenerationId` を送ります。返された同じ世代と正の `patchVersion` を検証して `patch-publication-result.json` に保存します。認証拒否・古い設定の再公開拒否などHTTP失敗は完了扱いにしません。既に公開済みの同じ世代には同じ番号を使い、プレイヤーデータは変更しません。

旧 Paper Dev のパッチ公開を伴う更新は [Paper Dev の手順](../01-deploy-debug/Paper.md) を使用してください。共有DBを使うDevで新パッチを公開すると、同じDBを使う古い設定のチャンネルへの参加が制限されます。Devと本番を別の公開段階に保つ場合は、API・DBの分離が必要です。

大きな仕様変更や復旧のための手動一括更新は [17の手順](../17-player-patch-migration/README.md) を参照してください。16には `MigratePreview` / `MigrateCommit` フェーズはありません。

## 復旧と記録

実行フォルダーには `diagnostics-<役割>-<PID>-<一意ID>.jsonl` を自動保存します（追加設定不要）。Workflow・Entry・Deployのログは分かれており、再実行しても過去ログを上書きしません。親の `child.launch` / `child.exit` と子のPIDを、時刻と同じ実行フォルダーで照合してください。`distribution.log` は従来の画面出力を追記保存します。

診断ログはUTC時刻、PID、処理段階、配布元/先、項目番号、コピー・ファイルごとのSHA-256検査の開始/完了、状態保存、子プロセス終了コードを記録します。例外は型・内部例外の型・HResult・カテゴリ・スクリプト行/列・スタックを記録します。秘密情報を避けるため、例外メッセージ全文、実行行本文、設定内容、環境変数、HTTPのヘッダー/本文は保存しません。パスは記録されるため、ログは運用者だけが読める場所で保管してください。

各イベントをその場でファイルへ追記して閉じるため、画面を閉じた場合も直前までの処理を追えます。ただし強制終了・OS停止・電源断では終了イベントや原因そのものを記録できない場合があります。開始に対応する完了がない処理とWindowsイベントログを照合してください。ログ書込み失敗は警告し、配布のトランザクション状態は変更しません。ログは実行フォルダー確定後から保存され、設定読込みやそれ以前の入力検証エラーは画面出力を確認してください。過去の中断原因を遡って復元する機能や未完了状態の解除機能ではありません。

実行中の待機バッチを終了し、関係サーバーを再び停止するとファイルを戻せます。起動待ち・公開中は同じrunの詳細操作を排他で拒否します。復元済みのrunから起動待ちや公開を再開することも拒否します。公開済みパッチの番号やプレイヤーの更新状態はファイルRestoreでは戻りません。古いファイルへ戻しただけで入場制限を解除しないでください。

```powershell
.\60_tool\16-maintenance.bat -Phase Restore -ServersStopped -RunDirectory C:\AstralRecord-Maintenance\release-20260922
```

Restoreは適用済み/途中の項目を逆順で復元し、新しい側も `displaced` として残します。旧版または17で同じrunの一括更新Commitを開始した場合は、実際にDBへ届いたか不明な場合もファイルだけのRestoreを拒否します。更新結果とDBを確認して別途復旧してください。APIのマスタ更新・パッチ公開・DBバックアップ/復元はこのファイルRestoreの対象外です。

`-Phase Deploy` / `Restore` と `-RunDirectory` は詳細操作用として維持します。通常のWorkflowではRunDirectoryを指定しません。詳細操作の記録は自動Workflowと混ぜず、復旧時はログに表示された実際のrunパスを指定してください。

## ネットワークプラグインの任意配布（ビルドなし）

`networkPlugins.destinations[].deployDirectory` に値がある項目だけ配布します。空欄の項目はSKIPです。`networkPlugins` 自体を省略しても構いません。

| artifact | 配置先ディレクトリ |
|---|---|
| `AstralRecordLobby.jar` | Lobbyサーバーの `plugins` |
| `AstralRecordProxy.jar` | Proxyサーバーの `plugins` |
| `AstralRecordGeyserExtension.jar` | Proxy等の `plugins/Geyser-Velocity/extensions` |

`sourceDirectory` は空なら、このツールと同じチェックアウトの `60_tool/12-build-network-plugins/output` です。別の出力フォルダを使う場合だけ絶対パスで指定します。設定した配置先または出力JARがない場合は配布開始前にエラーにします。ビルド、12バッチの呼び出し、依存JARのダウンロードは行いません。Geyser本体ではなく、ネットワークビルドが生成するAstralRecordのGeyser拡張が対象です。

Lobby の `deployDirectory` は、Paper では `plugins/`、PatchBukkit では `plugins/data/patchbukkit/patchbukkit-plugins/` を指定します。Minecraft 26 系 API を要求する Bukkit JAR は、PatchBukkit の `[paper].version` または Paper/Purpur の `version_history.json` で配布先の版を照合します。必要な版を確認できない配布先を含むと計画・配布は停止します。1.21.11 のチャンネルを残す間は対応済みの配布先だけを選択してください。

各JARは従来の配布と同じスナップショット・バックアップ・復元対象です。他のPluginやconfigは変更しません。複数のLobby/Proxyへ配る場合は同じartifactの行を追加して配置先を指定します。起動確認APIはチャンネルのスキルツリーruntimeだけを確認するため、Lobby/Proxy/Geyserの起動成否まで自動検証するものではありません。ネットワークプラグインのみを配布する場合はこの起動確認とパッチ公開をスキップし、Lobby/Proxyの起動は運用者が行います。

実行記録・バックアップは自動削除しません。設定や実行記録は信頼できる運用者だけが変更できる場所で保管してください。運用確認後の保持期間・削除は別途管理します。テストは一時fixtureとmock APIだけで行い、本番配布・パッチ公開は行いません。

## 検証

```powershell
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\distribution.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\entry.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\migration.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\update-workflow.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\workflow-patch-publication.tests.ps1
pwsh -NoProfile -File .\60_tool\17-player-patch-migration\tests\entry.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\network-distribution.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\diagnostics.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\unchanged-distribution.tests.ps1
pwsh -NoProfile -File .\60_tool\16-maintenance\tests\deployment-selection.tests.ps1
```

対象外はサーバープロセス管理、Proxyの入場制御、API/Webのデプロイ、DBスキーマ変更です。
