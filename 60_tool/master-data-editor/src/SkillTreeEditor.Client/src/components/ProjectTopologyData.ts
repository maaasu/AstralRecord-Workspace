import type { ToolId } from '../api/toolJobApi'

export type Environment = 'dev' | 'prod' | 'placement'
export type Route = { tool?: ToolId; folder: string; command: string; note: string }
export type Update = { label: string; sources: string[]; dev?: Route; prod?: Route; shared?: Route }
const deploy = (folder: string, command: string, note: string, tool?: ToolId): Route =>
  ({ folder: '60_tool/deploy/' + folder, command, note, tool })

export const placementTypes = 'モブスポナー・NPC・テレポーター・訓練用カカシ・採集スポナー・固定テキスト・記録看板'
export const migrationGuide = 'check-operations.sql で権限・BAN・寄付などを照合し、不一致なら停止します。退避後、停止中に unify-operations.sql と builder.sql を順に適用し、建築チケットを取り込みます。両 API の Management 接続と本番 VIP ビューの読取権限を確認します。'
export const placementGuide = '初回は旧データから採集・固定テキスト・記録看板を取り込み、配置同期を有効にします。Prod の placement_environment は channels、placement_base は本番 API と同じ HTTPS 444 の /api/ に設定します。初回同期後にゲームを起動してください。'

