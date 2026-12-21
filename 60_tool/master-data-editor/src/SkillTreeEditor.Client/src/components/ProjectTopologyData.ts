import type { ToolId } from '../api/toolJobApi'

export type Environment = 'dev' | 'prod' | 'placement'
export type Route = { tool?: ToolId; folder: string; command: string; note: string }
export type Update = { label: string; sources: string[]; dev?: Route; prod?: Route; shared?: Route }
const deploy = (folder: string, command: string, note: string, tool?: ToolId): Route =>
  ({ folder: '60_tool/deploy/' + folder, command, note, tool })

// 運用メモと各ツールの実行入口をまとめ、構成図の詳細と早見表で共用する。
export const updates = {
  game: {
    label: 'Minestom 本体・スクリプト・辞書', sources: ['05_minestom/src', '05_minestom/scripts', '05_minestom/config/lang'],
    dev: deploy('minestom-dev', 'deploy-dev.bat', '無人時にテスト・配置・起動。API・パックの差分同期は初期オンです。Dev で動作を確かめ、リリース管理で対象版を確認済みにします。', 'minestom'),
    prod: deploy('maintenance', 'run.bat', '確認済みのゲーム版から本体・辞書・スクリプトを選択。対象サーバーの停止・起動は手動です。', '16'),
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
    dev: deploy('master-data-reload', 'reload.bat', 'Dev 専用 Filebase に同期し、Dev API で DB に投入。稼働中なら「Dev を稼働したまま反映」で自動再読込を待つか /masterdata reload。', '03'),
    prod: deploy('maintenance', 'run.bat', '「フル実行」でマスタ投入を有効にし、確認済みの版を指定します。配布対象が 1 件以上必要です。停止・起動は手動で行い、パッチ公開を確認します。', '16'),
  },
  tree: {
    label: 'スキルツリー定義', sources: ['40_filebase/35.features.skilltree'],
    dev: deploy('minestom-dev', 'deploy-dev.bat', 'マスタ反映後に通常更新で定義を再生成し、再起動と新しいパッチの公開を確認します。', 'minestom'),
    prod: deploy('maintenance', 'run.bat', 'マスタ投入とパッチ公開に加え、Prod 側の定義世代と移行手順を確認します。プレイヤーの一括移行は別作業です。', '16'),
  },
  api: {
    label: 'REST API・リソースパック', sources: ['20_api/AstralRecordApi', '50_resourcepack'],
    dev: deploy('api-resourcepack', 'deploy-dev.bat', 'Dev API と両パックを更新。ゲーム更新のチェックは初期オフで、配布成功後にだけ再同期なしで実行します。', 'api-resourcepack-dev'),
    prod: deploy('api-resourcepack', 'deploy-prod.bat -ReleaseId <版 ID>', '確認済みの API と両パックを再ビルドせずに配布。DB 移行と API の一時停止を伴います。Dev 更新は行いません。', '05'),
  },
  network: {
    label: '共通の入口・ロビー', sources: ['10_plugin/AstralRecordProxy', '10_plugin/AstralRecordLobby', '10_plugin/AstralRecordGeyserExtension'],
    shared: deploy('network-plugins', 'build.bat -Deploy', '対象を選び「ビルドして配置」で MC-01 を更新します。既定はビルドのみ。停止・再起動は手動です。', '12'),
  },
  web: {
    label: '公開・管理サイト', sources: ['30_web/AstralRecordWeb'],
    shared: deploy('web', 'deploy.bat', '「ビルドして配布」で APP-01 のサイトを更新。既定はビルドのみ。必要な API・DB 変更を先に反映します。', '06'),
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
  placement: {
    label: 'スポナー・NPC などのワールド配置', sources: ['60_tool/db/world-placement'],
    dev: { folder: '60_tool/db/world-placement', command: 'start-dev-api.ps1', note: '配置専用 API を起動し、「ワールド配置・編集」から WorldPlacementDevDB に保存します。' },
    prod: deploy('maintenance', 'run.bat', '確認時の Prod 設定は既定の dev で、本番 API からも WorldPlacementDevDB を参照します。channels 用 WorldPlacementDB への同期は無効です。実行中の設定は未確認です。', '16'),
  },
  architect: {
    label: 'AI 建築プラグイン', sources: ['10_plugin/AstralArchitect'],
    shared: deploy('astralarchitect', 'deploy.bat', '「ビルドして配置」で設定先のサーバーに JAR を配置します。', '09'),
  },
} satisfies Record<string, Update>

export const sharedWarning = 'Dev のマスタ反映は保存済みの 40_filebase 全体を同期します。コミット外の変更や削除も対象です。Dev と Prod が配置先を共有したままなら処理を止めます。分離後は、リリース管理で確認を記録した版を本番で選択してください。'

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
const sqlNames = ['AstralRecord', 'HistoryDB', 'ManagementDB', 'MasterDataDB']
const dbRole = 'ゲーム・履歴・運営・マスタを保存します。実機確認で DB 別の認証方法と接続ユーザーを確認できます。'
export const systems = {
  entrance: { title: '共通の入口', host: 'MC-01', area: 'shared', service: 'proxy', text: ['Velocity・Geyser', 'Lobby'], role: 'Java 版と統合版の接続を受け付け、ロビーから参加先の Minestom に転送します。', update: 'network' },
  dev: { title: 'Minestom Dev', host: 'DEV-01', area: 'dev', service: 'dev', text: ['開発・動作確認', '10_Dev'], role: 'Java 本体と TypeScript のスキル・モブを実行します。Dev API でキャラクターを保存し、専用 API から配置を取得します。', update: 'game' },
  prod: { title: 'Minestom Prod', host: 'MC-01', area: 'prod', service: 'prod', text: ['本番・プレイ用', '10_Prod'], role: '本番のゲーム処理を担当します。プレイヤー保存と配置の参照には Prod API を使います。', update: 'game' },
  devApi: { title: 'AstralRecordApiDev', host: 'APP-01', area: 'dev', service: 'devApi', settings: 'dev', text: ['開発用 REST API', 'キャラクター保存・マスタ配信'], role: '開発環境専用の REST API。Dev 用 DB へ接続し、Dev 専用 Filebase からマスタを取り込みます。', update: 'api' },
  prodApi: { title: 'AstralRecordApi', host: 'APP-01', area: 'prod', service: 'prodApi', settings: 'prod', text: ['本番用 REST API', '配置は Dev と共通の設定'], role: '本番ゲームと公開 Web が使う REST API。' + updates.placement.prod.note, update: 'api' },
  devDb: { title: 'SQL Server・Dev', host: 'APP-01', area: 'dev', service: 'sql', settings: 'dev', text: sqlNames.map(s => s + '_Dev'), role: dbRole, update: 'db' },
  prodDb: { title: 'SQL Server・Prod', host: 'APP-01', area: 'prod', service: 'sql', settings: 'prod', text: sqlNames, role: dbRole, update: 'db' },
  filebase: { title: '環境別 Filebase', host: 'APP-01', area: 'shared', text: ['Dev・Prod の配置先を分離', 'DB 投入・直接読込'], role: sharedWarning, update: 'master' },
  placement: { title: 'ワールド配置 API', host: 'DEV-01', area: 'dev', service: 'placement', settings: 'placement', text: ['WorldPlacementDevDB', '配置の読み書き'], role: 'DEV-01 の配置専用 API が Dev 配置を正本として保存します。' + updates.placement.prod.note, update: 'placement' },
  web: { title: '公開・管理 Web', host: 'APP-01', area: 'shared', service: 'web', text: ['AstralRecordWeb', '公開サイト・管理画面'], role: 'ブラウザから使う公開サイトと管理画面です。ゲームデータは本番 API から取得します。', update: 'web' },
  control: { title: '運転管理・Control', host: 'APP-01', area: 'shared', service: 'control', text: ['各 PC の Agent・Runner', '専用 SQLite'], role: '管理画面から各 PC の Agent・Runner を通じ、起動・停止・予約・バックアップを管理します。独立した SQLite を使います。', update: 'control' },
} satisfies Record<string, SystemInfo>
export type SystemId = keyof typeof systems