// 運用メモと各ツールの実行入口をまとめ、構成図の詳細と早見表で共用する。
export const updates = {
  game: {
    label: 'Minestom 本体・スクリプト・辞書', sources: ['05_minestom/src', '05_minestom/scripts', '05_minestom/config/lang'],
    dev: deploy('minestom-dev', 'deploy-dev.bat', '無人時にテスト・配置・起動。API・パックの差分同期は初期オンです。スキルツリー定義を含むゲーム版を Dev で動作確認します。', 'minestom'),
    prod: deploy('maintenance', 'run.bat', '本体・スクリプトには確認済みゲーム版のスキルツリー定義も含みます。定義世代が変わったときだけ本番の公開番号が上がります。停止・起動は手動です。', '16'),
  },
  partial: {
    label: '部分更新・本番への直接配置', sources: ['05_minestom'],
    dev: deploy('minestom-hotswap', 'hotswap.bat', '稼働中の Dev で読み込み済み Java メソッドの本体を差し替えます。クラス構造の変更は通常更新へ。', '02'),
    prod: deploy('minestom-dev', 'deploy-prod.bat -MinestomReleaseId <版 ID>', 'Prod 停止中に確認済みのゲーム版を配置。起動は手動です。API やマスタは別途更新します。'),
  },
  content: {
    label: 'スキル・モブ・ボスの試行', sources: ['05_minestom/scripts', '60_tool/deploy/dev-content-reload'],
    dev: deploy('dev-content-reload', '/content reload', 'Dev ゲーム内で TypeScript、対象 YAML、Java パック差分を同期。アイテム・採集は対象外です。'),
  },
  master: {
    label: 'アイテム・採集などのマスタ', sources: ['40_filebase'],
    dev: deploy('master-data-reload', 'reload.bat', 'APP-01 の 40_filebase-dev に同期し、Dev API で DB に投入。稼働中なら「Dev を稼働したまま反映」で自動再読込を待つか /masterdata reload。', '03'),
    prod: deploy('maintenance', 'run.bat', '「フル実行」でマスタ投入を有効にし、確認済みの版を APP-01 の 40_filebase に反映します。配布対象が 1 件以上必要です。停止・起動は手動で行い、パッチ公開を確認します。', '16'),
  },
  tree: {
    label: 'スキルツリー定義', sources: ['40_filebase/35.features.skilltree'],
    dev: deploy('minestom-dev', 'deploy-dev.bat', 'マスタ反映後に通常更新で定義を再生成し、再起動と新しいパッチの公開を確認します。', 'minestom'),
    prod: deploy('maintenance', 'run.bat', '両環境の現行定義と runtime の世代・公開番号・環境固有の鍵を確認します。旧候補は使えません。定義入りゲーム版を用意し、マスタ投入時は確認済みマスタ版も選びます。', '16'),
  },
  api: {
    label: 'REST API・リソースパック', sources: ['20_api/AstralRecordApi', '50_resourcepack'],
    dev: deploy('api-resourcepack', 'deploy-dev.bat', 'Dev API と両パックを更新。ゲーム更新のチェックは初期オフで、配布成功後にだけ再同期なしで実行します。', 'api-resourcepack-dev'),
    prod: deploy('api-resourcepack', 'deploy-prod.bat -ReleaseId <版 ID>', '確認済み API と両パックを再ビルドせずに配布。DB 移行ツール・設定・SQL の変更時は候補を作り直します。配布中は本番 API が一時停止します。', '05'),
  },
  network: {
    label: '共通の入口・ロビー', sources: ['10_plugin/AstralRecordProxy', '10_plugin/AstralRecordLobby', '10_plugin/AstralRecordGeyserExtension'],
    shared: deploy('network-plugins', 'build.bat -Deploy', '対象を選び「ビルドして配置」で MC-01 を更新します。停止・再起動は手動です。入場管理は Web の /Admin/Network で行います。Proxy・Lobby のローカル設定では権限を指定できません。', '12'),
  },
  web: {
    label: '公開・管理サイト', sources: ['30_web/AstralRecordWeb'],
    shared: deploy('web', 'deploy.bat', '公開済みノートと原本を照合してから「ビルドして配布」。成功後に Web 版の履歴を記録し、公開サイトで動作確認します。再配布用のバイナリは保存しません。「Web の参照先設定」は本人の進行・スキルツリー・図鑑だけに作用します。', '06'),
  },
  control: {
    label: '運転管理・配布の予約', sources: ['30_web/AstralRecordControl'],
    shared: { folder: '60_tool/dev/control-deploy', command: 'Publish-Control.ps1', note: 'パッケージ作成後、対象 PC の配置先で Update-Control.bat を実行。APP-01 の Web と各 PC の Agent・Runner を更新します。' },
  },
  editor: {
    label: 'マスターデータエディタ本体', sources: ['60_tool/master-data-editor'],
    shared: { folder: '60_tool/master-data-editor/scripts', command: 'Publish-Desktop.ps1', note: 'ZIP を作成し、エディタ終了後に展開フォルダごと差し替えます。この PC のアプリだけが対象です。' },
  },
  db: {
    label: 'SQL Server の定義・移行', sources: ['00_docs/40_Database設計書', '60_tool/db'],
    shared: { folder: '60_tool/db', command: 'migrate-game / migrate-history / migrate-management', note: '対象 DB と接続先を確認して個別に移行します。設計書だけの変更では反映不要です。再構築は既存データを削除します。' },
  },
  operations: {
    label: '共通運営・認証・BAN・寄付・通知・建築チケット', sources: ['00_docs/40_Database設計書/table-definitions/ManagementDB', '60_tool/db/migrate-management', '60_tool/db/builder-migration'],
    shared: { folder: '60_tool/db/migrate-management', command: '事前照合と運営 DB 統合', note: migrationGuide },
  },
  world: {
    label: 'ワールド地形と配置の版', sources: ['60_tool/deploy/maintenance'],
    dev: { folder: '60_tool/deploy/maintenance', command: 'リリース管理 → ワールド', note: '「Dev の地形・配置を記録」で地形ファイルと同期対象の配置 DB の版を記録します。記録後に変更した場合は再記録して確認します。' },
    prod: deploy('maintenance', 'run.bat -WorldReleaseId <版 ID>', '地形または配置 DB を選ぶ場合は確認済みのワールド版を指定します。配置同期では本番独自の配置も置き換わるため、全件の差分を確認します。', '16'),
  },
  placement: {
    label: '配置 DB の 7 種類', sources: ['60_tool/db/world-placement', '00_docs/40_Database設計書/table-definitions/WorldPlacementDB'],
    dev: { folder: '60_tool/db/world-placement', command: 'start-dev-api.ps1', note: '配置専用 API と WorldPlacementDevDB を使用します。対象は' + placementTypes + 'です。' },
    prod: deploy('maintenance', 'run.bat', '本番の WorldPlacementDB へ確認済みのワールド版を同期します。' + placementGuide, '16'),
  },
  architect: {
    label: 'AI 建築プラグイン', sources: ['10_plugin/AstralArchitect'],
    shared: deploy('astralarchitect', 'deploy.bat', '「ビルドして配置」で設定先のサーバーに JAR を配置します。', '09'),
  },
} satisfies Record<string, Update>

export const filebaseGuide = 'APP-01 のマスタは Dev（40_filebase-dev）と Prod（40_filebase）で分離しています。Dev は保存済みの変更・削除を含む全体を同期し、Prod は確認済みの選択版だけを反映します。'
export const releaseGuide = 'ゲーム版にはスキルツリー定義、ワールド版には地形と配置の情報を含みます。Web 版は単独配布の後で動作を確認します。本番への配布後は「バージョン管理」→「リリースノート」で配布した版に変更内容を結び付け、公開前に内容を確認します。'

export const services = {
  proxy: ['MC-01', 'Velocity Proxy', '25565'], lobby: ['MC-01', 'Lobby', '25569'],
  prod: ['MC-01', 'Minestom Prod', '25575'], dev: ['DEV-01', 'Minestom Dev', '25574'],
  placement: ['DEV-01', '配置 API', '5286'], devApi: ['APP-01', 'Dev API', '1444'],
  prodApi: ['APP-01', 'Prod API', '444'], sql: ['APP-01', 'SQL Server Express', '1433'],
  web: ['APP-01', 'AstralRecordWeb', ''], control: ['APP-01', 'Control Web', ''],
} as const

export type ServiceId = keyof typeof services
export type SystemInfo = {
  title: string; host: string; text: string[]; role: string; area: 'dev' | 'prod' | 'shared'
  update: keyof typeof updates; service?: ServiceId; settings?: Environment
}
const sqlNames = ['AstralRecord', 'HistoryDB', 'MasterDataDB']
const dbRole = '所持品・消費・防衛戦の進行と報酬は各環境のゲーム DB に保存します。履歴とマスタも環境別です。VIP の入場資格は本番の選択中アカウントの有効期限で判定します。'
export const systems = {
  management: { title: '共通運営 DB', host: 'APP-01', area: 'shared', service: 'sql', text: ['ManagementDB'], role: '両 API が同じ本人 UUID・ロール・BAN と Web ログインコードを参照します。寄付台帳、Discord 連携、公開通知、建築チケットも共通です。認証コードの消費、管理変更、課金、外部通知は Prod が担当します。Dev による仮付与は本番の入場資格に反映されません。', update: 'operations' },
  entrance: { title: '共通の入口', host: 'MC-01', area: 'shared', service: 'proxy', text: ['Velocity・Geyser', 'Lobby'], role: 'Java 版と統合版の接続を受け付け、ロビーから参加先の Minestom に転送します。入場権限は Web の /Admin/Network で管理します。Proxy・Lobby のローカル設定では指定できません。', update: 'network' },
  dev: { title: 'Minestom Dev', host: 'DEV-01', area: 'dev', service: 'dev', text: ['開発・動作確認', '10_Dev'], role: 'Java 本体と TypeScript のスキル・モブを実行します。Dev API でキャラクターを保存し、専用 API から配置を取得します。', update: 'game' },
  prod: { title: 'Minestom Prod', host: 'MC-01', area: 'prod', service: 'prod', text: ['本番・プレイ用', '10_Prod'], role: '本番のゲーム処理を担当します。プレイヤー保存と配置の参照には Prod API を使います。', update: 'game' },
  devApi: { title: 'AstralRecordApiDev', host: 'APP-01', area: 'dev', service: 'devApi', settings: 'dev', text: ['開発用 REST API', 'キャラクター保存・マスタ配信'], role: '開発用 DB と 40_filebase-dev を使用します。共通 Web の参照先に Dev を選んだ場合は本人の進行・スキルツリー・図鑑も担当します。', update: 'api' },
  prodApi: { title: 'AstralRecordApi', host: 'APP-01', area: 'prod', service: 'prodApi', settings: 'prod', text: ['本番用 REST API', '配置は channels'], role: '本番ゲームと共通 Web が使う REST API。マスタは本番専用の 40_filebase から取り込みます。' + updates.placement.prod.note, update: 'api' },
  devDb: { title: 'SQL Server・Dev', host: 'APP-01', area: 'dev', service: 'sql', settings: 'dev', text: sqlNames.map(s => s + '_Dev'), role: dbRole, update: 'db' },
  prodDb: { title: 'SQL Server・Prod', host: 'APP-01', area: 'prod', service: 'sql', settings: 'prod', text: [...sqlNames, 'WorldPlacementDB'], role: dbRole + '本番の配置は channels の WorldPlacementDB から読み込みます。', update: 'db' },
  devFiles: { title: 'Dev Filebase', host: 'APP-01', area: 'dev', text: ['40_filebase-dev', '開発専用'], role: '編集元 40_filebase から開発用に同期します。Dev API が DB 投入と直接読込に使用します。Prod 側のマスタは変更されません。', update: 'master' },
  prodFiles: { title: 'Prod Filebase', host: 'APP-01', area: 'prod', text: ['40_filebase', '本番専用'], role: '確認済みのマスタ版を本番用に配布します。Prod API が DB 投入と直接読込に使用します。' + releaseGuide, update: 'master' },
  placement: { title: 'ワールド配置 API', host: 'DEV-01', area: 'dev', service: 'placement', settings: 'placement', text: ['WorldPlacementDevDB', '配置の読み書き'], role: 'Dev 配置を正本とし、' + placementTypes + 'を管理します。' + placementGuide, update: 'placement' },
  web: { title: '公開・管理 Web', host: 'APP-01', area: 'shared', service: 'web', text: ['AstralRecordWeb', '公開サイト・管理画面'], role: '同じ URL のまま全利用者のマイページ本人の進行、スキルツリーの表示・習得・取消、討伐モブ図鑑を Dev API（1444）と Prod API（444）で切り替えます。次のリクエストから有効です。ログイン・管理・公開プロフィール・建築・課金・リリースノートは Prod 固定です。', update: 'web' },
  control: { title: '運転管理・Control', host: 'APP-01', area: 'shared', service: 'control', text: ['各 PC の Agent・Runner', '専用 SQLite'], role: '管理画面から各 PC の Agent・Runner を通じ、起動・停止・予約・バックアップを管理します。独立した SQLite を使います。', update: 'control' },
} satisfies Record<string, SystemInfo>
export type SystemId = keyof typeof systems
